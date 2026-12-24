package lumbre.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

// Lo que tarda: buscar capítulos, descargar, completar fichas, AniList y cambiar de fuente. Sigue aunque se salga de su pantalla o de la app,
// dice por dónde va arriba y en una notificación, y se puede parar. Nada de lo que escriba `text` puede decir un título oculto.

/** Un trabajo en marcha o esperando a otro de su clase. */
class Tarea(val kind: String, val name: String) {
    var text by mutableStateOf("$name…")
    /** De 0 a 1; null si no se sabe. */
    var part by mutableStateOf<Float?>(null)
    internal var job: Job? = null
    /** Qué hacer al pararla, si no basta con cancelarla. `hold`: desde la notificación, que solo la deja en pausa. */
    internal var halt: ((hold: Boolean) -> Unit)? = null
    fun at(i: Int, of: Int, what: String = name) { text = "$what: $i de $of"; part = if (of > 0) (i - 1).coerceAtLeast(0) / of.toFloat() else null }
}

class Tareas(private val app: Lumbre) {
    var list by mutableStateOf<List<Tarea>>(emptyList()); private set
    val idle get() = list.isEmpty()
    fun of(kind: String) = list.firstOrNull { it.kind == kind }
    private val turns = ConcurrentHashMap<String, Mutex>()

    /** Las de la misma clase van de una en una. `work` devuelve lo que hay que decir al acabar, o null. */
    fun run(kind: String, name: String, halt: ((Boolean) -> Unit)? = null, work: suspend Tarea.() -> String?): Tarea {
        val t = Tarea(kind, name); t.halt = halt; synchronized(this) { list = list + t }
        t.job = app.scope.launch(start = CoroutineStart.LAZY) {
            try { turns.getOrPut(kind) { Mutex() }.withLock { t.work() }?.let { say(kind, it) } }
            catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("Lumbre", name, e); say(kind, app.manga.why(e)) }
        }.also { j -> j.invokeOnCompletion { synchronized(this) { list = list - t } }; j.start() }
        app.scope.launch { delay(1500); if (t in list) Faena.start(app) } // lo que acaba enseguida no merece una notificación
        return t
    }
    fun stop(t: Tarea, hold: Boolean = false) { t.halt?.invoke(hold) ?: t.job?.cancel() }
    fun stopAll(hold: Boolean = false) { for (t in list) stop(t, hold) }
    private fun say(kind: String, text: String) { if (app.visible) app.manga.tell(text) else Faena.done(app, kind, text) }
    /** Lo que quedó a medias si Android cerró Lumbre. */
    fun resume() { app.manga.cola.go(); app.manga.resumeSearch(); app.fichas.resume() }
}

/** Mantiene viva la app mientras quede algo por hacer. El trabajo no está aquí: esto solo lo enseña. */
class Faena(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    private val app get() = applicationContext as Lumbre
    override suspend fun getForegroundInfo() = notice(app).let { n -> if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(ID, n) }
    override suspend fun doWork(): Result {
        val t = app.tareas; if (t.idle && !app.visible) withContext(Dispatchers.Main) { app.prefs; app.nube; app.manga; app.fichas; t.resume() }
        if (t.idle) return Result.success()
        try { setForeground(getForegroundInfo()) } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("Lumbre", "Sin primer plano", e) } // si Android no deja, se sigue mientras viva la app
        var was = ""
        while (!t.idle) {
            val now = t.list.joinToString("\n") { it.text }
            if (now != was) { was = now; try { if (NotificationManagerCompat.from(app).areNotificationsEnabled()) NotificationManagerCompat.from(app).notify(ID, notice(app)) } catch (_: SecurityException) { /* permiso retirado */ } }
            delay(1000)
        }
        return Result.success()
    }
    companion object {
        private const val ID = 3; private const val GOING = "tareas"; private const val DONE = "tareas_fin"
        fun start(app: Lumbre) { WorkManager.getInstance(app).enqueueUniqueWork("faena", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<Faena>().build()) }
        private fun open(c: Context, kind: String) = PendingIntent.getActivity(c, 10 + kind.hashCode() % 1000, c.packageManager.getLaunchIntentForPackage(c.packageName)!!.putExtra("task", kind), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        private fun notice(app: Lumbre): android.app.Notification {
            NotificationManagerCompat.from(app).createNotificationChannel(NotificationChannel(GOING, "Tareas en marcha", NotificationManager.IMPORTANCE_LOW))
            val l = app.tareas.list; val one = l.firstOrNull(); val part = l.singleOrNull()?.part
            return NotificationCompat.Builder(app, GOING).setSmallIcon(R.drawable.aviso).setContentTitle(if (l.size > 1) "Lumbre está con ${l.size} tareas" else one?.name ?: "Lumbre").setContentText(l.joinToString(" · ") { it.text })
                .apply { if (l.size > 1) setStyle(NotificationCompat.InboxStyle().also { s -> l.forEach { s.addLine(it.text) } }) else setProgress(1000, ((part ?: 0f) * 1000).toInt(), part == null) }
                .setOngoing(true).setOnlyAlertOnce(true).setSilent(true).setContentIntent(open(app, one?.kind ?: ""))
                .addAction(0, "Parar", PendingIntent.getBroadcast(app, 0, Intent(app, Parar::class.java), PendingIntent.FLAG_IMMUTABLE)).build()
        }
        /** Al acabar con la app cerrada. */
        fun done(app: Lumbre, kind: String, text: String) {
            val m = NotificationManagerCompat.from(app); if (!m.areNotificationsEnabled()) return
            m.createNotificationChannel(NotificationChannel(DONE, "Tareas terminadas", NotificationManager.IMPORTANCE_DEFAULT))
            try { m.notify(kind, 4, NotificationCompat.Builder(app, DONE).setSmallIcon(R.drawable.aviso).setContentTitle(TITLES[kind] ?: "Lumbre").setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(open(app, kind)).setAutoCancel(true).build()) } catch (_: SecurityException) { /* permiso retirado */ }
        }
        private val TITLES = mapOf("fichas" to "Datos de tus libros", "descargas" to "Descargas", "capitulos" to "Capítulos nuevos", "anilist" to "AniList", "fuentes" to "Cambio de fuente")
    }
}
/** El botón «Parar» de la notificación. */
class Parar : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { (c.applicationContext as Lumbre).tareas.stopAll(hold = true) } }
