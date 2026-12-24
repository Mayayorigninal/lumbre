package lumbre.app.manga

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.*
import kotlinx.serialization.json.JsonPrimitive
import lumbre.app.Lumbre
import lumbre.app.R
import lumbre.nucleo.j
import java.util.concurrent.TimeUnit

/** Con la app cerrada: capítulos nuevos de los mangas elegidos y lo que haya encontrado el ordenador. Usa los mismos datos y el mismo código que la app. */
class Vigilante(c: Context, p: WorkerParameters) : Worker(c, p) {
    override fun doWork(): Result {
        val app = applicationContext as Lumbre
        if (app.visible || !app.tareas.idle) return Result.success() // la app ya se ocupa
        val news = app.manga.background({ if (app.manga.local("mangaNotify")) extensions(app, it) }) { isStopped }
        if (news.isNotEmpty() && app.manga.local("mangaNotify")) notify(app, news)
        return Result.success()
    }
    companion object {
        private const val NAME = "capitulos"
        /** Programa la búsqueda con lo elegido en Ajustes, o la cancela. No toca nada si ya estaba igual. */
        fun plan(app: Lumbre) {
            val m = app.manga; val cloud = m.hours > 0 && m.local("mangaCloud") && m.local("mangaNotify") && app.nube.canPeek
            val look = m.mode != "off" && app.db.summaries().any { m.mode != "picked" || it["auto"] == JsonPrimitive(true) }
            val every = if (cloud) m.hours else 6; val net = if (m.local("mangaWifi") && !cloud) NetworkType.UNMETERED else NetworkType.CONNECTED
            val plan = if (cloud || look) "$every $net" else "no"
            if ((app.db.local("plan") as? JsonPrimitive)?.content == plan) return
            val work = WorkManager.getInstance(app)
            if (plan == "no") work.cancelUniqueWork(NAME)
            else work.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequestBuilder<Vigilante>(every.toLong(), TimeUnit.HOURS).setConstraints(Constraints.Builder().setRequiredNetworkType(net).setRequiresBatteryNotLow(true).build()).build())
            app.db.setLocal("plan", j(plan))
        }
        private fun extensions(c: Context, text: String) {
            val manager = NotificationManagerCompat.from(c); if (!manager.areNotificationsEnabled()) return
            manager.createNotificationChannel(NotificationChannel("extensiones", "Extensiones de manga", NotificationManager.IMPORTANCE_LOW))
            val tap = PendingIntent.getActivity(c, 1, c.packageManager.getLaunchIntentForPackage(c.packageName)!!.putExtra("section", "manga").putExtra("tab", "extensions"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            try { manager.notify(2, NotificationCompat.Builder(c, "extensiones").setSmallIcon(R.drawable.aviso).setContentTitle("Extensiones de manga").setContentText(text).setContentIntent(tap).setAutoCancel(true).build()) } catch (_: SecurityException) { /* permiso retirado */ }
        }
        private fun notify(c: Context, news: List<Pair<String, String>>) {
            val manager = NotificationManagerCompat.from(c); if (!manager.areNotificationsEnabled()) return
            manager.createNotificationChannel(NotificationChannel(NAME, "Capítulos nuevos", NotificationManager.IMPORTANCE_DEFAULT))
            val tap = PendingIntent.getActivity(c, 0, c.packageManager.getLaunchIntentForPackage(c.packageName)!!.putExtra("section", "manga"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val lines = news.map { (t, x) -> "$t: $x" }
            val n = NotificationCompat.Builder(c, NAME).setSmallIcon(R.drawable.aviso).setContentTitle(if (news.size == 1) news[0].first else "Capítulos nuevos en ${news.size} mangas").setContentText(if (news.size == 1) news[0].second else lines.joinToString(" · ")).setContentIntent(tap).setAutoCancel(true)
            if (news.size > 1) n.setStyle(NotificationCompat.InboxStyle().also { s -> lines.take(6).forEach { s.addLine(it) } })
            try { manager.notify(1, n.build()) } catch (_: SecurityException) { /* permiso retirado */ }
        }
    }
}

/** Al salir de la app con cambios sin publicar: el sistema lo termina aunque cierre Lumbre. */
class Publicar(c: Context, p: WorkerParameters) : Worker(c, p) {
    override fun doWork(): Result { (applicationContext as Lumbre).nube.runNow(); return Result.success() }
    companion object { fun plan(app: Lumbre) { WorkManager.getInstance(app).enqueueUniqueWork("publicar", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<Publicar>().setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()) } }
}
