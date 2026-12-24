package lumbre.app.lector

import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import lumbre.app.manga.Hojas
import lumbre.app.manga.Manga
import java.io.File
import java.io.InputStream

/**
 * Un capítulo que se lee de su web sin descargarlo: primero la página que se mira, después unas pocas por delante. Cada una falla y se
 * reintenta sola. Salvo leer los archivos, todo va por el hilo principal. La idea es la de HttpPageLoader de Mihon.
 */
class Enlinea(private val pages: Hojas, override val count: Int, private val mg: Manga, parent: CoroutineScope, private val first: (File) -> Unit, override val web: () -> Unit) : Fotos() {
    private object Here
    /** Null: falta. Here: está. Un fallo: no se pudo traer. */
    private val state = List(count) { MutableStateFlow<Any?>(if (pages.file(it) != null) Here else null) }
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]))
    private val running = HashMap<Int, Job>(); private val asked = HashMap<Int, Int>()
    private var at = -1; private var two = false; private var closed = false
    override val arrived = MutableStateFlow(0)
    @Volatile private var guess = 1.45f

    // al volver la conexión, lo que falló se pide otra vez
    private val net = object : ConnectivityManager.NetworkCallback() { override fun onAvailable(n: Network) { scope.launch { for (s in state) if (s.value is Throwable) s.value = null; pump() } } }
    init { mg.watch(net, true); if (known(0)) pages.file(0)?.let(first) }

    override fun known(i: Int) = state[i].value === Here
    override fun ratio(i: Int) = if (known(i)) super.ratio(i).also { guess = it.coerceIn(.6f, 3f) } else guess
    override fun open(i: Int): InputStream = (pages.file(i) ?: throw Exception("La página ya no está en la memoria")).inputStream()

    /** Llegó cortada o en un formato que Android no conoce: se quita y se puede pedir otra vez, en vez de quedarse rota para siempre. */
    override fun broken(i: Int, w: Int, h: Int): android.graphics.Bitmap { forget(i); pages.spoil(i); val e = Exception("La imagen de esta página llegó dañada."); state[i].value = e; throw e }

    override fun near(i: Int, two: Boolean) {
        if (at != i) for (k in listOf(i, i + 1)) state.getOrNull(k)?.let { if (it.value is Throwable) it.value = null }
        at = i; this.two = two; pump()
    }
    override suspend fun need(i: Int) {
        if (known(i) && pages.file(i) == null) state[i].value = null // Android vacía la caché cuando le falta sitio
        asked[i] = (asked[i] ?: 0) + 1
        try { pump(); (state[i].first { it != null } as? Throwable)?.let { throw it } } finally { asked[i] = asked[i]!! - 1; if (asked[i] == 0) asked.remove(i) }
    }
    override suspend fun wait(i: Int) { state[i].first { it !is Throwable } }
    override fun again(i: Int) { for (s in state) if (s.value is Throwable) s.value = null; pump() }
    override fun why(e: Throwable) = mg.why(e)

    /** Pide lo que falte alrededor de donde se está, y suelta lo que ya no hace falta. */
    private fun pump() {
        if (closed) return
        val now = (listOf(at) + (if (two) listOf(at + 1) else emptyList()) + asked.keys.sorted()).filter { it in 0 until count }.distinct()
        val want = (now + if (at < 0) emptyList() else (at + 1..at + AHEAD) + (at - 1)).filter { it in 0 until count }.distinct()
        for ((i, j) in running.toList()) if (i !in want) j.cancel()
        val alone = at >= 0 && at < count && state[at].value == null // la que se mira no comparte la conexión
        for (i in want) if (state[i].value == null && i !in running) { if (i !in now && (alone || running.size >= 3)) break; load(i) }
    }
    private fun load(i: Int) {
        running[i] = scope.launch(start = CoroutineStart.LAZY) {
            try { val f = pages.load(i); state[i].value = Here; arrived.value++; if (i == 0) first(f) }
            catch (e: CancellationException) { throw e } catch (e: Exception) { state[i].value = e; android.util.Log.w("Lumbre", "Página ${i + 1}", e) }
            finally { running.remove(i); pump() }
        }.also { it.start() }
    }
    override fun close() { closed = true; super.close(); mg.watch(net, false); scope.cancel() }
    private companion object { const val AHEAD = 4 }
}
