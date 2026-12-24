package lumbre.nucleo

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.GZIPInputStream

// Diccionarios: StarDict sin conexión, Wikcionario y Wikipedia (app/js/dictionary.js).

/** Idiomas de consulta: código y cómo titula cada Wikcionario su propia sección. */
val LANGS = linkedMapOf("es" to "Español", "en" to "English", "fr" to "Français", "pt" to "Português", "it" to "Italiano", "de" to "Deutsch", "ca" to "Català")

/** Una línea de una definición; `head` si es un apartado. */
data class Line(val text: String, val head: Boolean = false)
class Found(val source: String, val lines: List<Line>)

/** Un diccionario StarDict ya descomprimido en una carpeta: ifo, idx, dict y quizá syn. Se recorre el índice en cada consulta en vez de tenerlo en memoria. */
class StarDict(private val dir: File) {
    private val info = File(dir, "ifo").readLines().mapNotNull { l -> l.indexOf('=').takeIf { it > 0 }?.let { l.substring(0, it).trim() to l.substring(it + 1).trim() } }.toMap()
    val name = info["bookname"] ?: dir.name
    private val types = info["sametypesequence"].orEmpty(); private val wide = info["idxoffsetbits"] == "64"

    private fun scan(f: File, extra: Int, hit: (n: Int, word: ByteArray, len: Int, rest: ByteArray) -> Unit) = DataInputStream(BufferedInputStream(f.inputStream(), 1 shl 16)).use { d ->
        var w = ByteArray(256); val rest = ByteArray(extra); var n = 0
        while (true) {
            var len = 0; var b = d.read(); if (b < 0) return@use
            while (b > 0) { if (len == w.size) w = w.copyOf(len * 2); w[len++] = b.toByte(); b = d.read() }
            if (b < 0) return@use
            d.readFully(rest); hit(n++, w, len, rest)
        }
    }
    private fun int(b: ByteArray, at: Int) = (b[at].toInt() and 255 shl 24) or (b[at + 1].toInt() and 255 shl 16) or (b[at + 2].toInt() and 255 shl 8) or (b[at + 3].toInt() and 255)
    fun lookup(word: String): List<String> {
        val want = word.lowercase(); val size = want.toByteArray().size
        // pasar a minúsculas apenas cambia la longitud: así casi ninguna palabra llega a convertirse en texto
        fun same(w: ByteArray, len: Int) = len in size - 2..size + 2 && String(w, 0, len).lowercase() == want
        val also = HashSet<Int>(); File(dir, "syn").takeIf { it.exists() }?.let { scan(it, 4) { _, w, len, r -> if (same(w, len)) also += int(r, 0) } }
        val at = ArrayList<Pair<Long, Int>>(); val o = if (wide) 8 else 4
        scan(File(dir, "idx"), o + 4) { n, w, len, r -> if (n in also || same(w, len)) at += (if (wide) int(r, 0).toLong() shl 32 or (int(r, 4).toLong() and 0xFFFFFFFFL) else int(r, 0).toLong() and 0xFFFFFFFFL) to int(r, o) }
        return RandomAccessFile(File(dir, "dict"), "r").use { f -> at.take(12).map { (p, n) -> ByteArray(n.coerceIn(0, 1 shl 20)).also { f.seek(p); f.readFully(it) }.let(::text) }.filter { it.isNotBlank() }.distinct() }
    }
    private fun text(b: ByteArray): String {
        val type: Char; val from: Int; if (types.isEmpty()) { type = (b.firstOrNull() ?: return "").toInt().toChar(); from = 1 } else { type = types[0]; from = 0 }
        val end = if (types.length == 1) b.size else (from until b.size).firstOrNull { b[it].toInt() == 0 } ?: b.size
        val s = String(b, from, end - from); return if (type == 'm' || type == 'l' || type == 't') s.trim() else plain(s)
    }
    companion object {
        private fun plain(html: String) = html.replace(Regex("<br\\s*/?>|</(p|div|li|tr|h\\d)>", RegexOption.IGNORE_CASE), "\n").replace(Regex("<[^>]*>"), "").replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&").replace(Regex("\n\\s*\n+"), "\n").trim()
        /** Instala un diccionario a partir de sus archivos (nombre → archivo) y devuelve su nombre. */
        fun install(files: Map<String, File>, to: (name: String) -> File): String {
            fun find(re: String) = files.entries.firstOrNull { Regex(re, RegexOption.IGNORE_CASE).containsMatchIn(it.key) }
            val ifo = find("\\.ifo$"); val idx = find("\\.idx(\\.gz)?$"); val dict = find("\\.dict(\\.dz)?$")
            if (ifo == null || idx == null || dict == null) throw Exception("Faltan archivos: un diccionario StarDict tiene .ifo, .idx y .dict.dz")
            val name = Regex("^bookname=(.+)$", RegexOption.MULTILINE).find(ifo.value.readText())?.groupValues?.get(1)?.trim()?.ifEmpty { null } ?: ifo.key
            val dir = to(name); val tmp = File(dir.path + ".nuevo").apply { deleteRecursively(); mkdirs() }
            for ((n, e) in listOf("ifo" to ifo, "idx" to idx, "dict" to dict, "syn" to find("\\.syn$"))) if (e != null) (if (Regex("\\.(gz|dz)$", RegexOption.IGNORE_CASE).containsMatchIn(e.key)) GZIPInputStream(e.value.inputStream().buffered(), 1 shl 16) else e.value.inputStream()).use { i -> File(tmp, n).outputStream().use { i.copyTo(it) } }
            try { StarDict(tmp).lookup("a") } catch (e: Exception) { tmp.deleteRecursively(); throw Exception("El diccionario está dañado", e) }
            dir.deleteRecursively(); check(tmp.renameTo(dir)) { "No se pudo guardar el diccionario" }
            return name
        }
    }
}

private val SKIP = Regex("^(etimolog|etymolog|étymolog|pronunci|traducci|translat|traduction|referenc|véase|see also|conjuga|further|informaci|voir aussi|übersetz|derived|related|anagram|declin|locuciones|descend)", RegexOption.IGNORE_CASE)
private val HEAD = Regex("^(=+)\\s*(.*?)\\s*=+$"); private val USE = Regex("^(ejemplos?|examples?|uso):?$", RegexOption.IGNORE_CASE)
/** Se queda con la sección del idioma y quita apartados que no definen (traducciones, referencias…). */
fun trimEntry(text: String, lang: String): List<Line> {
    val parts = text.split(Regex("^(?===[^=])", RegexOption.MULTILINE)); val name = Regex.escape(LANGS[lang] ?: lang)
    val own = parts.firstOrNull { Regex("^==\\s*($name|.*\\($name\\))\\s*==", RegexOption.IGNORE_CASE).containsMatchIn(it) } ?: parts.firstOrNull { Regex("^==[^=]").containsMatchIn(it) } ?: text
    val out = ArrayList<Line>(); var skip = 0
    for (line in own.split('\n')) {
        val m = HEAD.find(line)
        if (m != null) { val lv = m.groupValues[1].length; if (skip in 1 until lv) continue; skip = if (SKIP.containsMatchIn(m.groupValues[2])) lv else 0; if (skip == 0 && lv > 2) out += Line(m.groupValues[2], true) }
        else if (skip == 0 && line.any(Char::isLetter) && !USE.matches(line.trim())) out += Line(line.trim())
    }
    return out.filterIndexed { i, x -> !x.head || i == 0 || out.getOrNull(i + 1)?.head == false }.take(45)
}
private fun extract(host: String, title: String, vararg more: Pair<String, String>): String {
    val u = "https://$host/w/api.php".toHttpUrl().newBuilder().apply { for ((k, v) in listOf("action" to "query", "format" to "json", "redirects" to "1", "prop" to "extracts", "explaintext" to "1", "titles" to title) + more) addQueryParameter(k, v) }.build()
    HTTP.newCall(Request.Builder().url(u).header("User-Agent", "Lumbre").build()).execute().use { r ->
        if (r.code != 200) throw Exception("HTTP ${r.code}")
        return ((JSON.parseToJsonElement(r.body!!.string()).jsonObject["query"] as? JsonObject)?.get("pages") as? JsonObject)?.values?.firstOrNull()?.jsonObject?.str("extract").orEmpty()
    }
}
fun wiktionary(word: String, lang: String): List<Line> { for (w in setOf(word, word.lowercase())) extract("$lang.wiktionary.org", w).ifEmpty { null }?.let { return trimEntry(it, lang) }; return emptyList() }
fun wikipedia(word: String, lang: String): List<Line> = extract("$lang.wikipedia.org", word, "exintro" to "1").trim().take(1500).ifEmpty { null }?.let { listOf(Line(it)) }.orEmpty()
/** Resumen para la lista de palabras: la primera línea que define algo. */
fun shortDef(l: List<Line>) = l.firstOrNull { !it.head && !Regex("\\[.*]|^\\(|¦|plural").containsMatchIn(it.text) }?.text?.take(200).orEmpty()
