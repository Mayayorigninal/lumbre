package lumbre.nucleo

import kotlin.math.floor

// Qué capítulo es cada uno. El número solo no basta: hay webs que parten un capítulo (10.1 y 10.2), que meten extras (10.5), que vuelven a
// empezar en 1 con cada temporada y que no dan el número, que entonces se saca del nombre, como hace Mihon.

private val SEASON = Regex("\\b(?:season|temporada|temp|saison)[ ._-]*(\\d{1,2})\\b|\\bs(\\d{1,2})\\b|\\b(\\d{1,2}) ?(?:ª|a|º|nd|rd|th|st) (?:temporada|season)\\b", RegexOption.IGNORE_CASE)
fun seasonIn(name: String): Int? = SEASON.find(name)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toIntOrNull()
private val SAID = Regex("(?:cap[ií]tulos?|chapters?|episod(?:io|e)s?|\\bcap|\\bch|\\bep)[ ._-]*\\d|#\\s*\\d", RegexOption.IGNORE_CASE)
private val EDGE = Regex("^\\W*\\d|\\d\\W*$")
/** El número que dice el nombre de un capítulo. Uno suelto en medio de la frase («Las 3 pruebas del rey») no cuenta. */
fun numberFrom(name: String, title: String = ""): Double? {
    val t = SEASON.replace(if (title.length > 1) name.replace(title, " ", ignoreCase = true) else name, " ").trim()
    return if (SAID.containsMatchIn(t) || EDGE.containsMatchIn(t)) numberIn(t) else null
}
/** Los mismos capítulos, con el número sacado del nombre si la fuente no lo da. */
fun numbered(chapters: List<Rec>, title: String = ""): List<Rec> = if (chapters.all { numberOf(it) != null }) chapters else chapters.map { c -> if (numberOf(c) != null) c else numberFrom(c.str("name") ?: "", title)?.let { c.with("number" to j(it)) } ?: c }

private fun mil(n: Double) = floor(n * 1000 + .5) / 1000
/** Un extra (10.5) y no un trozo de capítulo (10.1 y 10.2). */
private fun isExtra(n: Double, all: Set<Double>) = n - floor(n) >= .45 && mil(n - .1) !in all

/** Dónde va un capítulo: `part`, la temporada, si la numeración vuelve a empezar; si no, siempre 1. */
data class Sitio(val part: Int, val n: Double) : Comparable<Sitio> { override fun compareTo(other: Sitio) = compareValuesBy(this, other, { it.part }, { it.n }) }
class Orden(private val at: Map<String, Sitio>, val parts: Int, val labelled: Boolean) {
    operator fun get(c: Rec) = at[c.str("url")]
    val all = at.values.toSet(); private val by = all.groupBy({ it.part }, { it.n }).mapValues { it.value.toSet() }
    fun extra(s: Sitio) = isExtra(s.n, by[s.part].orEmpty())
    /** Los trozos en que está partido un capítulo entero. */
    fun pieces(s: Sitio) = broken[s].orEmpty()
    private val broken by lazy { all.filter { it.n != floor(it.n) && !extra(it) }.groupBy { Sitio(it.part, floor(it.n)) } }
}
fun orderOf(chapters: List<Rec>): Orden {
    val l = chapters.filter { numberOf(it) != null && it.str("url") != null }; if (l.isEmpty()) return Orden(emptyMap(), 1, false)
    val n = { c: Rec -> numberOf(c)!! }; val a = l.first(); val b = l.last()
    val down = if (a.long("date") > 0 && b.long("date") > 0 && a.long("date") != b.long("date")) a.long("date") > b.long("date") else n(a) >= n(b)
    val up = if (down) l.asReversed() else l
    val says = up.map { seasonIn(it.str("name") ?: "") }
    val part: List<Int> = if (says.any { it != null }) says.map { it ?: 1 } else {
        var p = 1; var most = -1.0
        up.indices.map { i -> val x = n(up[i])
            // vuelve al principio y sigue desde ahí: es otra temporada, y no un capítulo 1 subido otra vez
            if (most >= 4 && x < 2 && x < most / 2 && (1..2).all { k -> up.getOrNull(i + k)?.let { n(it) <= x + 3 } != false }) { p++; most = x } else most = maxOf(most, x); p }
    }
    // «S2 Cap. 45» después de «S1 Cap. 44» sigue la cuenta: no hace falta separar
    val sets = up.indices.groupBy({ part[it] }, { floor(n(up[it])) }).mapValues { it.value.toSet() }.toSortedMap().values.toList()
    val again = sets.size > 1 && sets.zipWithNext().any { (x, y) -> x.any { it in y } }
    return Orden(up.indices.associate { up[it].str("url")!! to Sitio(if (again) part[it] else 1, n(up[it])) }, if (again) sets.size else 1, again && says.any { it != null })
}
/** Hasta qué temporada se pueden comparar dos listas. Si una empieza de nuevo y la otra no, solo se fía de la primera. */
private fun reach(a: Orden, b: Orden) = if (a.parts == b.parts || a.labelled && b.labelled) Int.MAX_VALUE else 1

/** `urlOf`: el capítulo nuevo que corresponde a uno de antes. `kept`: cuántos de los `total` leídos se reconocen. */
class Match(val read: List<String>, val kept: Int, val total: Int, val urlOf: (String) -> String?)
/** Qué se conserva al pasar de unos capítulos a otros: por número y, si no hay, por nombre. Lo que no está claro queda sin leer. */
fun match(old: Rec, chapters: List<Rec>, books: List<Rec> = emptyList()): Match {
    val done = LinkedHashSet(old.strs("read"))
    for (b in books) if (b.str("manga") == old.id && (b.yes("done") || (b.num("progress") ?: 0.0) > 0.98)) b.str("chapter")?.let(done::add)
    val title = old.str("title") ?: ""; val was = numbered(old.objs("chapters"), title); val now = numbered(chapters, title); val a = orderOf(was); val b = orderOf(now); val far = reach(a, b)
    val byUrl = was.associateBy { it.str("url") }; val bySite = HashMap<Sitio, String>(); val byName = HashMap<String, String>()
    for (c in now) { val u = c.str("url") ?: continue; b[c]?.takeIf { it.part <= far }?.let { bySite.putIfAbsent(it, u) }; plain(c.str("name")).ifEmpty { null }?.let { byName.putIfAbsent(it, u) } }
    val urlOf = { url: String -> byUrl[url]?.let { c -> val s = a[c]; if (s != null) bySite[s] else byName[plain(c.str("name"))] } }
    val mine = done.filter { it in byUrl }; val seen = mine.mapNotNullTo(HashSet()) { a[byUrl.getValue(it)] }
    // hasta donde se leyó sin saltos: cubre los que la fuente de antes no tenía
    var top = Sitio(0, -1.0); for (s in a.all.sorted()) { if (s !in seen) break; top = s }
    val read = mine.mapNotNullTo(LinkedHashSet(), urlOf); val covered = HashSet<Sitio>()
    for (c in now) { val s = b[c]?.takeIf { it.part <= far } ?: continue; val whole = Sitio(s.part, floor(s.n)); val pieces by lazy { a.pieces(s) }
        val yes = if (s in a.all) s in seen else if (b.extra(s)) false else if (s != whole && whole in a.all) whole in seen else if (s == whole && pieces.isNotEmpty()) seen.containsAll(pieces) else s <= top
        if (yes) { c.str("url")?.let(read::add); covered += whole } }
    return Match(read.toList(), mine.count { u -> urlOf(u) != null || a[byUrl.getValue(u)]?.let { Sitio(it.part, floor(it.n)) in covered } == true }, mine.size, urlOf)
}

/** Cómo lleva una fuente un manga. `top`: el último capítulo entero; `gaps`: cuántos faltan hasta él; `last`: cuándo publicó el último; `odd`: su numeración no se puede comparar con otra. */
class Spread(val count: Int, val top: Double?, val gaps: Int, val last: Long, val odd: Boolean = false, val parts: Int = 1)
fun spread(chapters: List<Rec>): Spread {
    val l = numbered(chapters); val o = orderOf(l); val end = o.all.filter { it.part == (o.all.maxOfOrNull { x -> x.part } ?: 1) }
    // un 50.5 no va por delante de un 50, y 50.1 y 50.2 son el 50
    val top = (end.filter { !o.extra(it) }.ifEmpty { end }).maxOfOrNull { floor(it.n) }; val whole = o.all.mapTo(HashSet()) { floor(it.n).toInt() }
    // numeraciones por fecha o por código: no se puede decir qué falta
    val odd = o.parts > 1 || top == null || top > 5000; val gaps = if (odd || o.all.size < 3) 0 else (1..top!!.toInt()).count { it !in whole }
    return Spread(chapters.size, top, gaps, chapters.maxOfOrNull { it.long("date") } ?: 0, odd, o.parts)
}
/** Primero la que va más avanzada; si empatan, la que tiene menos huecos. Las que no se pueden comparar, al final. */
val BEST: Comparator<Spread> = compareBy<Spread> { it.odd }.thenByDescending { it.top ?: 0.0 }.thenBy { it.gaps }.thenByDescending { it.count }
/** Capítulos que están en las dos: el de `a` y el de `b`, del primero al último. */
fun common(a: List<Rec>, b: List<Rec>): List<Pair<Rec, Rec>> {
    val x = numbered(a); val y = numbered(b); val ox = orderOf(x); val oy = orderOf(y); val far = reach(ox, oy)
    val by = HashMap<Sitio, Rec>(); for (c in y) oy[c]?.takeIf { it.part <= far }?.let { by.putIfAbsent(it, c) }
    return x.mapNotNull { c -> ox[c]?.let(by::get)?.let { c to it } }.distinctBy { ox[it.first] }.sortedBy { ox[it.first] }
}
/** Los días en que salieron capítulos, en ms y del más nuevo al más viejo. Un extra o el mismo capítulo subido por otro grupo no marcan el ritmo. */
fun releases(chapters: List<Rec>): List<Long> {
    val all = chapters.filter { it.long("date") > 0 }; val o = orderOf(all); val first = HashMap<Sitio, Long>(); val loose = ArrayList<Long>()
    for (c in all) { val t = c.long("date"); val s = o[c]; if (s == null) loose += t else if (!o.extra(s)) first.merge(Sitio(s.part, floor(s.n)), t, ::minOf) }
    val clean = (first.values + loose).distinctBy { startOf(it) }
    return (if (clean.size >= 3) clean else all.map { it.long("date") }.distinctBy { startOf(it) }).sortedDescending()
}
