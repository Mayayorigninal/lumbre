package lumbre.nucleo

import kotlinx.serialization.json.*
import java.time.*
import kotlin.test.*

class PrevistoTest {
    private val z = ZoneId.of("America/Mexico_City"); private fun ms(d: LocalDate) = d.atTime(15, 0).atZone(z).toInstant().toEpochMilli(); private fun day(t: Long?) = t?.let { Instant.ofEpochMilli(it).atZone(z).toLocalDate() }
    private val sun = LocalDate.of(2026, 12, 20)
    private fun manga(l: List<LocalDate>, vararg more: Pair<String, JsonElement>) = JsonObject(mapOf("id" to j("m"), "chapters" to JsonArray(l.sortedDescending().mapIndexed { i, d -> JsonObject(mapOf("url" to j("/$i"), "number" to j(l.size - i), "date" to j(ms(d)))) })) + more)
    private fun see(m: Rec, now: LocalDate) = foresee(m, ms(now), z)
    @Test fun `ritmos de calendario`() {
        val weeks = (0..15L).map { sun.minusWeeks(it) }
        see(manga(weeks), sun.plusDays(2)).let { assertEquals(Seguro.DAY, it.trust); assertEquals(sun.plusWeeks(1), day(it.day)); assertTrue(it.dates.size > 5 && it.dates.map(::day).zipWithNext().all { (a, b) -> a!!.plusDays(7) == b }) }
        assertEquals(sun.plusWeeks(1), day(see(manga(weeks.drop(1) + sun.plusDays(2)), sun.plusDays(3)).day), "que uno saliera tarde no cambia el día")
        assertEquals(LocalDate.of(2026, 12, 25), day(see(manga((1..11).map { LocalDate.of(2026, it, 25) }), LocalDate.of(2026, 12, 10)).day))
        val fridays = (0..12L).flatMap { listOf(sun.minusWeeks(it).minusDays(5), sun.minusWeeks(it).minusDays(2)) }; assertEquals(sun.plusDays(2), day(see(manga(fridays), sun.minusDays(1)).from))
        val rest = (0..6L).flatMap { b -> (0..2L).map { sun.minusWeeks(b * 4 + it) } }; assertEquals(sun.plusWeeks(2), day(see(manga(rest), sun.plusDays(1)).from ?: 0), "tres semanas sí y una no")
        see(manga(weeks.map { it.minusWeeks(2) }), sun.plusDays(4)).let { assertEquals(sun.minusWeeks(1), day(it.late)); assertEquals(sun.plusWeeks(1), day(it.day), "no se queda en una fecha pasada") }
    }
    @Test fun `sin fingir seguridad`() {
        val gaps = listOf(3, 17, 9, 30, 5, 22, 12, 2, 41, 8, 15, 26); var d = sun; val odd = listOf(sun) + gaps.map { d = d.minusDays(it.toLong()); d }
        see(manga(odd), sun.plusDays(1)).let { assertEquals(Seguro.LOOSE, it.trust); assertNull(it.day); assertTrue(tell(manga(odd), it, ms(sun), z).startsWith("Irregular: suele tardar entre")) }
        assertNull(see(manga(List(60) { sun }), sun).trust); assertTrue(see(manga((0..9L).map { sun.minusWeeks(30 + it) }), sun).paused)
        assertTrue(see(manga((0..9L).map { sun.minusWeeks(it) }, "status" to j("Terminado")), sun).ended); assertFalse(see(manga((0..9L).map { sun.minusWeeks(it) }, "status" to j("Publicación terminada")), sun).ended, "la traducción sigue")
        val season = (0..9L).map { sun.minusWeeks(20 + it) } + (0..9L).map { sun.minusWeeks(55 + it) }; see(manga(season), sun).let { assertTrue(it.paused); assertNotNull(it.back) }
    }
    @Test fun `lo que se sabe manda`() {
        val weeks = (0..12L).map { sun.minusWeeks(it) }
        see(manga(weeks + sun.plusDays(12)), sun.plusDays(1)).let { assertEquals(Seguro.TOLD, it.trust); assertEquals(sun.plusDays(12), day(it.day)) }
        see(manga(weeks, "pace" to JsonObject(mapOf("w" to j(listOf("3"))))), sun.plusDays(1)).let { assertEquals(Seguro.SAID, it.trust); assertEquals(sun.plusDays(3), day(it.day)) }
        assertTrue(see(manga(weeks, "pace" to JsonObject(mapOf("off" to j(true)))), sun).off); assertEquals("Sale los miércoles y domingos", sayPace(JsonObject(mapOf("w" to JsonArray(listOf(j(7), j(3))))))); assertEquals("Sale los días 10 y 25", sayPace(JsonObject(mapOf("d" to JsonArray(listOf(j(10), j(25)))))))
        assertEquals(LocalDate.of(2026, 12, 25), day(see(manga(weeks, "pace" to JsonObject(mapOf("d" to JsonArray(listOf(j(10), j(25)))))), sun.plusDays(1)).day))
        // la fuente no da fechas: cuentan los días en que Lumbre los vio
        val seen = JsonObject(mapOf("id" to j("m"), "chapters" to JsonArray(emptyList()), "news" to JsonArray(weeks.mapIndexed { i, d -> JsonObject(mapOf("url" to j("/$i"), "t" to j(ms(d)))) }))); assertEquals(sun.plusWeeks(1), day(see(seen, sun.plusDays(1)).day))
    }
    @Test fun `extras y repetidos no marcan el ritmo, y el resumen da lo mismo`() {
        val c = { u: String, n: Double, d: LocalDate -> JsonObject(mapOf("url" to j(u), "number" to j(n), "date" to j(ms(d)))) }
        val l = (0..14L).flatMap { val n = 20.0 - it; val d = sun.minusWeeks(it); listOf(c("/a$it", n, d), c("/b$it", n, d.plusDays(3 % (it + 1))), c("/x$it", n - .5, d.minusDays(2))) }; val m = JsonObject(mapOf("id" to j("m"), "chapters" to JsonArray(l)))
        see(m, sun.plusDays(1)).let { assertEquals(7, it.every); assertEquals(sun.plusWeeks(1), day(it.day)) }
    }
    @Test fun `cuando mirar`() {
        val m = manga((0..15L).map { sun.minusWeeks(it) }); val at = { d: Long, last: Long -> val now = ms(sun.plusDays(d)); due(see(m, sun.plusDays(d)), now - last * HOUR, now, false, z) }
        assertFalse(at(2, 48)); assertTrue(at(7, 7)); assertTrue(at(9, 7)); assertFalse(at(7, 3)); assertFalse(at(12, 12), "si no llega, se calma"); assertTrue(at(12, 25)); assertFalse(at(60, 48))
    }
}
