package lumbre.nucleo

import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CompararTest {
    private fun ch(vararg n: Double) = n.map { JsonObject(mapOf("url" to j("/$it"), "number" to j(it), "date" to j((it * 10).toLong()))) }
    @Test fun titulos() {
        assertEquals("la espada de papel", bareTitle("[Color] La Espadá de Papel! (2024)"))
        assertEquals(1.0, likeness("La espada de papel", "LA ESPADA DE PAPEL [HQ]"))
        assertTrue(likeness("Dr. Stone", "Dr Stone") >= ALIKE); assertTrue(likeness("Naruto", "Boruto") < ALIKE)
        assertTrue(likeness("La torre", "La torre: el regreso").let { it in PERHAPS..ALIKE }, "una continuación no es lo mismo, pero se enseña")
        assertTrue(likeness("Uno", "Un oso polar en la nieve") < PERHAPS); assertEquals(0.0, likeness("", "x"))
        assertEquals("進撃の巨人", bareTitle("【全話】進撃の巨人"))
        assertEquals("solo", bareTitle("(Solo)"))
    }
    @Test fun busquedas() {
        assertEquals(listOf("Re: Zero (HQ) desde cero", "re zero desde cero", "desde zero", "desde"), searches("Re: Zero (HQ) desde cero"))
        assertEquals(listOf("Uno"), searches("Uno"))
    }
    @Test fun huecos() {
        val s = spread(ch(1.0, 2.0, 4.0, 4.5, 7.0)); assertEquals(5, s.count); assertEquals(7.0, s.top); assertEquals(3, s.gaps); assertEquals(70, s.last)
        assertEquals(0, spread(ch(20240101.0, 20240102.0, 20240103.0)).gaps); assertEquals(null, spread(emptyList()).top)
        val l = listOf(spread(ch(1.0, 2.0, 3.0)), spread(ch(1.0, 3.0, 4.0)), spread(ch(1.0, 2.0, 3.0, 4.0))).sortedWith(BEST); assertEquals(listOf(0, 1, 0), l.map { it.gaps }); assertEquals(4, l[0].count)
    }
    @Test fun parejas() { assertEquals(listOf(2.0, 3.0), common(ch(3.0, 2.0, 1.0), ch(5.0, 3.0, 2.0)).map { it.first.num("number") }) }
}
