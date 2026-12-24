package lumbre.app.manga

import android.os.SystemClock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import lumbre.app.Lumbre
import lumbre.app.datos.archiveCover
import lumbre.nucleo.*
import okhttp3.Request
import java.io.File

/**
 * Los mangas que Mihon y Kotatsu ya dejaron descargados, como si fueran una fuente más (`HERE`): así tienen ficha, leídos y «siguiente» sin
 * código aparte. Se leen donde están; Lumbre nunca los copia, mueve ni borra. Lo que no es de esa fuente pasa a `web`, el motor de extensiones.
 */
class Dispositivo(private val app: Lumbre, private val web: Fuentes) : Fuentes {
    @Volatile private var found: List<Serie>? = null
    @Volatile private var at = 0L
    /** Lo último que se vio al recorrer las carpetas, para no recorrerlas dos veces. */
    fun keep(l: List<Serie>) { found = l; at = SystemClock.elapsedRealtime(); turn.intValue++ }
    /** Cambia cada vez que se recorren las carpetas, para repintar lo que dependa de ello. */
    val turn = androidx.compose.runtime.mutableIntStateOf(0)
    fun forget() { found = null }
    @Synchronized fun series(): List<Serie> {
        found?.takeIf { SystemClock.elapsedRealtime() - at < 10 * 60_000 }?.let { return it }
        if (!app.files.allowed()) return emptyList()
        return app.files.walk(null).series.also { keep(it); adopt(it); settle() }
    }
    /** Lo que se sabe sin volver a recorrer las carpetas, aunque sea de hace rato; `look`: recorrerlas si aún no se ha hecho. */
    private fun known(look: Boolean) = found ?: if (look) series() else emptyList()
    private fun serie(url: String?) = series().firstOrNull { it.url == url } ?: throw Exception("Esta serie no está en este dispositivo")
    fun has(url: String?) = series().any { it.url == url }

    override fun call(method: String, args: JsonObject): JsonElement = if (args.str("source") != HERE) web.call(method, args) else if (method == "details") serie(args.str("url")).details() else throw Exception("No disponible en este dispositivo")
    override fun file(method: String, args: JsonObject): File {
        val ref = args.str("ref") ?: ""
        return when {
            method == "image" && ref.startsWith("$HERE ") -> {
                val s = serie(ref.substring(HERE.length + 1)); val first = s.chapters.first().file
                val b = s.cover?.readBytes() ?: firstPicture(first) ?: (if (first.isFile) archiveCover(first) else null) ?: throw Exception("Sin portada")
                app.db.temp().apply { writeBytes(b) }
            }
            // portadas que trae una copia de Kotatsu
            method == "image" && ref.startsWith("web ") -> HTTP.newCall(Request.Builder().url(ref.substring(4)).build()).execute().use { r -> if (!r.isSuccessful) throw Exception("Sin portada"); app.db.temp().apply { outputStream().use { o -> r.body!!.byteStream().copyTo(o) } } }
            else -> web.file(method, args)
        }
    }
    /** El archivo original de un capítulo; una carpeta de imágenes, si Mihon no los guarda como CBZ. */
    fun original(url: String, chapter: String): File = (serie(url).chapters.firstOrNull { it.file.name == chapter }?.file ?: throw Exception("Ese capítulo ya no está en su carpeta")).also { if (!it.exists()) { forget(); throw Exception("Ese capítulo ya no está en su carpeta") } }

    /** Capítulos que entraron antes en la biblioteca como si fueran libros: pasan a su serie, con lo leído, y si se copiaron se suelta la copia. */
    fun adopt(l: List<Serie>) {
        if (l.isEmpty()) return
        val db = app.db; val seen = db.seen(); val books = db.items().filter { it.manga == null }.associateBy { it.id }; var n = 0
        for (s in l) for (c in s.chapters) {
            if (c.file.isDirectory) continue
            val k = seen[c.file.path] ?: continue; val b = books[k.id] ?: continue
            if (k.size != c.file.length() || k.time != c.file.lastModified()) continue
            app.lib.update(b.id, *s.fields(c).toList().toTypedArray()); db.relink(b.id, c.file); n++
        }
        if (n > 0) { android.util.Log.i("Lumbre", "$n capítulos pasan de Libros a Manga"); db.changed("books") }
    }

    // ---- Lo que ya se tiene de los mangas de la lista (nucleo/Unir.kt) ----

    /** Una serie de aquí y el manga de la lista con el que va. */
    class Pair(val manga: Rec, val serie: Serie, val sure: Boolean)
    private class Pairs(val series: List<Serie>, val version: Any?, val list: List<Pair>)
    @Volatile private var pairs: Pairs? = null
    private val proven = java.util.concurrent.ConcurrentHashMap.newKeySet<kotlin.Pair<String, String>>()
    fun pairs(look: Boolean = false): List<Pair> {
        val l = known(look); if (l.isEmpty()) return emptyList(); val v = app.db.mangas.value
        pairs?.takeIf { it.series === l && it.version == v }?.let { return it.list }
        val out = ArrayList<Pair>()
        for (m in app.db.summaries()) {
            val full by lazy { app.db.get("mangas", m.id)?.objs("chapters").orEmpty() }; val key = titleKey(m)
            // abrir la ficha entera cuesta: lo que se comprobó una vez no se vuelve a mirar
            for (s in l) { val id = m.id to s.url; val u = union(m, s, key) { full }; if (u != Union.NO) out += Pair(m, s, u == Union.SURE || id in proven); if (u == Union.SURE) proven += id }
        }
        return out.also { pairs = Pairs(l, v, it) }
    }
    /** El manga de la lista que ya usa esta serie. */
    fun owner(serie: String): Rec? = pairs().firstOrNull { it.sure && it.serie.url == serie }?.manga
    /** Qué capítulos de `m` ya están en el dispositivo, por su dirección. */
    fun files(m: Rec, look: Boolean = false): Map<String, Chapter> = if (m.str("source") == HERE) emptyMap() else filesOf(m.objs("chapters"), pairs(look).filter { it.sure && it.manga.id == m.id }.map { it.serie })
    /** Un capítulo abierto desde sus archivos, si la serie ya va con un manga de la lista: se lee como suyo. */
    fun redirect(m: Rec, c: Rec): kotlin.Pair<Rec, Rec> {
        if (m.str("source") != HERE) return m to c
        val o = owner(m.str("url") ?: "")?.let { app.manga.lista.live(it.id) } ?: return m to c
        val u = files(o).entries.firstOrNull { it.value.file.name == c.str("url") }?.key ?: return m to c
        return o to o.objs("chapters").first { it.str("url") == u }
    }
    /** Une o separa a mano. Al separar, lo que se leyó desde sus archivos vuelve a la serie. */
    fun join(id: String, s: Serie, on: Boolean) = app.db.batch {
        val m = app.manga.lista.live(id) ?: return@batch; if (!on) release(m, s); app.db.put("mangas", joined(m, s.url, on)); app.db.changed("books")
    }.also { if (on) settle() }
    private fun release(m: Rec, s: Serie) {
        val by = s.chapters.associateBy { it.file.path }
        for (b in app.db.booksOf(m.id)) app.db.linked(b.id)?.let(by::get)?.let { c -> app.lib.update(b.id, *s.fields(c).toList().toTypedArray()) }
    }
    /** Antes de quitar un manga de la lista o de cambiarle la fuente: sus archivos no se pierden de vista. */
    fun leave(id: String) { val m = app.manga.lista.live(id) ?: return; for (p in pairs()) if (p.sure && p.manga.id == id) release(m, p.serie) }
    fun pin(id: String) = app.db.batch { val l = pairs().filter { it.sure && it.manga.id == id }.map { it.serie.url }; val m = app.manga.lista.live(id); if (m != null && !m.strs("disp").containsAll(l)) app.db.put("mangas", m.with("disp" to j((m.strs("disp") + l).distinct()))) }
    /** Lo que ya se leía como serie de aquí pasa al manga de la lista: una sola ficha y una sola cuenta de leídos. */
    @Synchronized fun settle() {
        val db = app.db; var n = 0
        for ((id, l) in pairs().filter { it.sure }.groupBy { it.manga.id }) db.batch {
            val m = app.manga.lista.live(id) ?: return@batch; val books = l.flatMap { db.booksOf(mangaId(HERE, it.serie.url)) }.filter { !it.yes("trash") }
            val urls = files(m).entries.associate { (u, c) -> c.file.name to u }; val taken = db.booksOf(id).mapNotNullTo(HashSet()) { b -> b.str("chapter").takeIf { db.file(b.id) != null } }
            for (b in books) { val u = urls[b.str("chapter")] ?: continue; if (taken.add(u)) { app.lib.update(b.id, *fieldsFor(m, m.objs("chapters").first { it.str("url") == u }).toList().toTypedArray()); n++ } }
            for (p in l) app.manga.lista.live(mangaId(HERE, p.serie.url))?.let { old -> app.manga.lista.migrate(old, m, JsonObject(mapOf("title" to m["title"]!!, "chapters" to m["chapters"]!!))) }
        }
        if (n > 0) { android.util.Log.i("Lumbre", "$n capítulos del dispositivo pasan a su manga de la lista"); db.changed("books") }
        app.manga.guard()
    }
    private val counted = java.util.concurrent.ConcurrentHashMap<String, kotlin.Pair<Any, Set<String>>>()
    /** Direcciones de los capítulos de un manga de la lista que ya están en el dispositivo por otra app. `m`: su resumen. */
    fun owned(m: Rec): Set<String> {
        val l = pairs().filter { it.sure && it.manga.id == m.id }; if (l.isEmpty()) return emptySet(); val v: Any = listOf(m.long("count"), found?.let(System::identityHashCode), l.map { it.serie.url })
        counted[m.id]?.takeIf { it.first == v }?.let { return it.second }; return files(app.manga.lista.live(m.id) ?: return emptySet()).keys.toSet().also { counted[m.id] = v to it }
    }
}
/** Lo que lleva un capítulo de una fuente en la biblioteca. */
fun fieldsFor(m: Rec, c: Rec): Map<String, JsonElement> = mapOf("title" to j("${m.str("title")} · ${c.str("name")}"), "author" to j(m.str("author") ?: ""), "series" to j(m.str("title")), "seriesPos" to j(c.num("number")?.takeIf { it > 0 }?.let(::plainNumber) ?: ""), "manga" to j(m.id), "chapter" to j(c.str("url")), "dir" to j(m.str("dir") ?: "rtl"))
/** Lo que lleva un capítulo en la biblioteca. */
fun Serie.fields(c: Chapter): Map<String, JsonElement> = mapOf("title" to j("$title · ${c.name}"), "author" to j(author), "series" to j(title), "seriesPos" to j(c.number?.let(::plainNumber) ?: ""), "manga" to j(mangaId(HERE, url)), "chapter" to j(c.file.name))
