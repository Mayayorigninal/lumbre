package lumbre.app.manga

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.*
import lumbre.nucleo.*

/** Un manga encontrado en otra fuente. `lang`: ¿está en el mismo idioma?; null si no se sabe. */
class Vez(val source: Rec, val m: Rec, val d: Rec, val j: Juicio, val lang: Boolean?) {
    val chapters = d.objs("chapters"); val s = spread(chapters); val sure get() = j.sure
    /** Se puede marcar para pasar sin preguntar: seguro, en el mismo idioma y sin perder capítulos. */
    fun safe(was: Spread) = sure && lang != false && !s.odd && !was.odd && (s.top ?: 0.0) >= (was.top ?: 0.0) && s.gaps <= was.gaps
}
/** Primero tu idioma, luego lo seguro y, de eso, lo que va más avanzado. */
val BETTER: Comparator<Vez> = compareBy<Vez> { it.lang == false }.thenBy { it.j.rank }.thenBy(BEST) { it.s }

/** Lo que se busca, y lo que se va averiguando de ello una sola vez para todas las fuentes. */
class Busca(private val mg: Manga, val m: Rec, val lang: String?) {
    val names = namesOf(m).ifEmpty { listOf("") }
    private val one = Mutex(); private var others: List<String>? = null; private var print: Pair<Long?, Boolean> = null to false
    /** Sus nombres en AniList. Solo se piden si con los de su fuente no aparece. */
    suspend fun others(): List<String> = one.withLock { others ?: mg.otherNames(m, names).also { others = it } }
    suspend fun cover(): Long? = one.withLock { if (!print.second) print = mg.coverPrint(m.str("cover")) to true; print.first }
}
/** La web pidió esperar hace un momento: no se le pregunta. */
class Descansa : Exception("La web pide esperar un rato")

/** Busca un manga en una fuente. Null: no está. Pregunta lo menos posible: para en cuanto aparece. */
suspend fun Manga.findIn(source: Rec, b: Busca, few: Boolean = false): Vez? {
    val m = b.m; val sid = source.str("id")!!; val no = m.strs("nosame").toHashSet() + m.id; val found = LinkedHashMap<String, Rec>(); var blind = emptyList<Rec>(); val asked = HashSet<String>(); var names = b.names
    suspend fun look(q: String) {
        if (!asked.add(q.lowercase())) return
        val l = runInterruptible(Dispatchers.IO) { motor.call("browse", JsonObject(mapOf("source" to source["id"]!!, "type" to j("search"), "page" to j(1), "query" to j(q), "filters" to JsonArray(emptyList())))) }.jsonObject.objs("items").filter { it.str("url") != null && mangaId(sid, it.str("url")!!) !in no }
        if (asked.size == 1 && l.size <= 3) blind = l.take(1); for (x in l) found.putIfAbsent(x.str("url")!!, x)
    }
    fun hit() = found.values.any { firstLook(names, it).first <= Parecido.INSIDE.ordinal }
    for (q in questions(names).take(if (few) 3 else 4)) { look(q); if (hit()) break }
    if (!hit()) { val more = b.others(); val was = names.mapTo(HashSet(), ::bareTitle); names = (names + more).distinctBy(::bareTitle)
        for (q in more.filter { bareTitle(it) !in was }.sortedByDescending { t -> t.all { it.code < 0x250 } }.take(2)) { look(q); if (hit()) break } }
    // si nada se parece pero la web respondió con muy poco, quizá lo tenga con otro nombre: su ficha lo dirá
    val list = found.values.map { it to firstLook(names, it) }.filter { it.second.first != Parecido.NO.ordinal }.sortedWith(compareBy({ it.second.first }, { -it.second.second })).take(2).map { it.first }.ifEmpty { blind }
    var best: Vez? = null
    for (x in list) {
        val to = x.with("source" to source["id"]!!, "sourceName" to j(source.str("name")), "id" to j(mangaId(sid, x.str("url")!!)))
        val d = runInterruptible(Dispatchers.IO) { lista.details(to) }; if (d.objs("chapters").isEmpty()) continue
        val full = JsonObject(to + d + listOfNotNull(if (d.str("title").isNullOrEmpty()) "title" to to["title"]!! else null, if (d.str("cover").isNullOrEmpty()) to["cover"]?.let { "cover" to it } else null))
        var v = judge(names, m, full); if (!v.sure && v.rank <= 3) b.cover()?.let { c -> v = judge(names, m, full, sameCover(c, coverPrint(full.str("cover")))) }
        if (v.keep && (best == null || v.rank < best.j.rank)) best = Vez(source, full.without("chapters"), d, v, sameLang(b.lang, source.str("lang")) ?: if (b.lang != null && b.lang == source.str("lang")) true else null)
        if (v.sure) break
    }
    return best
}
/** Pregunta a varias fuentes, cinco a la vez. `on` recibe cada respuesta según llega. */
suspend fun Manga.findAll(b: Busca, sources: List<Rec>, few: Boolean = false, on: (Rec, Result<Vez?>) -> Unit) = coroutineScope {
    val five = Semaphore(5)
    for (x in sources) launch { val r = five.withPermit { if (resting(x.str("id"))) Result.failure(Descansa()) else try { Result.success(withTimeout(75_000) { findIn(x, b, few) }) } catch (e: TimeoutCancellationException) { Result.failure(e) } catch (e: CancellationException) { throw e } catch (e: Exception) { rest(x.str("id"), e); Result.failure(e) } }; withContext(Dispatchers.Main) { on(x, r) } }
}
/** Huella de una portada, para ver si dos son la misma. */
suspend fun Manga.coverPrint(ref: String?): Long? = try { ref?.ifEmpty { null }?.let { image(it) }?.let { f -> withContext(Dispatchers.IO) {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.path, o); o.inJustDecodeBounds = false; o.inSampleSize = 1; while (o.outWidth / o.inSampleSize > 160) o.inSampleSize *= 2
    BitmapFactory.decodeFile(f.path, o)?.let { p -> val s = Bitmap.createScaledBitmap(p, 9, 8, true); val px = IntArray(72); s.getPixels(px, 0, 9, 0, 0, 9, 8); coverPrint(IntArray(72) { i -> px[i].let { (it shr 16 and 255) * 3 + (it shr 8 and 255) * 6 + (it and 255) } }) }
} } } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
