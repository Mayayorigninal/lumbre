package lumbre.nucleo

import kotlinx.serialization.json.JsonObject
import java.text.Normalizer

// Autores: qué se queda de lo que dice un archivo, cuándo dos nombres son la misma persona y qué nombre eligió el usuario.

// ---- Limpiar ----

private val DATE = ("enero febrero marzo abril mayo junio julio agosto septiembre setiembre octubre noviembre diciembre january february march april may june july august september october november december " +
    "jan feb mar apr jun jul aug sep sept oct nov dec b d n m c ca a s h ac dc bc ad bce ce de of born died active activo activa fl siglo century th st nd rd nacido nacida muerto approximately circa").split(" ").toSet()
private val ROLES = setOf("autor", "autora", "author", "aut", "translator", "traductor", "traductora", "trad", "trl", "editor", "editora", "ed", "eds", "edt", "illustrator", "ilustrador", "ilustradora", "ill", "compiler", "compilador", "prologuista")
/** «1821-1881», «b. 1950», «11 de noviembre de 1821», «siglo XIX»: así acaban los nombres en los catálogos. */
fun isDate(t: String): Boolean {
    val w = t.lowercase().split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }
    return t.any(Char::isDigit) && w.all { it in DATE } || w.firstOrNull() == "siglo" && w.drop(1).all { x -> x in DATE || x.all { it in "ivx" } }
}
private val YEARS = Regex("(?<![\\p{L}\\d])(?:(?:b|d|n|ca?)\\. ?)?(?:\\d{3,4}\\?? ?[-–—] ?(?:\\d{3,4}\\??)?|[-–—] ?\\d{3,4}\\??)(?![\\p{L}\\d])")
private val AND = Regex(" (?:&|and|y|with|con) ")
private fun wordsIn(t: String) = t.trim().split(Regex("\\s+")).size
/**
 * Las personas de un texto, separadas por «, ». Los catálogos escriben «Apellido, Nombre, 1821-1881»: la fecha se quita y además dice dónde acaba cada una.
 * `flip`: dar la vuelta a «Apellido, Nombre»; no se hace con lo que escribió el usuario.
 */
fun people(a: String, flip: Boolean = true): String {
    val t = a.replace(Regex("\\[[^\\]]*]|\\((?:ed|eds|coord|trad|dir|author|autor)[^)]*\\)|\\([^)]*\\d{3}[^)]*\\)", RegexOption.IGNORE_CASE), " ").replace(YEARS, ";")
        .replace(Regex(",? (jr|sr|ii|iii)\\b\\.?", RegexOption.IGNORE_CASE)) { m -> " " + m.value.trim(',', ' ') }.replace(Regex(", ?(ph\\.? ?d|m\\.? ?d)\\b\\.?", RegexOption.IGNORE_CASE), "")
    val out = ArrayList<String>()
    fun close(p: List<String>) {
        if (p.isEmpty()) return; val whole = p.joinToString(", ")
        val both = if (AND.containsMatchIn(whole)) whole.split(AND).map { if (flip) person(it) else it.trim() }.takeIf { l -> l.all { x -> x.split(", ").all(::isPerson) } } else null
        when {
            both != null -> both.forEach { out += it.split(", ") }
            !flip || p.size == 2 && p.map(::Nombre).let { (x, y) -> (x.parts.size == 1) != (y.parts.size == 1) && x.parts.any { w -> y.parts.any(w::sounds) } } -> out += p
            // «Dostoyevsky, Fyodor, Garnett, Constance»
            p.size >= 4 && p.size % 2 == 0 && p.filterIndexed { i, _ -> i % 2 == 1 }.all { wordsIn(it) == 1 } -> p.chunked(2) { (x, y) -> out += "$y $x" }
            else -> out += person(whole).split(", ")
        }
    }
    for (part in t.split(Regex("[;|]"))) { val now = ArrayList<String>()
        for (x in part.split(",").map { it.replace(Regex("\\s+"), " ").trim() }) if (x.isEmpty()) continue else if (isDate(x) || x.lowercase().trimEnd('.') in ROLES) { close(now.toList()); now.clear() } else now += x
        close(now)
    }
    val l = out.map(String::trim).filter { it.isNotEmpty() && !isNobody(it) }.distinct(); val names = l.associateWith(::Nombre)
    // «Fyodor Dostoevsky, Fyodor»: el suelto es un trozo del otro
    return l.filterIndexed { i, x -> val n = names.getValue(x); n.parts.isEmpty() || l.withIndex().none { (k, y) -> k != i && names.getValue(y).let { o -> if (n.parts.size == 1) o.parts.size > 1 && o.parts.any { it.sounds(n.parts[0]) } else k < i && o.parts.size == n.parts.size && o.parts.zip(n.parts).all { (p, q) -> p.sounds(q) } } } }.joinToString(", ")
}

// ---- Comparar ----

private val LINKS = setOf("de", "del", "la", "las", "los", "y", "van", "von", "der", "da", "do", "dos")
private val CYRILLIC = "а a б b в v г g д d е e ё e ж zh з z и i й i к k л l м m н n о o п p р r с s т t у u ф f х kh ц ts ч ch ш sh щ sh ъ - ы i ь - э e ю iu я ia і i ї i є e ґ g".split(" ").chunked(2).associate { (a, b) -> a[0] to b.trim('-') }
/** El mismo nombre de pila en otros idiomas: a los clásicos se les traduce. */
private val GIVEN = listOf("julio jules giulio iulius", "leon leo lev liev leone", "carlos karl charles carlo", "juan john johann jean ivan giovanni", "jose joseph giuseppe josef", "jorge george georg georges", "miguel michael mikhail mijail michel", "pablo paul paolo pavel", "pedro peter pierre piotr",
    "alejandro alexander alexandre aleksandr alessandro alexandr", "antonio anton antoine anthony", "federico friedrich frederic frederick", "guillermo william wilhelm guillaume", "enrique henry henri heinrich", "francisco francis franz francois francesco", "nicolas nikolai nicholas nikolay", "emilio emile", "andres andrei andrew andre",
    "esteban stefan stephen steven", "gustavo gustave gustav", "arturo arthur", "eduardo edward edouard", "roberto robert", "ricardo richard", "tomas thomas", "maximo maxim maksim", "honorato honore", "herberto herbert", "estefan stefan")
/** Cómo suena una palabra, para que «Dostoyevski», «Dostoievsky», «Dostojewskij» y «Достоевский» sean la misma. Una jota o una che pueden leerse de dos formas. */
private fun soundsOf(word: String): Set<String> = synchronized(SOUNDS) { SOUNDS[word] } ?: run {
    var t = word.lowercase().replace("č", "ch").replace("š", "sh").replace("ž", "zh"); if (t.any { it in CYRILLIC }) t = t.map { CYRILLIC[it] ?: it.toString() }.joinToString("")
    if (t.any { it.code > 127 }) t = Normalizer.normalize(t, Normalizer.Form.NFD).filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
    t = t.replace("tsch", "ch").replace("tch", "ch").replace("sch", "sh").replace("ph", "f").replace("kh", "h").replace("th", "t").replace("ck", "k").replace("sh", "s").replace("ch", "ç").replace('w', 'v').replace('y', 'i').replace('c', 'k').replace('q', 'k').replace("x", "ks")
    for (v in "oe") { t = t.replace("${v}ffsk", "${v}vsk").replace("${v}fsk", "${v}vsk"); if (t.endsWith("${v}ff")) t = t.dropLast(2) + "v" else if (t.endsWith("${v}f")) t = t.dropLast(1) + "v" }
    fun read(jota: Char, che: Char): String {
        var x = t.replace('j', jota).mapIndexed { i, c -> if (c != 'ç') c else if (i == 0) 'c' else che }.joinToString("")
        val at = if (x.isNotEmpty() && x[0] !in "aeiou") 1 else 0; if (x.length > at + 2 && (x.startsWith("io", at) || x.startsWith("eo", at))) x = x.take(at) + "e" + x.drop(at + 2) // Fiódor, Feodor, Fédor
        return x.replace("ie", "e").let { y -> y.filterIndexed { i, c -> i == 0 || y[i - 1] != c } }
    }
    val odd = 'j' in t || 'ç' in t; (if (odd) setOf(read('i', 'c'), read('i', 'h'), read('h', 'c'), read('h', 'h')) else setOf(read('i', 'c'))).also { synchronized(SOUNDS) { SOUNDS[word] = it } }
}
private val SOUNDS = object : LinkedHashMap<String, Set<String>>(256, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Set<String>>) = size > 4000 }
private class Palabra(val text: String) { val keys = soundsOf(text); val letters = keys.mapNotNullTo(HashSet()) { it.firstOrNull() }; val short = text.length == 1
    val given: Int by lazy { GIVEN_KEYS.indexOfFirst { g -> keys.any { it in g } } }
    fun sounds(o: Palabra) = text == o.text || !short && !o.short && keys.any { it in o.keys } }
private val GIVEN_KEYS = GIVEN.map { l -> l.split(" ").flatMapTo(HashSet()) { soundsOf(it) } }
/** Sin expresiones regulares: en Android cada una ocupa memoria que tarda en soltarse, y aquí se pasa por miles de nombres. */
private fun wordsOf(t: String): List<String> { val n = Normalizer.normalize(t, Normalizer.Form.NFC); val out = ArrayList<String>(4); var from = -1
    for (i in 0..n.length) { val on = i < n.length && (n[i].isLetterOrDigit() || Character.getType(n[i]) == Character.NON_SPACING_MARK.toInt()); if (on && from < 0) from = i; if (!on && from >= 0) { out += n.substring(from, i); from = -1 } }
    return out }
private class Nombre(val name: String) {
    val parts = wordsOf(name.lowercase()).filter { it !in LINKS }.map(::Palabra)
    val whole = parts.count { !it.short }
}
private fun same(x: Nombre, y: Nombre): Boolean {
    val (less, more) = if (x.parts.size <= y.parts.size) x.parts to y.parts else y.parts to x.parts; if (less.size < 2) return false
    val left = more.toMutableList(); var full = 0; val rest = ArrayList<Palabra>()
    // primero las palabras enteras; luego el nombre de pila traducido, y las iniciales con lo que quede
    for (w in less) { val i = left.indexOfFirst { it.sounds(w) }; if (i >= 0) { left.removeAt(i); full++ } else rest += w }
    if (full == 0) return false
    if (less[0] in rest && more[0] in left && less[0].given >= 0 && less[0].given == more[0].given) { rest -= less[0]; left -= more[0] }
    val middle = less.size > 2 && less[0] !in rest && less.last() !in rest // «Mijáilovich» y «Mikhailovitch»: con nombre y apellido iguales, basta que empiecen igual
    return rest.all { w -> val i = left.indexOfFirst { w.text[0].isLetter() && it.letters.any { c -> c in w.letters } && (it.short || w.short || middle) }; if (i >= 0) left.removeAt(i); i >= 0 }
}
/** ¿Puede ser la misma persona escrita de otra forma? Sirve para proponer juntar dos autores, no para dar por bueno un dato. */
fun samePerson(a: String, b: String) = same(Nombre(a), Nombre(b))
/** ¿Comparten apellido o nombre? «J. R. R. Tolkien» y «John Ronald Tolkien»; también «Dostoevsky» y «Fiódor Dostoyevski». */
fun sameWho(a: String, b: String): Boolean { val y = Nombre(b).parts.filter { it.text.length > 2 }; return Nombre(a).parts.any { w -> w.text.length > 2 && y.any(w::sounds) } }
fun isLone(name: String) = Nombre(name).parts.size == 1
/** Las letras de un autor sin foto: la del nombre y la del último apellido. */
fun initials(name: String): String { val w = name.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() && it.lowercase() !in LINKS }; return (if (w.size > 1) "${w.first()[0]}${w.last()[0]}" else w.firstOrNull()?.take(1) ?: "?").uppercase() }

/** Un autor de la biblioteca, con los títulos de sus libros. */
class Firma(val name: String, val titles: List<String>)
/** Los nombres que parecen de una misma persona, el mejor escrito primero. */
fun circles(l: List<Firma>, not: Set<String> = emptySet()): List<List<Firma>> {
    class En(val f: Firma, val n: Nombre) { val titles by lazy { f.titles.mapTo(HashSet(), ::bareTitle) } }
    val all = l.filter { f -> f.name.none(Char::isDigit) || !isNobody(people(f.name).ifEmpty { "0" }) }.map { En(it, Nombre(it.name)) }; val out = ArrayList<ArrayList<En>>()
    fun apart(a: En, g: List<En>) = not.isNotEmpty() && g.any { pairOf(a.f.name, it.f.name) in not }
    // de los nombres más completos a los menos: una «J. García» que sirve para dos personas no se junta con ninguna
    for (e in all.filter { it.n.parts.size > 1 }.sortedWith(compareByDescending<En> { it.n.whole }.thenByDescending { it.f.titles.size })) {
        val fit = out.filter { g -> g.all { same(it.n, e.n) } && !apart(e, g) }; if (fit.isEmpty()) out += arrayListOf(e) else if (fit.size == 1) fit[0] += e
    }
    for (e in all.filter { it.n.parts.size == 1 && it.n.parts[0].text.length > 2 }) { val w = e.n.parts[0]
        // un apellido suelto, si solo hay uno así; un nombre de pila suelto, solo si comparten algún libro
        val fit = out.filter { g -> g.any { x -> x.n.parts.drop(1).any(w::sounds) } }.ifEmpty { out.filter { g -> g.any { x -> x.n.parts.size > 1 && x.n.parts[0].sounds(w) } && g.any { x -> x.titles.any { it.isNotEmpty() && it in e.titles } } } }
        if (fit.size == 1 && !apart(e, fit[0])) fit[0] += e
    }
    return out.filter { it.size > 1 }.map { g -> val best = g.maxWith(compareBy<En> { it.n.parts.size > 1 && isLatin(it.f.name) }.thenBy { e -> e.n.parts.none { it.short } }.thenBy { it.f.name != it.f.name.uppercase() && it.f.name != it.f.name.lowercase() }.thenBy { it.f.titles.size }.thenByDescending { it.f.name.length }); listOf(best.f) + (g - best).map { it.f }.sortedByDescending { it.titles.size } }
}
fun pairOf(a: String, b: String) = listOf(a, b).sorted().joinToString("|")
fun isLatin(t: String) = t.none { it.isLetter() && Character.UnicodeScript.of(it.code) != Character.UnicodeScript.LATIN }
/** Un nombre en ruso, como a veces lo da el catálogo, con la forma de nuestro alfabeto que más se repite entre las que conoce. */
fun inLatin(name: String, also: List<String>): String {
    if (isLatin(name)) return name; val n = Nombre(name)
    return also.map { person(it.trim()) }.filter { isLatin(it) && isPerson(it) && ',' !in it && it.split(" ").none { w -> w.length < 3 || w.endsWith(".") } && same(n, Nombre(it)) }.groupBy(::bareTitle).values.maxWithOrNull(compareBy<List<String>> { it.size }.thenByDescending { it[0].length })?.first() ?: name
}

// ---- Los nombres que elige el usuario ----

private const val ALIAS = "alias:"
/** Cómo se llama ahora quien venía escrito de otra forma. Se sincroniza. */
fun aliasesOf(s: Store): Map<String, String> = s.live("prefs").filter { it.id.startsWith(ALIAS) }.mapNotNull { r -> r.str("to")?.let { r.id.removePrefix(ALIAS) to it } }.toMap()
/** Recuerda que `from` es `to`, para los libros que lleguen después. Un nombre suelto no se recuerda: «Fyodor» puede ser otra persona. Devuelve cómo olvidarlo. */
fun learn(s: Store, from: String, to: String): () -> Unit = s.batch {
    val was = aliasesOf(s); val now = was.mapValues { if (it.value == from) to else it.value }.toMutableMap(); now.remove(to); if (Nombre(from).parts.size > 1) now[from] = to
    fun set(old: Map<String, String>, new: Map<String, String>) { for (k in old.keys - new.keys) s.tombstone("prefs", ALIAS + k); for ((k, v) in new) if (old[k] != v) s.put("prefs", JsonObject(mapOf("id" to j(ALIAS + k), "to" to j(v)))) }
    set(was, now); { s.batch { set(now, was) } }
}
fun called(author: String, aliases: Map<String, String>) = if (aliases.isEmpty() || author.isEmpty()) author else author.split(", ").map { aliases[it] ?: it }.distinct().joinToString(", ")
