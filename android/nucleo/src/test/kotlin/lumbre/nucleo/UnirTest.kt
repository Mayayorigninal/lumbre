package lumbre.nucleo

import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class UnirTest {
    private fun ch(name: String, n: Double?, tag: String? = null) = Chapter(File("$name.cbz"), name, n, 0, tag)
    private fun web(vararg c: Triple<String, String, Double>) = c.map { (u, n, x) -> JsonObject(mapOf("url" to j(u), "name" to j(n), "number" to j(x))) }
    private fun manga(title: String, source: String, chapters: List<Rec>, vararg more: Pair<String, JsonElement>) = JsonObject(mapOf("id" to j("$source:/m"), "source" to j(source), "url" to j("/m"), "title" to j(title), "chapters" to JsonArray(chapters)) + more)
    private fun of(m: Rec, s: Serie) = union(m, s) { m.objs("chapters") }

    @Test fun `la huella es la de Mihon`() = assertEquals("900150", chapterTag("abc"))
    @Test fun `reconoce el mismo manga`() {
        val list = web(Triple("/c2", "Capítulo 2", 2.0), Triple("/c1", "Capítulo 1", 1.0)); val m = manga("¿Dónde está: Luna?", "5", list)
        val s = Serie("Mihon", "Web (ES)", "¿Dónde está_ Luna_", "", null, listOf(ch("Capítulo 1", 1.0, chapterTag("/c1"))))
        assertEquals(Union.SURE, of(m, s))
        // el mismo título en otro idioma u otra web: sus capítulos son otros
        assertEquals(Union.MAYBE, of(m, Serie("Mihon", "Web (EN)", s.title, "", null, listOf(ch("Chapter 1", 1.0, chapterTag("/en/c1"))))))
        assertEquals(Union.MAYBE, of(m, Serie("Kotatsu", "WEB", s.title, "", null, listOf(ch("Capítulo 1", 1.0)))))
        assertEquals(Union.NO, of(m, Serie("Mihon", "Web (ES)", "Luna", "", null, s.chapters)))
        // lo que dice el usuario manda
        val no = joined(m, s.url, false); assertEquals(Union.NO, of(no, s)); assertEquals(Union.SURE, of(joined(no, s.url, true), s)); assertEquals(emptyList(), joined(no, s.url, true).strs("nodisp"))
        assertEquals(Union.SURE, of(joined(m, "Mihon/Web (ES)/Luna", true), Serie("Mihon", "Web (ES)", "Luna", "", null, s.chapters)))
        val k = Serie("Kotatsu", "WEB", "Luna", "", null, listOf(ch("1", 1.0))); assertEquals(Union.SURE, of(manga("Luna", KOTATSU + "WEB", list), k))
        assertEquals(Union.NO, of(manga("Luna", HERE, list), k)); assertEquals(Union.NO, of(manga("", "5", list), Serie("Mihon", "Web (ES)", "___", "", null, s.chapters)))
        val long = "一".repeat(100); assertEquals(Union.SURE, of(manga(long, "5", list), Serie("Mihon", "Web (ES)", long.take(79), "", null, s.chapters)))
    }
    @Test fun `cada archivo con su capítulo`() {
        // dos versiones del mismo capítulo: la huella dice cuál es
        val list = web(Triple("/b3", "Capítulo 3", 3.0), Triple("/a3", "Capítulo 3", 3.0), Triple("/c10", "Capítulo 10.1", 10.100000381), Triple("/x", "Extra", -1.0))
        val s = Serie("Mihon", "Web (ES)", "Luna", "", null, listOf(ch("A 3", 3.0, chapterTag("/a3")), ch("viejo", 10.1, "ffffff")))
        assertEquals(mapOf("/a3" to "A 3"), filesOf(list, listOf(s)).mapValues { it.value.name }) // el que ya no está en la web no se confunde con otro
        val k = Serie("Kotatsu", "WEB", "Luna", "", null, listOf(ch("3", 3.0), ch("10", 10.1), ch("EXTRA", null), ch("Otro", null), ch("99", 99.0)))
        assertEquals(mapOf("/b3" to "3", "/c10" to "10", "/x" to "EXTRA"), filesOf(list, listOf(k)).mapValues { it.value.name })
        assertEquals("A 3", filesOf(list, listOf(s, k)).getValue("/a3").name); assertEquals(emptyMap(), filesOf(list, emptyList()))
    }
    @Test fun `lo unido a mano pasa a la fuente nueva`() {
        val s = MemoryStore(); val l = Lista(s, object : Fuentes { override fun call(method: String, args: JsonObject) = JsonNull; override fun file(method: String, args: JsonObject) = error("") })
        val old = joined(manga("Luna", "5", web(Triple("/c1", "1", 1.0))), "Mihon/Web/Luna", true); s.put("mangas", old)
        val n = l.migrate(old, JSON.parseToJsonElement("""{"source":"6","url":"/n","title":"Luna"}""").jsonObject, JsonObject(mapOf("title" to j("Luna"), "chapters" to JsonArray(web(Triple("/n1", "1", 1.0))))))
        assertEquals(listOf("Mihon/Web/Luna"), n.strs("disp")); assertEquals(listOf("Mihon/Web/Luna"), summary(n).strs("disp"))
    }
}
