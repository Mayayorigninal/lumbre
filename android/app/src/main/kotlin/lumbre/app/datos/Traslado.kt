package lumbre.app.datos

import android.annotation.SuppressLint
import android.util.Base64
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import lumbre.app.Lumbre
import lumbre.nucleo.*
import java.io.File
import java.net.URLEncoder

/**
 * Trae la biblioteca de la app anterior (hasta la 0.3), que la guardaba en el IndexedDB de su WebView. Solo se puede leer desde un WebView
 * con la misma dirección, así que se abre uno sin pantalla con assets/web/traslado.js. Si se corta a medias, al volver sigue donde iba.
 */
class Traslado(private val app: Lumbre) {
    private val db = app.db
    private val old = File(app.dataDir, "app_webview/Default/IndexedDB").listFiles().orEmpty().map { it.name }.firstOrNull { "tauri.localhost_" in it }
    val pending get() = old != null && db.local("trasladado") == null
    /** Empezar sin los datos anteriores. Siguen en su sitio. */
    fun skip() = db.setLocal("trasladado", j(false))

    /** Devuelve cuántos libros no se pudieron pasar. */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun run(onStep: (String) -> Unit): Int {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) throw Exception("Actualiza «Android System WebView» en Play Store y vuelve a abrir Lumbre")
        val host = "${old!!.substringBefore('_')}://tauri.localhost"; val end = CompletableDeferred<Int>(); val got = Got(onStep)
        return withContext(Dispatchers.Main) {
            val web = WebView(app)
            try {
                web.settings.javaScriptEnabled = true
                web.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse {
                        val body = r.url.lastPathSegment?.takeIf { it.startsWith("traslado.") }?.let { runCatching { app.assets.open("web/$it") }.getOrNull() }
                        return WebResourceResponse(if (r.url.path.orEmpty().endsWith("js")) "text/javascript" else "text/html", "utf-8", if (body == null) 404 else 200, if (body == null) "No" else "OK", emptyMap(), body ?: ByteArray(0).inputStream())
                    }
                }
                WebViewCompat.addWebMessageListener(web, "Nativa", setOf(host)) { _, m, _, _, reply -> launch {
                    try {
                        val x = withContext(Dispatchers.IO) { JSON.parseToJsonElement(m.data!!).jsonObject }
                        when (x.str("t")) {
                            "done" -> end.complete(x.long("bad").toInt())
                            "error" -> end.completeExceptionally(Exception(x.str("message")))
                            else -> reply.postMessage(JsonObject(mapOf("ok" to j(withContext(Dispatchers.IO) { got.take(x) }))).toString())
                        }
                    } catch (e: Exception) { end.completeExceptionally(e) }
                } }
                web.loadUrl("$host/traslado.html")
                end.await().also { withContext(Dispatchers.IO) { db.setLocal("trasladado", j(true)); app.prefs.reload(); db.changed("books") } }
            } finally { web.destroy(); got.clean() }
        }
    }

    private inner class Got(val onStep: (String) -> Unit) {
        private var tmp: File? = null; private var files = 0; private var n = 0; private val dict = LinkedHashMap<String, File>()
        private fun whole(size: Long): File { val f = tmp ?: db.temp(); tmp = null; if (f.length() != size) { f.delete(); throw Exception("Un archivo llegó incompleto") }; return f }
        private fun <T> small(m: JsonObject, f: (ByteArray) -> T): Boolean { val x = whole(m.long("size")); try { f(x.readBytes()) } finally { x.delete() }; return true }
        fun clean() { tmp?.delete(); dict.values.forEach { it.delete() } }
        /** Atiende un mensaje; el resultado dice si aquello ya está a salvo. */
        fun take(m: JsonObject): Boolean { when (m.str("t")) {
            "start" -> { files = m.long("files").toInt(); onStep("Catálogo, citas y ajustes") }
            "state" -> importState(db, JsonObject(mapOf(m.str("table")!! to m["list"]!!)))
            "local" -> local(m.str("key")!!, m["value"]!!)
            "part" -> { if (m.yes("first")) { tmp?.delete(); tmp = db.temp() }; java.io.FileOutputStream(tmp!!, true).use { it.write(Base64.decode(m.str("data")!!, Base64.DEFAULT)) } }
            "covers" -> return m.str("key")!!.let { k -> small(m) { db.setCover(if (k.startsWith("manga:")) coverKey(k.removePrefix("manga:")) else k, it) } }
            "fonts" -> return small(m) { db.setFont(m.str("key")!!, it) }
            "dict" -> dict[m.str("name")!!] = whole(m.long("size"))
            "dicts" -> try { StarDict.install(dict) { File(File(app.filesDir, "diccionarios").apply { mkdirs() }, URLEncoder.encode(it, "UTF-8")) } } catch (e: Exception) { Log.w("Lumbre", "Diccionario", e) } finally { dict.values.forEach { it.delete() }; dict.clear() }
            "link" -> { step(); val f = File(m.str("path")!!); if (db.linked(m.str("id")!!) == null && db.file(m.str("id")!!) == null) db.link(m.str("id")!!, f, m.long("size")) }
            "book" -> { step(); val f = whole(m.long("size")); try { if (f.sha256() != m.str("id")) return false; db.adopt(m.str("id")!!, f) } finally { f.delete() } }
            "skip" -> { step(); tmp?.delete(); tmp = null }
        }; return true }
        private fun step() { n++; onStep("Libro $n de $files") }
        private fun local(k: String, v: JsonElement) { when (k) {
            "paths" -> db.batch { for ((p, x) in v.jsonObject) (x as? JsonObject)?.let { db.remember(p, it.str("id"), it.long("size"), it.long("time")) } }
            "ui" -> db.setLocal(k, (v as JsonObject).without("brightness")) // allí era un filtro sobre la página, no el brillo de la pantalla
            "suwayomi", "pushed", "pushedNews" -> {} // la próxima sincronización lo vuelve a calcular
            else -> if (db.local(k) == null) db.setLocal(k, v)
        } }
    }
}
