package lumbre.nucleo

import kotlinx.serialization.json.JsonElement
import java.security.MessageDigest

// Un manga de la lista y lo que ya hay de él en el dispositivo (Ajenos.kt): qué series son suyas y qué archivo es cada capítulo.
// Lo que decide el usuario va en el manga y se sincroniza: `disp`, series unidas a mano; `nodisp`, separadas. Son `Serie.url`, iguales en todas partes.

/** SURE: es el mismo sin duda. MAYBE: se llama igual, pero puede ser otra web u otro idioma: decide el usuario. */
enum class Union { NO, MAYBE, SURE }

/** Con qué termina Mihon el nombre de un capítulo: distingue dos que se llamen igual. */
fun chapterTag(url: String) = MessageDigest.getInstance("MD5").digest(url.toByteArray()).hex().take(6)
fun titleKey(m: Rec) = plain(m.str("title"))
private fun sameTitle(a: String, s: Serie): Boolean {
    val b = s.key
    // el nombre de una carpeta no puede pasar de 240 bytes: los títulos muy largos llegan cortados
    return b.isNotEmpty() && (a == b || s.title.toByteArray().size > 200 && a.startsWith(b))
}
/** `key`: el título del manga con `titleKey`. `chapters`: los suyos; solo se piden si el título coincide. */
fun union(m: Rec, s: Serie, key: String = titleKey(m), chapters: () -> List<Rec>): Union = when {
    m.str("source") == HERE || s.url in m.strs("nodisp") -> Union.NO
    s.url in m.strs("disp") -> Union.SURE
    !sameTitle(key, s) -> Union.NO
    m.str("source") == KOTATSU + s.source && s.app == "Kotatsu" -> Union.SURE
    s.chapters.any { it.tag != null } && chapters().mapTo(HashSet()) { chapterTag(it.str("url") ?: "") }.let { t -> s.chapters.any { it.tag in t } } -> Union.SURE
    else -> Union.MAYBE
}
/** El archivo de cada capítulo, por su dirección: primero por la huella, luego por número y, si no hay, por nombre. */
fun filesOf(chapters: List<Rec>, l: List<Serie>): Map<String, Chapter> {
    val out = LinkedHashMap<String, Chapter>(); if (l.isEmpty() || chapters.isEmpty()) return out
    val byTag = HashMap<String, String>(); val byNumber = HashMap<Double, String>(); val byName = HashMap<String, String>()
    for (c in chapters) { val u = c.str("url") ?: continue; byTag[chapterTag(u)] = u; numberOf(c)?.let { byNumber.putIfAbsent(it, u) }; plain(c.str("name")).ifEmpty { null }?.let { byName.putIfAbsent(it, u) } }
    val left = ArrayList<Pair<Chapter, Boolean>>()
    for (s in l) { val exact = s.chapters.any { it.tag != null && it.tag in byTag }; for (c in s.chapters) { val u = c.tag?.let(byTag::get); if (u != null) out.putIfAbsent(u, c) else left += c to exact } }
    for ((c, exact) in left) {
        if (exact && c.tag != null) continue // la serie es de esta misma web, así que ese capítulo ya no está en ella
        val u = c.number?.let { byNumber[Math.floor(it * 1000 + .5) / 1000] } ?: (if (c.number == null) byName[plain(c.name)] else null) ?: continue
        out.putIfAbsent(u, c)
    }
    return out
}
/** Apunta que una serie es (o no es) este manga. */
fun joined(m: Rec, serie: String, on: Boolean): Rec = m.with("disp" to list(m, "disp", serie, on), "nodisp" to list(m, "nodisp", serie, !on))
private fun list(m: Rec, k: String, x: String, on: Boolean): JsonElement = j((m.strs(k) - x + if (on) listOf(x) else emptyList()).distinct())
