package lumbre.nucleo

import java.text.Normalizer
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

// Encontrar el mismo manga en otras fuentes. La idea de buscar por palabras sueltas y comparar letras es de BaseSmartSearchEngine de
// Mihon (Apache 2.0); aquí además se miran sus otros nombres y se piden pruebas (autor, portada, capítulos) antes de darlo por seguro.

private val PAIRS = mapOf('(' to ')', '[' to ']', '{' to '}', '<' to '>', '【' to '】', '（' to '）')
private fun noBrackets(t: String): String {
    var depth = 0; val s = StringBuilder(); for (c in t) if (c in PAIRS.keys) depth++ else if (c in PAIRS.values) { if (depth > 0) depth-- } else if (depth == 0) s.append(c); return s.toString()
}
/** Un título sin lo que va entre corchetes, sin acentos ni signos, en minúsculas. */
fun bareTitle(t: String): String {
    fun tidy(x: String) = Normalizer.normalize(x.replace("×", " x "), Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "").lowercase().replace(Regex("['’]"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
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


// ---- ¿Es el mismo título? ----

/** SAME: el mismo. INSIDE: el mismo con otro nombre delante («Demon Slayer: Kimetsu no Yaiba»). LIKE: se parece. EDITION: a color, novela… SEQUEL: otra parte. */
enum class Parecido { SAME, INSIDE, LIKE, EDITION, SEQUEL, NO }
private val EDITIONS = listOf("full color" to "color", "a color" to "color", "colored" to "color", "coloured" to "color", "colour" to "color", "colorida" to "color", "color" to "color", "light novel" to "novel", "web novel" to "novel", "novela ligera" to "novel", "novela" to "novel", "novel" to "novel",
    "one shot" to "oneshot", "oneshot" to "oneshot", "piloto" to "oneshot", "antologia" to "antologia", "anthology" to "antologia", "doujinshi" to "doujinshi")
private val ROMAN = mapOf("ii" to "2", "iii" to "3", "iv" to "4", "vi" to "6", "vii" to "7", "viii" to "8", "ix" to "9")
private val MORE = setOf("season", "temporada", "year", "ano", "part", "parte", "volume", "next", "re", "gt", "super", "gaiden", "zero", "after", "shippuden", "kai", "alpha", "beta", "another", "side", "story", "spinoff", "spin", "off", "ex", "plus", "neo", "returns", "junior", "new", "chapter")
private val SMALL = setOf("the", "a", "an", "el", "la", "los", "las", "de", "of", "no", "o")
private val CUT = Regex("[:：~|]| [-–—] ")
private class Titulo(t: String) {
    private val loose = Normalizer.normalize(t, Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "").lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    val kinds = EDITIONS.filter { (w, _) -> loose != w && " $loose ".contains(" $w ") }.map { it.second }.toSet()
    val bare = EDITIONS.fold(" ${bareTitle(t)} ") { x, (w, _) -> x.replace(" $w ", " ") }.trim().ifEmpty { bareTitle(t) }
    val words = bare.split(' ').filter { it.isNotEmpty() }.mapIndexed { i, w -> if (i > 0) ROMAN[w] ?: w else w }
    val parts = t.split(CUT).map { bareTitle(it) }.filter { it.isNotEmpty() }
}
/** Solo cambia una letra repetida («Haikyuu» y «Haikyu»). Una letra distinta ya puede ser otra obra: «Overlord» y «Overload». */
private fun near(a: String, b: String): Boolean { val one = { t: String -> t.replace(Regex("(.)\\1+"), "$1") }; return minOf(a.length, b.length) >= 5 && (a + b).none(Char::isDigit) && one(a) == one(b) }
fun titleMatch(a: String, b: String): Parecido = titleMatch(Titulo(a), Titulo(b))
private fun titleMatch(x: Titulo, y: Titulo): Parecido {
    if (x.words.isEmpty() || y.words.isEmpty()) return Parecido.NO; val same = if (x.kinds == y.kinds) Parecido.SAME else Parecido.EDITION
    if (x.words.joinToString("") == y.words.joinToString("")) return same
    val rx = x.words.toMutableList(); val ry = ArrayList<String>(); for (w in y.words) if (!rx.remove(w)) ry += w
    val left = rx + ry; val order = x.words.filter { it !in rx } == y.words.filter { it !in ry }
    if (order && left.all { it in SMALL } && left.size < 2) return same
    if (left.all { w -> w in MORE || w.all(Char::isDigit) || w.length == 1 && w[0] in 'a'..'z' } && (x.words.size > rx.size)) return Parecido.SEQUEL
    if (rx.size == ry.size && order && rx.zip(ry).all { (p, q) -> near(p, q) }) return same
    val (long, short) = if (x.words.size >= y.words.size) x to y else y to x
    // «Otro nombre: Título» es el título traducido; «Título: algo más» puede ser una historia aparte
    if (short.words.size < long.words.size && (long.parts.size > 1 && long.parts.last() == short.bare && short.bare.length >= 4 || short.words.size > 1 && long.words.takeLast(short.words.size) == short.words)) return if (same == Parecido.SAME) Parecido.INSIDE else same
    if (short.bare in long.parts && short.bare.length >= 3) return Parecido.LIKE
    return if (likeness(x.bare, y.bare) >= PERHAPS || left.all { it in SMALL }) Parecido.LIKE else Parecido.NO
}

// ---- Todos sus nombres ----

private val ALSO = Regex("(?:^|\\n)\\W*(?:(?:alternative|associated|other|alt)\\.? (?:names?|titles?)|also known as|aka|(?:nombres?|t[ií]tulos?) (?:alternativos?|asociados?)|otros (?:nombres|t[ií]tulos)|tambi[eé]n conocido como|sin[oó]nimos|synonyms)\\W*[:：]\\W*([^\\n]+(?:\\n[-•*] ?[^\\n]+)*)", RegexOption.IGNORE_CASE)
/** Los que escriben muchas webs dentro de la descripción. */
fun namesIn(description: String?): List<String> { val t = ALSO.find(description ?: return emptyList())?.groupValues?.get(1) ?: return emptyList()
    return (if (t.any { it in ";|/•\n" }) t.split(';', '|', '/', '•', '\n') else t.split(", ", "、")).map { it.trim(' ', '-', '*', '.', ',') }.filter { it.length in 2..150 }.take(25) }
/** El título primero y luego los demás nombres que da su fuente. */
fun namesOf(m: Rec): List<String> = (listOf(m.str("title") ?: "") + m.strs("alt") + namesIn(m.str("description"))).filter { bareTitle(it).isNotEmpty() }.distinctBy(::bareTitle)

private fun writers(m: Rec) = listOfNotNull(m.str("author"), m.str("artist")).flatMap { it.split(',', ';', '&', '/', '、') .let { l -> people(it).split(", ") + l } }.map { it.trim() }.filter { it.isNotEmpty() && !isNobody(it) }.distinct()
/** null: alguno de los dos no dice quién lo hizo. */
fun sameAuthor(a: Rec, b: Rec): Boolean? { val x = writers(a); val y = writers(b); return if (x.isEmpty() || y.isEmpty()) null else x.any { p -> y.any { q -> plain(p) == plain(q) || samePerson(p, q) } } }
private val DULL = Regex("cap[ií]tulos?|chapters?|episod\\w*|vol(?:umen|ume)?|tomo|temporada|season|part[e]?|final|extra|\\bch\\b|\\bcap\\b|\\bep\\b|\\d+", RegexOption.IGNORE_CASE)
private fun chapterTitles(m: Rec): Set<String> { val t = m.str("title") ?: ""; return m.objs("chapters").mapNotNullTo(HashSet()) { c -> plain(DULL.replace((c.str("name") ?: "").replace(t.ifEmpty { "\u0000" }, " ", true), " ")).takeIf { it.length >= 6 } } }
/** Comparten títulos propios de capítulo («La caída del muro»), no «Capítulo 12». */
fun sameChapters(a: Rec, b: Rec): Boolean { val x = chapterTitles(a); if (x.size < 3) return false; val y = chapterTitles(b); val n = x.count { it in y }; return n >= 3 && n * 3 >= minOf(x.size, y.size) }
/** Huella de una portada a partir de 9×8 grises; null si es lisa y no distingue nada. */
fun coverPrint(gray: IntArray): Long? { var h = 0L; for (y in 0 until 8) for (x in 0 until 8) h = h shl 1 or (if (gray[y * 9 + x] > gray[y * 9 + x + 1]) 1L else 0L); return h.takeIf { java.lang.Long.bitCount(it) in 10..54 } }
fun sameCover(a: Long?, b: Long?) = a != null && b != null && java.lang.Long.bitCount(a xor b) <= 9

/** Lo que se sabe de un candidato. `sure`: hay al menos dos pruebas. `rank`: 0, seguro; cuanto más alto, más duda. `why`: dicho para el usuario. */
class Juicio(val sure: Boolean, val rank: Int, val why: String, val keep: Boolean)
/** `mine`: todos los nombres de `m`. `d`: la ficha del candidato. `cover`: ¿se parecen las portadas?; null, sin mirar. */
fun judge(mine: List<String>, m: Rec, d: Rec, cover: Boolean? = null): Juicio {
    if (d.id.isNotEmpty() && d.id in m.strs("same")) return Juicio(true, 0, "Lo confirmaste tú", true)
    val theirs = namesOf(d); val main = titleMatch(mine.first(), theirs.firstOrNull() ?: ""); val x = mine.map(::Titulo); val y = theirs.map(::Titulo)
    val pairs = x.map { p -> y.minOfOrNull { titleMatch(p, it) } ?: Parecido.NO }; val names = pairs.count { it == Parecido.SAME }; val best = pairs.minOrNull() ?: Parecido.NO
    val rel = if (main == Parecido.SEQUEL || main == Parecido.EDITION) main else best
    val author = sameAuthor(m, d); val chapters = sameChapters(m, d); val good = rel == Parecido.SAME || rel == Parecido.INSIDE
    val said = listOfNotNull(when { main == Parecido.SAME -> "mismo título"; rel == Parecido.SAME -> "coincide otro de sus nombres"; rel == Parecido.INSIDE -> "mismo título con otro nombre delante"; else -> null }, "otro nombre más".takeIf { names > 1 }, "mismo autor".takeIf { author == true }, "mismos capítulos".takeIf { chapters }, "misma portada".takeIf { cover == true })
    val sure = good && said.size >= 2
    val doubt = when (rel) { Parecido.SEQUEL -> "Parece otra parte o una secuela"; Parecido.EDITION -> "Parece otra edición: a color, novela o historia corta"; Parecido.LIKE, Parecido.NO -> "El título no es el mismo"; else -> if (author == false) "Mismo título, pero firma otro autor" else "Solo coincide el título" }
    val extra = said.filter { it !in setOf("mismo título", "coincide otro de sus nombres", "mismo título con otro nombre delante") }
    val rank = if (sure) 0 else when (rel) { Parecido.SAME, Parecido.INSIDE -> 1; Parecido.LIKE -> 2; Parecido.NO -> 3; Parecido.EDITION -> 4; Parecido.SEQUEL -> 5 }
    val why = if (sure) said.joinToString(", ").replaceFirstChar { it.uppercase() } else doubt + (if (extra.isNotEmpty() && author != false) "; " + extra.joinToString(", ") else "") + ": compruébalo"
    return Juicio(sure, rank, why, when (rel) { Parecido.NO -> author == true && (chapters || cover == true); Parecido.LIKE -> author != false || cover == true; else -> true })
}
/** Lo que se parecen por el título un resultado de búsqueda y el manga: para elegir cuál se mira. */
fun firstLook(mine: List<String>, item: Rec): Pair<Int, Double> { val l = namesOf(item); val main = titleMatch(mine.first(), l.firstOrNull() ?: ""); val r = if (main == Parecido.SEQUEL || main == Parecido.EDITION) main else mine.minOf { a -> l.minOfOrNull { titleMatch(a, it) } ?: Parecido.NO }; return r.ordinal to mine.maxOf { likeness(it, item.str("title") ?: "") } }
/** Qué buscar y en qué orden: el título, sus otros nombres y, al final, palabras sueltas. */
fun questions(names: List<String>): List<String> { val first = searches(names.first()); return (first.take(1) + names.drop(1).sortedByDescending { t -> t.all { it.code < 0x250 } }.take(2) + first.drop(1)).distinctBy { it.lowercase() } }
/** Dos fuentes en el mismo idioma. null: alguna mezcla varios o no se sabe. */
fun sameLang(a: String?, b: String?): Boolean? { val f = { x: String? -> x?.substringBefore('-')?.lowercase()?.takeIf { it.isNotEmpty() && it !in setOf("all", "mul", "other", "und") } }; val x = f(a) ?: return null; return f(b)?.let { it == x } }
