package lumbre.app.ui

import android.net.Uri
import android.util.Log
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import lumbre.app.Lumbre
import lumbre.app.datos.Item
import lumbre.nucleo.*

/** Qué se ve y qué hay abierto. Vive con la actividad; lo que deba durar más está en la base de datos. */
class Estado(val app: Lumbre, val scope: CoroutineScope) {
    val db get() = app.db; val prefs get() = app.prefs; val lib get() = app.lib
    var section by mutableStateOf("all")
    var group by mutableStateOf<String?>(null)
    var query by mutableStateOf<String?>(null)
    /** Null hasta la primera lectura, para no enseñar «vacío» un instante. */
    var items by mutableStateOf<List<Item>?>(null); private set
    var here by mutableStateOf<Set<String>>(emptySet()); private set
    var remote by mutableStateOf<Map<String, Long?>>(emptyMap()); private set
    /** Lo oculto, se esté enseñando o no: sus ids, y cuántos son libros o documentos sueltos. */
    var veiled by mutableStateOf<Set<String>>(emptySet()); private set
    var secret by mutableIntStateOf(0); private set
    val sheets = mutableStateListOf<Sheet>()
    /** Lo marcado para hacer algo con todo a la vez (Elegir.kt). */
    val picked = Eleccion()
    /** Lo que enseña «Actualizaciones», para saber qué es cada cosa marcada. */
    var news by mutableStateOf<List<Nuevo>>(emptyList())
    val snack = SnackbarHostState()
    var busy by mutableStateOf<String?>(null)
    /** El libro abierto en el lector. */
    var reading: Open? by mutableStateOf(null); private set
    var web by mutableStateOf<Web?>(null)
    val manga get() = app.manga; val nube get() = app.nube
    /** Pantallas abiertas dentro de «Manga», de la primera a la última. */
    val motores by lazy { Motores(this) }
    val trail = mutableStateListOf<Pantalla>(); var tab by mutableStateOf("list")
    var kids by mutableStateOf<String?>(null)
    /** `manga` y `book`: lo que se lee sin dejar rastro y por eso no está en la base. */
    class Open(val id: String, val at: String?, val manga: Rec? = null, val book: Rec? = null)
    /** Teclas físicas mientras se lee; devuelve si se encarga. */
    var onKey: ((Int) -> Boolean)? = null
    /** Tras la última página de un capítulo: devuelve si se ocupa (abre el siguiente). */
    val onBookEnd: suspend (Rec) -> Boolean = { nextChapter(it) }

    /** Selectores del sistema; los pone la actividad. */
    var pickFiles: () -> Unit = {}
    var pickSome: suspend () -> List<Uri> = { emptyList() }
    var askNotify: suspend () -> Unit = {}
    var pickImage: suspend () -> Uri? = { null }
    /** Carpeta elegida para guardar copias, con permiso para siempre. */
    var pickTree: suspend () -> Uri? = { null }
    var askStorage: suspend () -> Boolean = { false }
    var saveFile: suspend (name: String, mime: String, write: (java.io.OutputStream) -> Unit) -> Boolean = { _, _, _ -> false }

    /** Mientras se traen los datos de la app anterior: por dónde va, o qué falló. */
    var moving by mutableStateOf<String?>(null); private set
    var movingError by mutableStateOf<String?>(null); private set
    fun moveIn(skip: Boolean = false) {
        val t = app.traslado; if (moving != null || !t.pending) return
        if (skip) { t.skip(); movingError = null; return }
        movingError = null; moving = "Preparando"
        scope.launch {
            try { val bad = t.run { moving = it }; if (bad > 0) toast("${if (bad == 1) "Un libro no se pudo" else "$bad libros no se pudieron"} traer. Siguen en el catálogo: vuelve a añadir su archivo.", true) }
            catch (e: CancellationException) { throw e } catch (e: Throwable) { Log.e("Lumbre", "Traslado", e); movingError = e.message ?: "$e" } finally { moving = null }
        }
    }

    /** Nada se añade ni se busca hasta tener los datos de la app anterior: parecerían libros nuevos. */
    suspend fun moved() { snapshotFlow { moving == null && movingError == null }.first { it } }

    fun start() {
        moveIn()
        app.scope.launch { if (app.traslado.pending) return@launch; db.renew(); app.manga.tidyRead(); delay(3000); app.tareas.resume() }
        app.scope.launch { delay(6000); while (app.traslado.pending) delay(3000); app.lib.review { app.reading || !app.visible } }
        app.manga.tell = { t -> scope.launch { toast(t) } }
        scope.launch {
            db.version.collectLatest {
                if (items != null) delay(80) // agrupa los cambios seguidos
                val (all, h, r) = withContext(Dispatchers.IO) { val l = db.items(); Triple(l to app.manga.hiddenOf(l), db.fileIds(), remoteBooks(db)).also { if (items == null) lumbre.app.mark("libros leídos") } }
                // con lo oculto cerrado, ninguna pantalla llega a recibirlo
                veiled = all.second; secret = all.first.count { it.priv && !it.trash && it.id in all.second }; val l = if (app.hiddenOpen || all.second.isEmpty()) all.first else all.first.filter { it.id !in all.second }
                if (items == null && l.any(NOW)) section = "now"
                if (items == null) lumbre.app.mark("biblioteca")
                items = l; here = h; remote = r
            }
        }
    }
    fun task(f: suspend CoroutineScope.() -> Unit) = scope.launch { try { f() } catch (e: CancellationException) { throw e } catch (e: Throwable) { Log.e("Lumbre", "Error", e); busy = null; toast(plain(e)) } }
    fun toast(text: String, long: Boolean = false) { scope.launch { snack.currentSnackbarData?.dismiss(); snack.showSnackbar(text, duration = if (long || text.length > 70) SnackbarDuration.Long else SnackbarDuration.Short) } }
    fun sheet(title: String, dialog: Boolean = false, onClose: () -> Unit = {}, actions: (@Composable RowScope.(close: () -> Unit) -> Unit)? = null, lazy: Boolean = false, body: @Composable (close: () -> Unit) -> Unit): Sheet = Sheet(title, dialog, onClose, actions, lazy, body).also { sheets += it }
    fun close(x: Sheet) { if (sheets.remove(x)) x.onClose() }

    fun go(id: String) { trail.clear(); section = id; group = null; query = null }
    fun open(id: String, at: String? = null, manga: Rec? = null, book: Rec? = null) { app.reading = true; reading = Open(id, at, manga, book) }
    fun leave() { reading = null; app.reading = false }
    /** Abre una dirección en el navegador del teléfono. Nunca otro tipo de enlace: puede venir de un libro. */
    fun external(url: String) { if (Regex("^(https?|mailto):", RegexOption.IGNORE_CASE).containsMatchIn(url)) runCatching { app.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { toast("No hay ninguna app para abrir el enlace") } }
    fun share(text: String) { app.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text), null).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
    /** El archivo de un libro no está aquí. */
    fun away(b: Rec) = toast(if (b.str("manga") != null) "Este capítulo no está aquí. Ábrelo desde «Manga» para descargarlo de su fuente." else "El archivo no está en este dispositivo o ha cambiado de carpeta. Búscalo desde el botón + o añádelo otra vez.", true)
    suspend fun <T> io(f: () -> T): T = withContext(Dispatchers.IO) { f() }

    /** Portada de un capítulo que se lee de la web: su primera página. */
    fun cover(id: String, f: java.io.File) = task { if (io { db.get("books", id)?.yes("hasCover") == false }) { io { lumbre.app.datos.thumb(f.readBytes())?.let { db.setCover(id, it); lib.update(id, "hasCover" to j(true)) } }; forgetCover(id) } }

    fun mark(b: Item, key: String, on: Boolean, off: String? = null) = task { io { if (off == null) lib.update(b.id, key to j(on)) else lib.update(b.id, key to j(on), off to j(false)) } }

    fun importUris(uris: List<Uri>, openIt: Boolean = false) = task {
        if (uris.isEmpty()) return@task; moved()
        var added = 0; var dup = 0; var last: Rec? = null; val failed = ArrayList<Pair<String, String>>()
        for ((i, u) in uris.withIndex()) {
            val name = io { lib.nameOf(u) }; busy = if (uris.size > 1) "Añadiendo ${i + 1} de ${uris.size}: $name" else "Añadiendo $name"
            try { for (r in io { lib.importUri(u) }) { if (r.duplicate) dup++ else added++; last = r.book } } catch (e: Exception) { Log.w("Lumbre", name, e); failed += name to (e.message ?: "$e") }
        }
        busy = null; if (!openIt || failed.isNotEmpty()) report(added, dup, failed) // al abrirlo ya se ve que está
        if (openIt && last != null) open(last.id)
    }
    fun report(added: Int, dup: Int, failed: List<Pair<String, String>>) {
        toast(listOfNotNull("$added ${if (added == 1) "libro añadido" else "libros añadidos"}".takeIf { added > 0 || dup + failed.size == 0 }, "$dup ya ${if (dup == 1) "estaba" else "estaban"}".takeIf { dup > 0 }, "${failed.size} sin abrir".takeIf { failed.isNotEmpty() }).joinToString(" · "))
        if (failed.isNotEmpty()) sheet("No se pudieron abrir", dialog = true) { for ((n, m) in failed) androidx.compose.material3.Text("$n — $m") }
    }
}
/** La sección «Leyendo ahora». */
val NOW = { b: Item -> !b.trash && b.opened > 0 && b.progress < 0.995f && !b.done }

const val NO_ROOM = "No queda espacio en el dispositivo. Libera un poco y vuelve a intentarlo."
/** Los fallos de Android que pueden salir en cualquier sitio, dichos en español. */
fun plain(e: Throwable): String { val t = generateSequence(e) { it.cause }.take(5).joinToString(" ") { "$it" }; return when {
    "ENOSPC" in t || "No space left" in t || "SQLiteFull" in t -> NO_ROOM
    "ActivityNotFound" in t -> "En este dispositivo no hay ninguna aplicación que pueda hacer eso."
    "OutOfMemory" in t -> "No hay memoria suficiente. Cierra otras apps y vuelve a intentarlo."
    else -> e.message ?: "$e"
} }
