package lumbre.nucleo

import org.w3c.dom.Element
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.SAXParserFactory

// Qué es un archivo y qué dice de sí mismo, sin abrirlo entero ni usar un WebView. Equivale a detect y readMeta de app/js/formats.js.

private val ALIAS = mapOf("htm" to "html", "xhtml" to "html", "markdown" to "md", "djv" to "djvu", "azw" to "azw3", "prc" to "mobi", "kf8" to "azw3", "text" to "txt")
val FORMATS = listOf("epub", "pdf", "mobi", "azw3", "fb2", "fbz", "djvu", "cbz", "cbr", "cb7", "cbt", "docx", "doc", "odt", "rtf", "chm", "txt", "md", "html")
/** Se ven al explorar, pero una búsqueda automática no los propone: casi nunca son libros. */
private val TEXTS = setOf("txt", "md", "html")
fun isComic(f: String) = f.startsWith("cb")
fun isPaged(f: String) = f == "pdf" || f == "djvu" || isComic(f)
/** El formato que promete el nombre, o null si Lumbre no lo abre. */
fun formatOf(name: String): String? {
    if (name.endsWith(".fb2.zip", true)) return "fbz"
    val e = name.substringAfterLast('.', "").lowercase()
    return (ALIAS[e] ?: e).takeIf { it in FORMATS }
}
fun isBookName(name: String, texts: Boolean) = formatOf(name).let { it != null && (texts || it !in TEXTS) }

private fun File.head(n: Int) = inputStream().use { i -> val b = ByteArray(n); var at = 0; while (at < n) { val r = i.read(b, at, n - at); if (r < 0) break; at += r }; b.copyOf(at) }
private val PICTURE = Regex("\\.(jpe?g|png|webp|gif|avif|jxl|bmp)$", RegexOption.IGNORE_CASE)
/** ¿Es una página de un cómic? Descarta lo que añaden los Mac. */
fun isPicture(name: String) = PICTURE.containsMatchIn(name) && !Regex("(^|/)(__MACOSX|\\.)").containsMatchIn(name)

/** Página 2 antes que página 10. */
val NATURAL: Comparator<String> = Comparator { a, b ->
    var i = 0; var k = 0
    while (i < a.length && k < b.length) {
        if (a[i].isDigit() && b[k].isDigit()) {
            val x = a.substring(i).takeWhile(Char::isDigit); val y = b.substring(k).takeWhile(Char::isDigit); i += x.length; k += y.length
            val m = x.trimStart('0'); val n = y.trimStart('0'); (m.length - n.length).let { if (it != 0) return@Comparator it }; m.compareTo(n).let { if (it != 0) return@Comparator it }
        } else { val c = a[i++].lowercaseChar().compareTo(b[k++].lowercaseChar()); if (c != 0) return@Comparator c }
    }
    (a.length - i) - (b.length - k)
}
/** La firma del archivo manda sobre la extensión. */
fun detect(f: File, name: String = f.name): String? {
    val own = name.substringAfterLast('.', "").lowercase(); val ext = formatOf(name)
    val b = f.head(80); val s = String(b, Charsets.ISO_8859_1)
    return when {
        s.startsWith("%PDF-") -> "pdf"
        s.startsWith("AT&TFORM") -> "djvu"
        s.startsWith("Rar!") -> "cbr"
        s.startsWith("7z\u00bc\u00af") -> "cb7"
        s.startsWith("{\\rtf") -> "rtf"
        s.startsWith("ITSF") -> "chm"
        s.startsWith("\u00d0\u00cf\u0011\u00e0") -> if (own in setOf("doc", "dot") || own !in setOf("xls", "ppt", "msi", "msg") && isWord(f)) "doc" else null
        s.length >= 68 && (s.startsWith("BOOKMOBI", 60) || s.startsWith("TEXtREAd", 60)) -> if (ext == "azw3") "azw3" else "mobi"
        s.startsWith("PK\u0003\u0004") -> if (ext in setOf("epub", "docx", "odt", "cbz", "fbz")) ext else runCatching { ZipFile(f) }.getOrNull()?.use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toList()
            when {
                "META-INF/container.xml" in names -> "epub"
                "word/document.xml" in names -> "docx"
                "content.xml" in names -> "odt"
                names.any { it.endsWith(".fb2", true) } -> "fbz"
                names.any(::isPicture) -> "cbz"
                else -> null
            }
        }
        ext in setOf("fb2", "txt", "md", "html", "cbt") -> ext
        String(f.head(2000), Charsets.UTF_8).contains("<FictionBook", true) -> "fb2"
        else -> null
    }
}
/** Un documento OLE con una pieza llamada «WordDocument». */
private fun isWord(f: File): Boolean {
    val want = "WordDocument".toByteArray(Charsets.UTF_16LE); val buf = ByteArray(1 shl 16); var keep = 0
    f.inputStream().use { i ->
        while (true) {
            val n = i.read(buf, keep, buf.size - keep); if (n < 0) return false
            val end = keep + n
            for (at in 0..end - want.size) { var k = 0; while (k < want.size && buf[at + k] == want[k]) k++; if (k == want.size) return true }
            keep = minOf(end, want.size - 1); buf.copyInto(buf, 0, end - keep, end)
        }
    }
}

class Meta(val title: String = "", val author: String = "", val series: String = "", val seriesPos: String = "", val lang: String = "", val description: String = "", val cover: ByteArray? = null)

private fun nameOf(name: String) = name.replace(Regex("(\\.fb2)?\\.\\w+$"), "").replace('_', ' ').trim()
/** Nunca falla: un archivo raro o dañado se queda con su nombre. `comicCover`: para lo que Java no sabe descomprimir (RAR, 7z). */
fun readMeta(f: File, name: String, format: String, other: () -> Meta? = { null }): Meta {
    val m = runCatching {
        when (format) {
            "epub" -> epub(f)
            "fb2" -> fb2(f.readBytes())
            "fbz" -> ZipFile(f).use { z -> fb2(z.read(z.entries().asSequence().first { it.name.endsWith(".fb2", true) })) }
            "cbz" -> ZipFile(f).use { z -> Meta(cover = z.entries().asSequence().filter { isPicture(it.name) }.minWithOrNull(compareBy(NATURAL) { it.name })?.let(z::read)) }
            "docx" -> ZipFile(f).use { z -> core(z, "docProps/core.xml") }
            "odt" -> ZipFile(f).use { z -> core(z, "meta.xml") }
            "mobi", "azw3" -> mobi(f)
            "html" -> decodeText(f.head(200_000)).let { t -> Meta(title = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(t)?.groupValues?.get(1)?.let(::plainText).orEmpty(),
                author = Regex("<meta[^>]+name=[\"']?author[\"']?[^>]+content=[\"']([^\"']*)", RegexOption.IGNORE_CASE).find(t)?.groupValues?.get(1)?.let(::plainText).orEmpty()) }
            "rtf" -> String(f.head(200_000), Charsets.ISO_8859_1).let { t -> Meta(title = rtfInfo(t, "title"), author = rtfInfo(t, "author")) }
            else -> other()
        }
    }.getOrNull() ?: Meta()
    return if (isComic(format)) Meta(nameOf(name), people(m.author), m.series.trim(), m.seriesPos.trim(), m.lang.trim(), m.description.take(3000), m.cover) else credible(m, name)
}

private const val BIG = 40 shl 20 // ninguna portada ni índice debería pasar de aquí: evita que un ZIP trucado agote la memoria
fun InputStream.readUpTo(max: Int = BIG): ByteArray {
    val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(1 shl 14)
    while (true) { val n = read(buf); if (n < 0) return out.toByteArray(); check(out.size() + n <= max) { "Demasiado grande" }; out.write(buf, 0, n) }
}
private fun ZipFile.read(e: ZipEntry) = getInputStream(e).use { it.readUpTo() }
private fun ZipFile.read(name: String) = getEntry(name)?.let(::read)

private fun dom(b: ByteArray): Element = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
    .apply { setEntityResolver { _, _ -> InputSource(StringReader("")) } }.parse(ByteArrayInputStream(b)).documentElement
private fun Element.all(local: String): List<Element> = getElementsByTagNameNS("*", local).let { l -> (0 until l.length).map { l.item(it) as Element } }
private fun Element.text(local: String) = all(local).firstOrNull()?.textContent?.trim().orEmpty()
private fun core(z: ZipFile, path: String): Meta { val d = dom(z.read(path) ?: return Meta()); return Meta(d.text("title"), d.text("creator").ifEmpty { d.text("initial-creator") }, lang = d.text("language")) }

private val ENTITIES = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ")
/** HTML sin etiquetas, para la descripción. */
fun plainText(html: String): String = html.replace(Regex("<[^>]*>"), " ").replace(Regex("&(#x?[0-9a-fA-F]+|\\w+);")) { m ->
    val e = m.groupValues[1]
    ENTITIES[e] ?: runCatching { String(Character.toChars(if (e.startsWith("#x")) e.drop(2).toInt(16) else e.drop(1).toInt())) }.getOrDefault(m.value)
}.replace(Regex("\\s+"), " ").trim()

private fun epub(f: File): Meta = ZipFile(f).use { z ->
    val path = dom(z.read("META-INF/container.xml")!!).all("rootfile").first().getAttribute("full-path")
    val opf = dom(z.read(path)!!); val metas = opf.all("meta")
    val named = { n: String -> metas.firstOrNull { it.getAttribute("name") == n }?.getAttribute("content").orEmpty() }
    val refine = { id: String, p: String -> metas.firstOrNull { it.getAttribute("refines") == "#$id" && it.getAttribute("property") == p }?.textContent?.trim().orEmpty() }
    val set = metas.firstOrNull { it.getAttribute("property") == "belongs-to-collection" && refine(it.getAttribute("id"), "collection-type").let { t -> t.isEmpty() || t == "series" } }
    val items = opf.all("item")
    val cover = items.firstOrNull { "cover-image" in it.getAttribute("properties").split(' ') } ?: named("cover").takeIf { it.isNotEmpty() }?.let { id -> items.firstOrNull { it.getAttribute("id") == id } }
        ?: items.firstOrNull { it.getAttribute("media-type").startsWith("image/") && it.getAttribute("id").contains("cover", true) }
    val bytes = cover?.getAttribute("href")?.let { h -> z.read(java.net.URI("x:/" + path.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }.replace(" ", "%20")).resolve(h.replace(" ", "%20")).path.trimStart('/')) }
    Meta(opf.text("title"), opf.all("creator").let { l -> val role = { e: org.w3c.dom.Element -> e.getAttribute("opf:role") }; if (l.any { role(it) == "aut" }) l.filter { role(it) in setOf("aut", "") } else l }.map { it.textContent.trim() }.filter { it.isNotEmpty() }.joinToString("; "),
        set?.textContent?.trim() ?: named("calibre:series"), if (set != null) refine(set.getAttribute("id"), "group-position") else named("calibre:series_index").removeSuffix(".0"),
        opf.text("language"), plainText(opf.text("description")), bytes)
}

private class Enough : org.xml.sax.SAXException()
private fun fb2(raw: ByteArray): Meta {
    val declared = Regex("encoding=[\"']([\\w-]+)").find(String(raw, 0, minOf(200, raw.size), Charsets.ISO_8859_1))?.groupValues?.get(1)
    val text = declared?.let { runCatching { String(raw, Charset.forName(it)) }.getOrNull() } ?: decodeText(raw)
    var title = ""; val authors = ArrayList<String>(); val who = HashMap<String, String>(); var series = ""; var pos = ""; var lang = ""; val about = StringBuilder(); var ref = ""; var cover: ByteArray? = null
    val path = ArrayDeque<String>(); val buf = StringBuilder(); var keep = false
    val h = object : DefaultHandler() {
        override fun startElement(u: String?, l: String?, qn: String, a: Attributes) {
            val n = qn.substringAfter(':'); path.addLast(n); buf.setLength(0); keep = n != "binary"
            when (n) {
                "sequence" -> if ("title-info" in path && series.isEmpty()) { series = a.getValue("name").orEmpty(); pos = a.getValue("number").orEmpty() }
                "image" -> if ("coverpage" in path && ref.isEmpty()) ref = (0 until a.length).firstOrNull { a.getQName(it).endsWith("href") }?.let(a::getValue).orEmpty().removePrefix("#")
                "binary" -> keep = ref.isNotEmpty() && a.getValue("id") == ref
                "body" -> if (ref.isEmpty()) throw Enough() // sin portada no hay nada más que buscar
            }
        }
        override fun characters(c: CharArray, s: Int, n: Int) { if (keep && ("description" in path || path.last() == "binary")) buf.append(c, s, n) }
        override fun endElement(u: String?, l: String?, qn: String) {
            val n = path.removeLast(); val t = buf.toString().trim()
            if ("title-info" in path) when {
                "author" in path -> if (n in setOf("first-name", "middle-name", "last-name", "nickname")) who[n] = t
                n == "author" -> { authors += listOf("first-name", "middle-name", "last-name").mapNotNull { who[it]?.ifEmpty { null } }.joinToString(" ").ifEmpty { who["nickname"].orEmpty() }; who.clear() }
                n == "book-title" -> title = t
                n == "lang" -> lang = t
                "annotation" in path && t.isNotEmpty() -> about.append(t).append(' ')
            }
            if (n == "binary" && keep) { cover = Base64.getMimeDecoder().decode(t); throw Enough() }
            buf.setLength(0)
        }
        override fun resolveEntity(p: String?, s: String?) = InputSource(StringReader(""))
    }
    try { SAXParserFactory.newInstance().newSAXParser().parse(InputSource(StringReader(text.trimStart('\uFEFF'))), h) } catch (_: Enough) { } catch (e: org.xml.sax.SAXException) { if (title.isEmpty()) throw e }
    return Meta(title, authors.filter { it.isNotEmpty() }.joinToString("; "), series, pos, lang, about.toString().trim(), cover)
}

/** Cabecera de MOBI y AZW3: registros EXTH y la imagen de la portada. */
private fun mobi(file: File): Meta = RandomAccessFile(file, "r").use { f ->
    val head = ByteArray(78).also(f::readFully); val n = ByteBuffer.wrap(head).getShort(76).toInt() and 0xffff
    val table = ByteBuffer.wrap(ByteArray(n * 8).also(f::readFully))
    fun record(i: Int): ByteArray { val a = table.getInt(i * 8).toLong(); val b = if (i + 1 < n) table.getInt(i * 8 + 8).toLong() else f.length(); check(b - a in 0..BIG); f.seek(a); return ByteArray((b - a).toInt()).also(f::readFully) }
    val r = record(0); val b = ByteBuffer.wrap(r)
    if (r.size < 132 || String(r, 16, 4, Charsets.ISO_8859_1) != "MOBI") return Meta(String(head, 0, 32, Charsets.ISO_8859_1).substringBefore('\u0000').replace('_', ' '))
    val cs = if (b.getInt(28) == 65001) Charsets.UTF_8 else Charset.forName("windows-1252")
    val x = HashMap<Int, ArrayList<ByteArray>>(); var at = 16 + b.getInt(20)
    if (b.getInt(128) and 0x40 != 0 && at + 12 <= r.size && String(r, at, 4, Charsets.ISO_8859_1) == "EXTH") {
        val count = b.getInt(at + 8); at += 12
        for (i in 0 until count) { if (at + 8 > r.size) break; val len = b.getInt(at + 4); if (len < 8 || at + len > r.size) break; x.getOrPut(b.getInt(at)) { ArrayList() } += r.copyOfRange(at + 8, at + len); at += len }
    }
    val str = { k: Int -> x[k]?.first()?.toString(cs).orEmpty() }
    val named = b.getInt(84).let { o -> val l = b.getInt(88); if (o >= 0 && l >= 0 && o + l <= r.size) String(r, o, l, cs) else "" }
    val cover = x[201]?.first()?.takeIf { it.size == 4 }?.let { ByteBuffer.wrap(it).int }?.takeIf { it >= 0 }?.let { k -> runCatching { record(b.getInt(108) + k) }.getOrNull() }
    Meta(plainText(str(503).ifEmpty { named }), x[100].orEmpty().joinToString(", ") { person(plainText(it.toString(cs))) }, lang = str(524), description = plainText(str(103)), cover = cover)
}

private fun rtfInfo(t: String, key: String): String {
    val raw = Regex("\\{\\\\$key ([^{}]*)\\}").find(t)?.groupValues?.get(1) ?: return ""
    return raw.replace(Regex("\\\\u(-?\\d+) ?(\\\\'[0-9a-f]{2}|\\?)?")) { m -> (m.groupValues[1].toInt() and 0xffff).toChar().toString() }
        .replace(Regex("\\\\'([0-9a-f]{2})")) { m -> String(byteArrayOf(m.groupValues[1].toInt(16).toByte()), Charset.forName("windows-1252")) }.trim()
}

/** UTF-8 si lo es de verdad; si no, lo que diga la página o la codificación de Windows. */
fun decodeText(b: ByteArray): String {
    if (b.size >= 2 && (b[0].toInt() and 0xff) + (b[1].toInt() and 0xff) == 0x1fd) return String(b, Charsets.UTF_16)
    // un trozo cortado a mitad de una letra sigue siendo UTF-8
    for (cut in 0..3) if (b.size >= cut) runCatching { return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b, 0, b.size - cut)).toString().trimStart('\uFEFF') }
    val said = Regex("charset=[\"']?([\\w-]+)", RegexOption.IGNORE_CASE).find(String(b, 0, minOf(2000, b.size), Charsets.ISO_8859_1))?.groupValues?.get(1)
    return String(b, said?.takeUnless { it.equals("utf-8", true) }?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charset.forName("windows-1252"))
}
