package lumbre.nucleo

import java.text.Normalizer
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

// Encontrar el mismo manga en otras fuentes y ver cuál lo lleva mejor. El parecido entre títulos sigue la idea de BaseSmartSearchEngine de
// Mihon (Apache 2.0), con un listón más alto: allí basta un 0,4 y un único resultado se da siempre por bueno.

private val PAIRS = mapOf('(' to ')', '[' to ']', '{' to '}', '<' to '>', '【' to '】', '（' to '）')
private fun noBrackets(t: String): String {
    var depth = 0; val s = StringBuilder(); for (c in t) if (c in PAIRS.keys) depth++ else if (c in PAIRS.values) { if (depth > 0) depth-- } else if (depth == 0) s.append(c); return s.toString()
}
/** Un título sin lo que va entre corchetes, sin acentos ni signos, en minúsculas. */
fun bareTitle(t: String): String {
    fun tidy(x: String) = Normalizer.normalize(x, Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "").lowercase().replace(Regex("['’]"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    return tidy(noBrackets(t)).ifEmpty { tidy(t) }
}
/** Cuánto se parecen dos títulos, de 0 a 1. */
fun likeness(a: String, b: String): Double {
    val x = bareTitle(a); val y = bareTitle(b); if (x.isEmpty() || y.isEmpty()) return 0.0; if (x == y) return 1.0
    var last = IntArray(y.length + 1) { it }; var now = IntArray(y.length + 1)
    for (i in 1..x.length) { now[0] = i; for (k in 1..y.length) now[k] = min(min(now[k - 1], last[k]) + 1, last[k - 1] + if (x[i - 1] == y[k - 1]) 0 else 1); val t = last; last = now; now = t }
    // «Título» y «Título: la segunda parte» se parecen poco por letras, pero hay que enseñarlo para que se decida
    val inside = min(x.length, y.length) >= 5 && (" $x ".contains(" $y ") || " $y ".contains(" $x "))
    return max(1 - last[y.length].toDouble() / max(x.length, y.length), if (inside) .6 else 0.0)
}
/** Desde aquí se propone sin preguntar. Entre `MAYBE` y esto se enseña avisando de que el título no coincide. */
const val ALIKE = .8
const val PERHAPS = .55
/** Qué buscar, de lo más exacto a lo más suelto: muchas webs no encuentran un título si lleva signos. */
fun searches(title: String): List<String> {
    val bare = bareTitle(title); val long = bare.split(" ").filter { it.length > 2 }.sortedByDescending { it.length }
    return listOf(title.trim(), bare, long.take(2).joinToString(" "), long.take(1).joinToString(" ")).filter { it.length > 1 }.distinctBy { it.lowercase() }
}

/** Cómo lleva una fuente un manga. `top`: el número más alto; `gaps`: cuántos faltan hasta él; `last`: cuándo publicó el último. */
class Spread(val count: Int, val top: Double?, val gaps: Int, val last: Long)
fun spread(chapters: List<Rec>): Spread {
    val n = chapters.mapNotNull(::numberOf); val top = n.maxOrNull(); val whole = n.mapTo(HashSet()) { floor(it).toInt() }
    // numeraciones por fecha o por código: no se puede decir qué falta
    val gaps = if (top == null || top > 5000 || n.size < 3) 0 else (1..floor(top).toInt()).count { it !in whole }
    return Spread(chapters.size, top, gaps, chapters.maxOfOrNull { it.long("date") } ?: 0)
}
/** Primero la que va más avanzada; si empatan, la que tiene menos huecos. */
val BEST: Comparator<Spread> = compareByDescending<Spread> { it.top ?: 0.0 }.thenBy { it.gaps }.thenByDescending { it.count }
/** Capítulos que están en las dos, por número: el de `a` y el de `b`, del primero al último. */
fun common(a: List<Rec>, b: List<Rec>): List<Pair<Rec, Rec>> {
    val by = HashMap<Double, Rec>(); for (c in b) numberOf(c)?.let { by.putIfAbsent(it, c) }
    return a.mapNotNull { c -> numberOf(c)?.let(by::get)?.let { c to it } }.distinctBy { numberOf(it.first) }.sortedBy { numberOf(it.first) }
}
