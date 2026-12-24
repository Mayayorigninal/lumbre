package lumbre.nucleo

import kotlinx.serialization.json.*
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AjenosTest {
    private fun zip(f: File, vararg e: Pair<String, String>) { f.parentFile.mkdirs(); ZipOutputStream(f.outputStream()).use { z -> for ((n, t) in e) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } } }
    private fun put(f: File, t: String = "x") { f.parentFile.mkdirs(); f.writeText(t) }
    private val index = """{"id":7,"title":"Luna","authors":["Ana","Eva"],"source":"MANGADEX","url":"/m/7","cover_entry":"00000000_00000000.jpg","app_id":"org.koitharu.kotatsu","chapters":{"11":{"number":1,"name":"Inicio","file":"0_Inicio.cbz","uploadDate":1000},"12":{"number":2,"name":"","file":"1.cbz","uploadDate":2000}}}"""

    @Test fun `un id trucado no sale de su carpeta`() {
        val d = File("/base/libros"); assertEquals("a1b2", safeName("a1b2")); assertEquals("manga-1", safeName("manga-1"))
        for (id in listOf("", ".", "..", "../x", "a/b", "/etc", "..\\x", "a\u0000b")) assertEquals(d.canonicalFile, File(d, safeName(id)).canonicalFile.parentFile, id)
    }
    @Test fun `dos capitulos con las mismas paginas son dos archivos`() {
        val d = createTempDirectory().toFile(); val pages = listOf(File(d, "1.jpg").apply { writeBytes(byteArrayOf(-1, -40, -1) + ByteArray(60) { it.toByte() }) }); fun pack(n: String, note: String?) = File(d, n).also { packPages(pages, it, note) }.sha256()
        assertEquals(pack("a.cbz", null), pack("b.cbz", null)); assertTrue(pack("c.cbz", "m#1") != pack("d.cbz", "m#2")); assertTrue(pack("e.cbz", "m#1") == pack("f.cbz", "m#1"))
        ZipFile(File(d, "c.cbz")).use { assertEquals(1, it.size()) }
    }
    @Test fun `separa libros y mangas de otras apps`() {
        val r = createTempDirectory().toFile()
        try {
            put(File(r, "Libros/a.epub")); zip(File(r, "Comics/Suelto 1.cbz"), "1.jpg" to "x"); put(File(r, "Oculta/.nomedia")); zip(File(r, "Oculta/b.cbz"), "1.jpg" to "x"); put(File(r, "Oculta/c.epub"))
            val m = File(r, "Mihon"); put(File(m, "downloads/.nomedia")); File(m, "autobackup").mkdirs(); put(File(m, "libro.epub"))
            for (n in listOf("Grupo_Capítulo 10_a1b2c3", "Grupo_Capítulo 2_d4e5f6", "Vol.1 Ch.1.5")) zip(File(m, "downloads/Fuente (ES)/La espada/$n.cbz"), "001.jpg" to n)
            put(File(m, "downloads/Fuente (ES)/La espada/Capítulo 3/002.jpg"), "dos"); put(File(m, "downloads/Fuente (ES)/La espada/Capítulo 3/001.jpg"), "uno"); put(File(m, "downloads/Fuente (ES)/La espada/Capítulo 4_tmp/001.jpg"))
            zip(File(m, "local/Mío/01.cbz"), "1.jpg" to "x"); put(File(m, "local/Mío/cover.jpg"), "portada")
            val k = File(r, "Kotatsu/Luna"); put(File(k, "index.json"), index); put(File(k, "00000000_00000000.jpg"), "tapa"); zip(File(k, "0_Inicio.cbz"), "1.jpg" to "x"); zip(File(k, "1.cbz"), "1.jpg" to "x")
            zip(File(r, "Kotatsu/Entero.cbz"), "index.json" to index.replace("Luna", "Entero"), "1.jpg" to "x")
            val w = walk(listOf(r), 1L shl 30)
            assertEquals(setOf("a.epub", "Suelto 1.cbz", "c.epub", "libro.epub"), w.books.map { it.name }.toSet()); assertEquals(listOf("b.cbz"), w.muted.map { it.name })
            val s = w.series.associateBy { it.title }; assertEquals(setOf("La espada", "Mío", "Luna", "Entero"), s.keys)
            val e = s.getValue("La espada"); assertEquals("Mihon/Fuente (ES)/La espada", e.url); assertEquals(listOf(1.5, 2.0, 3.0, 10.0), e.chapters.map { it.number }); assertEquals("Grupo Capítulo 2", e.chapters[1].name)
            assertEquals(listOf(10.0, 3.0, 2.0, 1.5), e.details().objs("chapters").map { it.num("number") }) // del más nuevo al más antiguo, como las demás fuentes
            assertEquals("cover.jpg", s.getValue("Mío").cover?.name)
            val l = s.getValue("Luna"); assertEquals(listOf("Inicio", "Capítulo 2"), l.chapters.map { it.name }); assertEquals("Ana, Eva", l.author); assertEquals(1000, l.chapters[0].date); assertEquals("tapa", l.cover?.readText())
            assertEquals(1, s.getValue("Entero").chapters.size)
            // una carpeta de imágenes se junta siempre igual
            val a = File(r, "a.zip"); val b = File(r, "b.zip"); val dir = e.chapters[2].file; packFolder(dir, a); packFolder(dir, b); assertContentEquals(a.readBytes(), b.readBytes())
            assertEquals(listOf("001.jpg", "002.jpg"), ZipFile(a).use { z -> z.entries().asSequence().map { it.name }.toList() }); assertEquals("uno", firstPicture(a)?.decodeToString()); assertEquals("uno", firstPicture(dir)?.decodeToString())
            // como en una tablet de verdad: el almacén de Mihon es la carpeta de música y sus nombres llevan una huella
            val t = File(r, "Music"); File(t, "autobackup").mkdirs(); put(File(t, "downloads/.nomedia")); for (n in listOf("Chapter_7e1234", "第124話_7b64d0", "Wonder Woman (1987) Issue #16_728654", "Bato_Ch. 89.5_5ddfff")) zip(File(t, "downloads/Web (EN)/Serie: uno/$n.cbz".replace(":", "_")), "1.jpg" to n)
            assertEquals(listOf("Wonder Woman (1987) Issue #16" to 16.0, "Bato Ch. 89.5" to 89.5, "第124話" to 124.0, "Chapter" to null), walk(listOf(t), 1L shl 30).series.single().chapters.map { it.name to it.number })
            // buscando solo dentro de sus descargas también se reconoce
            assertEquals(1, walk(listOf(File(m, "downloads")), 1L shl 30).series.size)
        } finally { r.deleteRecursively() }
    }
    @Test fun `número del capítulo por su nombre`() {
        for ((n, x) in listOf("Capítulo 12.5 - Fin" to 12.5, "Vol.3 Ch.27" to 27.0, "Tomo 2 - 14" to 14.0, "Episode 8" to 8.0, "#5 Luz" to 5.0, "003" to 3.0, "Extra" to null)) assertEquals(x, numberIn(n), n)
    }
    @Test fun `copia de Kotatsu`() {
        val f = File.createTempFile("kotatsu", ".zip"); val s = MemoryStore()
        fun manga(id: Int, t: String) = """{"id":$id,"title":"$t","url":"/m/$id","public_url":"","cover_url":"https://x/$id.jpg","source":"MANGADEX","state":"ONGOING"}"""
        try {
            zip(f, "index" to "[{}]", "categories" to """[{"category_id":2,"title":"Acción","sort_key":1,"created_at":1}]""",
                "favourites" to """[{"manga_id":7,"category_id":2,"created_at":5,"manga":${manga(7, "Luna")}},{"manga_id":8,"category_id":9,"created_at":6,"manga":${manga(8, "Sol")}}]""",
                "history" to """[{"manga_id":7,"created_at":1,"updated_at":2,"chapter_id":1,"page":0,"scroll":0,"percent":0.55,"chapters":10,"manga":${manga(7, "Luna")}},{"manga_id":9,"created_at":1,"updated_at":2,"chapter_id":1,"page":0,"scroll":0,"percent":1,"chapters":3,"manga":${manga(9, "Mar")}}]""")
            assertTrue(isKotatsu(f)); val d = readKotatsu(f); assertEquals(listOf("Acción", KOTATSU_HISTORY), d.cats)
            val r = importMihon(s, d); assertEquals(3, r.added); assertEquals(8, r.read)
            val m = s.get("mangas", "kotatsu:MANGADEX:/m/7")!!; assertEquals(5, m.strs("read").size); assertEquals(listOf("Acción"), m.strs("cats")); assertEquals("En publicación", m.str("status")); assertEquals(emptyList(), s.get("mangas", "kotatsu:MANGADEX:/m/8")!!.strs("cats"))
            // al pasarlo a una fuente de verdad se conserva lo leído
            val l = Lista(s, object : Fuentes { override fun call(method: String, args: JsonObject) = JsonNull; override fun file(method: String, args: JsonObject) = error("") })
            val n = l.migrate(m, JSON.parseToJsonElement("""{"source":"5","url":"/luna","title":"Luna","sourceName":"Otra"}""").jsonObject, JsonObject(mapOf("title" to j("Luna"), "chapters" to JsonArray((10 downTo 1).map { JsonObject(mapOf("url" to j("/c$it"), "name" to j("Cap $it"), "number" to j(it))) }))))
            assertEquals((1..5).map { "/c$it" }.toSet(), n.strs("read").toSet()); assertEquals(listOf("Acción"), n.strs("cats"))
            assertEquals(0, importMihon(s, d).let { it.added - 1 }) // Luna vuelve como de Kotatsu; las otras ya estaban
            val lumbre = File.createTempFile("lumbre", ".zip"); lumbre.outputStream().use { exportBackup(s, it, false) }; assertTrue(!isKotatsu(lumbre)); lumbre.delete()
            assertNull(kotatsuFile(f))
        } finally { f.delete() }
    }
}
