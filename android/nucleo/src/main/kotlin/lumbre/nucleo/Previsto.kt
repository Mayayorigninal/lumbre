package lumbre.nucleo

import kotlinx.serialization.json.JsonObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs

// Cuándo se espera el próximo capítulo. Con las webs de manga nadie acierta mucho: en 91 mangas y 877 capítulos de verdad, la mediana de siempre,
// las reglas de Mihon y esto acertaron el día exacto entre un 17 y un 20 %. Lo que sí se sabe es de cuáles fiarse: mirando cómo se habrían
// acertado los suyos anteriores. Por eso cada manga usa el cálculo que mejor le ha ido y se enseña un día, un margen o solo cada cuánto sale.

private val ES = Locale.forLanguageTag("es")
/** SAID: lo ha dicho el usuario. TOLD: lo anuncia la fuente. DAY: regular, se da un día. SPAN: se da un margen. LOOSE: irregular, solo cada cuánto. */
enum class Seguro { SAID, TOLD, DAY, SPAN, LOOSE }
/** Momentos en ms, plazos en días. `from` y `to`: entre cuándo se espera. `late`: cuándo tocaba, si ya pasó. `back`: cuándo acabaron otras veces los parones. `dates`: los siguientes, solo si se da un día. */
class Previsto(val last: Long?, val ended: Boolean = false, val paused: Boolean = false, val off: Boolean = false, val every: Int = 0, val trust: Seguro? = null, val from: Long? = null, val to: Long? = null, val late: Long? = null, val back: Long? = null, val low: Int = 0, val high: Int = 0, val dates: List<Long> = emptyList()) {
    /** Un día concreto, para el calendario. */
    val day get() = from?.takeIf { trust != null && trust <= Seguro.DAY }
}

private fun gaps(h: List<Int>) = h.zipWithNext { a, b -> a - b }
private fun List<Int>.mid() = sorted()[(size - 1) / 2]
private fun wd(d: Int) = Math.floorMod(d + 3, 7) // 0, lunes
private fun day(d: Int) = LocalDate.ofEpochDay(d.toLong())
private typealias Regla = (List<Int>) -> Int?

/** La mediana de siempre (`forecast`). `h`: días de salida, del más nuevo al más viejo. */
private val median: Regla = { h -> if (h.size < 4) null else h[0] + gaps(h.take(11)).mid().coerceIn(1, 90) }
private val recent: Regla = { h -> if (h.size < 4) null else h[0] + gaps(h.take(6)).mid() }
private val usual: Regla = { h -> if (h.size < 4) null else h[0] + gaps(h.take(13)).groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key }
private val weekly: Regla = { h -> if (h.size < 4) null else h.take(6).let { l -> l.groupingBy(::wd).eachCount().maxByOrNull { it.value }!!.takeIf { it.value * 5 >= l.size * 3 }?.key }?.let { k -> val t = h[0] + gaps(h.take(8)).mid(); (t - 3..t + 3).firstOrNull { wd(it) == k && it > h[0] } } }
/** Un ritmo que se repite cada `p` capítulos: «tres semanas sí y una no» es 7, 7, 14. */
private fun cycle(p: Int): Regla = { h -> if (h.size < p * 2 + 1) null else h[0] + (h[p - 1] - h[p]) }

// Reglas de calendario: adaptadas de ReleasePattern y ReleaseSchedule de Mihon (Apache 2.0).
private interface Pauta { fun after(d: Int): Int; fun before(d: Int): Int
    /** El día previsto al que sustituye uno que salió en `d`. */
    fun near(d: Int): Int { val a = before(d + 1); val b = after(d - 1); return if (d - a <= b - d) a else b } }
private class Every(val n: Int, val on: Int) : Pauta { override fun after(d: Int) = d + n - Math.floorMod(d - on, n); override fun before(d: Int) = d - (Math.floorMod(d - on - 1, n) + 1) }
private class Weekdays(val w: Set<Int>) : Pauta { override fun after(d: Int): Int { var x = d + 1; while (wd(x) !in w) x++; return x }; override fun before(d: Int): Int { var x = d - 1; while (wd(x) !in w) x--; return x }; override fun near(d: Int) = d }
private class Lote(val every: Int, val on: Int, val size: Int) : Pauta {
    override fun after(d: Int): Int { val k = Math.floorMod(d - on, every); return d + if (k + 1 < size) 1 else every - k }
    override fun before(d: Int): Int { val y = d - 1; return y - maxOf(0, Math.floorMod(y - on, every) - size + 1) } }
private class Monthly(val days: (LocalDate) -> List<Int>) : Pauta {
    private fun walk(d: Int, step: Long) = generateSequence(day(d).withDayOfMonth(1)) { it.plusMonths(step) }.flatMap { m -> days(m).sorted().let { if (step < 0) it.asReversed() else it } }
    override fun after(d: Int) = walk(d, 1).first { it > d }; override fun before(d: Int) = walk(d, -1).first { it < d } }
private fun onDays(l: Set<Int>) = Monthly { m -> l.map { m.withDayOfMonth(minOf(it, m.lengthOfMonth())).toEpochDay().toInt() }.distinct() }
private fun pattern(l: List<Int>, all: List<Int>, mid: Int): Pauta? {
    if (l.size < 4) return null
    val runs = ArrayList<MutableList<Int>>(); for (d in all.take(40).asReversed()) if (runs.isNotEmpty() && d - runs.last().last() <= 2) runs.last() += d else runs += mutableListOf(d)
    val r = runs.takeLast(6); if (r.size >= 3 && r.count { it.size > 1 } * 2 >= r.size) { val g = r.zipWithNext { a, b -> b[0] - a[0] }; val e = g.mid(); val n = r.map { it.last() - it[0] + 1 }.mid(); if (e >= n * 2 && g.none { abs(it - e) > e / 4 }) return Lote(e, r.last()[0], n) }
    val dom = l.map { day(it).dayOfMonth }
    if (mid in 26..35) {
        if (dom.max() - dom.min() <= 3) return onDays(setOf(dom.mid())); if (dom.min() >= 28) return onDays(setOf(31))
        val most = { x: List<Int> -> x.groupingBy { it }.eachCount().maxByOrNull { it.value }!!.takeIf { it.value >= x.size * .8 }?.key }; val k = most(l.map(::wd)) ?: return null; val w = most(dom.map { (it - 1) / 7 + 1 })
        return if (w != null && w < 5) Monthly { m -> val f = m.toEpochDay().toInt(); listOf(f + Math.floorMod(k - wd(f), 7) + (w - 1) * 7) } else if (l.count { day(it).let { d -> d.dayOfMonth + 7 > d.lengthOfMonth() } } >= l.size * .8) Monthly { m -> val e = m.toEpochDay().toInt() + m.lengthOfMonth() - 1; listOf(e - Math.floorMod(wd(e) - k, 7)) } else null
    }
    if (mid in 12..18) { val s = dom.sorted(); val cut = (1 until s.size).maxByOrNull { s[it] - s[it - 1] }!!; val h = listOf(s.take(cut), s.drop(cut)); return if (h.any { it.size < 2 || it.last() - it[0] > 3 }) null else onDays(h.map { it.mid() }.toSet()) }
    val w = LinkedHashSet<Int>(); var n = 0; for ((k, c) in l.groupingBy(::wd).eachCount().entries.sortedByDescending { it.value }) { if (n >= l.size * .8) break; w += k; n += c }
    return if (w.size !in 2..3 || n < l.size * .8 || mid > 7 / w.size + 1) null else Weekdays(w)
}
private val patterns: Regla = { h -> if (h.size < 4) null else {
    val l = h.take(10); val mid = gaps(l).mid(); val p = pattern(l, h, mid) ?: mid.coerceIn(1, 28).let { n -> val q = l.take(5); val off = { a: Int, b: Int -> Math.floorMod(b - a, n).let { minOf(it, n - it) } }; val best = q.minByOrNull { c -> q.sumOf { off(c, it) } }!!; Every(n, if (q.count { off(best, it) == 0 } * 5 >= q.size * 3) best else q[0]) }
    var x = p.after(p.near(h[0])); while (x <= h[0]) x = p.after(x); x } }

private val RULES: List<Regla> = listOf(patterns, median, weekly, usual, recent, cycle(2), cycle(3), cycle(4))
/** El cálculo que mejor habría acertado los capítulos anteriores de este manga. */
private fun bestRule(h: List<Int>): Regla? = RULES.withIndex().filter { it.value(h) != null }.minByOrNull { (i, f) ->
    var sum = 0.0; var weight = 0.0; var v = 1.0
    for (k in 1 until minOf(11, h.size - 3)) { v *= .9; val e = f(h.drop(k))?.let { minOf(7, abs(it - h[k - 1])) } ?: 7; sum += v * (e + if (e > 0) 2 else 0); weight += v }
    (sum + 4) / (weight + 1) + i * .02
}?.value
/** Cuántas veces de cada una se habría acertado, con un día de margen. null: pocas para saberlo. */
private fun record(h: List<Int>): Double? { val l = (1 until minOf(9, h.size - 3)).map { k -> abs((median(h.drop(k)) ?: 0) - h[k - 1]) <= 1 }; return if (l.size < 4) null else l.count { it }.toDouble() / l.size }

private val OVER = setOf("Terminado", "Cancelado", "Abandonado")
/** Lo que corrige el usuario va en `pace`: { off: true }, { w: [1..7] }, { d: [1..31] } o { n: días }. */
fun foresee(m: Rec, now: Long = System.currentTimeMillis(), z: ZoneId = ZoneId.systemDefault()): Previsto {
    val toDay = { t: Long -> Instant.ofEpochMilli(t).atZone(z).toLocalDate().toEpochDay().toInt() }; val toMs = { d: Int -> day(d).atStartOfDay(z).toInstant().toEpochMilli() }; val today = toDay(now)
    val far = now + 60 * DAY; val given = m.objs("chapters").filter { it.long("date") in 1..far }; val times = if ("count" in m) given.map { it.long("date") } else releases(given)
    val told = times.map(toDay).filter { it > today + 1 }.distinct().sorted(); var h = times.map(toDay).filter { it <= today + 1 }.distinct().sortedDescending()
    // sin fechas en la fuente, sirve cuándo los vio Lumbre
    if (h.size < 4) m.objs("news").map { it.long("t") }.filter { it > 0 }.map(toDay).distinct().sortedDescending().let { if (it.size > h.size) h = it }
    val last = h.firstOrNull(); val lastMs = last?.let(toMs); val pace = m["pace"] as? JsonObject; val list = { first: Int, next: (Int) -> Int -> generateSequence(first, next).takeWhile { it <= today + 62 }.take(14).toList() }
    if (pace != null && pace.yes("off")) return Previsto(lastMs, paused = true, off = true)
    val fixed: Pauta? = pace?.let { p -> (p["w"] as? kotlinx.serialization.json.JsonArray)?.let { l -> l.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()?.minus(1)?.takeIf { d -> d in 0..6 } }.toSet() }?.takeIf { it.isNotEmpty() }?.let(::Weekdays)
        ?: (p["d"] as? kotlinx.serialization.json.JsonArray)?.let { l -> l.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()?.takeIf { d -> d in 1..31 } }.toSet() }?.takeIf { it.isNotEmpty() }?.let(::onDays)
        ?: p.long("n").toInt().takeIf { it in 1..365 }?.let { Every(it, last ?: today) } }
    if (fixed != null) { val from = maxOf(last ?: (today - 1), today - 1); val next = fixed.after(from); val due = last?.let { fixed.after(fixed.near(it)) }?.takeIf { it in (last + 1) until today }
        return Previsto(lastMs, every = pace.long("n").toInt(), trust = Seguro.SAID, from = toMs(next), to = toMs(next), late = due?.let(toMs), dates = list(next, fixed::after).map(toMs)) }
    if (told.isNotEmpty()) return Previsto(lastMs, trust = Seguro.TOLD, from = toMs(told[0]), to = toMs(told[0]), dates = told.map(toMs))
    if (m.str("status") in OVER) return Previsto(lastMs, ended = true)
    // «Publicación terminada» es la obra: la traducción puede seguir
    val closing = m.str("status") == "Publicación terminada"
    if (last == null || h.size < 4) return Previsto(lastMs, ended = closing && (last == null || today - last > 60))
    val g = gaps(h.take(13)).sorted(); val every = gaps(h.take(11)).mid().coerceIn(1, 90); val low = g[((g.size - 1) * .1).toInt()]; val high = g[-Math.floorDiv(-9 * (g.size - 1), 10)]
    if (today - last > maxOf(every * 4, high)) { val stops = gaps(h).filter { it > every * 4 }; return Previsto(lastMs, ended = closing, paused = !closing, every = every, back = stops.takeIf { it.isNotEmpty() }?.let { last + it.mid() }?.takeIf { it >= today }?.let(toMs)) }
    val ok = record(h); val trust = if (ok == null) (if (high - low <= 3) Seguro.SPAN else Seguro.LOOSE) else if (ok >= .75) Seguro.DAY else if (ok >= .4) Seguro.SPAN else Seguro.LOOSE
    if (trust == Seguro.DAY) { val rule = bestRule(h) ?: median; var past = h; val step = { val d = maxOf(rule(past) ?: (past[0] + every), past[0] + 1); past = (listOf(d) + past).take(40); d }
        val first = step(); var next = first; var n = 0; while (next < today && n++ < 90) next = step()
        val more = ArrayList<Int>(); more += next; while (more.size < 14) { val d = step(); if (d > today + 62) break; more += d }
        return Previsto(lastMs, every = every, trust = trust, from = toMs(next), to = toMs(next), late = first.takeIf { it < today }?.let(toMs), low = low, high = high, dates = more.map(toMs)) }
    val a = maxOf(last + low, today); val b = last + high
    return Previsto(lastMs, every = every, trust = trust, from = toMs(a), to = if (b >= a) toMs(b) else null, late = if (b < today) toMs(b) else null, low = low, high = high)
}
/** ¿Toca mirar ya? Pregunta más a menudo cuando se espera uno y se va calmando si no llega. */
fun due(p: Previsto, checked: Long, now: Long = System.currentTimeMillis(), daily: Boolean = false, z: ZoneId = ZoneId.systemDefault()): Boolean {
    val since = now - checked
    if (daily) return startOf(now, z) > checked
    if (p.ended || p.off) return since >= 28 * DAY
    if (p.paused) return since >= (if (p.back != null && abs(p.back - now) < 7 * DAY) 1 else p.every.coerceIn(7, 28)) * DAY
    if (p.trust == null) return since >= DAY
    val start = if (p.trust == Seguro.LOOSE) (p.last ?: now) + p.every * DAY else p.late ?: p.from ?: now
    if (now < start - DAY) return since >= 7 * DAY
    val end = p.late ?: p.to ?: start
    val soon = p.day?.let { it <= now + DAY } == true
    return since >= (if (now > end + 3 * DAY && !soon) DAY else 6 * HOUR)
}

// ---- Dicho para el usuario ----

fun span(days: Int): String = when { days < 14 -> if (days == 1) "1 día" else "$days días"; days < 60 -> Math.round(days / 7f).let { "$it semanas" }; else -> Math.round(days / 30f).let { "$it meses" } }
private fun between(a: Int, b: Int): String { val x = span(a); val y = span(b); return if (x == y) "unos $x" else if (x.substringAfter(' ') == y.substringAfter(' ')) "entre ${x.substringBefore(' ')} y $y" else "entre $x y $y" }
private fun and(l: List<String>) = if (l.size < 2) l.joinToString() else l.dropLast(1).joinToString(", ") + " y " + l.last()
fun sayPace(p: JsonObject?): String? { if (p == null) return null
    if (p.yes("off")) return "En pausa"; val n = { k: String -> (p[k] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() }?.sorted().orEmpty() }
    n("w").filter { it in 1..7 }.let { l -> if (l.isNotEmpty()) return "Sale los " + and(l.map { DayOfWeek.of(it).getDisplayName(TextStyle.FULL, ES).let { d -> if (d.endsWith("s")) d else d + "s" } }) }
    n("d").let { l -> if (l.isNotEmpty()) return (if (l.size == 1) "Sale el día " else "Sale los días ") + and(l.map { "$it" }) }
    return p.long("n").takeIf { it > 0 }?.let { "Sale cada ${span(it.toInt())}" } }
/** Una línea corta para las listas. */
fun hint(p: Previsto): String = when { p.off -> "lo pausaste tú"; p.ended -> "cerrado"; p.paused -> "salía cada ${span(p.every)}"; p.trust == Seguro.SAID -> "lo dijiste tú"; p.trust == Seguro.TOLD -> "anunciado"; p.trust == Seguro.DAY -> "probable"; p.trust == null -> ""; else -> "suele tardar ${between(p.low, p.high)}" }
fun tell(m: Rec, p: Previsto, now: Long = System.currentTimeMillis(), z: ZoneId = ZoneId.systemDefault()): String {
    val d = { t: Long -> dayName(t, now, z) }; val was = p.late?.let { "se esperaba ${art(d(it))}" }
    return when {
        p.off -> "En pausa, porque lo has dicho tú"; p.ended -> "Publicación cerrada: no se esperan más capítulos"
        p.paused -> "Salía cada ${span(p.every)}; en pausa desde ${art(d(p.last!!))}" + (p.back?.let { " · otras veces volvió hacia ${art(d(it))}" } ?: "")
        p.trust == null -> "Aún no hay fechas suficientes para prever el próximo capítulo"
        p.trust == Seguro.TOLD -> "Anunciado para ${art(d(p.from!!))}"; p.trust == Seguro.SAID -> listOfNotNull(sayPace(m["pace"] as? JsonObject), was, "próximo: ${d(p.from!!)}").joinToString(" · ")
        p.trust == Seguro.DAY -> listOfNotNull(was, "probable: ${d(p.from!!)}", "cada ${span(p.every)}").joinToString(" · ").replaceFirstChar { it.uppercase() }
        p.trust == Seguro.SPAN && p.to != null -> if (p.from == p.to) "Se espera ${art(d(p.from!!))}" else "Entre ${art(d(p.from!!))} y ${art(d(p.to))}"
        else -> (if (p.trust == Seguro.LOOSE) "Irregular: suele" else "Suele") + " tardar ${between(p.low, p.high)}" + (was?.let { " · $it" } ?: "")
    }
}
private fun art(d: String) = if (d in setOf("hoy", "mañana", "ayer")) d else "el $d"
