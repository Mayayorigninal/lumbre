package lumbre.nucleo

import java.text.Normalizer

// Buscar sin que estorben los signos, los acentos ni lo que venga pegado de otra app.

private val MARKS = Regex("\\p{M}+")
private fun plainly(t: String) = MARKS.replace(Normalizer.normalize(t, Normalizer.Form.NFKD), "").lowercase()
/**
 * Lo que se pega en un campo de una línea. Un título copiado de una web suele traer un salto de línea delante o en medio: el campo solo
 * enseña una línea y lo pegado parece invisible, y además no se encuentra nada. También se quitan los caracteres que no se ven.
 */
fun oneLine(t: String): String {
    if (t.none { it < ' ' || it.code in 0x7f..0xa0 || it.code in 0x2000..0x200b || it.code in 0x200e..0x200f || it.code in 0x2028..0x202f || it.code in 0x2060..0x2064 || it == '\u3000' || it == '\ufeff' }) return t
    val s = StringBuilder(t.length)
    for (c in t) when {
        c == '\u200b' || c.code in 0x200e..0x200f || c.code in 0x202a..0x202e || c.code in 0x2060..0x2064 || c == '\ufeff' -> {}
        c.isWhitespace() || c == '\u00a0' || c == '\u202f' || c == '\u0085' -> if (s.isNotEmpty() && s.last() != ' ') s.append(' ')
        c.isISOControl() -> {}
        else -> s.append(c)
    }
    return s.toString()
}

/** Un texto donde buscar, preparado una vez. */
class Pajar(t: String) {
    internal val raw = plainly(t).replace('\n', ' ')
    /** Solo letras y números, con un espacio entre palabras y en las puntas. */
    internal val words = StringBuilder(raw.length + 2).append(' ').apply { for (c in raw) if (c.isLetterOrDigit()) append(c) else if (c != '\'' && c != '’' && last() != ' ') append(' '); if (last() != ' ') append(' ') }.toString()
    override fun toString() = raw
}
/** Lo que se busca. Vale si aparece tal cual o, sin contar los signos, si están todas sus palabras: «titulo 1 - 4» encuentra «¡¡Título!! 1-4». */
class Buscado(t: String) {
    private val hay = Pajar(oneLine(t)); private val raw = hay.raw.trim(); private val parts = hay.words.trim().split(' ').filter { it.isNotEmpty() }
    fun isEmpty() = raw.isEmpty(); fun isNotEmpty() = raw.isNotEmpty()
    // un número va entero: buscar el 1 no tiene que traer el 10
    fun hits(p: Pajar) = raw.isEmpty() || raw in p.raw || parts.isNotEmpty() && parts.all { w -> (if (w.all(Char::isDigit)) " $w " else " $w") in p.words }
    fun hits(t: String) = raw.isEmpty() || hits(Pajar(t))
    override fun equals(other: Any?) = other is Buscado && other.raw == raw; override fun hashCode() = raw.hashCode(); override fun toString() = raw
}

/**
 * Qué más preguntar a una web cuando lo escrito no da con ello: muchas no encuentran un título si lleva signos. `got`: lo que ha respondido.
 * Vacío si no hace falta. Si ha respondido algo que no se parece, solo se prueba sin los signos; si no ha respondido nada, también con sus palabras largas.
 */
fun simpler(query: String, got: List<Rec>): List<String> {
    val more = searches(query).filter { !it.equals(query.trim(), true) }; val signs = query.any { !it.isLetterOrDigit() && it != ' ' }
    return if (got.isEmpty()) more else if (signs && got.none { titleMatch(query, it.str("title") ?: "") <= Parecido.LIKE }) more.take(1) else emptyList()
}
private val WRITER = Regex("(?<!\\p{L})(?:autor(?:es|a)?|authors?|artistas?|artists?|mangakas?)(?!\\p{L})", RegexOption.IGNORE_CASE)
/** ¿Es el filtro de texto de una fuente donde se escribe un autor? */
fun asksAuthor(name: String) = WRITER.containsMatchIn(name)
/** Quién firma un manga, un nombre por persona, como los escribe su fuente. */
fun signedBy(m: Rec): List<String> = listOfNotNull(m.str("author"), m.str("artist")).flatMap { it.split(',', ';', '&', '/', '、', '|', '\n') }.map { it.trim() }.filter { it.isNotEmpty() && !isNobody(it) }.distinctBy { it.lowercase() }
