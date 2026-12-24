package lumbre.app.lector

import android.content.Context
import android.graphics.*
import android.os.Build
import android.os.ParcelFileDescriptor
import io.legere.pdfiumandroid.PdfDocument
import io.legere.pdfiumandroid.PdfPage
import io.legere.pdfiumandroid.PdfTextPage
import io.legere.pdfiumandroid.PdfiumCore
import io.legere.pdfiumandroid.api.Bookmark
import lumbre.app.datos.BY_NAME
import lumbre.app.datos.walkArchive
import lumbre.nucleo.isPicture
import lumbre.nucleo.readUpTo
import java.io.File
import java.util.zip.ZipFile
import kotlin.math.max
import kotlin.math.roundToInt

/** De dónde salen las páginas de un documento de páginas fijas. Se usa siempre desde un único hilo. Las zonas van de 0 a 1. */
interface Paginas {
    val count: Int
    /** Alto entre ancho. */
    fun ratio(i: Int): Float
    /** Dibuja la zona `r` de una página en `w` × `h` píxeles (o algo menos, si la imagen original no da más). */
    fun render(i: Int, r: RectF, w: Int, h: Int): Bitmap
    fun toc(): List<Toc> = emptyList()
    fun text(i: Int): Texto? = null
    /** Enlace bajo un punto: página («#3») o dirección. */
    fun link(i: Int, x: Float, y: Float): String? = null
    fun close()

    // ---- Solo si las páginas llegan poco a poco (Enlinea.kt); esto va por el hilo principal ----

    /** ¿Está ya? Si no, `ratio` es una suposición. */
    fun known(i: Int) = true
    /** Espera a tenerla, o lanza por qué no se puede. */
    suspend fun need(i: Int) {}
    /** Por dónde va la lectura. */
    fun near(i: Int, two: Boolean) {}
    /** Tras un fallo, espera a que valga la pena volver a intentarlo. */
    suspend fun wait(i: Int) { kotlinx.coroutines.awaitCancellation() }
    fun again(i: Int) {}
    /** Cambia con cada página que llega; null si están todas. */
    val arrived: kotlinx.coroutines.flow.StateFlow<Int>? get() = null
    fun why(e: Throwable) = if (e is OutOfMemoryError) "Esta página es demasiado grande para la memoria del dispositivo." else "No se pudo mostrar esta página: puede estar dañada."
    /** Abrir la página en su web. */
    val web: (() -> Unit)? get() = null
}
/** El texto de una página y dónde está cada letra. */
interface Texto {
    val s: String
    fun at(x: Float, y: Float): Int?
    fun rects(start: Int, end: Int): List<RectF>
}
fun cfiOf(page: Int) = "epubcfi(/6/${(page + 1) * 2})"
/** Página a la que apunta una posición guardada en cualquier dispositivo. */
fun pageOf(cfi: String?): Int? = cfi?.let { Regex("^epubcfi\\(/6/(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull()?.let { n -> n / 2 - 1 } }

class Pdf(file: File) : Paginas {
    private val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val doc: PdfDocument = try { PdfiumCore().newDocument(fd) } catch (e: Exception) { fd.close(); throw Exception(if (e.message?.contains("password", true) == true || e.javaClass.simpleName.contains("Password")) "El PDF está protegido con contraseña" else "El PDF está dañado", e) }
    override val count = doc.getPageCount()
    private val ratios = arrayOfNulls<Float>(count)
    // solo una página abierta: pdfium guarda en memoria todo lo que contiene
    private var at = -1; private var page: PdfPage? = null; private var texts: PdfTextPage? = null
    private fun page(i: Int): PdfPage {
        if (at != i) { shut(); page = doc.openPage(i) ?: throw Exception("No se pudo abrir la página ${i + 1}"); at = i }
        return page!!
    }
    private fun shut() { texts?.close(); texts = null; page?.close(); page = null; at = -1 }
    override fun ratio(i: Int): Float = ratios[i] ?: (if (i == at) shape(page!!) else doc.openPage(i)?.use(::shape) ?: 1.414f).also { ratios[i] = it }
    private fun shape(p: PdfPage): Float = p.getPageSize(72).let { if (it.width > 0) it.height.toFloat() / it.width else 1.414f }
    override fun render(i: Int, r: RectF, w: Int, h: Int): Bitmap {
        val fw = (w / r.width()).roundToInt(); val fh = (h / r.height()).roundToInt()
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b -> b.eraseColor(Color.WHITE); page(i).renderPageBitmap(b, -(r.left * fw).roundToInt(), -(r.top * fh).roundToInt(), fw, fh, renderAnnot = true) }
    }
    private fun toc(l: List<Bookmark>): List<Toc> = l.map { Toc(it.title?.trim()?.ifEmpty { null } ?: "Sin título", "#${it.pageIdx}", toc(it.children)) }
    override fun toc() = toc(doc.getTableOfContents())
    private val gw = 10000
    override fun text(i: Int): Texto? {
        val p = page(i); val gh = (gw * ratio(i)).roundToInt(); val t = texts ?: p.openTextPage().also { texts = it }; val n = t.textPageCountChars(); if (n <= 0) return null
        val all = t.textPageGetText(0, n) ?: return null
        return object : Texto {
            override val s = all
            private fun live() = page(i).let { q -> q to (texts ?: q.openTextPage().also { texts = it }) }
            override fun at(x: Float, y: Float): Int? { val (q, u) = live(); val d = q.mapDeviceCoordsToPage(0, 0, gw, gh, 0, (x * gw).toInt(), (y * gh).toInt()); return u.textPageGetCharIndexAtPos(d.x.toDouble(), d.y.toDouble(), 12.0, 12.0).takeIf { it in all.indices } }
            override fun rects(start: Int, end: Int): List<RectF> { if (end <= start) return emptyList(); val (q, u) = live(); return u.textPageGetRectsForRanges(intArrayOf(start, end - start)).orEmpty().map { val r = q.mapRectToDevice(0, 0, gw, gh, 0, it.rect); r.sort(); RectF(r.left / gw.toFloat(), r.top / gh.toFloat(), r.right / gw.toFloat(), r.bottom / gh.toFloat()) } }
        }
    }
    override fun link(i: Int, x: Float, y: Float): String? {
        val p = page(i); val gh = (gw * ratio(i)).roundToInt()
        return p.getPageLinks().firstOrNull { val r = p.mapRectToDevice(0, 0, gw, gh, 0, it.bounds); r.sort(); r.contains((x * gw).toInt(), (y * gh).toInt()) }?.let { k -> k.uri?.ifEmpty { null } ?: k.destPageIdx?.let { "#$it" } }
    }
    override fun close() { shut(); doc.close(); fd.close() }
}

/** Páginas que son imágenes. */
abstract class Fotos : Paginas {
    protected abstract fun open(i: Int): java.io.InputStream
    private val sizes = HashMap<Int, Point>()
    private var at = -1; private var bytes = ByteArray(0); private var regions: BitmapRegionDecoder? = null
    private fun load(i: Int) { if (at != i) { regions?.recycle(); regions = null; at = -1; bytes = open(i).use { it.readUpTo(80 shl 20) }; at = i } }
    /** Olvida lo que se sabía de una página, porque va a cambiar. */
    protected fun forget(i: Int) { sizes.remove(i); if (at == i) { regions?.recycle(); regions = null; at = -1 } }
    fun size(i: Int): Point = sizes[i] ?: run { val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; open(i).buffered().use { BitmapFactory.decodeStream(it, null, o) }; Point(max(1, o.outWidth), max(1, o.outHeight)).also { sizes[i] = it } }
    override fun ratio(i: Int) = size(i).let { it.y.toFloat() / it.x }
    override fun render(i: Int, r: RectF, w: Int, h: Int): Bitmap {
        load(i); val s = size(i); val o = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.HARDWARE; inSampleSize = 1 }
        while (s.x * r.width() / (o.inSampleSize * 2) >= w) o.inSampleSize *= 2
        if (r.left > 0 || r.top > 0 || r.right < 1 || r.bottom < 1) {
            val d = regions ?: runCatching { @Suppress("DEPRECATION") if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(bytes, 0, bytes.size) else BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false) }.getOrNull().also { regions = it }
            val z = Rect((r.left * s.x).toInt(), (r.top * s.y).toInt(), (r.right * s.x).roundToInt().coerceAtMost(s.x), (r.bottom * s.y).roundToInt().coerceAtMost(s.y))
            d?.decodeRegion(z, o)?.let { return it }
            o.inPreferredConfig = Bitmap.Config.ARGB_8888 // formatos que Android solo sabe leer enteros
            val all = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o) ?: return broken(i, w, h); val k = all.width / s.x.toFloat()
            return Bitmap.createBitmap(all, (z.left * k).toInt(), (z.top * k).toInt(), max(1, (z.width() * k).toInt()).coerceAtMost(all.width - (z.left * k).toInt()), max(1, (z.height() * k).toInt()).coerceAtMost(all.height - (z.top * k).toInt()))
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o) ?: broken(i, w, h)
    }
    /** Una imagen dañada no debe impedir leer las demás. */
    protected open fun broken(i: Int, w: Int, h: Int): Bitmap = Bitmap.createBitmap(max(1, w), max(1, h), Bitmap.Config.ARGB_8888).also { b -> Canvas(b).run { drawColor(Color.DKGRAY); drawText("Página dañada", w / 2f, h / 2f, Paint().apply { color = Color.WHITE; textSize = w / 16f; textAlign = Paint.Align.CENTER }) } }
    override fun close() { regions?.recycle(); regions = null }
}

/** CBZ se lee directo del archivo; RAR, 7z y TAR se extraen a la caché, porque ir página a página obligaría a descomprimirlo todo cada vez. */
class Comic(c: Context, id: String, file: File, format: String) : Fotos() {
    private val zip = if (format == "cbz") ZipFile(file) else null
    private val names: List<String>; private val dir = File(c.cacheDir, "comic/${lumbre.nucleo.safeName(id)}")
    init {
        if (zip != null) names = zip.entries().asSequence().filter { !it.isDirectory && isPicture(it.name) }.map { it.name }.toList().sortedWith(BY_NAME)
        else {
            val done = File(dir, "lista")
            if (!done.exists()) {
                // se guardan los tres últimos
                dir.parentFile?.listFiles()?.sortedByDescending { it.lastModified() }?.drop(2)?.forEach { it.deleteRecursively() }
                dir.deleteRecursively(); dir.mkdirs(); val list = ArrayList<String>()
                walkArchive(file) { n, read -> if (isPicture(n)) { File(dir, "${list.size}").outputStream().use(read); list += n }; true }
                done.writeText(list.withIndex().sortedWith(compareBy(BY_NAME) { it.value }).joinToString("\n") { "${it.index}" })
            }
            dir.setLastModified(System.currentTimeMillis()); names = done.readLines().filter { it.isNotEmpty() }
        }
        check(names.isNotEmpty()) { "No hay imágenes en este archivo" }
    }
    override val count = names.size
    override fun open(i: Int) = zip?.let { it.getInputStream(it.getEntry(names[i])) } ?: File(dir, names[i]).inputStream()
    override fun close() { super.close(); zip?.close() }
}

/** Zona con contenido de una página, para recortar los márgenes. Mira una miniatura. */
fun trim(p: Paginas, i: Int): RectF {
    val w = 160; val h = (w * p.ratio(i)).roundToInt().coerceIn(20, 1000); val b = p.render(i, RectF(0f, 0f, 1f, 1f), w, h).let { if (Build.VERSION.SDK_INT >= 26 && it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it }
    val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
    fun lum(c: Int) = (Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)) / 10
    val back = lum(px[0]); var l = b.width; var t = b.height; var r = 0; var m = 0
    for (y in 0 until b.height) for (x in 0 until b.width) if (kotlin.math.abs(lum(px[y * b.width + x]) - back) > 40) { l = minOf(l, x); r = max(r, x + 1); t = minOf(t, y); m = max(m, y + 1) }
    if (r <= l || m <= t) return RectF(0f, 0f, 1f, 1f)
    val gap = 3
    return RectF(max(0, l - gap) / b.width.toFloat(), max(0, t - gap) / b.height.toFloat(), minOf(b.width, r + gap) / b.width.toFloat(), minOf(b.height, m + gap) / b.height.toFloat())
}
/** Busca `q` sin distinguir mayúsculas ni espacios; devuelve [inicio, fin). `hint`: posición donde debería estar. */
fun locate(s: String, q: String, hint: Int = -1): IntRange? {
    val want = q.filterNot(Char::isWhitespace).lowercase(); if (want.isEmpty()) return null
    val at = IntArray(s.length); val low = StringBuilder(); for ((i, c) in s.withIndex()) if (!c.isWhitespace()) { at[low.length] = i; low.append(c.lowercaseChar()) }
    if (hint >= 0) { val k = at.copyOf(low.length).indexOfFirst { it >= hint }; if (k >= 0 && low.startsWith(want, k)) return at[k]..at[k + want.length - 1] }
    val k = low.indexOf(want); return if (k < 0) null else at[k]..at[k + want.length - 1]
}
