package lumbre.nucleo

import kotlinx.serialization.json.JsonObject
import kotlin.test.*

class BuscarTest {
    private fun m(vararg p: Pair<String, String>) = JsonObject(p.associate { (k, v) -> k to j(v) })
    @Test fun `lo pegado se queda en una linea`() {
        assertEquals("Título 1 - 4", oneLine("\n  Título\r\n1 - 4".trimEnd())); assertEquals("a b", oneLine("a\u00a0\u200bb")); assertEquals("sin cambios ", oneLine("sin cambios ")); assertEquals("", oneLine("\n"))
        assertEquals("👩‍🚀", oneLine("👩‍🚀")) // los emojis compuestos no se rompen
    }
    @Test fun `los signos no estorban al buscar`() {
        val t = "¡¡La Señal!! 1-4"; for (q in listOf("la señal", "¡La señal! 1 - 4", "LA SENAL 1 – 4", "senal 4", "¡", "\nLa Señal!!\n1-4", " señal ", "señal！！")) assertTrue(Buscado(q).hits(t), q)
        for (q in listOf("la señora", "señal 5", "eñal 4 2")) assertFalse(Buscado(q).hits(t), q)
        assertTrue(Buscado("cap 1").hits("Capítulo 1")); assertFalse(Buscado("cap 1").hits("Capítulo 10"))
        assertTrue(Buscado("").hits("x")); assertTrue(Buscado("??").hits("¿Qué??")); assertFalse(Buscado("??").hits("Nada")); assertTrue(Buscado("進撃").hits("進撃の巨人")); assertTrue(Buscado("dont").hits("Don't stop")); assertEquals(Buscado("A "), Buscado("a"))
    }
    @Test fun `a una web se le pregunta otra vez sin signos`() {
        assertEquals("la senal 1 4", simpler("¡La señal! 1 - 4", emptyList()).first()); assertTrue(simpler("¡La señal!", listOf(m("title" to "La señal"))).isEmpty())
        assertEquals(1, simpler("¡La señal!", listOf(m("title" to "Otra cosa distinta"))).size); assertTrue(simpler("la torre", listOf(m("title" to "Otra cosa distinta"))).isEmpty()); assertTrue(simpler("torre", emptyList()).isEmpty())
    }
    @Test fun `quien firma y donde se escribe`() {
        assertEquals(listOf("Ana Ruiz", "Luis Gil"), signedBy(m("author" to "Ana Ruiz, Luis Gil", "artist" to "ana ruiz"))); assertTrue(signedBy(m("author" to "")).isEmpty())
        for (x in listOf("Autor", "Author", "Autor(es)", "Author/Artist", "Nombre del autor")) assertTrue(asksAuthor(x), x); for (x in listOf("Autoría", "Año", "Título")) assertFalse(asksAuthor(x), x)
    }
}
