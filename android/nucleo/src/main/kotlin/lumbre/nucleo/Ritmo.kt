package lumbre.nucleo

import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

// Cada cuánto sale un manga y cuándo conviene volver a mirar. Igual que app/js/manga/schedule.js; idea de ReleaseSchedule de Mihon (Apache-2.0).
const val HOUR = 3600000L
const val DAY = 86400000L
private val ENDED = Regex("^(Terminado|Publicación terminada|Cancelado|Abandonado)$")
private val ES = Locale.forLanguageTag("es")

private fun dayOf(t: Long, z: ZoneId): LocalDate = Instant.ofEpochMilli(t).atZone(z).toLocalDate()
fun startOf(t: Long, z: ZoneId = ZoneId.systemDefault()): Long = dayOf(t, z).atStartOfDay(z).toInstant().toEpochMilli()
private fun days(a: Long, b: Long, z: ZoneId) = ChronoUnit.DAYS.between(dayOf(a, z), dayOf(b, z)).toInt()

/** Momentos en ms y plazos en días. `every` es la mediana; 0 si no hay fechas suficientes. */
class Forecast(val last: Long?, val ended: Boolean, val every: Int = 0, val average: Double = 0.0, val late: Int = 0, val paused: Boolean = false, val next: Long? = null)

fun forecast(m: Rec, now: Long = System.currentTimeMillis(), z: ZoneId = ZoneId.systemDefault()): Forecast {
    val chapters = m.objs("chapters"); val total = if ("count" in m) m.long("count").toInt() else chapters.size // un resumen solo lleva las últimas fechas
    // hay fuentes que fechan capítulos en el futuro
    val dates = chapters.map { it.long("date") }.filter { it > 0 && it <= now + DAY }.map { startOf(it, z) }.distinct().sortedDescending()
    val last = dates.firstOrNull(); val ended = ENDED.matches(m.str("status") ?: "")
    val recent = dates.take(if (total <= 8) 4 else 11)
    if (recent.size < 3) return Forecast(last, ended)
    val gaps = recent.zipWithNext { a, b -> days(b, a, z) }.sorted()
    val every = gaps[(gaps.size - 1) shr 1].coerceIn(1, 90)
    val usual = gaps.filter { it <= every * 4 }
    val average = floor(usual.sum().toDouble() / usual.size * 10 + 0.5) / 10
    val late = minOf(every / 2, maxOf(0, usual.last() - every))
    val paused = days(last!!, now, z) > every * 4
    return Forecast(last, ended, every, average, late, paused, if (paused || ended) null else dayOf(last, z).plusDays(every.toLong()).atStartOfDay(z).toInstant().toEpochMilli())
}
/** ¿Toca mirar ya? `checked`: última vez que se miró, o 0. */
fun due(f: Forecast, checked: Long, now: Long = System.currentTimeMillis(), daily: Boolean = false, z: ZoneId = ZoneId.systemDefault()): Boolean {
    val since = now - checked
    if (daily) return startOf(now, z) > checked
    if (f.next != null && now >= f.next - DAY) return since >= 6 * HOUR
    if (f.ended) return since >= 28 * DAY
    if (f.paused) return since >= f.every.coerceIn(7, 28) * DAY
    if (f.every == 0) return since >= DAY
    return since >= 7 * DAY
}
fun dayName(d: Long, now: Long = System.currentTimeMillis(), z: ZoneId = ZoneId.systemDefault()): String = when (days(now, d, z)) {
    0 -> "hoy"; 1 -> "mañana"; -1 -> "ayer"
    else -> DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM", ES).format(dayOf(d, z))
}
fun describe(f: Forecast, now: Long = System.currentTimeMillis(), z: ZoneId = ZoneId.systemDefault()): String {
    if (f.ended) return "Publicación cerrada: no se esperan más capítulos"
    if (f.every == 0) return "Aún no hay fechas suficientes para prever el próximo capítulo"
    val short = { t: Long -> DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM", ES).format(dayOf(t, z)) }
    if (f.paused) return "Antes salía cada ${f.every} días; en pausa desde el ${short(f.last!!)}"
    val rate = if (f.every == 1) "Sale un capítulo casi a diario" else "Sale un capítulo cada ${f.every} días"
    val avg = if (abs(f.average - f.every) >= 0.5) " (media: ${"%.1f".format(ES, f.average).removeSuffix(",0")})" else ""
    return "$rate$avg · ${if (f.next!! < startOf(now, z)) "se esperaba" else "próximo:"} ${dayName(f.next, now, z)}"
}

// ---- Emparejar capítulos (app/js/manga/migrate.js) ----

/** Las fuentes dan el número con precisión simple: 10.1 puede llegar como 10.100000381. Null si la fuente no lo sabe. */
fun numberOf(c: Rec): Double? = c.num("number")?.takeIf { it >= 0 && it.isFinite() }?.let { floor(it * 1000 + 0.5) / 1000 }
internal fun plain(s: String?) = Normalizer.normalize(s ?: "", Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "").lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "")

class Match(val read: List<String>, val kept: Int, val total: Int, val urlOf: (String) -> String?)
/** Qué se conserva al pasar de unos capítulos a otros: por número y, si no hay, por nombre. */
fun match(old: Rec, chapters: List<Rec>, books: List<Rec> = emptyList()): Match {
    val done = LinkedHashSet(old.strs("read"))
    for (b in books) if (b.str("manga") == old.id && (b.yes("done") || (b.num("progress") ?: 0.0) > 0.98)) b.str("chapter")?.let(done::add)
    val byNumber = HashMap<Double, String>(); val byName = HashMap<String, String>()
    for (c in chapters) { val u = c.str("url") ?: continue; numberOf(c)?.let { byNumber.putIfAbsent(it, u) }; byName.putIfAbsent(plain(c.str("name")), u) }
    val was = old.objs("chapters").associateBy { it.str("url") }
    val urlOf = { url: String -> was[url]?.let { c -> val n = numberOf(c); if (n != null) byNumber[n] else byName[plain(c.str("name"))] } }
    val mine = done.filter { it in was }; val numbers = mine.mapNotNullTo(HashSet()) { numberOf(was.getValue(it)) }
    // hasta donde se leyó sin saltos: cubre capítulos que la fuente nueva parte de otra manera (10.1, 10.2…)
    var top = -1.0
    for (n in was.values.mapNotNull(::numberOf).sorted()) { if (n !in numbers) break; top = n }
    val read = mine.mapNotNullTo(LinkedHashSet(), urlOf)
    for (c in chapters) numberOf(c)?.let { if (it in numbers || it <= top) c.str("url")?.let(read::add) }
    return Match(read.toList(), mine.count { urlOf(it) != null }, mine.size, urlOf)
}
