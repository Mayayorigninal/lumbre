package lumbre.app.manga

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.*
import lumbre.nucleo.*

/** Un manga encontrado en otra fuente. `like`: cuánto se parece el título. */
class Vez(val source: Rec, val m: Rec, val d: Rec, val like: Double) { val chapters = d.objs("chapters"); val s = spread(chapters); val sure get() = like >= ALIKE }

/** Busca `m` en una fuente. Null: no está. Pregunta lo menos posible: solo prueba búsquedas más sueltas si la anterior no lo encuentra. */
suspend fun Manga.findIn(source: Rec, m: Rec): Vez? {
    val title = m.str("title") ?: ""; var best: Pair<Rec, Double>? = null
    for (q in searches(title)) {
        val r = runInterruptible(Dispatchers.IO) { motor.call("browse", JsonObject(mapOf("source" to source["id"]!!, "type" to j("search"), "page" to j(1), "query" to j(q), "filters" to JsonArray(emptyList())))) }.jsonObject.objs("items")
        val x = r.map { it to likeness(title, it.str("title") ?: "") }.maxByOrNull { it.second }
        if (x != null && x.second > (best?.second ?: 0.0)) best = x
        if ((best?.second ?: 0.0) >= ALIKE) break
    }
    val (item, like) = best?.takeIf { it.second >= PERHAPS } ?: return null
    val to = item.with("source" to source["id"]!!, "sourceName" to j(source.str("name")), "id" to j(mangaId(source.str("id")!!, item.str("url")!!)))
    val d = runInterruptible(Dispatchers.IO) { lista.details(to) }; return Vez(source, to, d, like).takeIf { it.chapters.isNotEmpty() }
}
/** Pregunta a varias fuentes, cinco a la vez. `on` recibe cada respuesta según llega. */
suspend fun Manga.findAll(m: Rec, sources: List<Rec>, on: (Rec, Result<Vez?>) -> Unit) = coroutineScope {
    val five = Semaphore(5)
    for (x in sources) launch { val r = five.withPermit { try { Result.success(withTimeout(60_000) { findIn(x, m) }) } catch (e: TimeoutCancellationException) { Result.failure(e) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) } }; withContext(Dispatchers.Main) { on(x, r) } }
}
