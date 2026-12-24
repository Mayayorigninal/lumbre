package lumbre.nucleo

import kotlinx.serialization.json.*
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

// Lo que otras apps de manga dejan descargado en el dispositivo: se lee donde está, nunca se toca.
// Mihon:   <almacén>/downloads/<fuente>/<serie>/<capítulo>.cbz (o una carpeta de imágenes) y <almacén>/local/<serie>/<capítulo>
// Kotatsu: <serie>/index.json y un CBZ por capítulo, o un solo CBZ con index.json dentro

/** Fuente de los mangas que ya están en el dispositivo. */
const val HERE = "disp"
/** Fuentes de una copia de Kotatsu: no hay extensión que las lea hasta enlazar el manga con otra. */
const val KOTATSU = "kotatsu:"

/** `tag`: la huella con la que Mihon termina el nombre (ver Unir.kt). */
class Chapter(val file: File, val name: String, val number: Double?, val date: Long, val tag: String? = null)
class Serie(val app: String, val source: String, val title: String, val author: String, val cover: File?, chapters: List<Chapter>) {
    val chapters = chapters.sortedWith(compareBy<Chapter> { it.number ?: Double.MAX_VALUE }.thenBy(NATURAL) { it.name })
    /** Igual en todos los dispositivos: no lleva la carpeta donde está. */
    val url = listOf(app, source, title).joinToString("/")
    val key by lazy { plain(title) }
    val from get() = if (source.isEmpty()) app else "$app · $source"
}
class Walk(val books: List<File>, val series: List<Serie>, /** Cómics en carpetas que piden no ser vistas (.nomedia). */ val muted: List<File>)

private val COMICS = setOf("cbz", "cbr", "cb7", "cbt")
private val NUMBER = Regex("(?:cap[ií]tulos?|chapters?|episod(?:io|e)s?|\\bcap|\\bch|\\bep)[ ._-]*(\\d+(?:[.,]\\d+)?)|#\\s*(\\d+(?:[.,]\\d+)?)", RegexOption.IGNORE_CASE)
private val VOLUME = Regex("\\b(?:vol(?:umen|ume)?|tomo|t)[ ._-]*\\d+", RegexOption.IGNORE_CASE)
fun numberIn(name: String): Double? {
    val m = NUMBER.find(name)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() } ?: Regex("\\d+(?:[.,]\\d+)?").find(VOLUME.replace(name, " "))?.value
    return m?.replace(',', '.')?.toDoubleOrNull()
}
private val TAG = Regex("_([0-9a-f]{6})$")
/** Mihon añade al nombre un trozo de huella para no repetirlo. */
private fun tidy(name: String) = name.replace(Regex("[ _]\\(?[0-9a-f]{6}\\)?$"), "").replace('_', ' ').trim().ifEmpty { name }

private fun list(d: File) = d.listFiles().orEmpty().filter { !it.name.startsWith(".") && !Files.isSymbolicLink(it.toPath()) }
private fun chaptersIn(d: File): List<Chapter> = list(d).mapNotNull { f ->
    val ok = if (f.isDirectory) !f.name.endsWith("_tmp") && list(f).any { isPicture(it.name) } else formatOf(f.name) in COMICS
    if (!ok) null else (if (f.isDirectory) f.name else f.nameWithoutExtension).let { n -> Chapter(f, tidy(n), numberIn(tidy(n)), f.lastModified(), TAG.find(n)?.groupValues?.get(1)) }
}
private fun mihonSeries(source: String, d: File): Serie? {
    val l = chaptersIn(d); if (l.isEmpty()) return null
    val info = runCatching { JSON.parseToJsonElement(File(d, "details.json").readText()).jsonObject }.getOrNull() // solo en «local»
    return Serie("Mihon", source, info?.str("title")?.ifEmpty { null } ?: d.name, info?.str("author") ?: "", list(d).firstOrNull { it.isFile && it.name.startsWith("cover.") }, l)
}
private fun kotatsuIndex(text: String): Rec? = runCatching { JSON.parseToJsonElement(text).jsonObject }.getOrNull()?.takeIf { it.str("title") != null && it["chapters"] is JsonObject && it.str("source") != null }
private fun kotatsuSeries(d: File): Serie? {
    val i = kotatsuIndex(runCatching { File(d, "index.json").takeIf { it.length() < 20 shl 20 }?.readText() }.getOrNull() ?: return null) ?: return null
    val named = i.getValue("chapters").jsonObject.values.mapNotNull { c -> (c as? JsonObject)?.str("file")?.let { it to c } }.toMap()
    val l = chaptersIn(d).map { c -> named[c.file.name]?.let { x -> Chapter(c.file, x.str("name")?.ifEmpty { null } ?: x.num("number")?.let { n -> "Capítulo ${plainNumber(n)}" } ?: c.name, x.num("number")?.takeIf { it > 0 } ?: c.number, x.long("uploadDate").takeIf { it > 0 } ?: c.date) } ?: c }
    if (l.isEmpty()) return null
    return Serie("Kotatsu", i.str("source")!!, i.str("title")!!, i.strs("authors").joinToString(", ").ifEmpty { i.str("author") ?: "" }, i.str("cover_entry")?.let { File(d, File(it).name) }?.takeIf { it.isFile }, l)
}
fun plainNumber(n: Double) = (Math.round(n * 1000) / 1000.0).toString().removeSuffix(".0")
/** El manga entero en un CBZ, si lo hizo Kotatsu. */
fun kotatsuFile(f: File): Serie? = if (!f.name.endsWith(".cbz", true)) null else runCatching { ZipFile(f).use { z ->
    val i = z.getEntry("index.json")?.takeIf { it.size < 20 shl 20 }?.let { e -> kotatsuIndex(z.getInputStream(e).use { it.readBytes().decodeToString() }) } ?: return@use null
    Serie("Kotatsu", i.str("source")!!, i.str("title")!!, i.strs("authors").joinToString(", ").ifEmpty { i.str("author") ?: "" }, null, listOf(Chapter(f, "Completo", null, f.lastModified())))
} }.getOrNull()

/** Recorre las carpetas una vez y separa los libros de lo que es de una app de manga. `known`: archivos ya vistos, que no hace falta abrir. */
fun walk(dirs: List<File>, max: Long, depth: Int = 8, known: (File) -> Boolean = { false }): Walk {
    val books = ArrayList<File>(); val series = ArrayList<Serie>(); val muted = ArrayList<File>()
    fun go(d: File, left: Int, quiet: Boolean) {
        val all = d.listFiles() ?: return; val names = all.mapTo(HashSet()) { it.name }
        if ("index.json" in names) kotatsuSeries(d)?.let { series += it; return }
        // el almacén de Mihon, o solo su carpeta de descargas
        val down = if ("downloads" in names && (File(d, "downloads/.nomedia").exists() || "autobackup" in names || "local" in names)) File(d, "downloads") else if (d.name == "downloads" && ".nomedia" in names) d else null
        val skip = HashSet<String>()
        if (down != null) {
            val found = list(down).filter { it.isDirectory }.flatMap { s -> list(s).filter { it.isDirectory }.mapNotNull { mihonSeries(s.name, it) } }
            series += found; if (down == d) { if (found.isNotEmpty()) return } else { skip += "downloads"; if ("local" in names) { skip += "local"; list(File(d, "local")).filter { it.isDirectory }.forEach { x -> mihonSeries("Local", x)?.let { series += it } } } }
        }
        val hush = quiet || ".nomedia" in names
        for (f in all) {
            if (f.name.startsWith(".") || f.name in skip || Files.isSymbolicLink(f.toPath())) continue
            if (f.isDirectory) { if (left > 0 && f.name != "Android") go(f, left - 1, hush); continue }
            if (!isBookName(f.name, false) || !Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS) || f.length() !in 1..max) continue
            val comic = formatOf(f.name) in COMICS
            val whole = if (comic && !known(f)) kotatsuFile(f) else null
            if (whole != null) series += whole else if (comic && hush) muted += f else books += f
        }
    }
    for (d in dirs) go(d, depth, false)
    // la misma serie en dos sitios (memoria y tarjeta) es una sola
    return Walk(books, series.groupBy { it.url }.values.map { l -> if (l.size == 1) l[0] else l[0].let { a -> Serie(a.app, a.source, a.title, a.author, a.cover, l.flatMap { it.chapters }.distinctBy { it.file.name }) } }, muted)
}

/** Como la ficha de cualquier fuente: los capítulos, del más nuevo al más antiguo. */
fun Serie.details(): Rec = JsonObject(mapOf("title" to j(title), "author" to j(author), "cover" to j("$HERE $url"), "chapters" to JsonArray(chapters.asReversed().map { c ->
    JsonObject(mapOf("url" to j(c.file.name), "name" to j(c.name), "number" to j(c.number ?: -1.0), "date" to j(c.date)))
})))
fun Serie.card(): Rec = JsonObject(mapOf("source" to j(HERE), "url" to j(url), "title" to j(title), "author" to j(author), "sourceName" to j(from), "cover" to j("$HERE $url")))
/** Primera página de un capítulo, para la portada. */
fun firstPicture(f: File): ByteArray? = if (f.isDirectory) list(f).filter { isPicture(it.name) }.minWithOrNull(compareBy(NATURAL) { it.name })?.readBytes()
    else runCatching { ZipFile(f).use { z -> z.entries().asSequence().filter { isPicture(it.name) }.minWithOrNull(compareBy(NATURAL) { it.name })?.let { e -> z.getInputStream(e).use { it.readBytes() } } } }.getOrNull()
/** Un capítulo guardado como carpeta de imágenes, en un CBZ. Siempre sale el mismo archivo: su huella es su identificador. */
/** Tipo de una imagen por sus primeros bytes; null si no lo es. */
fun pictureType(b: ByteArray): String? {
    fun has(at: Int, s: String) = b.size >= at + s.length && s.indices.all { b[at + it].toInt() == s[it].code }
    return when {
        b.size < 12 -> null
        b[0] == 0xff.toByte() && b[1] == 0xd8.toByte() -> "jpg"
        has(1, "PNG") -> "png"; has(0, "GIF8") -> "gif"; has(0, "RIFF") && has(8, "WEBP") -> "webp"; has(4, "ftypavi") -> "avif"
        has(4, "JXL ") || b[0] == 0xff.toByte() && b[1] == 0x0a.toByte() -> "jxl"
        else -> null
    }
}
/** Junta las páginas descargadas. Fecha fija y sin comprimir, como el motor (Motor.kt): el mismo capítulo da siempre el mismo archivo.
 * `note`: para dos capítulos con las mismas páginas (un aviso repetido), que si no serían el mismo libro. */
fun packPages(pages: List<File>, out: File, note: String? = null) = ZipOutputStream(out.outputStream().buffered()).use { z ->
    z.setMethod(ZipOutputStream.STORED); if (note != null) z.setComment(note)
    for ((i, f) in pages.withIndex()) {
        val b = f.readBytes(); val type = pictureType(b) ?: throw Exception("La página ${i + 1} no es una imagen")
        z.putNextEntry(ZipEntry("${"${i + 1}".padStart(4, '0')}.$type").apply { time = 315532800000; size = b.size.toLong(); compressedSize = size; crc = CRC32().apply { update(b) }.value }); z.write(b); z.closeEntry()
    }
}
fun packFolder(d: File, out: File) = ZipOutputStream(out.outputStream().buffered()).use { z ->
    z.setMethod(ZipOutputStream.STORED)
    for (f in list(d).filter { isPicture(it.name) }.sortedWith(compareBy(NATURAL) { it.name })) {
        val b = f.readBytes(); z.putNextEntry(ZipEntry(f.name).apply { time = 315_576_000_000; size = b.size.toLong(); compressedSize = size; crc = CRC32().apply { update(b) }.value }); z.write(b); z.closeEntry()
    }
}

// ---- Copias de Kotatsu ----

private fun parts(z: ZipFile) = z.entries().asSequence().associateBy { it.name.lowercase().removeSuffix(".json") }
fun isKotatsu(f: File) = runCatching { ZipFile(f).use { z -> parts(z).let { p -> "state" !in p && ("favourites" in p || "history" in p) } } }.getOrDefault(false)
const val KOTATSU_HISTORY = "Historial de Kotatsu"
/** Lista, categorías y hasta dónde se leyó. Kotatsu no apunta cada capítulo leído, solo por dónde se va: se cuentan los anteriores. */
fun readKotatsu(f: File): Mihon = try { ZipFile(f).use { z ->
    val p = parts(z); fun rows(n: String) = p[n]?.let { e -> JSON.parseToJsonElement(z.getInputStream(e).use { it.readUpTo(300 shl 20).decodeToString() }).jsonArray.mapNotNull { it as? JsonObject } }.orEmpty()
    val cats = rows("categories").sortedBy { it.long("sort_key") }.associate { it.long("category_id") to (it.str("title") ?: "").replace('\n', ' ').trim() }.filterValues { it.isNotEmpty() }
    val history = rows("history").associateBy { it.long("manga_id") }; val fav = rows("favourites").groupBy { it.long("manga_id") }
    val mangas = (fav.keys + history.keys).mapNotNull { id ->
        val h = history[id]; val m = (fav[id]?.firstOrNull() ?: h)?.get("manga") as? JsonObject ?: return@mapNotNull null
        val source = m.str("source")?.ifEmpty { null } ?: return@mapNotNull null; val url = m.str("url")?.ifEmpty { null } ?: return@mapNotNull null
        val total = (h?.long("chapters") ?: 0).coerceIn(0, 5000).toInt(); val at = h?.num("percent") ?: -1.0
        val read = if (at < 0) 0 else if (at > .995) total else (at * total + 1e-3).toInt().coerceAtMost(total)
        JsonObject(mapOf("id" to j(mangaId(KOTATSU + source, url)), "source" to j(KOTATSU + source), "url" to j(url), "title" to j(m.str("title")), "author" to j(m.str("author") ?: ""), "sourceName" to j("$source (Kotatsu)"),
            "cats" to j(fav[id]?.mapNotNull { cats[it.long("category_id")] }?.distinct() ?: listOf(KOTATSU_HISTORY)), "added" to j((fav[id]?.firstOrNull() ?: h!!).long("created_at").takeIf { it > 0 } ?: System.currentTimeMillis()),
            "chapters" to JsonArray((total downTo 1).map { n -> JsonObject(mapOf("url" to j("$KOTATSU$n"), "name" to j("Capítulo $n"), "number" to j(n), "date" to JsonNull)) }), "read" to j((1..read).map { "$KOTATSU$it" })) +
            (m.str("cover_url")?.takeIf { it.startsWith("http") }?.let { mapOf("cover" to j("web $it")) }.orEmpty()) + (mapOf("ONGOING" to "En publicación", "FINISHED" to "Terminado", "PAUSED" to "En pausa", "ABANDONED" to "Cancelado")[m.str("state")]?.let { mapOf("status" to j(it)) }.orEmpty()))
    }
    val used = mangas.mapTo(HashSet()) { c -> c.strs("cats") }.flatten().distinct()
    Mihon(mangas, (cats.values + KOTATSU_HISTORY).filter { it in used }.distinct(), emptyList(), mangas.associate { it.str("source")!! to it.str("sourceName")!! })
} } catch (e: Exception) { throw Exception("El archivo no es una copia de Kotatsu o está dañado", e) }
