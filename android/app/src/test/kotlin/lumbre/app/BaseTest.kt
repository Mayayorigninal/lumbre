package lumbre.app

import androidx.test.core.app.ApplicationProvider
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import lumbre.app.datos.*
import lumbre.app.manga.*
import lumbre.app.ui.SECTIONS
import lumbre.nucleo.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class BaseTest {
    private val db = Base(ApplicationProvider.getApplicationContext(), null, Files.createTempDirectory("lumbre").toFile())
    private fun book(id: String, vararg p: Pair<String, kotlinx.serialization.json.JsonElement>) = JsonObject(mapOf("id" to j(id), "title" to j("Libro $id"), "format" to j("epub")) + p)

    private fun ids(section: String, sort: String = "title") = db.items().filter(SECTIONS.first { it?.id == section }!!.filter!!).sortedWith(SORTS.getValue(sort).second).map { it.id }
    @Test fun `la lista sigue a los registros`() {
        db.put("books", book("a", "opened" to j(5), "progress" to j(0.2), "todo" to j(true), "cols" to j(listOf("Una", "Dos")))); db.put("books", book("b", "fav" to j(true), "title" to j("100 % ñandú")))
        db.put("books", book("c", "manga" to j("m"))); db.put("books", book("d", "trash" to j(true)))
        assertEquals(listOf("b", "a"), ids("all")); assertEquals(listOf("a"), ids("now")); assertEquals(listOf("a"), ids("todo")); assertEquals(listOf("b"), ids("fav")); assertEquals(listOf("d"), ids("trash"))
        assertEquals(listOf("Una", "Dos"), db.items().first { it.id == "a" }.cols); assertTrue("nandu" in db.items().first { it.id == "b" }.search)
        db.tombstone("books", "a"); assertEquals(listOf("b"), ids("all")); assertTrue(db.get("books", "a")!!.deleted); assertEquals(3, db.live("books").size)
    }
    @Test fun `el 2 va antes que el 10`() = assertEquals(listOf("Ánimo", "Capítulo 2", "capítulo 10"), listOf("capítulo 10", "Ánimo", "Capítulo 2").sortedWith(BY_NAME))
    @Test fun `mover una carpeta mueve lo que apuntaba dentro`() {
        val dir = Files.createTempDirectory("a_b%").toFile(); val f = File(dir, "x.txt").apply { writeText("hola") }; val other = File(dir.path + "c.txt").apply { writeText("no") }
        db.link("x", f); db.remember(f, "x"); db.link("y", other)
        val to = File(dir.parentFile, "nuevo${System.nanoTime()}"); assertTrue(dir.renameTo(to)); db.relocate(dir.path, to.path)
        assertEquals("hola", db.file("x")!!.readText()); assertEquals("x", db.seen()[File(to, "x.txt").path]!!.id); assertEquals(other.path, db.linked("y"))
        db.relocate(to.path, null); assertNull(db.linked("x")); assertEquals(1, db.seen().size + 1)
    }
    @Test fun `los archivos no salen de sus carpetas ni se pisan`() {
        val root = Files.createTempDirectory("raiz").toFile(); val out = File(root.parentFile, "fuera${System.nanoTime()}.epub").apply { writeText("x") }; val fs = Archivos(ApplicationProvider.getApplicationContext(), listOf(root))
        val a = File(root, "a.epub").apply { writeText("a") }; File(root, "b.epub").writeText("b"); File(root, "foto.jpg").writeText("j"); File(root, "n.txt").writeText("t"); File(root, ".oculta").mkdir()
        fun fails(f: () -> Unit) = assertTrue(runCatching(f).isFailure)
        assertEquals(setOf("a.epub", "b.epub", "n.txt"), fs.list(root).map { it.name }.toSet()); assertEquals(2, fs.walk(null).books.size)
        fails { fs.remove(out) }; fails { fs.remove(File(root, "../${out.name}")) }; fails { fs.remove(File(root, "foto.jpg")) }; fails { fs.remove(root) }; fails { fs.rename(a, "b") }; fails { fs.rename(a, "../c") }; fails { fs.rename(a, " ") }
        val d = fs.makeDir(root, "Sub"); fails { fs.makeDir(root, "Sub") }; val m = fs.move(a, d); assertEquals("a", m.readText()); fails { fs.remove(d) }; fails { fs.move(d, d) }
        assertEquals("Otro nombre.epub", fs.rename(m, "Otro nombre").name); fs.remove(File(d, "Otro nombre.epub")); fs.remove(d); assertTrue(out.exists() && File(root, "b.epub").exists())
    }
    @Test fun `una copia trucada no toca nada de fuera`() {
        val root = Files.createTempDirectory("priv").toFile(); val b = Base(ApplicationProvider.getApplicationContext(), null, root); val mine = File(root, "secreto").apply { writeText("x") }
        for (id in listOf("../secreto", "../../${root.name}/secreto")) {
            importState(b, JsonObject(mapOf("books" to JsonArray(listOf(JsonObject(mapOf("id" to j(id), "del" to j(true), "u" to j(9))))))))
            b.dropFile(id); b.dropCover(id); b.setCover(id, byteArrayOf(1)); assertNull(b.file(id)); assertEquals(1, b.cover(id)!!.length().toInt())
        }
        assertEquals("x", mine.readText())
    }
    @Test fun `solo suelta su copia si el original es identico`() {
        val dir = Files.createTempDirectory("copia").toFile(); val db = Base(ApplicationProvider.getApplicationContext(), null, dir); val f = File(dir, "cap.cbz").apply { writeText("hola") }; val id = f.sha256()
        val own = { File(File(dir, "libros"), id) }
        db.adopt(id, db.temp().apply { writeText("hola") }); f.writeText("otro"); db.relink(id, f); assertTrue(own().exists()) // mismo tamaño, otro contenido
        f.writeText("hola"); db.relink(id, f); assertTrue(!own().exists()); assertEquals(f.path, db.file(id)!!.path); assertTrue(f.exists())
    }
    @Config(sdk = [28], application = Lumbre::class) @Test fun `la lista usa lo que ya esta descargado`() {
        val app = ApplicationProvider.getApplicationContext<Lumbre>(); val db = app.db; val here = app.manga.here; val dir = Files.createTempDirectory("mihon").toFile()
        fun chapter(n: String) = File(dir, "$n.cbz").apply { java.util.zip.ZipOutputStream(outputStream()).use { z -> z.putNextEntry(java.util.zip.ZipEntry("1.jpg")); z.write(n.toByteArray()); z.closeEntry() } }
        val a = chapter("a"); val b = chapter("b"); val web = JSON.parseToJsonElement("[{\"url\":\"/c2\",\"name\":\"Cap 2\",\"number\":2},{\"url\":\"/c1\",\"name\":\"Cap 1\",\"number\":1}]")
        db.put("mangas", JsonObject(mapOf("id" to j("5:/m"), "source" to j("5"), "url" to j("/m"), "title" to j("Luna"), "read" to j(emptyList()), "chapters" to web)))
        val s = Serie("Mihon", "Web (ES)", "Luna", "", null, listOf(Chapter(a, "Uno", 1.0, 0, chapterTag("/c1")), Chapter(b, "Dos", 2.0, 0, chapterTag("/c2")))); here.keep(listOf(s))
        // se estaba leyendo desde «En este dispositivo»
        val disp = mangaId(HERE, s.url); val id = app.lib.import(a, a.name, true, s.fields(s.chapters[0])).book.id; app.lib.savePosition(id, null, 1.0); app.manga.lista.follow(s.card().with("id" to j(disp), "chapters" to s.details()["chapters"]!!)); app.manga.lista.markRead(disp, listOf("b.cbz"), true)
        assertEquals("5:/m", here.owner(s.url)?.id); here.settle()
        assertEquals("5:/m" to "/c1", db.get("books", id)!!.let { it.str("manga") to it.str("chapter") }); assertNull(app.manga.lista.live(disp)); assertTrue("/c2" in app.manga.lista.live("5:/m")!!.strs("read"))
        // el segundo se abre sin descargarlo ni copiarlo
        val m = app.manga.lista.live("5:/m")!!; val two = app.manga.ready(m, m.objs("chapters")[0])!!; assertEquals(b.path, db.file(two)!!.path); assertEquals("5:/m", db.get("books", two)!!.str("manga"))
        // separados, cada uno por su lado; los archivos siguen en su sitio
        here.join("5:/m", s, false); assertEquals(disp, db.get("books", two)!!.str("manga")); assertNull(here.owner(s.url)); assertTrue(a.exists() && b.exists()); assertTrue(here.files(app.manga.lista.live("5:/m")!!).isEmpty())
        here.join("5:/m", s, true); assertEquals("5:/m", db.get("books", two)!!.str("manga"))
        // oculta: la unida, por su manga de la lista; la suelta, por sí misma
        val k = Serie("Kotatsu", "WEB", "Sola", "", null, listOf(Chapter(b, "b", 1.0, 0))); here.keep(listOf(s, k)); app.manga.hideSeries(listOf(s, k)); assertEquals(setOf(s.url, k.url), app.manga.hiddenSeries())
        assertTrue(app.manga.isHidden(app.manga.lista.live("5:/m")!!)); assertNull(app.manga.lista.live(disp)); app.manga.open(null); assertTrue(app.manga.hiddenSeries().isEmpty()); app.manga.lock()
        app.manga.unhide("5:/m"); assertEquals(setOf(k.url), app.manga.hiddenSeries()); app.manga.unhide(mangaId(HERE, k.url)); assertTrue(app.manga.hiddenSeries().isEmpty()); here.keep(listOf(s))
        app.manga.unfollow(app.manga.lista.live("5:/m")!!); assertEquals(disp, db.get("books", two)!!.str("manga")); here.forget()
    }
    @Config(sdk = [28], application = Lumbre::class) @Test fun `ocultar varios se deshace sin perder nada`() {
        val app = ApplicationProvider.getApplicationContext<Lumbre>(); val db = app.db; val mg = app.manga; val cats = { id: String -> db.get("mangas", id)!!.strs("cats") }
        for ((id, c) in listOf("7:/a" to listOf("Leyendo"), "7:/b" to emptyList(), "7:/c" to listOf("Secreta"))) db.put("mangas", JsonObject(mapOf("id" to j(id), "source" to j("7"), "url" to j(id.drop(2)), "title" to j(id), "read" to j(listOf("/1")), "cats" to j(c))))
        mg.hideCat("Secreta", true); val seen = { db.summaries().filter { it.id.startsWith("7:") && mg.shown(it) }.map { it.id }.sorted() }; assertEquals(listOf("7:/a", "7:/b"), seen())
        // solo cuenta los que se veían: deshacer no debe enseñar el que ya estaba oculto
        val l = mg.hide(listOf("7:/a", "7:/b", "7:/c")); assertEquals(listOf("7:/a", "7:/b"), l); assertTrue(seen().isEmpty()); assertEquals(listOf("/1"), db.get("mangas", "7:/a")!!.strs("read"))
        l.forEach(mg::unhide); assertEquals(listOf("Leyendo"), cats("7:/a")); assertTrue(cats("7:/b").isEmpty()); assertEquals(listOf("Secreta"), cats("7:/c")); assertEquals(listOf("7:/a", "7:/b"), seen())
        // una serie del dispositivo que no estaba en la lista tampoco se queda en ella
        val dir = Files.createTempDirectory("serie").toFile(); val k = Serie("Kotatsu", "WEB", "Suelta", "", null, listOf(Chapter(File(dir, "c.cbz").apply { writeText("x") }, "c", 1.0, 0))); mg.here.keep(listOf(k)); val back = mg.hideSeries(listOf(k))
        assertEquals(setOf(k.url), mg.hiddenSeries()); back(); assertTrue(mg.hiddenSeries().isEmpty()); assertNull(mg.lista.live(mangaId(HERE, k.url)))
        assertEquals(1, mg.followSeries(listOf(k)).size); assertEquals(0, mg.followSeries(listOf(k)).size); mg.hideCat("Secreta", false); for (m in db.live("mangas")) db.tombstone("mangas", m.id); mg.here.forget()
    }
    @Test fun `leer no mueve los mangas de sitio`() {
        val m = { id: String, t: String, fresh: Int, added: Int -> JsonObject(mapOf("id" to j(id), "title" to j(t), "fresh" to j(fresh), "added" to j(added))) }; val l = listOf(m("c", "Zorro", 3, 1), m("b", "Capítulo 10", 0, 3), m("a", "Capítulo 2", 0, 2))
        val by = { how: String, x: List<Rec> -> lumbre.app.ui.sortMangas(x, how, mapOf("b" to 9L)).map { it.id } }
        assertEquals(listOf("a", "b", "c"), by("title", l)); assertEquals(by("title", l), by("title", l.map { it.with("fresh" to j(0)) })); assertEquals(listOf("c", "a", "b"), by("fresh", l)); assertEquals(listOf("b", "a", "c"), by("read", l)); assertEquals(listOf("b", "a", "c"), by("added", l))
    }
    @Test fun `marcar varios`() {
        val e = lumbre.app.ui.Eleccion(); e.all = listOf(listOf("a"), listOf("b", "c"), listOf("d"), listOf("e")); e.hold(e.all[0]); assertEquals(setOf("a"), e.ids.toSet())
        e.toggle(e.all[1]); assertEquals(3, e.size); assertTrue(e.has(e.all[1])); e.toggle(e.all[1]); assertEquals(setOf("a"), e.ids.toSet())
        e.toggle(e.all[1]); e.hold(e.all[3]); assertEquals(setOf("a", "b", "c", "d", "e"), e.ids.toSet()); e.every(); assertTrue(e.none); assertTrue(!e.has(emptyList())); e.every(); assertEquals(5, e.size)
    }
    @Test fun `anade los libros de muestra sin repetirlos`() {
        val dir = File(System.getProperty("muestras")!!); val p = Ajustes(db); val lib = Biblioteca(ApplicationProvider.getApplicationContext(), db, p); p.saveLocal("linkFiles" to j(false))
        val b = lib.importPath(File(dir, "quijote.epub")); assertEquals(false, b.duplicate); assertNotNull(db.cover(b.book.id)); assertTrue(lib.importPath(File(dir, "quijote.epub")).duplicate)
        lib.savePosition(b.book.id, "epubcfi(/6/4)", 0.5); assertEquals(0.5f, db.items().single().progress); assertEquals(b.book.long("u"), db.get("books", b.book.id)!!.long("u"))
        assertTrue(runCatching { lib.importPath(File(dir, "nada.epub").apply { writeText("no soy un libro") }) }.isFailure); assertEquals(1, db.items().size)
        lib.destroy(b.book.id); assertEquals(0, db.items().size); assertNull(db.file(b.book.id)); assertEquals(false, lib.importPath(File(dir, "quijote.epub")).duplicate)
    }
    @Test fun `un manga enorme se guarda y se lee entero`() {
        val big = JsonObject(mapOf("id" to j("m"), "chapters" to JsonArray(List(20000) { JsonObject(mapOf("url" to j("/capítulo/$it/${"x".repeat(150)}"), "number" to j(it))) })))
        db.putRaw("mangas", big); assertTrue(big.toString().length > 3_000_000)
        assertEquals(big, db.get("mangas", "m")); assertEquals(1, db.all("mangas").size)
    }
    @Test fun `los ajustes conservan lo que no conocen`() {
        val p = Ajustes(db); assertEquals("oled", p.of("app").also { p.save("app", "mode" to j("oled"), "futuro" to j(1)) }.let { p.of("app").str("mode") })
        p.save("app", "view" to j("grid")); assertEquals(1L, p.of("app").long("futuro")); assertEquals("es", p.of("app").str("dictLang"))
    }
    @Test fun `la copia del PC entra en la base`() {
        val other = Base(ApplicationProvider.getApplicationContext(), null, Files.createTempDirectory("otra").toFile())
        val f = db.temp().apply { writeText("hola") }; val id = f.sha256(); db.adopt(id, f); db.put("books", book(id, "size" to j(4)))
        val zip = db.temp(); exportBackup(db, zip.outputStream(), true); importBackup(other, zip)
        assertEquals("hola", other.file(id)!!.readText()); assertEquals(listOf(id), other.items().map { it.id })
        val linked = other.temp().apply { writeText("fuera") }; other.link("z", linked); assertEquals("fuera", other.file("z")!!.readText())
        linked.appendText("!"); assertNull(other.file("z")); assertTrue("z" in other.fileIds())
    }
}
