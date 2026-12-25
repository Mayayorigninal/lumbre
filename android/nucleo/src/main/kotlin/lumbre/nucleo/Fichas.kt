package lumbre.nucleo

import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.File
import java.util.zip.ZipFile

// Títulos, autores, series y documentos: qué se cree de lo que dice un archivo, qué se saca de su nombre y qué se pregunta a Open Library.

// ---- Lo que no es un nombre ----

private val NOBODY = setOf("admin", "administrador", "administrator", "administrateur", "user", "usuario", "utente", "owner", "propietario", "root", "guest", "invitado", "unknown", "un named", "unnamed", "no name", "noname", "none", "null", "nil", "na", "n a", "desconocido", "autor desconocido", "sin autor", "unknown author",
    "autor", "author", "authors", "creator", "anonymous", "default", "test", "temp", "pc", "mi pc", "my pc", "hp", "dell", "acer", "asus", "lenovo", "toshiba", "samsung", "sony", "apple", "windows", "microsoft", "microsoft office user", "usuario de windows", "windows user", "scanner", "scan", "escaner", "epson", "canon", "xerox", "ricoh", "personal", "casa", "home", "equipo", "various", "varios", "titulo", "title")
private val PROGRAM = Regex("\\b(adobe|acrobat|indesign|pagemaker|framemaker|distiller|quarkxpress|libreoffice|openoffice|microsoft|pdftex|xetex|luatex|latex|ghostscript|pscript|calibre|itext|pdfcreator|cutepdf|primopdf|wkhtmltopdf|camscanner|foxit|nitro|abbyy|finereader|scansoft|epubconvert|z-?lib(rary)?|libgen|ebookelo|epublibre|lectulandia|papyrefb2)\\b", RegexOption.IGNORE_CASE)
private val WEB = Regex("https?:|www\\.|\\w@\\w|\\.(com|org|net|es|info|ru|io|me|pdf|docx?|indd|qxd|tex|txt|rtf|html?)\\b", RegexOption.IGNORE_CASE)
/** ¿Es algo que no puede ser el nombre de quien lo escribió? */
fun isNobody(a: String): Boolean {
    val t = a.trim(); if (t.isEmpty()) return false; val b = bareTitle(t); val letters = t.count(Char::isLetter); val digits = t.count(Char::isDigit)
    return b in NOBODY || letters < 2 && t.none { it.code > 0x2e80 } || digits > letters || digits > 0 && !t.contains(' ') || WEB.containsMatchIn(t) || PROGRAM.containsMatchIn(t) || Regex("^(user|usuario|pc|desktop|laptop|admin)[-_ ]?\\w*\\d", RegexOption.IGNORE_CASE).containsMatchIn(t)
}
/** Un título que puso el programa y no una persona: «Microsoft Word - tesis.doc», «untitled», «0001.pdf»… */
fun isNoTitle(x: String): Boolean {
    val t = x.trim(); if (t.isEmpty()) return true; val b = bareTitle(t)
    return b.isEmpty() || Regex("^(untitled|sin titulo|titulo|title|document|documento|doc|libro|book|new document|nuevo documento|layout|presentacion de powerpoint|powerpoint presentation|slide|diapositiva|scan|unknown|desconocido|cover|portada|index)( ?\\d+)?$").matches(b) || Regex("\\.(docx?|indd|qxd|qxp|tex|dvi|pdf|rtf|odt|p65|pm\\d|fm|wpd)$", RegexOption.IGNORE_CASE).containsMatchIn(t) ||
        t.none(Char::isLetter) && !Regex("^\\d{4}$").matches(t) || Regex("^[0-9a-f]{16,}$", RegexOption.IGNORE_CASE).matches(t)
}

private val LINK = setOf("de", "del", "la", "las", "los", "y", "e", "i", "van", "von", "der", "den", "da", "di", "do", "dos", "du", "le", "el", "bin", "ibn", "al", "san", "ter", "ten")
/** «Apellido, Nombre» pasa a «Nombre Apellido». Con dos palabras a cada lado podrían ser dos personas: se deja. */
fun person(a: String): String {
    val t = a.trim().trimEnd(',', ';').replace(Regex("\\s+"), " "); val p = t.split(",").map(String::trim)
    return if (p.size == 2 && p.all { it.isNotEmpty() && it.split(" ").size <= 3 } && p.any { it.split(" ").size == 1 } && !Regex("(?i)^(jr|sr|phd|md|ii|iii)\\.?$").matches(p[1])) "${p[1]} ${p[0]}" else t
}
/** Varias personas en un mismo texto, separadas por «;», «&», « y »… */
fun people(a: String): String {
    val t = a.replace(Regex("\\[[^\\]]*]|\\((ed|eds|coord|trad|dir|author|autor)[^)]*\\)", RegexOption.IGNORE_CASE), " ").trim()
    val l = if (Regex("[;|]").containsMatchIn(t)) t.split(Regex("[;|]")) else if (Regex(" (&|and|y|with|con) ").containsMatchIn(t)) t.split(Regex(" (?:&|and|y|with|con) ")).takeIf { p -> p.all { isPerson(person(it)) } } ?: listOf(t) else listOf(t)
    return l.map(::person).filter { it.isNotEmpty() && !isNobody(it) }.distinct().joinToString(", ")
}
/** ¿Parece el nombre de una persona? De dos a cinco palabras con mayúscula inicial, sin números. */
fun isPerson(t: String): Boolean {
    val w = t.trim().split(Regex("\\s+")); val real = w.filter { it.lowercase() !in LINK }
    return w.size in 2..6 && real.size in 2..4 && t.length <= 45 && t.none(Char::isDigit) && real.all { x -> x[0].isUpperCase() && (x.length > 1) } && !Regex("[?!:«»\"]").containsMatchIn(t) && !isNobody(t) && (t == t.uppercase() || real.none { x -> x.length > 2 && x.all(Char::isUpperCase) }) && w[0].lowercase() !in setOf("don", "doña", "señor", "señora", "el", "la", "los", "las", "the", "un", "una", "how", "cómo", "guía", "manual", "historia", "introducción", "curso")
}

/** Lo que se puede saber de un archivo por cómo se llama. */
fun fromName(file: String): Meta {
    val n = file.replace(Regex("(\\.fb2)?\\.\\w{1,5}$"), "").replace('_', ' ').replace(Regex("\\s*\\((\\d{1,2}|copia|copy)\\)$|\\s*- copia$", RegexOption.IGNORE_CASE), "").replace(Regex("\\s+"), " ").trim()
    // «Título -- Autor -- Edición -- Editorial -- huella», como los nombra Anna's Archive
    n.split(Regex(" -- ")).let { p -> if (p.size >= 3) return Meta(p[0].replace(Regex("\\s*[_:]\\s*$"), "").trim(), people(p[1])) }
    // «Título (Autor) (z-lib.org)»
    Regex("^(.+?)\\s*\\(([^()]+)\\)\\s*\\((?:z-?lib[^)]*|libgen[^)]*)\\)$", RegexOption.IGNORE_CASE).find(n)?.let { return Meta(it.groupValues[1], people(it.groupValues[2])) }
    val clean = n.replace(Regex("\\s*\\((?:z-?lib[^)]*|libgen[^)]*|www[^)]*)\\)|\\s*\\[(?:z-?lib[^\\]]*|www[^\\]]*)]", RegexOption.IGNORE_CASE), "").trim()
    val p = clean.split(" - ").map(String::trim)
    if (p.size == 2) { val a = person(p[0]); val b = person(p[1]); if (isPerson(a)) return Meta(p[1], a); if (isPerson(b)) return Meta(p[0], b)
        // «Cervantes - Don Quijote»: un apellido suelto, si lo otro no parece un capítulo ni un apunte
        if (!p[0].contains(' ') && p[0].length > 3 && p[0][0].isUpperCase() && p[0].all(Char::isLetter) && p[0] != p[0].uppercase() && !isNobody(p[0]) && p[0].lowercase() !in setOf("tema", "apuntes", "manual", "examen", "trabajo", "recibo", "factura", "informe", "resumen", "copia", "guía", "curso", "libro", "tesis", "anexo", "contrato", "historia", "ejercicios", "práctica")) return Meta(p[1], p[0]) }
    Regex("^(.+?)\\s*\\(([^()]+)\\)$").find(clean)?.let { val a = person(it.groupValues[2]); if (isPerson(a)) return Meta(it.groupValues[1], a) }
    // «Título, de Autor» y «Title by Author»
    Regex("^(.+?),? (?:by|por|de) (.+)$").find(clean)?.let { val a = person(it.groupValues[2]); if (isPerson(a) && Regex(" (by|por) ").containsMatchIn(clean)) return Meta(it.groupValues[1], a) }
    return Meta(clean)
}
/** Se queda con lo creíble de `m` y rellena con el nombre del archivo. */
fun credible(m: Meta, file: String): Meta {
    val g = fromName(file); val name = fromName(file).title.ifEmpty { file }
    val said = m.title.trim().replace(Regex("^Microsoft (?:Word|PowerPoint) - ", RegexOption.IGNORE_CASE), ""); val title = said.takeUnless(::isNoTitle) ?: name
    val author = people(m.author).ifEmpty { g.author.takeIf { likeness(title, g.title) >= .5 || title == name } ?: "" }
    return Meta(title, author, m.series.trim(), m.seriesPos.trim(), m.lang.trim(), m.description.take(3000), m.cover)
}

// ---- Documentos: trabajos, recibos y demás papeles ----

/** Hasta aquí, lo que no tiene formato de libro electrónico es un papel. */
const val PAPER = 20
private val LOOSE = setOf("pdf", "docx", "doc", "odt", "rtf", "txt", "md", "html")
/** Lo que el usuario mueva a mano manda siempre (`kind`). */
fun isPaper(b: Rec): Boolean = when (b.str("kind")) { "doc" -> true; "book" -> false; else -> b.str("manga") == null && b.str("format") in LOOSE && b.long("pages") in 1..PAPER && b.str("series").isNullOrEmpty() }
private const val PAGE = 1900 // letras de una página corriente
/** Páginas, contadas o calculadas por lo largo del texto; 0 si no se sabe. Los PDF los cuenta la app. */
fun pagesOf(f: File, format: String): Int = runCatching {
    fun xml(path: String, tag: String) = ZipFile(f).use { z -> z.getEntry(path)?.let { e -> z.getInputStream(e).use { it.readUpTo(2 shl 20) }.decodeToString() } }?.let { Regex("<(?:\\w+:)?$tag>(\\d+)<").find(it)?.groupValues?.get(1)?.toInt() } ?: 0
    fun text(path: String) = ZipFile(f).use { z -> z.getEntry(path)?.let { e -> plainText(z.getInputStream(e).use { it.readUpTo() }.decodeToString()).length } ?: 0 }
    fun by(n: Int) = if (n == 0) 0 else (n + PAGE - 1) / PAGE
    when (format) {
        // algunos programas dejan un 1 aunque haya cien páginas: vale lo que más diga
        "docx" -> maxOf(xml("docProps/app.xml", "Pages"), by(text("word/document.xml")))
        "odt" -> maxOf(ZipFile(f).use { z -> z.getEntry("meta.xml")?.let { e -> z.getInputStream(e).use { it.readUpTo(2 shl 20) }.decodeToString() } }?.let { Regex("page-count=\"(\\d+)\"").find(it)?.groupValues?.get(1)?.toInt() } ?: 0, by(text("content.xml")))
        "doc" -> ((f.length() - 20_000).coerceAtLeast(1) / 4_000 + 1).toInt() // sin abrirlo: un .doc vacío ya ocupa unos 20 KB
        "rtf" -> if (f.length() > 3 shl 20) PAPER + 1 else by(String(f.readBytes(), Charsets.ISO_8859_1).replace(Regex("\\{\\\\\\*[^{}]*}|\\\\[a-z]+-?\\d* ?|[{}]"), "").length)
        "txt", "md" -> by(minOf(f.length(), 1L shl 30).toInt())
        "html" -> if (f.length() > 3 shl 20) PAPER + 1 else by(plainText(decodeText(f.readBytes())).length)
        else -> 0
    }
}.getOrDefault(0)

// ---- Series por el nombre ----

private val ROMAN = mapOf("i" to 1, "ii" to 2, "iii" to 3, "iv" to 4, "v" to 5, "vi" to 6, "vii" to 7, "viii" to 8, "ix" to 9, "x" to 10, "xi" to 11, "xii" to 12)
private const val WORD = "volumen|volume|vol|tomo|libro|book|parte|part|entrega|n[.º°]+|núm|num|#"
/** Un título que dice a qué serie va. `sure`: lo dice con palabras («vol. 3»); si no, hace falta otro libro que lo confirme. */
class Slot(val series: String, val pos: String, val sure: Boolean)
fun slotOf(text: String): Slot? {
    val t = text.replace('_', ' ').replace(Regex("\\s*\\(\\d{1,2}\\)$"), "").replace(Regex("\\s+"), " ").trim()
    fun name(s: String) = s.trim().trim('-', ',', ':', '.', '–', '(', '[', ' ').trim()
    fun num(s: String): String? = (ROMAN[s.lowercase()]?.toString() ?: s.replace(',', '.').toDoubleOrNull()?.takeIf { it < 300 }?.let(::plainNumber))
    fun ok(s: String) = s.length >= 3 && s.any(Char::isLetter) && !isNoTitle(s)
    // «Título (Mundodisco, #2)», «[Mundodisco 02] Título»
    Regex("[(\\[]([^()\\[\\]]+?),? ?(?:(?:$WORD)\\.? ?)?(\\d{1,3}(?:[.,]\\d)?)[)\\]]", RegexOption.IGNORE_CASE).find(t)?.let { m -> val s = name(m.groupValues[1].replace(Regex("(?i)\\b(?:$WORD)$"), "")); val marked = Regex("#|\\b(?:$WORD)\\.? ?\\d", RegexOption.IGNORE_CASE).containsMatchIn(m.value) || m.range.first == 0; if (marked && ok(s) && !year(m.groupValues[2]) && !Regex("(?i)edici[oó]n|edition|\\bed\\b").containsMatchIn(m.value)) num(m.groupValues[2])?.let { return Slot(s, it, true) } }
    // «Berserk volumen 7», «Historia de España. Tomo II»
    Regex("^(.+?)[\\s,.:\\-–(]+(?:$WORD)\\.? ?(\\d{1,3}(?:[.,]\\d)?|[ivx]{1,4})\\b(?!\\s*(?:ª|a|º)?\\s*ed)", RegexOption.IGNORE_CASE).find(t)?.let { m -> val s = name(m.groupValues[1]); if (ok(s) && !year(m.groupValues[2])) num(m.groupValues[2])?.let { return Slot(s, it, true) } }
    // «Discworld 02 - The Light Fantastic»
    Regex("^(.+?) #?(\\d{1,3}) ?[-–:.] (.+)$").find(t)?.let { m -> val s = name(m.groupValues[1]); if (ok(s) && !year(m.groupValues[2]) && m.groupValues[3].any(Char::isLetter)) num(m.groupValues[2])?.let { return Slot(s, it, false) } }
    // «Dune 2»: un número al final no basta por sí solo
    Regex("^(.+?) (\\d{1,2})$").find(t)?.let { m -> val s = name(m.groupValues[1]); if (ok(s) && !Regex("(?i)\\b(ed|edici[oó]n|edition|cap[ií]tulo|chapter|tema|unidad|lecci[oó]n|p[aá]gina|versi[oó]n|v|nivel|grado|windows|office)$").containsMatchIn(s)) num(m.groupValues[2])?.let { return Slot(s, it, false) } }
    return null
}
private fun year(s: String) = s.length == 4
/** Un libro de los que se miran. `name`: el de su archivo. */
class Volume(val id: String, val title: String, val author: String, val name: String, val series: String, val pos: String)
/** Una serie que se propone: los libros con su número. `merge`: ya existía escrita de otra forma. */
class Proposal(val name: String, val list: List<Pair<Volume, String>>, val merge: Boolean, /** Solo si dos autores tienen series que se llaman igual. */ who: String = "") { val key = bareTitle(name) + (if (merge) "/unir" else "") + if (who.isEmpty()) "" else "/$who" }
/** `no`: claves que el usuario ya rechazó. */
fun seriesIn(books: List<Volume>, no: Set<String>): List<Proposal> {
    val out = ArrayList<Proposal>(); val known = books.filter { it.series.isNotEmpty() }.groupBy { bareTitle(it.series) }
    // la misma serie escrita de dos formas: gana la más usada
    for ((k, l) in known) { val names = l.groupingBy { it.series }.eachCount(); if (names.size > 1) { val best = names.maxBy { it.value }.key; out += Proposal(best, l.filter { it.series != best }.map { it to it.pos }, true) } }
    class Hit(val v: Volume, val s: Slot)
    val hits = books.filter { it.series.isEmpty() }.mapNotNull { v -> (slotOf(v.title) ?: slotOf(fromName(v.name).title.ifEmpty { v.name }) ?: slotOf(v.name.substringBeforeLast('.')))?.let { Hit(v, it) } }
    for ((k, l) in hits.groupBy { bareTitle(it.s.series) }) {
        if (k.isEmpty()) continue; val had = known[k].orEmpty()
        // el mismo comienzo con autores distintos son libros distintos
        val by = l.groupBy { h -> bareTitle(h.v.author).ifEmpty { null } }; val names = by.keys.filterNotNull()
        for ((who, g) in if (names.size > 1) by.filterKeys { it != null }.map { it.key!! to it.value } else listOf("" to l)) {
            val numbers = (g.map { it.s.pos } + had.map { it.pos }).filter { it.isNotEmpty() }.distinct()
            if (g.none { it.s.sure } && (numbers.size < 2 || names.size > 2)) continue // «Cuentos 1» de muchos autores es un nombre corriente
            val name = had.firstOrNull()?.series ?: g.groupingBy { it.s.series }.eachCount().maxBy { it.value }.key
            out += Proposal(name, g.map { it.v to it.s.pos }.sortedBy { it.second.toDoubleOrNull() ?: 0.0 }, false, who)
        }
    }
    return out.filter { it.key !in no && it.list.isNotEmpty() }.distinctBy { it.key }.sortedBy { it.name.lowercase() }
}

/** Números para una serie recién ordenada, a partir de los que tenían sus libros. Si cada uno tenía el suyo se reparten los mismos (del 5 al 8 sigue siendo del 5 al 8); si no, 1, 2, 3… */
fun numbersFor(had: List<String>): List<String> {
    val l = had.map { it.trim() to it.replace(',', '.').trim().toDoubleOrNull() }
    return if (l.all { it.second != null } && l.map { it.second }.distinct().size == l.size) l.sortedBy { it.second }.map { it.first } else had.indices.map { "${it + 1}" }
}

// ---- Open Library ----

/** Los ISBN de un texto que pasan la comprobación, sin guiones. */
fun isbns(t: String): List<String> = Regex("(?<![\\d-])(?:97[89][- ]?)?\\d{1,5}[- ]?\\d{1,7}[- ]?\\d{1,7}[- ]?[\\dXx](?![\\d-])").findAll(t).map { it.value.filter { c -> c.isLetterOrDigit() }.uppercase() }.filter(::isIsbn).distinct().toList()
private fun isIsbn(s: String) = when (s.length) {
    13 -> s.startsWith("97") && s.all(Char::isDigit) && s.withIndex().sumOf { (i, c) -> (c - '0') * if (i % 2 == 0) 1 else 3 } % 10 == 0
    10 -> s.dropLast(1).all(Char::isDigit) && s.toSet().size > 2 && s.withIndex().sumOf { (i, c) -> (if (c == 'X') 10 else c - '0') * (10 - i) } % 11 == 0
    else -> false
}
/** Lo que un EPUB o un FB2 dice de su ISBN, y lo que se lee en sus primeras páginas. */
fun isbnOf(f: File, format: String): String? = runCatching { when (format) {
    "epub" -> ZipFile(f).use { z -> val l = z.entries().asSequence().toList()
        val opf = l.firstOrNull { it.name.endsWith(".opf") }?.let { e -> z.getInputStream(e).use { it.readUpTo(4 shl 20) }.decodeToString() }.orEmpty()
        Regex("<dc:(?:identifier|source)[^>]*>([^<]+)<").findAll(opf).flatMap { isbns(it.groupValues[1]) }.firstOrNull() ?: l.filter { Regex("\\.x?html?$").containsMatchIn(it.name) && it.size < 200_000 }.sortedWith(compareBy(NATURAL) { it.name }).let { it.take(6) + it.takeLast(2) }.firstNotNullOfOrNull { e -> z.getInputStream(e).use { it.readUpTo(1 shl 20) }.decodeToString().let { t -> if (t.contains("ISBN", true)) isbns(plainText(t).substringAfter("ISBN")).firstOrNull() else null } } }
    "fb2" -> Regex("<isbn>([^<]+)<").find(decodeText(f.readBytes()))?.groupValues?.get(1)?.let { isbns(it).firstOrNull() }
    else -> null
} }.getOrNull()

/** Un libro según Open Library. `like`: cuánto se parece a lo que se buscaba. */
class Ficha(val title: String, val author: String, val series: String, val pos: String, val year: Int, val cover: Long, val like: Double)
/** Solo se pregunta cuando el usuario lo pide, y solo se envía el ISBN o el título y el autor. Admite una petición por segundo a quien no se identifica. */
class OpenLibrary(private val base: String = "https://openlibrary.org") {
    private var last = 0L
    private fun ask(vararg p: Pair<String, String>): List<JsonObject> {
        synchronized(this) { val w = last + 1100 - System.currentTimeMillis(); if (w > 0) Thread.sleep(w); last = System.currentTimeMillis() }
        val u = "$base/search.json".toHttpUrl().newBuilder().apply { for ((k, v) in p) addQueryParameter(k, v); addQueryParameter("fields", "title,author_name,first_publish_year,cover_i,series_name,series_position"); addQueryParameter("limit", "6") }.build()
        return HTTP.newCall(Request.Builder().url(u).header("User-Agent", "Lumbre").build()).execute().use { r ->
            if (r.code == 429) throw Exception("Open Library pide esperar un poco. Vuelve a intentarlo dentro de unos minutos."); if (!r.isSuccessful) throw Exception("Open Library no responde (${r.code})")
            (JSON.parseToJsonElement(r.body!!.string()) as JsonObject).objs("docs")
        }
    }
    private fun read(o: JsonObject, like: Double) = Ficha(o.str("title") ?: "", o.strs("author_name").take(3).joinToString(", "), one(o, "series_name"), one(o, "series_position"), o.long("first_publish_year").toInt(), o.long("cover_i"), like)
    private fun one(o: JsonObject, k: String) = o.strs(k).firstOrNull() ?: o.str(k) ?: ""
    fun find(isbn: String?, title: String, author: String): Ficha? {
        if (isbn != null) ask("isbn" to isbn).firstOrNull()?.let { return read(it, 1.0) }
        val t = bareTitle(title.substringBefore(" (")); if (t.length < 3) return null
        val l = ask(*listOfNotNull("title" to t, author.takeIf { it.isNotEmpty() }?.let { "author" to it.substringBefore(",") }).toTypedArray())
        // el subtítulo cuenta: se compara con y sin él
        fun like(x: String) = maxOf(likeness(title, x), likeness(title.substringBefore(":"), x.substringBefore(":")) * .95)
        return l.map { read(it, like(it.str("title") ?: "")) }.filter { it.like >= .85 && it.author.isNotEmpty() && (author.isEmpty() || it.author.split(", ").any { a -> sameWho(a, author) }) }.maxByOrNull { it.like }?.takeIf { b -> author.isNotEmpty() || l.count { like(it.str("title") ?: "") >= .85 && it.strs("author_name").firstOrNull() != b.author.substringBefore(", ") } == 0 } // sin autor, y con dos libros que se llaman igual, no se adivina
    }
}
/** «J. R. R. Tolkien» y «John Ronald Tolkien» son la misma persona; basta el apellido. */
fun sameWho(a: String, b: String): Boolean { val x = bareTitle(a).split(" ").filter { it.length > 2 }.toSet(); val y = bareTitle(b).split(" ").filter { it.length > 2 }.toSet(); return x.isNotEmpty() && y.isNotEmpty() && x.any { it in y } }

/** ¿Puede ser la misma persona escrita de otra forma? Más estricto que `sameWho`: sirve para proponer juntar dos autores, no para dar por bueno un dato. */
fun samePerson(a: String, b: String): Boolean {
    fun parts(x: String) = java.text.Normalizer.normalize(x, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() && it !in LINKS }
    val x = parts(a); val y = parts(b); val (less, more) = if (x.size <= y.size) x to y else y to x; if (less.size < 2) return false
    val left = more.toMutableList(); var whole = 0
    // primero las palabras enteras; luego, las iniciales con lo que quede
    val rest = less.filter { w -> if (w.length > 1 && left.remove(w)) { whole++; false } else true }
    return whole > 0 && rest.all { w -> val i = left.indexOfFirst { w[0].isLetter() && it[0] == w[0] && (it.length == 1 || w.length == 1) }; if (i >= 0) left.removeAt(i); i >= 0 }
}
private val LINKS = setOf("de", "del", "la", "las", "los", "y", "van", "von", "der", "da", "do", "dos")
/** Las letras de un autor sin foto: la del nombre y la del último apellido. */
fun initials(name: String): String { val w = name.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() && it.lowercase() !in LINKS }; return (if (w.size > 1) "${w.first()[0]}${w.last()[0]}" else w.firstOrNull()?.take(1) ?: "?").uppercase() }
