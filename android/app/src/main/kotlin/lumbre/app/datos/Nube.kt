package lumbre.app.datos

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import lumbre.app.Lumbre
import lumbre.nucleo.*
import okhttp3.Request
import java.io.File
import java.util.concurrent.locks.ReentrantLock

/** La cuenta de la nube y cuándo se sincroniza: al abrir, al salir si hay cambios, y cuando se pide. Nunca por reloj ni mientras se lee. */
class Nube(private val app: Lumbre) {
    private val db get() = app.db
    var account by mutableStateOf(db.local("account") as? JsonObject); private set
    private var driver: Driver? = account?.let(::make)
    var busy by mutableStateOf(false); private set
    var step by mutableStateOf(""); private set
    var error by mutableStateOf<String?>(null); private set
    var last by mutableStateOf(at()); private set
    /** El servicio rechazó el acceso: no se insiste, porque algunos bloquean la cuenta un rato. */
    private var denied = false; var expired by mutableStateOf(false); private set
    val ready get() = driver != null
    private fun at() = JsonObject(mapOf("t" to (db.local("last") ?: j(0)))).long("t")

    private fun make(a: JsonObject): Driver = if (a.str("type") == "drive") Drive(a.str("clientId") ?: "", a.str("clientSecret") ?: "", a.str("refreshToken") ?: "") else WebDav(a.str("url") ?: "", a.str("user") ?: "", a.str("pass") ?: "")
    /** Comprueba y guarda la cuenta. Con `same` solo se renueva el acceso. */
    fun connect(a: JsonObject?, same: Boolean = false) {
        val d = a?.let(::make); d?.init()
        db.setLocal("account", a); db.setLocal("cloudDenied", null); account = a; driver = d; error = null; denied = false; expired = false
        // otra cuenta empieza de cero: hay que volver a leer y publicar todo
        if (!same) { for (k in listOf("seen", "pushed", "pushedNews", "remote", "asked", "space", "last")) db.setLocal(k, null); last = 0 }
        db.changed("sync")
    }
    private val one = ReentrantLock()
    /** Sincroniza en este hilo. Devuelve el error, o null. */
    fun runNow(): String? {
        val d = driver ?: return "Aún no hay ninguna nube conectada"
        if (!one.tryLock()) return null
        busy = true; error = null
        try {
            val r = sync(db, d, SyncOptions(app.prefs.local("autoBooks"), app.prefs.local("uploadAll")) { step = it })
            if ("prefs" in r.changed) app.prefs.forget()
            last = System.currentTimeMillis(); db.setLocal("last", j(last)); denied = false; expired = false; db.changed("sync")
            if (r.errors.isNotEmpty()) error = if (r.errors.size == 1) r.errors[0] else "${r.errors.size} elementos no se pudieron copiar. ${r.errors[0]}"
            if ("mangas" in r.changed || "books" in r.changed) app.manga.tidyRead()
            if ("mangas" in r.changed) app.manga.arrived()
        } catch (e: Exception) { Log.w("Lumbre", "Sincronizar", e); error = e.message ?: "$e"; denied = e is Denied; expired = e is Expired }
        finally { busy = false; step = ""; one.unlock() }
        return error
    }
    fun auto() { if (ready && !denied && app.prefs.local("autoSync") && app.manga.online()) app.scope.launch { runNow() } }
    /** Mueve archivos entre este dispositivo y la nube y avisa a los demás. */
    fun move(kind: Mover, books: List<Rec>, onStep: (String) -> Unit): List<String> {
        val d = driver ?: throw Exception("Primero conecta tu nube en «Sincronización»")
        one.lock(); busy = true
        val errors = try { transfer(db, d, kind, books, { id -> db.linked(id)?.let { p -> app.files.remove(File(p)); db.relocate(p, null) } }, onStep) } finally { busy = false; one.unlock() }
        db.changed("files"); runNow(); return errors
    }
    /** Descarga un libro para abrirlo. Falso si no está en la nube. */
    fun fetch(b: Rec): Boolean {
        val d = driver ?: return false
        if (b.id !in remoteBooks(db)) { d.init(); val now = listRemote(d); saveRemote(db, now); if (b.id !in now) return false } // por si acaba de llegar
        download(db, d, b); return true
    }

    /** Con Google Drive haría falta renovar el acceso cada vez, así que con la app cerrada solo se mira en WebDAV. */
    val canPeek get() = driver is WebDav && app.prefs.local("autoSync") && db.local("cloudDenied") == null
    /** El archivo de novedades, o null si no hay. Lo usa el Vigilante: una petición pequeña, sin sincronizar. */
    fun news(): String? {
        if (!canPeek || app.manga.hours == 0 || !app.manga.local("mangaCloud")) return null; val d = driver as WebDav
        return HTTP.newCall(Request.Builder().url(d.base + NEWS).header("Authorization", d.auth).build()).execute().use { when (it.code) { 200 -> it.body!!.string(); 401, 403, 429 -> throw Denied("HTTP ${it.code}"); else -> null } }
    }
}
