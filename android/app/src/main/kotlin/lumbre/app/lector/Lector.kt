package lumbre.app.lector

import android.app.Activity
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonObject
import lumbre.app.datos.Ajustes
import lumbre.app.datos.thumb
import lumbre.app.ui.*
import lumbre.nucleo.*
import java.io.File
import java.util.UUID

/** Formatos cuyo título, autor y portada solo sabe leer el motor web. */
private val WEB_META = setOf("djvu", "chm", "doc", "txt", "md")

/** Un libro abierto: qué se ve, sus citas y su posición. El motor (Motor.kt) dibuja y avisa aquí; LectorUi.kt pone las barras. */
class Lector(val s: Estado, val activity: Activity, val book: Rec, file: File?, val startAt: String?, /** Un capítulo que se lee de su web. */ online: Enlinea? = null, /** No está en la base: se lee sin dejar rastro. */ val loose: Boolean = false) {
    val format = book.str("format") ?: ""
    var loading by mutableStateOf(true); private set
    var error by mutableStateOf<String?>(null); private set
    var loc by mutableStateOf<Loc?>(null); private set
    var toc by mutableStateOf<List<Toc>>(emptyList())
    var anns by mutableStateOf<List<Rec>>(emptyList()); private set
    var sel by mutableStateOf<Sel?>(null)
    /** ¿Se ven las barras? */
    var ui by mutableStateOf(false)
    /** Panel abierto encima del libro: toc, marks, quotes, pages o search. */
    var panel by mutableStateOf<String?>(null)
    val hits = mutableStateListOf<Hit>()
    /** Avance de la búsqueda de 0 a 1; null si no se está buscando. */
    var searching by mutableStateOf<Float?>(null)
    var query by mutableStateOf("")
    /** Esquina del libro en la ventana. */
    var origin = Offset.Zero
    val wantMeta = format in WEB_META && !book.yes("hasCover") && book.long("opened") == 0L
    val voice = Voz(this)
    private val since = android.os.SystemClock.uptimeMillis()
    /** Cuánto tarda en abrirse, al registro del sistema: `adb logcat -s Lumbre`. */
    fun timed(what: String) = android.util.Log.i("Lumbre", "$what $format ${android.os.SystemClock.uptimeMillis() - since} ms")
    val motor: Motor = if (online != null) MotorFijo(this) { online } else when (format) { "pdf" -> MotorFijo(this) { Pdf(file!!) }; "cbz", "cbr", "cb7", "cbt" -> MotorFijo(this) { Comic(s.app, book.id, file!!, format) }; else -> MotorWeb(this, file!!) }
    /** Imágenes sin texto: ni se escucha, ni se cita, ni se busca. */
    val comic = online != null || format in setOf("cbz", "cbr", "cb7", "cbt")

    // ---- Avisos del motor ----

    fun opened() { loading = false; timed("abierto") }
    fun failed(text: String) {
        val broken = Regex("zip file|central directory|zip end|EOCD|Truncated|corrupt|unexpected end|EOFException", RegexOption.IGNORE_CASE).containsMatchIn(text)
        error = if (broken) "El archivo está dañado o incompleto. Prueba a descargarlo o copiarlo otra vez." else text; loading = false
    }
    private var saving: Job? = null
    // tiempo de lectura: entre un paso de página y el siguiente cuentan tres minutos como mucho, por si se quedó abierto sin nadie delante
    private var beat = android.os.SystemClock.elapsedRealtime(); private var time = 0L
    fun tick(on: Boolean = true) { val n = android.os.SystemClock.elapsedRealtime(); if (beat > 0) time += (n - beat).coerceAtMost(3 * 60_000); beat = if (on) n else 0 }
    fun moved(x: Loc) { tick(); loc = x; sel = null; saving?.cancel(); saving = s.scope.launch { delay(800); persist() } }
    fun tap(x: Float, y: Float) {
        if (sel != null) { motor.clearSelection(); sel = null; return }
        if (ui) { ui = false; return }
        val p = s.prefs.of("reading")
        when {
            y < .1f && x > .84f -> toggleMark()
            y < .1f && x < .16f -> dayNight(s.prefs)
            !motor.fixed && p.str("flow") == "scrolled" -> ui = true
            x < .3f -> motor.left()
            x > .7f -> motor.right()
            else -> ui = true
        }
    }
    fun external(url: String) = s.external(url)
    /** Título, autor y portada que descubrió el motor web al abrir el libro por primera vez. */
    fun meta(m: JsonObject, cover: ByteArray?) = s.task { s.io {
        val b = s.db.get("books", book.id) ?: return@io; val c = cover?.let(::thumb); c?.let { s.db.setCover(book.id, it) }
        val own = (b.str("name") ?: "").replace(Regex("\\.[^.]+$"), "")
        val more = listOf("title", "author", "series", "seriesPos", "lang", "description").mapNotNull { k -> m.str(k)?.trim()?.ifEmpty { null }?.takeIf { b.str(k).isNullOrEmpty() || k == "title" && b.str(k) == own }?.let { k to j(it) } }
        s.db.put("books", b.with(*more.toTypedArray(), "hasCover" to j(c != null)))
    }; forgetCover(book.id) }
    private var ending = false
    fun atEnd() { if (ending) return; ending = true; s.task { try { persist(); s.onBookEnd(book) } finally { ending = false } } }

    // ---- Posición, señaladores y citas ----

    /** Se guarda aunque se esté cerrando. */
    suspend fun persist() { val l = loc ?: return; if (s.app.incognito || loose) { time = 0; return }; val ms = time; time = 0; withContext(NonCancellable + Dispatchers.IO) {
        // si se descargó mientras se leía de la web, ahora es otro libro
        val id = if (book.yes("online") && s.db.get("books", book.id)?.deleted != false) book.str("manga")?.let { s.manga.here(it, book.str("chapter") ?: "") } ?: book.id else book.id
        s.lib.savePosition(id, l.cfi, if (motor.fixed && l.last) 1.0 else l.fraction); if (ms > 0) s.db.addTime(id, book.str("manga"), ms, startOf(System.currentTimeMillis()))
    } }
    /** Cambia el sentido de lectura, para este libro o para todo su manga. */
    fun direct(d: String) { (motor as? MotorFijo)?.direct(d); s.task { s.io { s.manga.direct(book, d) } } }
    fun setNotes(l: List<Rec>) { if (l == anns) return; anns = l; if (!loading) motor.anns() }
    fun markHere(): Rec? { val l = loc ?: return null; return anns.firstOrNull { a -> a.str("type") == "mark" && (a.str("cfi") == l.cfi || !motor.fixed && a.long("index").toInt() == l.index && l.end != null && (a.num("fraction") ?: -1.0).let { it >= l.fraction - 1e-6 && it < l.end - 1e-6 }) } }
    fun lost() = loose.also { if (it) s.toast("En modo incógnito, este capítulo no guarda señaladores ni citas") }
    fun toggleMark() { val l = loc ?: return; if (lost()) return; val old = markHere(); s.task {
        s.io { if (old != null) s.db.tombstone("annotations", old.id) else s.db.put("annotations", JsonObject(mapOf("id" to j(UUID.randomUUID().toString()), "book" to j(book.id), "type" to j("mark"), "cfi" to j(l.cfi), "index" to j(l.index), "fraction" to j(l.fraction),
            "created" to j(System.currentTimeMillis()), "chapter" to j(l.chapter.ifEmpty { if (motor.fixed) "Página ${l.index + 1}" else "" }), "text" to j(l.text)) + (l.end?.let { mapOf("end" to j(it)) } ?: emptyMap()))) }
        s.toast(if (old != null) "Señalador quitado" else "Señalador añadido")
    } }
    private var color = "yellow"
    /** Guarda la selección como cita, o cambia la que se tocó. */
    suspend fun quote(x: Sel, vararg patch: Pair<String, kotlinx.serialization.json.JsonElement>): Rec {
        patch.firstOrNull { it.first == "color" }?.let { color = it.second.toString().trim('"') }
        val base = x.ann ?: JsonObject(mapOf("id" to j(UUID.randomUUID().toString()), "book" to j(book.id), "type" to j("quote"), "cfi" to j(x.cfi), "index" to j(x.index), "text" to j(x.text), "note" to j(""), "color" to j(color), "chapter" to j(x.chapter), "created" to j(System.currentTimeMillis())) + x.extra)
        return s.io { s.db.put("annotations", base.with(*patch)) }
    }
    fun done() { motor.clearSelection(); sel = null }

    // ---- Buscar ----

    var hitAt: Hit? = null; private set
    fun show(h: Hit) { hitAt = h; motor.hit(h) }
    fun search(q: String) { hits.clear(); motor.endSearch(); if (q.isBlank()) { searching = null; return }; searching = 0f; motor.search(q) }

    // ---- Tema aplicado a las páginas fijas ----

    private val tinted get() = format == "pdf" && s.prefs.of("reading").yes("invertPages")
    val tint: ColorFilter? get() = if (tinted && themeOf(s.prefs).dark) INVERT else null
    val blend: BlendMode get() = if (!tinted) BlendMode.SrcOver else if (themeOf(s.prefs).dark) BlendMode.Screen else BlendMode.Multiply

    fun close() { saving?.cancel(); voice.close(); motor.close() }
}
private val INVERT = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f)))

// ---- Temas de lectura (app/js/themes.js) ----

val ReadTheme.dark: Boolean get() { val c = android.graphics.Color.parseColor(bg); return (android.graphics.Color.red(c) * 299 + android.graphics.Color.green(c) * 587 + android.graphics.Color.blue(c) * 114) / 255000f < .45f }
fun ownThemes(p: Ajustes) = p.of("themes").objs("list").map { ReadTheme(it.id, it.str("name") ?: "Mi tema", it.str("bg") ?: "#ffffff", it.str("fg") ?: "#000000", it.str("link") ?: "#0b6286", it.str("pattern") ?: "none", it.str("ink")) }
fun allThemes(p: Ajustes) = THEMES + ownThemes(p)
fun themeOf(p: Ajustes): ReadTheme = p.of("reading").str("theme").let { id -> allThemes(p).firstOrNull { it.id == id } } ?: THEMES[0]
fun setTheme(p: Ajustes, t: ReadTheme) = p.save("reading", "theme" to j(t.id), (if (t.dark) "nightTheme" else "dayTheme") to j(t.id))
/** Alterna entre el último tema claro y el último oscuro. */
fun dayNight(p: Ajustes) { val r = p.of("reading"); val id = r.str(if (themeOf(p).dark) "dayTheme" else "nightTheme"); setTheme(p, allThemes(p).firstOrNull { it.id == id } ?: THEMES[0]) }
