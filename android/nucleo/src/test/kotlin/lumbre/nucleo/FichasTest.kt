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
        for ((x, y) in listOf("Fyodor Dostoevsky" to "Fiódor Dostoyevski", "Fyodor Dostoevsky" to "Fedor Dostoievski", "Fyodor Dostoevsky" to "Fjodor Dostojewskij", "Fiódor Mijáilovich Dostoyevski" to "Fyodor Mikhailovich Dostoevsky", "F. M. Dostoievsky" to "Fédor Dostoïevski", "Fyodor Dostoevsky" to "Фёдор Михайлович Достоевский", "Antón Chéjov" to "Anton Chekhov", "Anton Tschechow" to "Anton Chekhov", "León Tolstói" to "Leo Tolstoy", "Lev Tolstoj" to "León Tolstói", "Julio Verne" to "Jules Verne", "Karl Marx" to "Carlos Marx", "Nikolái Gógol" to "Nikolai Gogol", "DOSTOYEVSKY, Fyodor" to "Fiodor Dostoievski")) assertTrue(samePerson(x, y), "$x / $y")
        for ((x, y) in listOf("Marie Curie" to "Mario Curie", "Ana Marín" to "Ana Martín", "Juan García" to "José García", "Fyodor Dostoevsky" to "Fyodor Sologub", "Leo Tolstoy" to "Alexei Tolstoy", "Stephen King" to "Owen King")) assertFalse(samePerson(x, y), "$x / $y")
        assertEquals(listOf("GM", "JT", "MC", "H", "?"), listOf("Gabriel García Márquez", "J. R. R. Tolkien", "Miguel de Cervantes", "Homero", "—").map(::initials))
    }
    @Test fun `las fechas y las comas de los catalogos`() {
        for ((x, y) in listOf("Dostoyevsky, Fyodor, 1821-1881" to "Fyodor Dostoyevsky", "Dostoyevsky, Fyodor, 1821-1881, Garnett, Constance, 1861-1946" to "Fyodor Dostoyevsky, Constance Garnett", "Dostoyevsky, Fyodor, Garnett, Constance" to "Fyodor Dostoyevsky, Constance Garnett", "García Márquez, Gabriel, 1927-" to "Gabriel García Márquez", "Fyodor Dostoevsky (1821-1881)" to "Fyodor Dostoevsky",
            "Fyodor Dostoevsky 1821-1881" to "Fyodor Dostoevsky", "Fyodor Dostoevsky, 11 de noviembre de 1821" to "Fyodor Dostoevsky", "1866" to "", "1821-1881" to "", "2010-05-03" to "", "Homero, siglo VIII a. C." to "Homero", "King, Stephen, 1947-, author" to "Stephen King", "Fyodor Dostoevsky, Fyodor" to "Fyodor Dostoevsky", "Dostoevsky, Fyodor" to "Fyodor Dostoevsky", "Fyodor Dostoevsky, Dostoyevski" to "Fyodor Dostoevsky",
            "Martin Luther King, Jr." to "Martin Luther King Jr.", "Ana Ruiz, Luis Gil" to "Ana Ruiz, Luis Gil", "Ruiz, Ana; Gil, Luis" to "Ana Ruiz, Luis Gil", "José Ortega y Gasset" to "José Ortega y Gasset", "Ana Ruiz, Luis Gil y Eva Sanz" to "Ana Ruiz, Luis Gil, Eva Sanz", "村上春樹" to "村上春樹", "Homero" to "Homero", "" to "")) assertEquals(y, people(x), x)
        // lo que escribió el usuario no se da la vuelta, pero las fechas y los trozos sobran igual
        assertEquals("Platón, Homero", people("Platón, Homero", false)); assertEquals("Fyodor Dostoevsky", people("Fyodor Dostoevsky, Fyodor, 1821-1881", false))
        for (x in listOf("Fyodor Dostoevsky", "Gabriel García Márquez, Mario Vargas Llosa", "J. R. R. Tolkien")) assertEquals(x, people(people(x)))
    }
    @Test fun `todas las formas de un autor van juntas`() {
        fun f(n: String, vararg t: String) = Firma(n, t.toList())
        fun names(l: List<Firma>, no: Set<String> = emptySet()) = circles(l, no).map { g -> g.map { it.name } }
        val l = listOf(f("Fyodor Dostoevsky", "Crimen y castigo", "El idiota"), f("Fiódor Dostoyevski", "Los demonios"), f("Dostoevsky", "Noches blancas"), f("Fyodor", "El idiota"), f("Фёдор Достоевский", "Игрок"), f("Ana Ruiz", "Uno"), f("Homero", "Ilíada"))
        val g = names(l).single(); assertEquals("Fyodor Dostoevsky", g[0]); assertEquals(setOf("Fyodor Dostoevsky", "Fiódor Dostoyevski", "Dostoevsky", "Fyodor", "Фёдор Достоевский"), g.toSet())
        assertEquals(4, names(l.map { if (it.name == "Fyodor") f("Fyodor", "Otro libro") else it }).single().size, "un nombre de pila suelto no basta")
        assertEquals(3, names(l, setOf(pairOf("Fyodor Dostoevsky", "Dostoevsky"), pairOf("Fyodor Dostoevsky", "Fyodor"))).single().size)
        assertEquals(emptyList(), names(listOf(f("Juan García"), f("José García"), f("J. García"), f("García")))); assertEquals(emptyList(), names(listOf(f("Homero"), f("Platón"), f("Autor 1"), f("Autor 10"), f("1821-1881"), f("1821, 1881"), f("Fjodor (1821-1881)"))))
        val many = (0 until 800).map { f("Nombre${it / 26 / 26}x Apellido${'a' + it % 26}${'a' + it / 26 % 26}z", "t$it") }; val t = System.nanoTime(); circles(many); assertTrue((System.nanoTime() - t) / 1_000_000 < 4000, "800 autores")
        assertEquals("Fyodor Dostoevsky", inLatin("Фёдор Михайлович Достоевский", listOf("F. M. Dostoevsky", "Fyodor Dostoevsky", "DOSTOEVSKY", "Andrew MacAndrew", "Fyodor Dostoevsky", "Fiodor Dostoievski"))); assertEquals("村上春樹", inLatin("村上春樹", listOf("Haruki Murakami")))
    }
    @Test fun `se acuerda de los nombres elegidos`() {
        val s = MemoryStore(); learn(s, "F. Dostoievski", "Fiódor Dostoyevski"); assertEquals("Fiódor Dostoyevski, Ana", called("F. Dostoievski, Ana", aliasesOf(s)))
        val back = learn(s, "Fiódor Dostoyevski", "Fyodor Dostoevsky"); assertEquals(mapOf("F. Dostoievski" to "Fyodor Dostoevsky", "Fiódor Dostoyevski" to "Fyodor Dostoevsky"), aliasesOf(s)); back(); assertEquals(mapOf("F. Dostoievski" to "Fiódor Dostoyevski"), aliasesOf(s))
        learn(s, "Fyodor", "Fyodor Dostoevsky"); assertEquals(1, aliasesOf(s).size); learn(s, "Fiódor Dostoyevski", "F. Dostoievski"); assertEquals(mapOf("Fiódor Dostoyevski" to "F. Dostoievski"), aliasesOf(s).filterKeys { it != "F. Dostoievski" }); assertEquals("F. Dostoievski", called("F. Dostoievski", aliasesOf(s)))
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
