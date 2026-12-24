package lumbre.app.manga

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import lumbre.app.Lumbre
import lumbre.app.ui.NO_ROOM
import lumbre.nucleo.*
import java.util.concurrent.ConcurrentHashMap

/** Un capítulo por descargar. `error`: por qué no se pudo; espera a que se reintente. */
class Bajada(val m: String, val url: String, val title: String, val name: String, error: String? = null) { val key = "$m#$url"; var error by mutableStateOf(error) }

/** La cola de descargas: una detrás de otra, guardada para seguir donde iba aunque se cierre Lumbre. */
class Cola(private val app: Lumbre, private val mg: Manga) {
    private val db get() = app.db
    private val saved = (db.local("cola") as? JsonObject) ?: JsonObject(emptyMap())
    var list by mutableStateOf(saved.objs("l").map { Bajada(it.str("m") ?: "", it.str("u") ?: "", it.str("t") ?: "", it.str("n") ?: "", it.str("e")) }); private set
    /** Por qué está en pausa, o null si no lo está. */
    var paused by mutableStateOf(saved.str("p")); private set
    /** El que se está bajando y por qué página va. */
    var now by mutableStateOf<String?>(null); private set
    var pages by mutableStateOf(""); private set
    /** Fichas de los que no se siguen: no están en la base. */
    private val loose = ConcurrentHashMap<String, Rec>()
    @Volatile private var going = false; @Volatile private var cancelled = false

    private fun save() = db.setLocal("cola", if (list.isEmpty()) null else JsonObject(mapOf("l" to JsonArray(list.map { b -> JsonObject(mapOf("m" to j(b.m), "u" to j(b.url), "t" to j(b.title), "n" to j(b.name)) + (b.error?.let { mapOf("e" to j(it)) } ?: emptyMap())) })) + (paused?.let { mapOf("p" to j(it)) } ?: emptyMap())))
    /** Devuelve cuántos no estaban ya descargados. */
    fun add(m: Rec, chapters: List<Rec>): Int {
        val l = chapters.filter { mg.here(m.id, it.str("url")!!) == null }.map { Bajada(m.id, it.str("url")!!, m.str("title") ?: "", it.str("name") ?: "") }
        if (l.isNotEmpty()) synchronized(this) { if (mg.lista.live(m.id) == null) loose[m.id] = m; val new = l.mapTo(HashSet()) { it.key }; list = list.filter { it.key !in new || it.key == now } + l.filter { it.key != now }; paused = null; save() }
        go(); return l.size
    }
    fun drop(keys: Set<String>) { synchronized(this) { list = list.filter { it.key !in keys }; if (list.isEmpty()) paused = null; save() }; if (now in keys) mg.halt() }
    fun clear() { cancelled = true; synchronized(this) { list = emptyList(); paused = null; save() }; mg.halt() }
    fun pause(why: String = "En pausa") { synchronized(this) { if (list.isEmpty()) return; paused = why; save() }; mg.halt() }
    fun retry() { synchronized(this) { for (b in list) b.error = null; paused = null; save() }; go() }

    /** Empieza o sigue, si hay algo que bajar. */
    fun go() {
        synchronized(this) { if (going || paused != null || list.none { it.error == null }) return; going = true; cancelled = false }
        app.tareas.run("descargas", "Descargando", { hold -> if (hold) pause() else clear() }) { try { work() } finally { synchronized(this@Cola) { going = false }; if (paused == null) go() } }
    }
    private fun lumbre.app.Tarea.work(): String? {
        var n = 0; var bad = 0; var row = 0
        while (paused == null) {
            val b = list.firstOrNull { it.error == null } ?: break; val m = mg.lista.live(b.m) ?: loose[b.m]; val c = m?.objs("chapters")?.firstOrNull { it.str("url") == b.url }
            if (m == null || c == null) { drop(setOf(b.key)); continue }
            val name = if (mg.isHidden(m)) "un capítulo" else "«${b.name}»"; val total = n + list.count { it.error == null }; now = b.key; pages = ""
            text = "Descargando $name"; part = n / total.toFloat()
            mg.onPage = { i, t -> pages = "$i de $t"; text = "Descargando $name: $i de $t" + if (total > 1) " · ${n + 1} de $total" else ""; part = (n + i / t.coerceAtLeast(1).toFloat()) / total }
            try { mg.fetchNow(m, c); n++; row = 0; now = null; drop(setOf(b.key)) }
            catch (e: CancellationException) { /* se paró o se quitó este */ }
            catch (e: Exception) {
                android.util.Log.w("Lumbre", "Descarga", e); val why = mg.why(e)
                if (!mg.online() || why == NO_ROOM) { now = null; pause(why); break }
                b.error = why; bad++; synchronized(this@Cola) { save() }; if (++row >= 3 && list.any { it.error == null }) { now = null; pause("Han fallado tres seguidas. $why"); break }
            } finally { now = null; mg.onPage = null }
        }
        if (cancelled) return "Descarga cancelada"
        return paused?.let { if (it == "En pausa") null else "Descargas en pausa: $it" } ?: if (n > 0 || bad > 0) listOfNotNull(if (n > 0) "Descargados: ${if (n == 1) "1 capítulo" else "$n capítulos"}" else null, if (bad > 0) "$bad sin descargar" else null).joinToString(" · ") else null
    }
}
