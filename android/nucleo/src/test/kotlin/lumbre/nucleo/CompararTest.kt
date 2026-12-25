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
    @Test fun `el mismo título y los que solo se parecen`() {
        fun t(a: String, b: String, vararg p: Parecido) { assertTrue(titleMatch(a, b) in p, "$a / $b: ${titleMatch(a, b)}"); assertTrue(titleMatch(b, a) in p, "$b / $a: ${titleMatch(b, a)}") }
        t("One Punch-Man", "Onepunch Man", Parecido.SAME); t("Haikyuu!!", "Haikyu", Parecido.SAME); t("The Promised Neverland", "Promised Neverland", Parecido.SAME); t("La Espadá de Papel", "LA ESPADA DE PAPEL [HQ]", Parecido.SAME); t("Hunter x Hunter", "HUNTER×HUNTER", Parecido.SAME, Parecido.LIKE)
        t("Kimetsu no Yaiba", "Demon Slayer: Kimetsu no Yaiba", Parecido.INSIDE)
        for ((a, b) in listOf("Dragon Ball" to "Dragon Ball Z", "Fullmetal Alchemist" to "Fullmetal Alchemist 2", "Spy x Family Part 1" to "Spy x Family Part 2", "Tokyo Ghoul" to "Tokyo Ghoul:re", "Classroom of the Elite" to "Classroom of the Elite Year 2", "Overlord II" to "Overlord III", "Naruto" to "Naruto Gaiden")) t(a, b, Parecido.SEQUEL)
        t("Dragon Ball Super", "Dragon Ball Super (Color)", Parecido.EDITION); t("Solo Leveling", "Solo Leveling (Novel)", Parecido.EDITION)
        for ((a, b) in listOf("Naruto" to "Boruto", "Overlord" to "Overload", "Blue Lock" to "Blue Box", "One Piece" to "One Piece Party", "Attack on Titan" to "Attack on Titan: Junior High", "Jujutsu Kaisen" to "Jujutsu Kaisen: Guerra de Hechiceros")) t(a, b, Parecido.LIKE, Parecido.NO)
        t("Shingeki no Kyojin", "Attack on Titan", Parecido.NO); assertEquals(Parecido.SAME, titleMatch("進撃の巨人", "【全話】進撃の巨人"))
    }
    private fun m(title: String, author: String? = null, vararg more: Pair<String, kotlinx.serialization.json.JsonElement>) = JsonObject(mapOf("title" to j(title), "author" to j(author)) + more)
    @Test fun `hacen falta dos pruebas`() {
        val a = m("Shingeki no Kyojin", "ISAYAMA Hajime", "alt" to j(listOf("Attack on Titan", "進撃の巨人")))
        judge(namesOf(a), a, m("Attack on Titan", "Hajime Isayama")).let { assertTrue(it.sure, it.why); assertEquals("Coincide otro de sus nombres, mismo autor", it.why) }
        judge(listOf("Shingeki no Kyojin"), a, m("Attack on Titan", "Hajime Isayama", "description" to j("Un muro.\nAlternative names: Shingeki no Kyojin; Ataque a los Titanes\nFin"))).let { assertTrue(it.sure, it.why) }
        judge(listOf("Monster"), m("Monster", "Naoki Urasawa"), m("Monster", "Otra Persona")).let { assertTrue(!it.sure && it.keep, it.why); assertTrue("otro autor" in it.why) }
        judge(listOf("Monster"), m("Monster", "Updating"), m("Monster", "Updating")).let { assertTrue(!it.sure, "un autor sin rellenar no es una prueba") }
        judge(listOf("Dragon Ball"), m("Dragon Ball", "Akira Toriyama"), m("Dragon Ball Z", "Akira Toriyama")).let { assertTrue(!it.sure, it.why); assertEquals(5, it.rank) }
        judge(listOf("Uno"), m("Uno", "ONE"), m("Otra cosa", "ONE")).let { assertTrue(!it.keep, "el autor solo no basta") }; judge(listOf("Uno"), m("Uno", "ONE"), m("Otra cosa", "ONE"), true).let { assertTrue(it.keep && !it.sure) }
        judge(listOf("Uno"), m("Uno", null, "same" to j(listOf("5:/x"))), m("Dos", null, "id" to j("5:/x"))).let { assertTrue(it.sure) }
        val ch = { l: List<String> -> "chapters" to kotlinx.serialization.json.JsonArray(l.mapIndexed { i, n -> JsonObject(mapOf("url" to j("/$i"), "name" to j(n), "number" to j(i + 1))) }) }
        val x = m("La torre", null, ch(listOf("Capítulo 1: La caída del muro", "Capítulo 2: El río", "Capítulo 3: Noche sin luna", "Capítulo 4: Regreso a casa"))); val y = m("La torre", null, ch(listOf("Cap. 1 - La caída del muro", "Cap. 2 - El río seco", "Cap. 3 - Noche sin luna", "Cap. 4 - Regreso a casa")))
        assertTrue(judge(listOf("La torre"), x, y).sure); val z = m("La torre", null, ch((1..50).map { "Capítulo $it" })); assertTrue(!judge(listOf("La torre"), z, z).sure, "tener los mismos números no demuestra nada")
        assertEquals(null, coverPrint(IntArray(72) { 100 }), "una portada lisa no distingue"); assertEquals(true, sameLang("es", "es-419")); assertEquals(false, sameLang("es", "en")); assertEquals(null, sameLang("all", "es"))
        assertEquals(listOf("Shingeki no Kyojin", "Attack on Titan", "進撃の巨人", "shingeki kyojin", "shingeki"), questions(namesOf(a)))
    }
    @Test fun `numeraciones que no se dejan comparar`() {
        val r = { a: Int, b: Int -> (a..b).map { it.toDouble() }.toDoubleArray() }
        spread(ch(*r(1, 50), 10.5, 50.5)).let { assertEquals(50.0, it.top, "un extra no hace ir por delante"); assertEquals(0, it.gaps) }; assertEquals(50.0, spread(ch(*(1..50).flatMap { listOf(it + .1, it + .2) }.toDoubleArray())).top)
        val two = (1..2).flatMap { s -> (1..25).map { n -> JsonObject(mapOf("url" to j("/$s/$n"), "name" to j("Capítulo $n"), "number" to j(n))) } }.asReversed(); spread(two).let { assertTrue(it.odd); assertEquals(2, it.parts) }
        assertEquals(12.5, numberFrom("La espada: Capítulo 12.5 - El río", "La espada")); assertEquals(7.0, numberFrom("S2 #7")); assertEquals(null, numberFrom("Las 3 pruebas del rey")); assertEquals(3.0, numberFrom("Vol. 2 Ch. 3")); assertEquals(8.0, numberFrom("8"))
    }
}
