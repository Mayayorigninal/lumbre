package lumbre.nucleo

import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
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
// ---- Números y nombres de capítulo ----

/** Las fuentes dan el número con precisión simple: 10.1 puede llegar como 10.100000381. Null si la fuente no lo sabe. */
fun numberOf(c: Rec): Double? = c.num("number")?.takeIf { it >= 0 && it.isFinite() }?.let { floor(it * 1000 + 0.5) / 1000 }
internal fun plain(s: String?) = Normalizer.normalize(s ?: "", Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "").lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "")
