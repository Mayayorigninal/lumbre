package lumbre.nucleo

import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

/** Cambiar de fuente sin perder nada, deshacerlo y enterarse en otro dispositivo. */
class CambioTest {
    private fun o(vararg p: Pair<String, JsonElement>) = JsonObject(mapOf(*p))
    private fun ch(u: String, n: Double?, name: String = "Capítulo ${n?.let(::plainNumber)}") = o("url" to j(u), "name" to j(name), "number" to j(n ?: -1.0))
    private fun list(vararg c: Rec) = JsonArray(c.toList().asReversed())
    private val none = object : Fuentes { override fun call(method: String, args: JsonObject) = JsonNull; override fun file(method: String, args: JsonObject): File = error("") }
    private val to = o("source" to j("2"), "url" to j("/b"), "sourceName" to j("B"))
    private fun old(read: List<String>, chapters: JsonArray) = o("id" to j("1:/a"), "source" to j("1"), "url" to j("/a"), "title" to j("A"), "sourceName" to j("Antes"), "cats" to j(listOf("c")), "added" to j(5), "read" to j(read), "chapters" to chapters)

    @Test fun `temporadas, trozos y extras`() {
        val read = { r: List<String>, a: JsonArray, b: JsonArray -> match(old(r, a), b.map { it.jsonObject }).read.toSet() }
        val one = list(*(1..25).map { ch("/$it", it.toDouble()) }.toTypedArray()); val two = list(*(1..2).flatMap { s -> (1..25).map { ch("/s$s/$it", it.toDouble()) } }.toTypedArray())
        assertEquals((1..25).map { "/s1/$it" }.toSet(), read((1..25).map { "/$it" }, one, two), "la segunda temporada sigue sin leer")
        assertEquals((1..25).map { "/s1/$it" }.toSet() + "/s2/1", read((1..25).map { "/s1/$it" } + "/s2/1", two, two))
        val named = list(ch("/x1", null, "Season 1 Chapter 1"), ch("/x2", null, "Season 1 Chapter 2"), ch("/y1", null, "Season 2 Chapter 1")); assertEquals(setOf("/s2/1"), read(listOf("/y1"), named, list(ch("/s1/1", 1.0, "S1 Cap. 1"), ch("/s2/1", 1.0, "S2 Cap. 1"), ch("/s2/2", 2.0, "S2 Cap. 2"))))
        val split = list(ch("/9", 9.0), ch("/10a", 10.1), ch("/10b", 10.2), ch("/10x", 10.5), ch("/11", 11.0)); val whole = list(ch("/n9", 9.0), ch("/n10", 10.0), ch("/n11", 11.0))
        assertEquals(setOf("/9", "/10a", "/10b", "/11"), read(listOf("/n9", "/n10", "/n11"), whole, split), "el extra no se da por leído"); assertEquals(setOf("/n9"), read(listOf("/9", "/10a"), split, whole), "falta medio capítulo"); assertEquals(setOf("/n9", "/n10"), read(listOf("/9", "/10a", "/10b"), split, whole))
        assertEquals(setOf("/n1"), read(listOf("/1"), list(ch("/1", 1.0)), list(ch("/n1", null, "Capítulo 1: El río"), ch("/n2", null, "Capítulo 2"))), "la fuente nueva no da el número")
        // un capítulo 1 subido otra vez no es otra temporada
        assertEquals(1, orderOf(list(*(1..30).map { ch("/$it", it.toDouble()) }.toTypedArray(), ch("/1v2", 1.0), ch("/31", 31.0), ch("/32", 32.0)).map { it.jsonObject }).parts)
    }

    private fun start(): Pair<MemoryStore, Lista> { val s = MemoryStore(); val l = Lista(s, none)
        s.put("mangas", old(listOf("/1", "/9"), list(ch("/1", 1.0), ch("/2", 2.0), ch("/9", 9.5, "Extra"))) + mapOf("nodisp" to j(listOf("s")), "pace" to o("n" to j(7)), "lock" to j(true)))
        s.setCover(coverKey("1:/a"), "de la web".encodeToByteArray()); setOwnCover(s, "mangas", "1:/a", "mía".encodeToByteArray(), 7)
        for ((i, u) in listOf("/2", "/9").withIndex()) { s.put("books", o("id" to j("b$i"), "manga" to j("1:/a"), "chapter" to j(u), "progress" to j(.4))); s.adopt("b$i", File.createTempFile("cap", null).apply { writeText("x") }) }
        return s to l }
    private operator fun JsonObject.plus(m: Map<String, JsonElement>) = JsonObject(this.toMap() + m)
    private val there = o("title" to j("A"), "chapters" to list(ch("/n1", 1.0), ch("/n2", 2.0)))

    @Test fun `no se pierde nada y se deshace`() {
        val (s, l) = start(); val before = l.live("1:/a")!!; val p = l.move(before, to, there); val m = p.manga
        assertEquals(1, p.rest); assertEquals(listOf("/9"), m.objs("rest").map { it.str("url") }); assertEquals("Antes", m.objs("rest")[0].str("from")); assertEquals("2:/b" to "/n2", s.get("books", "b0")!!.let { it.str("manga") to it.str("chapter") }); assertEquals("2:/b", s.get("books", "b1")!!.str("manga"))
        assertEquals("mía", s.cover(coverKey("2:/b"))!!.readText()); assertTrue(m.yes("lock") && m.long("cov") > 0 && "pace" in m); assertEquals(listOf("s"), m.strs("nodisp")); assertEquals(setOf("/n1", "/9"), m.strs("read").toSet()); assertEquals("Antes", (m["prev"] as JsonObject).str("sourceName")); assertEquals(null, s.cover(coverKey("1:/a")))
        p.undo(); val back = l.live("1:/a")!!; assertEquals(before.without("u"), back.without("u", "back")); assertTrue(s.get("mangas", "2:/b")!!.deleted); assertEquals("mía", s.cover(coverKey("1:/a"))!!.readText()); assertEquals("1:/a" to "/2", s.get("books", "b0")!!.let { it.str("manga") to it.str("chapter") })
        assertTrue(resetCover(s, "mangas", "1:/a")); assertEquals("de la web", s.cover(coverKey("1:/a"))!!.readText())
        // y al volver a la fuente de antes, lo que quedó aparte vuelve a su sitio
        val n = l.move(l.live("1:/a")!!, to, there).manga; val r = l.move(n, o("source" to j("1"), "url" to j("/a"), "sourceName" to j("Antes")), o("title" to j("A"), "chapters" to before["chapters"]!!)); assertEquals(0, r.rest); assertEquals(setOf("/2", "/9"), s.booksOf("1:/a").map { it.str("chapter") }.toSet())
    }
    @Test fun `el otro dispositivo siguio leyendo`() {
        for (later in listOf(false, true)) {
            val (a, la) = start(); val (b, lb) = start(); val now = System.currentTimeMillis(); val state = { s: MemoryStore -> JsonObject(exportState(s).mapValues { JsonArray(it.value) }) }
            importState(b, state(a)); la.move(la.live("1:/a")!!, to, there, now)
            b.put("mangas", lb.live("1:/a")!!.with("read" to j(listOf("/1", "/9", "/2"))), if (later) now + 60000 else now - 60000)
            importState(a, state(b)); assertEquals(listOf("2:/b"), a.live("mangas").map { it.id }, "no vuelve el de antes"); assertTrue("/n2" in a.get("mangas", "2:/b")!!.strs("read"), "lo leído allí llega al nuevo")
            la.markRead("2:/b", listOf("/n2"), false); importState(a, state(b)); assertTrue("/n2" !in a.get("mangas", "2:/b")!!.strs("read"), "y no se repite")
            importState(b, state(a)); assertEquals(listOf("2:/b"), b.live("mangas").map { it.id })
            // volver a añadirlo a propósito sí vale
            lb.follow(o("id" to j("1:/a"), "source" to j("1"), "url" to j("/a"), "title" to j("A"), "chapters" to JsonArray(emptyList()))); b.get("mangas", "1:/a")!!.let { b.putRaw("mangas", it.with("added" to j(now + 90000), "u" to j(now + 90000))) }
            importState(a, state(b)); assertEquals(2, a.live("mangas").size)
        }
    }
}
