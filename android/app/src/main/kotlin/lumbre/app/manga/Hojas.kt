package lumbre.app.manga

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.*
import lumbre.nucleo.*
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Las páginas de un capítulo, una a una y en la caché: sirven para leer sin esperar a que baje entero y para descargarlo. La idea es la de
 * HttpPageLoader de Mihon: cada página se pide, se reintenta y falla por su cuenta.
 */
class Hojas(private val mg: Manga, val m: Rec, val c: Rec) {
    val key = coverKey("${m.id}#${c.str("url")}")
    private val dir = File(mg.pagesDir, key); private val total = File(dir, "total")
    private val args = JsonObject(listOf("url", "name", "memo").associateWith { c[it] ?: JsonNull }.filterValues { it !is JsonNull } + mapOf("source" to m["source"]!!, "manga" to m["url"]!!))
    private val one = Mutex(); private val locks = ConcurrentHashMap<Int, Mutex>()
    /** Ya está guardado como libro: la copia por páginas sobra. */
    fun drop() { dir.deleteRecursively() }
    /** Una página que llegó mal: se quita para poder pedirla otra vez. */
    fun spoil(i: Int) { File(dir, "$i").delete() }
    fun file(i: Int): File? = File(dir, "$i").takeIf { it.length() > 0 }
    /** Cuántas tiene. La primera vez hay que preguntarlo a la fuente. */
    suspend fun count(again: Boolean = false): Int = one.withLock {
        if (!again) runCatching { total.readText().toInt() }.getOrNull()?.let { dir.setLastModified(System.currentTimeMillis()); return it }
        val n = runInterruptible(Dispatchers.IO) { mg.motor.call("pages", if (again) args.with("fresh" to j(true)) else args) }.jsonObject.long("count").toInt()
        if (n < 1) throw Exception("La fuente no da ninguna página de este capítulo. Puede ser de pago o estar solo en la web: prueba a abrirla.")
        dir.mkdirs(); total.writeText("$n"); mg.tidyPages(key); n
    }
    /** Trae una página si no está. La tercera vez pide otra vez las direcciones: en algunas webs caducan. */
    suspend fun load(i: Int): File = locks.getOrPut(i) { Mutex() }.withLock {
        file(i)?.let { return it }; var bad: Exception? = null
        for (n in 0..2) {
            if (n > 0) delay(600L * n)
            try {
                val t = mg.gate.withPermit { runInterruptible(Dispatchers.IO) { mg.motor.file("page", args.with("i" to j(i), "fresh" to j(n == 2))) } }
                try { dir.mkdirs(); val to = File(dir, "$i"); val part = File(dir, "$i.part"); t.copyTo(part, true); check(part.renameTo(to)) { "No se pudo guardar la página" }; return to } finally { t.delete() }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { currentCoroutineContext().ensureActive(); bad = e; if (!mg.online()) break }
        }
        throw bad!!
    }
    /** Todas, para guardar el capítulo. `on` recibe cuántas van. */
    suspend fun all(on: (Int, Int) -> Unit): List<File> = coroutineScope {
        val n = count(); val done = java.util.concurrent.atomic.AtomicInteger(); on(0, n)
        val turn = Semaphore(3); List(n) { i -> async { turn.withPermit { load(i) }.also { on(done.incrementAndGet(), n) } } }.awaitAll()
    }
}
