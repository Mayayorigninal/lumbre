package lumbre.nucleo

import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FichasTest {
    @Test fun `el mismo autor escrito distinto`() {
        for ((x, y) in listOf("Gabriel García Márquez" to "Gabriel Garcia Marquez", "Gabriel García Márquez" to "G. García Márquez", "J. R. R. Tolkien" to "John Ronald Reuel Tolkien", "J.R.R. Tolkien" to "J. R. R. Tolkien", "Miguel de Cervantes" to "Cervantes, Miguel", "Gabriel García" to "Gabriel García Márquez")) { assertTrue(samePerson(x, y), "$x / $y"); assertTrue(samePerson(y, x)) }
        for ((x, y) in listOf("Isabel Allende" to "Salvador Allende", "Ana María Matute" to "Ana Matute López", "Cervantes" to "Miguel de Cervantes", "J. K. Rowling" to "J. R. R. Tolkien", "Alejandro Dumas" to "Alejandro Casona", "Autor 1" to "Autor 10", "Grupo 3" to "Grupo 4", "" to "")) assertEquals(false, samePerson(x, y), "$x / $y")
        assertEquals(listOf("GM", "JT", "MC", "H", "?"), listOf("Gabriel García Márquez", "J. R. R. Tolkien", "Miguel de Cervantes", "Homero", "—").map(::initials))
    }
    @Test fun nadie() {
        for (x in listOf("Administrador", "Un-named", "12345", "user123", "HP", "www.ejemplo.com", "ana@correo.es", "Adobe InDesign CS5", "PScript5.dll", "0", "?", "calibre", "Usuario de Windows", "tesis.doc", "DESKTOP-4F2K1")) assertTrue(isNobody(x), x)
        for (x in listOf("Miguel de Cervantes", "Platón", "村上春樹", "J. K. Rowling", "bell hooks", "Homero", "Stendhal")) assertFalse(isNobody(x), x)
    }
    @Test fun nombres() {
        assertEquals("Stephen King", person("King, Stephen")); assertEquals("Martin Luther King, Jr.", person("Martin Luther King, Jr.")); assertEquals("Ana Ruiz, Luis Gil", people("Ruiz, Ana; Gil, Luis")); assertEquals("Ana Ruiz, Luis Gil", people("Ana Ruiz, Luis Gil")); assertEquals("Terry Pratchett, Neil Gaiman", people("Terry Pratchett & Neil Gaiman"))
        assertTrue(isPerson("Gabriel García Márquez") && isPerson("Miguel de Cervantes")); for (x in listOf("Tema 3", "El Quijote", "Introducción al Derecho", "apuntes de clase")) assertFalse(isPerson(x), x)
        fun f(n: String) = fromName(n).let { it.title to it.author }
        assertEquals("Cien años de soledad" to "Gabriel García Márquez", f("Cien años de soledad -- García Márquez, Gabriel -- 1967 -- Editorial -- 0a1b2c -- Anna’s Archive.pdf"))
        assertEquals("Dune" to "Frank Herbert", f("Dune (Frank Herbert) (z-lib.org).epub")); assertEquals("Dune" to "Frank Herbert", f("Frank Herbert - Dune.epub")); assertEquals("Dune" to "Frank Herbert", f("Dune - Frank Herbert.epub"))
        assertEquals("Tema 3 - Apuntes" to "", f("Tema 3 - Apuntes.pdf")); assertEquals("Recibo" to "", f("Recibo (1).pdf")); assertEquals("Don Quijote" to "Cervantes", f("Cervantes - Don Quijote.pdf")); assertEquals("Factura - Luz Enero" to "", f("Factura - LUZ Enero.pdf").let { it.first.replace("LUZ", "Luz") to it.second })
        val m = credible(Meta("Microsoft Word - tesis_final.doc", "Administrador"), "Tesis - Ana Ruiz.pdf"); assertEquals("Tesis" to "Ana Ruiz", m.title to m.author)
        assertEquals("1984", credible(Meta("1984", "George Orwell"), "x.epub").title); assertEquals("Lo que dice" to "", credible(Meta("Lo que dice", "12"), "otra cosa - Ana Ruiz.pdf").let { it.title to it.author })
    }
    @Test fun series() {
        fun s(t: String) = slotOf(t)?.let { Triple(it.series, it.pos, it.sure) }
        assertEquals(Triple("Berserk", "7", true), s("Berserk Volume 07")); assertEquals(Triple("Historia de España", "2", true), s("Historia de España. Tomo II")); assertEquals(Triple("Mundodisco", "2", true), s("La luz fantástica (Mundodisco, #2)")); assertEquals(Triple("Discworld", "2", false), s("Discworld 02 - The Light Fantastic")); assertEquals(Triple("Mundodisco", "3", true), s("[Mundodisco 03] Ritos iguales"))
        for (x in listOf("1984", "Fahrenheit 451", "Cálculo 3ed", "Física, 2ª edición", "Second Edition 2", "220-1101", "Recibo (1)", "Informe 2023", "Historia (2019)")) assertNull(s(x)?.takeIf { it.third }, x)
        var n = 0; fun v(t: String, a: String = "", ser: String = "", pos: String = "") = Volume("${n++}", t, a, "$t.epub", ser, pos)
        val l = listOf(v("Discworld 01 - El color de la magia", "Terry Pratchett"), v("Discworld 02 - La luz fantástica", "Terry Pratchett"), v("Fahrenheit 451", "Ray Bradbury"), v("Blade Runner 2049"), v("Dune 2", "Frank Herbert"), v("Berserk Volumen 7"), v("A 1", "X Uno"), v("Marte", "K", "Trilogía Marciana", "1"), v("Marte 2", "K", "trilogia marciana", "2"), v("Marte 3", "K", "Trilogía Marciana", "3"))
        val p = seriesIn(l, emptySet()); assertEquals(listOf("Berserk", "Discworld", "Trilogía Marciana"), p.map { it.name }); assertTrue(p[2].merge && p[2].list.size == 1); assertEquals(listOf("1", "2"), p[1].list.map { it.second })
        assertEquals(listOf("Berserk", "Trilogía Marciana"), seriesIn(l, setOf("discworld")).map { it.name })
        // dos series con el mismo nombre no se confunden; un nombre que usan muchos autores no es una serie
        val two = seriesIn(listOf(v("Cuentos 1", "Ana Ruiz"), v("Cuentos 2", "Ana Ruiz"), v("Cuentos 1", "Luis Gil"), v("Cuentos 2", "Luis Gil")), emptySet()); assertEquals(2, two.size); assertEquals(2, two.map { it.key }.toSet().size)
        assertEquals(1, seriesIn(listOf(v("Cuentos 1", "Ana Ruiz"), v("Cuentos 2", "Ana Ruiz"), v("Cuentos 1", "Luis Gil"), v("Cuentos 2", "Luis Gil")), setOf(two[0].key)).size)
        assertEquals(0, seriesIn((0..60).map { v("Libro de relleno $it", "Autor ${"abcdefghij"[it % 10]}") }, emptySet()).size)
        assertEquals(0, seriesIn(listOf(v("Cuentos 1", "Ana Ruiz"), v("Cuentos 2", "Luis Gil")), emptySet()).size, "autores distintos")
    }
    @Test fun papeles() {
        fun b(f: String, p: Int, vararg x: Pair<String, String>) = JsonObject(mapOf("format" to j(f), "pages" to j(p)) + x.map { (k, v) -> k to j(v) })
        assertTrue(isPaper(b("pdf", 3))); assertFalse(isPaper(b("pdf", 300))); assertFalse(isPaper(b("epub", 3))); assertFalse(isPaper(b("pdf", 0))); assertFalse(isPaper(b("pdf", 3, "kind" to "book"))); assertTrue(isPaper(b("epub", 900, "kind" to "doc"))); assertFalse(isPaper(b("cbz", 3))); assertFalse(isPaper(b("pdf", 3, "manga" to "x")))
        val f = File.createTempFile("papel", ".txt"); try { f.writeText("a".repeat(5000)); assertEquals(3, pagesOf(f, "txt")); f.writeText("<p>" + "b".repeat(1000)); assertEquals(1, pagesOf(f, "html")); f.writeText("roto"); assertEquals(0, pagesOf(f, "docx")) } finally { f.delete() }
        val d = File("../../tests/samples"); for (n in listOf("quijote.docx", "quijote.odt", "quijote.rtf")) File(d, n).takeIf { it.exists() }?.let { assertTrue(pagesOf(it, n.substringAfter('.')) > 0, n) }
    }
    @Test fun isbn() {
        assertEquals(listOf("9788497592208", "0306406152"), isbns("ISBN: 978-84-9759-220-8 y también 0-306-40615-2, no 978-84-9759-220-9 ni 1234567890")); assertEquals(emptyList(), isbns("Tel. 600 123 456, pedido 0000000000"))
    }
    @Test fun openLibrary() {
        val asked = ArrayList<String>(); val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/search.json") { x -> val q = x.requestURI.query; asked += q; val body = when { "isbn=" in q -> """{"docs":[{"title":"Dune","author_name":["Frank Herbert"],"cover_i":7,"series_name":["Dune"],"series_position":["1"]}]}"""; "fantastic" in q -> """{"docs":[{"title":"The Light Fantastic","author_name":["Terry Pratchett"],"series_name":["Discworld"],"series_position":["2"]},{"title":"Light","author_name":["Otro"]}]}"""; "poemas" in q -> """{"docs":[{"title":"Poemas","author_name":["Uno A"]},{"title":"Poemas","author_name":["Dos B"]}]}"""; else -> """{"docs":[]}""" }.toByteArray(); x.sendResponseHeaders(200, body.size.toLong()); x.responseBody.use { it.write(body) } }
        s.start(); try {
            val o = OpenLibrary("http://127.0.0.1:${s.address.port}")
            assertEquals("Dune", o.find("9788497592208", "lo que sea", "")!!.series); val f = o.find(null, "The Light Fantastic", "Pratchett")!!; assertEquals("Discworld" to "2", f.series to f.pos)
            assertNull(o.find(null, "Poemas", ""), "dos libros con el mismo título: no se adivina"); assertNull(o.find(null, "No existe", ""))
            assertTrue(asked.none { "@" in it })
        } finally { s.stop(0) }
    }
    @Test fun `ordenar una serie conserva sus numeros si los tenia`() {
        assertEquals(listOf("5", "6", "7,5", "10"), numbersFor(listOf("10", "7,5", "5", "6"))); assertEquals(listOf("1", "2", "3"), numbersFor(listOf("4", "", "2"))); assertEquals(listOf("1", "2"), numbersFor(listOf("3", "3.0"))); assertTrue(numbersFor(emptyList()).isEmpty())
    }
}
