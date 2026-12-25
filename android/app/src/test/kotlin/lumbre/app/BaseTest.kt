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
        assertEquals(listOf("Una", "Dos"), db.items().first { it.id == "a" }.cols); assertTrue(Buscado("nandu").hits(db.items().first { it.id == "b" }.search))
        db.tombstone("books", "a"); assertEquals(listOf("b"), ids("all")); assertTrue(db.get("books", "a")!!.deleted); assertEquals(3, db.live("books").size)
    }
    @Test fun `un cambio se cuenta cuando ya esta guardado`() {
        val was = db.mangas.value; val stamp = db.stamp.get()
        db.batch { db.put("mangas", JsonObject(mapOf("id" to j("m"), "title" to j("Uno")))); db.batch { db.put("books", book("a")) }; assertEquals(was, db.mangas.value); assertNotEquals(stamp, db.stamp.get()) }
        assertEquals(was + 1, db.mangas.value); val v = db.version.value; runCatching { db.batch { db.put("books", book("b")); error("no") } }; assertNull(db.get("books", "b")); db.put("books", book("c")); assertTrue(db.version.value > v + 1)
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
    @Test fun `filtros y ordenes de la lista`() {
        val m = { id: String, left: Int, date: Long -> JsonObject(mapOf("id" to j(id), "title" to j(id), "left" to j(left), "chapters" to JsonArray(listOf(JsonObject(mapOf("date" to j(date))))))) }; val l = listOf(m("a", 1, 5), m("b", 9, 0), m("c", 1, 7))
        val by = { how: String, flip: Boolean -> lumbre.app.ui.sortMangas(l, how, flip = flip).map { it.id } }
        assertEquals(listOf("b", "a", "c"), by("left", false)); assertEquals(listOf("a", "c", "b"), by("left", true)); assertEquals(listOf("c", "a", "b"), by("latest", false)); assertEquals(listOf("c", "b", "a"), by("title", true))
        assertEquals(listOf(true, true, true, false, false, true), listOf(0 to true, 0 to false, 1 to true, 1 to false, 2 to true, 2 to false).map { (h, y) -> lumbre.app.ui.passes(h, y) })
    }
    @Test fun `el historial va por dias y se puede quitar`() {
        val day = 86_400_000L; val now = System.currentTimeMillis(); val at = startOf(now) + 3_600_000
        for ((id, m, t) in listOf(Triple("a", null, at), Triple("c1", "m", at + 1), Triple("c2", "m", at + 2), Triple("c0", "m", at - 2 * day), Triple("n", null, 0L))) db.put("books", book(id, "opened" to j(t), *(if (m != null) arrayOf("manga" to j(m)) else emptyArray())))
        val h = lumbre.app.ui.historyOf(db.items(), emptyMap(), 0); assertEquals(listOf(listOf("c2", "c1"), listOf("a"), listOf("c0")), h.map { x -> x.items.map { it.id } })
        assertEquals(listOf("a", "c0"), lumbre.app.ui.historyOf(db.items(), mapOf("c1" to at + 1, "c2" to at + 2), 0).map { it.last.id }); assertEquals(0, lumbre.app.ui.historyOf(db.items(), emptyMap(), at + 5).size)
        // volver a leerlo lo devuelve
        db.put("books", book("c2", "opened" to j(at + 9), "manga" to j("m"))); assertEquals("c2", lumbre.app.ui.historyOf(db.items(), mapOf("c2" to at + 2), 0)[0].last.id)
    }
    @Test fun `el tiempo se suma y el de Mihon no se duplica`() {
        db.addTime("a", null, 1000, 5); db.addTime("a", null, 500, 5); db.addTime("a", "m", 1, 6); db.setTime("m", 90); db.setTime("m", 90)
        assertEquals(listOf(1500L, 1L, 90L), db.times().sortedBy { if (it.day == 0L) 9 else it.day }.map { it.ms })
    }
    @Test fun `una base de la 0_6 se abre y rehace sus resumenes`() {
        val c = ApplicationProvider.getApplicationContext<android.content.Context>(); val root = Files.createTempDirectory("vieja").toFile(); c.deleteDatabase("vieja.db"); val old = Base(c, "vieja.db", root)
        old.put("mangas", JsonObject(mapOf("id" to j("m"), "read" to j(listOf("/1")), "chapters" to JsonArray((1..3).map { JsonObject(mapOf("url" to j("/$it"))) }))))
        old.writableDatabase.run { execSQL("DROP TABLE diario"); execSQL("UPDATE resumen SET json = '{\"id\":\"m\"}'"); version = 1 }; old.close()
        val b = Base(c, "vieja.db", root); assertEquals(0L, b.summaries().single().long("left")); b.renew(); assertEquals(2L, b.summaries().single().long("left")); b.addTime("x", null, 5, 1); assertEquals(1, b.times().size); b.close()
    }
    /** Todo lo que enseñan las secciones, los grupos y el buscador con lo que recibe la pantalla. */
    private fun everything(l: List<Item>) = SECTIONS.filterNotNull().flatMap { s -> s.filter?.let(l::filter)?.map { it.title } ?: s.group?.let { g -> l.flatMap(g) }.orEmpty() } + l.map { "${it.search}" }
    @Config(sdk = [28], application = Lumbre::class) @Test fun `lo oculto no asoma en ninguna seccion`() {
        val app = ApplicationProvider.getApplicationContext<Lumbre>(); val db = app.db; val mg = app.manga; val dir = Files.createTempDirectory("ajeno").toFile()
        val see = { val l = db.items(); val off = mg.hiddenOf(l); everything(if (app.hiddenOpen) l else l.filter { it.id !in off }).filter { "secret" in it.lowercase() } }
        // un libro y un documento, sin ninguna categoría de manga oculta
        db.put("books", book("l", "title" to j("Secreto libro"), "series" to j("Secreta"), "author" to j("Secretario"), "folder" to j("secretos"), "cols" to j(listOf("Secretas")), "opened" to j(5), "fav" to j(true))); db.put("books", book("d", "title" to j("Secreto papel"), "kind" to j("doc"), "format" to j("pdf")))
        assertTrue(see().isNotEmpty()); for (id in listOf("l", "d")) app.lib.update(id, "priv" to j(true)); assertEquals(emptyList<String>(), see()); assertEquals(setOf("l", "d"), mg.hiddenOf(db.items()))
        mg.open(null); assertTrue(see().isNotEmpty()); mg.lock()
        // un manga con un capítulo descargado, otro que solo está en la carpeta de Mihon y no casa con la lista, y otro más
        val f = { n: String -> File(dir, "$n.cbz").apply { java.util.zip.ZipOutputStream(outputStream()).use { z -> z.putNextEntry(java.util.zip.ZipEntry("1.jpg")); z.write(n.toByteArray()); z.closeEntry() } } }; val a = f("uno"); val b = f("suelto")
        val s = Serie("Mihon", "Web (ES)", "Secreto manga", "", null, listOf(Chapter(a, "Uno", 1.0, 0, chapterTag("/c1")), Chapter(b, "Suelto", null, 0))); mg.here.keep(listOf(s)); val id = "5:/s"
        db.put("mangas", JsonObject(mapOf("id" to j(id), "source" to j("5"), "url" to j("/s"), "title" to j("Secreto manga"), "read" to j(emptyList()), "chapters" to JSON.parseToJsonElement("[{\"url\":\"/c1\",\"name\":\"Cap 1\",\"number\":1}]"))))
        for (c in s.chapters) app.lib.savePosition(app.lib.import(c.file, c.file.name, true, s.fields(c)).book.id, null, .5); mg.here.settle(); db.put("books", book("w", "title" to j("Secreto web"), "manga" to j(id), "chapter" to j("/c9"), "online" to j(true)))
        assertEquals(4, db.items().count { it.manga != null || it.id == "l" }); assertTrue(see().isNotEmpty())
        assertEquals(listOf(id), mg.hide(listOf(id))); assertEquals(emptyList<String>(), see()); assertEquals(setOf(a.path, b.path, dir.path), mg.hiddenPaths())
        // olvidando las carpetas, como recién abierta la app, sigue oculto
        mg.here.forget(); assertEquals(emptyList<String>(), see()); mg.here.keep(listOf(s))
        // al dejar de seguirlo tampoco aparece: era el fallo de la 0.6
        mg.unfollow(mg.lista.live(id)!!); assertNull(mg.lista.live(id)); assertEquals(emptyList<String>(), see()); mg.here.forget(); assertEquals(emptyList<String>(), see()); assertTrue(db.items().filter { it.manga != null }.all { it.priv })
        // y devolver un manga devuelve también sus capítulos
        for (x in db.items()) db.tombstone("books", x.id); db.put("mangas", JsonObject(mapOf("id" to j("6:/t"), "source" to j("6"), "url" to j("/t"), "title" to j("Secreto dos")))); db.put("books", book("t", "title" to j("Secreto t"), "manga" to j("6:/t")))
        mg.hide(listOf("6:/t")); assertEquals(emptyList<String>(), see()); mg.unhide("6:/t"); assertTrue(see().isNotEmpty()); mg.unfollow(mg.lista.live("6:/t")!!); assertEquals(false, db.items().single().priv)
        db.tombstone("books", "t"); for (c in mg.cats()) mg.hideCat(c, false)
    }
    @Config(sdk = [28], application = Lumbre::class) @Test fun `en Formatos solo falta lo oculto`() {
        val app = ApplicationProvider.getApplicationContext<Lumbre>(); val db = app.db; val mg = app.manga; mg.lock()
        for (n in listOf("1", "2")) { db.put("mangas", JsonObject(mapOf("id" to j("7:/$n"), "source" to j("7"), "url" to j("/$n"), "title" to j("Manga $n")))); db.put("books", book("f$n", "manga" to j("7:/$n"), "format" to j("cbz"), "folder" to j("Mangas"))) }
        db.put("books", book("fd", "kind" to j("doc"), "format" to j("pdf")))
        val see = { sec: String -> val l = db.items(); val off = mg.hiddenOf(l); val g = SECTIONS.filterNotNull().first { it.id == sec }.group!!; l.filter { it.id !in off }.flatMap { b -> g(b).map { it to b.id } }.groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() } }
        try {
            assertEquals(mapOf("CBZ" to setOf("f1", "f2"), "PDF" to setOf("fd")), see("formats")); assertEquals(setOf("f1", "f2"), see("folders")["Mangas"])
            mg.hide(listOf("7:/1")); assertEquals(setOf("f2"), see("formats")["CBZ"]); assertEquals(setOf("f2"), see("folders")["Mangas"])
            mg.hide(listOf("7:/2")); assertEquals(setOf("PDF"), see("formats").keys); mg.unhide("7:/1"); assertEquals(setOf("f1"), see("formats")["CBZ"])
        } finally { for (b in db.items()) db.tombstone("books", b.id); for (n in listOf("1", "2")) db.tombstone("mangas", "7:/$n"); for (c in mg.cats()) mg.hideCat(c, false) }
    }
    @Config(sdk = [28], application = Lumbre::class) @Test fun `la busqueda de datos guarda lo que encuentra y se retoma`() {
        val app = ApplicationProvider.getApplicationContext<Lumbre>(); val db = app.db; val asked = ArrayList<String>(); val fail = java.util.concurrent.atomic.AtomicBoolean()
        val web = java.net.ServerSocket(0, 9, java.net.InetAddress.getByName("127.0.0.1"))
        kotlin.concurrent.thread(isDaemon = true) { while (!web.isClosed) runCatching { web.accept().use { x ->
            val r = x.getInputStream().bufferedReader(); val q = java.net.URLDecoder.decode(r.readLine(), "UTF-8"); while (!r.readLine().isNullOrEmpty()) { /* cabeceras */ }
            synchronized(asked) { asked += q }; val t = Regex("[?&]title=([^&]*)").find(q)?.groupValues?.get(1) ?: ""
            val b = if (fail.get()) "" else "{\"docs\":[{\"title\":\"$t\",\"author_name\":[\"Ana Soler\"]}]}"
            x.getOutputStream().write("HTTP/1.1 ${if (fail.get()) "500 Mal" else "200 OK"}\r\nContent-Length: ${b.length}\r\nConnection: close\r\n\r\n$b".toByteArray())
        } } }
        val base = "http://127.0.0.1:${web.localPort}"; val wait = { ok: () -> Boolean -> val end = System.currentTimeMillis() + 15_000; while (!ok() && System.currentTimeMillis() < end) Thread.sleep(50); assertTrue(ok()) }
        try {
            for (n in listOf("Luna llena", "Marea baja", "Viento norte")) db.put("books", book(n, "title" to j(n), "author" to j("")))
            val f = lumbre.app.ui.Fichas(app) { OpenLibrary(base) }; fail.set(true); f.add(listOf("Luna llena", "Marea baja", "Viento norte"), "autores"); wait { f.error != null && !f.busy }; assertEquals(3, f.left.size)
            // otra vez, como tras cerrar la app: sigue con lo que faltaba. Uno se oculta antes: por ese no se pregunta
            fail.set(false); asked.clear(); app.lib.update("Marea baja", "priv" to j(true)); val g = lumbre.app.ui.Fichas(app) { OpenLibrary(base) }; assertEquals(3, g.left.size); g.go(); wait { g.left.isEmpty() && !g.busy }
            assertEquals(listOf("Luna llena" to "Ana Soler", "Viento norte" to "Ana Soler"), g.found.map { it.book to it.now }); assertTrue(asked.none { "Marea" in it }); assertEquals("", db.get("books", "Luna llena")!!.str("author"))
            db.put("books", book("s1", "title" to j("Suelto"), "author" to j("Soler"))); db.put("books", book("s2", "title" to j("Otro"), "author" to j("Anna Soler"))); db.put("books", book("s3", "title" to j("Tercero"), "author" to j("Anna Soler")))
            val h = lumbre.app.ui.Fichas(app) { OpenLibrary(base) }; assertEquals(2, h.found.size); h.drop(h.found); h.add(listOf("s1", "s2"), "autores otra vez"); wait { h.left.isEmpty() && !h.busy }; assertEquals(listOf(Triple("s1", "Anna Soler", true)), h.found.map { Triple(it.book, it.now, it.on) }); h.drop(h.found); g.found.let { l -> assertEquals(2, l.size) }; g.drop(g.found); assertEquals(0, lumbre.app.ui.Fichas(app).found.size)
        } finally { web.close(); for (b in db.items()) db.tombstone("books", b.id) }
    }
    @Config(sdk = [28], application = Lumbre::class) @Test fun `la cola se guarda y no repite`() {
        val app = ApplicationProvider.getApplicationContext<Lumbre>(); val c = app.manga.cola; val m = JsonObject(mapOf("id" to j("9:/q"), "source" to j("9"), "url" to j("/q"), "title" to j("Cola"), "chapters" to JSON.parseToJsonElement("[{\"url\":\"/1\",\"name\":\"Uno\"},{\"url\":\"/2\",\"name\":\"Dos\"}]")))
        // sin motor ni conexión no se baja nada, pero tampoco se pierde
        assertEquals(2, c.add(m, m.objs("chapters"))); assertEquals(1, c.add(m, m.objs("chapters").take(1))); assertEquals(2, c.list.size); c.pause(); assertEquals(2, Cola(app, app.manga).list.size); assertEquals("En pausa", Cola(app, app.manga).paused)
        c.drop(setOf("9:/q#/1")); assertEquals(listOf("Dos"), c.list.map { it.name }); c.clear(); assertEquals(0, Cola(app, app.manga).list.size); assertNull(c.paused)
    }
    @Test fun `cada coleccion recibe un simbolo que le va`() {
        for ((name, id) in listOf("Química" to "atom", "Biología 2" to "dna", "Recetas de cocina" to "chef-hat", "MATEMÁTICAS" to "calculator", "Novela negra" to "fingerprint-pattern", "Programación" to "code", "Viajes" to "plane", "Historia" to "landmark", "Terror" to "skull", "Romance" to "heart", "Música" to "music", "Derecho" to "scale", "Física" to "atom", "Economía" to "coins", "Poesía" to "feather")) assertEquals(name, id, lumbre.app.ui.suggest(name).first())
        for (name in listOf("", "Xyz", "La de mi tía", "2024")) assertEquals(name, emptyList<String>(), lumbre.app.ui.suggest(name))
        // todos se pueden dibujar
        for (id in lumbre.app.ui.SYMBOLS.keys) lumbre.app.ui.iconOf("s:$id"); for (n in lumbre.app.ui.ICONS.keys) lumbre.app.ui.iconOf(n)
    }
    @Test fun `las series y colecciones se ordenan`() {
        val l = { p: List<Triple<String, String, Long>> -> for ((id, s, t) in p) db.put("books", book(id, "series" to j(s), "seriesPos" to j(id.drop(1)), "opened" to j(t), "done" to j(t == 9L))); db.items() }(listOf(Triple("a10", "Beta", 1L), Triple("a2", "Beta", 2L), Triple("b1", "alfa", 9L), Triple("c1", "Gama 10", 0L), Triple("c2", "Gama 2", 0L)))
        val sec = SECTIONS.first { it?.id == "series" }!!; val by = { how: String, flip: Boolean -> lumbre.app.ui.groupsOf(l, sec, Buscado(""), how, flip).map { it.name } }
        assertEquals(listOf("alfa", "Beta", "Gama 2", "Gama 10"), by("name", false)); assertEquals("Gama 10", by("name", true)[0]); assertEquals("Beta", by("count", false)[0]); assertEquals(listOf("alfa", "Beta"), by("opened", false).take(2)); assertEquals(by("name", false), by("raro", false))
        val g = lumbre.app.ui.groupsOf(l, sec, Buscado("be"), "name", false).single(); assertEquals(listOf("a2", "a10"), g.ids); assertEquals(0, g.read)
    }
    @Config(sdk = [28], application = Lumbre::class) @Test fun `cambiar el nombre junta, lleva su simbolo y se deshace`() {
        val app = ApplicationProvider.getApplicationContext<Lumbre>(); val db = app.db; val f = { id: String, k: String -> db.get("books", id)!!.let { if (k == "cols") it.strs(k).toString() else it.str(k) } }
        try {
            db.put("books", book("r1", "author" to j("M. Cervantes, Ana"), "cols" to j(listOf("Uno", "Dos")), "priv" to j(true))); db.put("books", book("r2", "author" to j("Miguel de Cervantes"), "cols" to j(listOf("Dos")))); db.put("books", book("r3", "manga" to j("9:/z"), "author" to j("M. Cervantes"), "cols" to j(listOf("Uno"))))
            setMark(db, "cols", "Uno", "atom", null); val back = lumbre.app.ui.renameGroup(app, "cols", "Uno", "Dos"); assertEquals(listOf("[Dos]", "[Dos]", "[Dos]"), listOf("r1", "r2", "r3").map { f(it, "cols") }); assertEquals("atom", marksOf(db).values.single().str("icon"))
            back(); assertEquals(listOf("[Uno, Dos]", "[Dos]", "[Uno]"), listOf("r1", "r2", "r3").map { f(it, "cols") }); assertEquals(markId("cols", "Uno"), marksOf(db).keys.single())
            assertEquals(listOf("M. Cervantes" to "Miguel de Cervantes"), lumbre.app.ui.twins(db.items(), emptySet()).map { (a, b) -> listOf(a.name, b.name).sorted().let { it[0] to it[1] } })
            lumbre.app.ui.renameGroup(app, "authors", "M. Cervantes", "Miguel de Cervantes"); assertEquals(listOf("Miguel de Cervantes, Ana", "Miguel de Cervantes", "M. Cervantes"), listOf("r1", "r2", "r3").map { f(it, "author") }); assertEquals(0, lumbre.app.ui.twins(db.items(), emptySet()).size)
        } finally { for (b in db.items()) db.tombstone("books", b.id); for (m in marksOf(db).keys + aliasesOf(db).keys.map { "alias:$it" }) db.tombstone("prefs", m) }
    }
    @Config(sdk = [28], application = Lumbre::class) @Test fun `las formas de un autor se juntan de una vez y se recuerdan`() {
        val app = ApplicationProvider.getApplicationContext<Lumbre>(); val db = app.db; val who = { id: String -> db.get("books", id)!!.str("author") }
        try {
            // lo que dejaban las versiones anteriores
            for ((id, a, own) in listOf(Triple("d1", "Dostoyevsky, Fyodor, 1821-1881", false), Triple("d2", "Fyodor Dostoevsky, Fyodor, 1821-1881", true), Triple("d3", "1866", false), Triple("d4", "Fiódor Dostoievski", false), Triple("d5", "Dostoevsky", false), Triple("d6", "Platón, Homero", true), Triple("d7", "Ana Ruiz, Homero", false)))
                db.put("books", book(id, "author" to j(a), "name" to j(if (id == "d3") "Crimen y castigo - Fedor Dostoievski.epub" else "$id.epub"), "own" to j(own), "title" to j(if (id == "d3") "Crimen y castigo" else "Libro $id")))
            assertEquals(3, app.lib.cleanNames()); assertEquals(listOf("Fyodor Dostoyevsky", "Fyodor Dostoevsky", "Fedor Dostoievski", "Fiódor Dostoievski", "Dostoevsky", "Platón, Homero", "Ana Ruiz, Homero"), (1..7).map { who("d$it") }); assertEquals(0, app.lib.cleanNames())
            val c = lumbre.app.ui.twins(db.items(), emptySet()).single(); assertEquals(5, c.size)
            val back = lumbre.app.ui.joinAuthors(app, c.map { it.name }, "Fiódor Dostoyevski"); assertEquals(setOf("Fiódor Dostoyevski"), (1..5).map { who("d$it") }.toSet()); assertEquals(0, lumbre.app.ui.twins(db.items(), emptySet()).size); assertEquals("Fiódor Dostoyevski", called("Fedor Dostoievski", aliasesOf(db))); assertEquals("Dostoevsky", called("Dostoevsky", aliasesOf(db)))
            back(); assertEquals(listOf("Fyodor Dostoyevsky", "Dostoevsky"), listOf(who("d1"), who("d5"))); assertEquals(0, aliasesOf(db).size)
        } finally { for (b in db.items()) db.tombstone("books", b.id); for (a in aliasesOf(db).keys) db.tombstone("prefs", "alias:$a") }
    }
    @Test fun `marcar varios`() {
        val e = lumbre.app.ui.Eleccion(); e.all = listOf(listOf("a"), listOf("b", "c"), listOf("d"), listOf("e")); e.hold(e.all[0]); assertEquals(setOf("a"), e.ids.toSet())
        e.toggle(e.all[1]); assertEquals(3, e.size); assertTrue(e.has(e.all[1])); e.toggle(e.all[1]); assertEquals(setOf("a"), e.ids.toSet())
        e.toggle(e.all[1]); e.hold(e.all[3]); assertEquals(setOf("a", "b", "c", "d", "e"), e.ids.toSet()); e.every(); assertTrue(e.none); assertTrue(!e.has(emptyList())); e.every(); assertEquals(5, e.size)
        // dos colecciones con los mismos libros, y otra dentro de ellas
        e.clear(); e.all = listOf(listOf("a", "b"), listOf("a", "b"), listOf("a")); e.groups = listOf("Una", "Dos", "Tres"); val row = { g: String -> lumbre.app.ui.rowOf(g) }
        e.hold(e.all[0], row("Una")); assertEquals("Una", e.group); assertTrue(!e.has(e.all[1], row("Dos")) && !e.has(e.all[2], row("Tres")) && !e.full); assertEquals(2, e.size)
        e.toggle(e.all[2], row("Tres")); assertNull(e.group); assertEquals(2, e.size); e.toggle(e.all[0], row("Una")); assertEquals("Tres", e.group); assertEquals(setOf("a"), e.ids.toSet()); e.every(); assertTrue(e.full); e.every(); assertTrue(e.none)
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
