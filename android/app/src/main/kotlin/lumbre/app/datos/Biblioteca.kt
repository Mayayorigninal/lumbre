package lumbre.app.datos

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import io.legere.pdfiumandroid.PdfiumCore
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import lumbre.nucleo.*
import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.ZipFile

private const val COVER = 360
/** Reduce una imagen al tamaño de portada. Null si Android no la entiende. */
fun thumb(b: ByteArray): ByteArray? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(b, 0, b.size, o)
    if (o.outWidth <= 0) return null
    o.inJustDecodeBounds = false; o.inSampleSize = 1
    while (o.outWidth / (o.inSampleSize * 2) >= COVER) o.inSampleSize *= 2
    return BitmapFactory.decodeByteArray(b, 0, b.size, o)?.let(::jpeg)
}
private fun jpeg(src: Bitmap): ByteArray {
    val img = if (src.width > COVER) Bitmap.createScaledBitmap(src, COVER, maxOf(1, src.height * COVER / src.width), true) else src
    return ByteArrayOutputStream().also { img.compress(Bitmap.CompressFormat.JPEG, 82, it) }.toByteArray()
}
/** Cambia cuando se limpian mejor autores y títulos, para repasar otra vez los que ya estaban. */
private const val CLEANED = "2"
private fun pdfMeta(f: File): Meta = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
    PdfiumCore().newDocument(fd).use { doc ->
        val m = doc.getDocumentMeta()
        val cover = doc.openPage(0)?.use { p ->
            val size = p.getPageSize(72)
            val b = Bitmap.createBitmap(COVER, (COVER.toLong() * size.height / maxOf(1, size.width)).toInt().coerceIn(1, 2000), Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
            p.renderPageBitmap(b, 0, 0, b.width, b.height, renderAnnot = true); jpeg(b)
        }
        Meta(m.title.orEmpty(), m.author.orEmpty(), description = m.subject.orEmpty(), cover = cover)
    }
}

/** Texto de las primeras y las últimas páginas, donde suele estar el ISBN. */
fun pdfText(f: File): String = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfiumCore().newDocument(fd).use { doc ->
    val n = doc.getPageCount(); ((0 until minOf(8, n)) + (maxOf(8, n - 2) until n)).joinToString("\n") { i -> doc.openPage(i)?.use { p -> p.openTextPage().use { t -> t.textPageCountChars().let { c -> if (c > 0) t.textPageGetText(0, minOf(c, 8000)) else null } } }.orEmpty() }
} }
/** Cuántas páginas tiene; 0 si no se puede saber. */
fun countPages(f: File, format: String): Int = if (format == "pdf") runCatching { ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfiumCore().newDocument(fd).use { it.getPageCount() } } }.getOrDefault(0) else pagesOf(f, format)

/** Recorre un RAR, 7z, TAR o ZIP. `f` recibe el nombre y cómo leerlo, y devuelve false para parar. */
fun walkArchive(file: File, f: (name: String, read: (java.io.OutputStream) -> Unit) -> Boolean) {
    val a = Archive.readNew()
    try {
        Archive.setCharset(a, "UTF-8".toByteArray())
        Archive.readSupportFilterAll(a); Archive.readSupportFormatAll(a)
        Archive.readOpenFileName(a, file.path.toByteArray(), 1 shl 16)
        check(Archive.readHasEncryptedEntries(a) <= 0) { "El archivo está protegido con contraseña" }
        val buf = ByteBuffer.allocateDirect(1 shl 16); val bytes = ByteArray(1 shl 16)
        while (true) {
            val e = Archive.readNextHeader(a); if (e == 0L) return
            if (ArchiveEntry.isEncrypted(e)) error("El archivo está protegido con contraseña")
            if (ArchiveEntry.filetype(e) != ArchiveEntry.AE_IFREG) continue
            val name = ArchiveEntry.pathnameUtf8(e) ?: ArchiveEntry.pathname(e)?.toString(Charsets.UTF_8) ?: continue
            if (!f(name) { out ->
                    while (true) { buf.clear(); Archive.readData(a, buf); buf.flip(); val n = buf.remaining(); if (n == 0) break; buf.get(bytes, 0, n); out.write(bytes, 0, n) }
                }) return
        }
    } finally { Archive.free(a) }
}
/** RAR, 7z y TAR hay que leerlos en orden: primero se busca cuál es la primera página y después se saca. */
fun archiveCover(f: File): ByteArray? {
    val names = ArrayList<String>(); walkArchive(f) { n, _ -> names += n; true }
    val first = names.filter(::isPicture).minWithOrNull(NATURAL) ?: return null
    val out = ByteArrayOutputStream(); walkArchive(f) { n, read -> if (n == first) { read(out); false } else true }
    return out.toByteArray()
}

class Added(val book: Rec, val duplicate: Boolean)
class Biblioteca(private val c: Context, val db: Base, private val prefs: Ajustes) {
    /** Añade un archivo. El identificador es su SHA-256, así que los duplicados se reconocen solos. Con `link` se lee desde donde está; si no, `f` se copia. */
    fun import(f: File, name: String, link: Boolean, extra: Map<String, JsonElement> = emptyMap()): Added {
        val format = detect(f, name) ?: throw Exception("Formato no reconocido")
        val id = f.sha256(); val old = db.get("books", id); val had = db.file(id) != null
        val keep = { if (link) db.link(id, f) else db.temp().let { t -> f.copyTo(t, true); db.adopt(id, t) } }
        if (old != null && !old.deleted) {
            if (!had) keep()
            if (old.yes("trash")) db.put("books", old.with("trash" to j(false)))
            db.changed("files")
            return Added(db.get("books", id)!!, had)
        }
        val m = readMeta(f, name, format) { if (format == "pdf") pdfMeta(f) else Meta(cover = when (format) { "cbr", "cb7", "cbt" -> archiveCover(f); else -> null }) }
        keep()
        val cover = m.cover?.let { runCatching { thumb(it) }.getOrNull() }
        cover?.let { db.setCover(id, it) }
        val rec = JsonObject(mapOf("id" to j(id), "title" to j(m.title), "author" to j(called(m.author, aliasesOf(db))), "series" to j(m.series), "seriesPos" to j(m.seriesPos), "lang" to j(m.lang), "description" to j(m.description),
            "format" to j(format), "name" to j(name), "size" to j(f.length()), "added" to j(System.currentTimeMillis()), "progress" to j(0), "cols" to j(emptyList()), "hasCover" to j(cover != null), "pages" to j(if ("manga" in extra) 0 else countPages(f, format))) + extra)
        return Added(db.put("books", rec), false)
    }
    /** Un archivo del dispositivo. Se anota antes de abrirlo: si uno dañado cerrara la app, no volvería a intentarse solo. */
    fun importPath(f: File): Added {
        db.remember(f, null)
        return import(f, f.name, prefs.local("linkFiles"), mapOf("folder" to j(f.parentFile?.name ?: ""))).also { db.remember(f, it.book.id) }
    }
    fun nameOf(u: Uri): String = runCatching { c.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: u.lastPathSegment?.substringAfterLast('/') ?: "libro"
    /** Un archivo que entrega otra app. Un ZIP con varios libros los añade todos. */
    fun importUri(u: Uri): List<Added> {
        val name = nameOf(u); val tmp = db.temp(); val dir = File(tmp.path + ".d")
        try {
            (c.contentResolver.openInputStream(u) ?: throw Exception("No se pudo leer $name")).use { i -> tmp.outputStream().use { i.copyTo(it) } }
            val inside = ArrayList<File>()
            if (Regex("\\.(zip|rar|7z)$", RegexOption.IGNORE_CASE).containsMatchIn(name) && !name.endsWith(".fb2.zip", true)) walkArchive(tmp) { n, read ->
                // solo el último trozo del nombre: un archivo trucado no puede escribir en otra carpeta
                if (isBookName(n, true) && !n.contains("__MACOSX")) { val f = File(File(dir, "${inside.size}").apply { mkdirs() }, n.substringAfterLast('/').substringAfterLast('\\')); f.outputStream().use(read); inside += f }
                true
            }
            return if (inside.isEmpty()) listOf(import(tmp, name, false)) else inside.map { import(it, it.name, false) }
        } finally { tmp.delete(); dir.deleteRecursively() }
    }

    /** Autores y títulos que no lo son. Lo que escribió el usuario se respeta, salvo fechas y trozos sueltos. Devuelve cuántos libros arregló. */
    fun cleanNames(stop: () -> Boolean = { false }): Int {
        val here = db.fileIds(); val names = aliasesOf(db); var n = 0
        for (x in db.items()) { if (stop()) return n; if (x.manga != null || x.trash) continue; val b = db.get("books", x.id)?.takeIf { !it.deleted } ?: continue; val format = b.str("format") ?: continue; val own = b.yes("own"); val author = b.str("author") ?: ""; val title = b.str("title") ?: ""
            // lo ya guardado solo se da la vuelta si se ve que está partido: «Ana Ruiz, Homero» son dos personas
            val flip = !own && (people(author, false) != author || author.split(", ").all(::isLone))
            var a = called(people(author, flip), names); val m = if (own || isComic(format) || a.isNotEmpty() && !isNoTitle(title)) null else credible(Meta(title, a), b.str("name") ?: "")
            // si solo había una fecha, quizá el archivo sí dice quién lo escribió: antes se leía peor
            if (a.isEmpty() && author.isNotEmpty() && x.id in here) a = db.file(x.id)?.let { f -> runCatching { readMeta(f, b.str("name") ?: "", format) { if (format == "pdf") pdfMeta(f) else Meta() }.author }.getOrNull() }.orEmpty().let { called(it, names) }
            if (a.isEmpty() && m != null) a = m.author; val t = m?.title?.ifEmpty { null } ?: title
            if (a != author || t != title) { update(x.id, "title" to j(t), "author" to j(a)); n++ }
        }
        return n
    }
    /** Lo que no se sabía de los libros ya añadidos: cuántas páginas tienen y, una vez por cada mejora, autores y títulos que no lo son. Va despacio y en segundo plano. */
    fun review(stop: () -> Boolean) {
        val first = (db.local("fichas") as? kotlinx.serialization.json.JsonPrimitive)?.content != CLEANED; val here = db.fileIds(); val n = if (first) cleanNames(stop) else 0; if (stop()) return
        for (id in db.items().filter { it.manga == null && !it.trash }.map { it.id }) {
            if (stop()) return; val b = db.get("books", id)?.takeIf { !it.deleted } ?: continue; val format = b.str("format") ?: continue
            // sin marca de cambio: cada dispositivo lo cuenta solo, y no debe pisar nada de los otros
            if ("pages" !in b && id in here) db.file(id)?.let { f -> val p = countPages(f, format); db.get("books", id)?.takeIf { !it.deleted }?.let { db.putRaw("books", it.with("pages" to j(p))) } }
        }
        if (first) { db.setLocal("fichas", j(CLEANED)); if (n > 0) android.util.Log.i("Lumbre", "$n fichas arregladas") }
    }
    /** La carátula que trae el propio archivo. */
    fun ownCover(id: String): ByteArray? { val b = db.get("books", id) ?: return null; val f = db.file(id) ?: return null; val format = b.str("format") ?: return null
        return runCatching { readMeta(f, b.str("name") ?: "", format) { if (format == "pdf") pdfMeta(f) else Meta(cover = if (format in setOf("cbr", "cb7", "cbt")) archiveCover(f) else null) }.cover?.let(::thumb) }.getOrNull() }

    fun update(id: String, vararg p: Pair<String, JsonElement>) { db.get("books", id)?.takeIf { !it.deleted }?.let { b ->
        val r = db.put("books", b.with(*p)); val m = r.str("manga"); val url = r.str("chapter")
        if (m != null && url != null && r.yes("done") != b.yes("done")) readIn(db, m, listOf(url), r.yes("done"))
    } }
    /** La posición lleva su propia marca de tiempo: leer no pisa cambios de datos hechos en otro equipo. */
    fun savePosition(id: String, cfi: String?, progress: Double, more: Map<String, JsonElement> = emptyMap()) {
        val b = db.get("books", id)?.takeIf { !it.deleted } ?: return; val now = System.currentTimeMillis()
        db.putRaw("books", JsonObject(b + (if (cfi != null) mapOf("cfi" to j(cfi)) else emptyMap()) + mapOf("progress" to j(progress), "opened" to j(now), "pu" to j(now)) + more))
        val m = b.str("manga"); val url = b.str("chapter"); if (m != null && url != null && progress > .98 && (b.num("progress") ?: 0.0) <= .98) readIn(db, m, listOf(url))
    }
    fun destroy(id: String) = db.batch {
        db.dropFile(id); db.dropCover(id)
        for (a in db.live("annotations")) if (a.str("book") == id) db.tombstone("annotations", a.id)
        db.tombstone("books", id)
    }
}
