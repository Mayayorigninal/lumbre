package lumbre.nucleo

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.File
import java.io.OutputStream
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

// Copia de seguridad en un ZIP: state.json + books/ + covers/ + fonts/, intercambiable con la del PC (app/js/sync/backup.js).

private val PART = Regex("^(books|covers|fonts)/([^/]+)$")

/** Devuelve los títulos cuyo archivo ya no está. Escribe según lee: el tamaño de la biblioteca no importa. */
fun exportBackup(s: Store, out: OutputStream, withBooks: Boolean, onStep: (String) -> Unit = {}): List<String> {
    val missing = ArrayList<String>(); val state = exportState(s)
    ZipOutputStream(out.buffered()).use { zip ->
        fun add(name: String, f: File) { zip.putNextEntry(ZipEntry(name)); f.inputStream().use { it.copyTo(zip) }; zip.closeEntry() }
        zip.putNextEntry(ZipEntry("state.json"))
        zip.write(JSON.encodeToString<JsonElement>(JsonObject(state.mapValues { JsonArray(it.value) })).encodeToByteArray())
        zip.closeEntry()
        zip.setLevel(Deflater.NO_COMPRESSION) // libros y portadas ya vienen comprimidos
        for (id in s.coverIds()) if (!id.startsWith("manga-")) s.cover(id)?.let { add("covers/$id.jpg", it) }
        for ((name, f) in s.fonts()) add("fonts/" + URLEncoder.encode(name, "UTF-8").replace("+", "%20"), f)
        if (withBooks) for (b in state.getValue("books")) if (!b.deleted && b.id in s.fileIds()) {
            val f = s.file(b.id)
            if (f == null) { missing += b.str("title") ?: b.id; continue }
            onStep("Copiando «${b.str("title")}»"); add(bookPath(b), f)
        }
    }
    return missing
}

class Restored(val books: Int, val files: Int)
fun importBackup(s: Store, file: File, onStep: (String) -> Unit = {}): Restored {
    val zip = try { ZipFile(file) } catch (_: Exception) { throw Exception("El archivo no es una copia de Lumbre") }
    zip.use {
        val st = zip.getEntry("state.json") ?: throw Exception("El archivo no es una copia de Lumbre")
        val state = JSON.parseToJsonElement(zip.getInputStream(st).use { it.readBytes().decodeToString() }).jsonObject; importState(s, state)
        // fotos de colecciones, series y autores: solo si lo que ha quedado es lo de la copia
        val marks = state.objs("prefs").filter { it.id.startsWith(MARK) && it.long("cov") != 0L && s.get("prefs", it.id)?.long("cov") == it.long("cov") }.associate { markKey(it.id) to it.long("cov") }
        val live = s.live("books").mapTo(HashSet()) { it.id }
        val here = s.fileIds(); val covers = s.coverIds(); var files = 0
        for (e in zip.entries()) {
            val (dir, name) = PART.find(e.name)?.destructured ?: continue
            if (dir == "fonts") { s.setFont(URLDecoder.decode(name.replace("+", "%2B"), "UTF-8"), zip.getInputStream(e).use { it.readBytes() }); continue }
            val id = name.replace(Regex("\\.\\w+$"), "")
            if (dir == "covers" && id in marks) { if ((s.local("cov:$id") as? JsonPrimitive)?.longOrNull != marks[id]) { s.setCover(id, zip.getInputStream(e).use { it.readBytes() }); s.setLocal("cov:$id", j(marks.getValue(id))) }; continue }
            if (id !in live) continue
            if (dir == "covers") { if (id !in covers) s.setCover(id, zip.getInputStream(e).use { it.readBytes() }); continue }
            files++; onStep("Recuperando libro $files")
            if (id in here) continue
            val tmp = s.temp()
            try {
                zip.getInputStream(e).use { i -> tmp.outputStream().use { i.copyTo(it) } }
                if (tmp.sha256() == id) s.adopt(id, tmp)
            } finally { tmp.delete() }
        }
        return Restored(live.size, files)
    }
}
