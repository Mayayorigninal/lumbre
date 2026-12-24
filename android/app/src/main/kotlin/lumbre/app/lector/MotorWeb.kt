package lumbre.app.lector

import android.annotation.SuppressLint
import android.graphics.Color
import android.util.Base64
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.*
import androidx.compose.ui.graphics.toArgb
import lumbre.app.ui.Palette
import lumbre.nucleo.*
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder

private const val HOST = "appassets.androidplatform.net" // dirección reservada por Google para contenido propio de una app
private val TYPES = mapOf("html" to "text/html", "js" to "text/javascript", "mjs" to "text/javascript", "css" to "text/css", "woff2" to "font/woff2", "wasm" to "application/wasm", "json" to "application/json")

/** Libros de texto y DJVU: foliate-js dentro de un WebView que solo existe mientras se lee. El protocolo está en app/js/nativa.js. */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class MotorWeb(l: Lector, private val file: File) : Motor(l) {
    private val density = l.s.app.resources.displayMetrics.density
    private var speaking: CompletableDeferred<List<String>?>? = null
    private var searchId = 0
    private var rtl = false
    override var strips = false; private set

    private inner class Page : WebView(l.activity) {
        // la barra de selección es la de Lumbre: la de Android se deja vacía, porque sin ella se perdería la selección
        override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? = super.startActionMode(object : ActionMode.Callback2() {
            override fun onCreateActionMode(m: ActionMode, menu: Menu) = callback.onCreateActionMode(m, menu).also { menu.clear() }
            override fun onPrepareActionMode(m: ActionMode, menu: Menu): Boolean { callback.onPrepareActionMode(m, menu); menu.clear(); return true }
            override fun onActionItemClicked(m: ActionMode, i: MenuItem) = false
            override fun onDestroyActionMode(m: ActionMode) = callback.onDestroyActionMode(m)
            override fun onGetContentRect(m: ActionMode, v: View, r: android.graphics.Rect) { (callback as? ActionMode.Callback2)?.onGetContentRect(m, v, r) ?: super.onGetContentRect(m, v, r) }
        }, type)
    }
    private val web: WebView = Page().apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(Color.TRANSPARENT); overScrollMode = View.OVER_SCROLL_NEVER; isVerticalScrollBarEnabled = false; isHorizontalScrollBarEnabled = false
        settings.apply {
            javaScriptEnabled = true; blockNetworkLoads = true; allowFileAccess = false; allowContentAccess = false; setGeolocationEnabled(false); setSupportZoom(false)
            textZoom = 100 // el tamaño de letra se elige en Lumbre
        }
        webViewClient = Client(); webChromeClient = object : WebChromeClient() { override fun onConsoleMessage(m: ConsoleMessage): Boolean { android.util.Log.i("Lumbre", "web: ${m.message()} (${m.sourceId().substringAfterLast('/')}:${m.lineNumber()})"); return true } }
    }
    init {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) throw Exception("Actualiza «Android System WebView» en Play Store para abrir este formato")
        WebViewCompat.addWebMessageListener(web, "Nativa", setOf("https://$HOST")) { _, m, _, main, _ -> if (main) m.data?.let { runCatching { got(JSON.parseToJsonElement(it).jsonObject) }.onFailure { e -> android.util.Log.e("Lumbre", "Mensaje del libro", e) } } }
        l.timed("vista"); web.loadUrl("https://$HOST/nativa.html")
    }

    private inner class Client : WebViewClient() {
        /** Un libro no puede llevar a ningún sitio. Cada capítulo se carga como `blob:` en un marco, y Android también pregunta por eso. */
        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = r.isForMainFrame || r.url.scheme !in setOf("blob", "about")
        override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
            val u = r.url; if (u.scheme == "blob" || u.scheme == "data") return null
            val path = URLDecoder.decode(u.encodedPath.orEmpty().replace("+", "%2B"), "UTF-8").trimStart('/')
            // un libro no puede pedir nada de fuera: todo lo que no sea de la app se rechaza
            val body = if (u.host != HOST || ".." in path) null else runCatching {
                when { path == "libro" -> file.inputStream(); path.startsWith("letras/") -> l.s.db.fonts()[path.removePrefix("letras/")]?.inputStream(); else -> l.s.app.assets.open("web/$path") }
            }.getOrNull()
            val head = mapOf("Cache-Control" to "no-store", "X-Content-Type-Options" to "nosniff")
            return if (body == null) WebResourceResponse("text/plain", "utf-8", 404, "No", head, ByteArray(0).inputStream()) else WebResourceResponse(TYPES[path.substringAfterLast('.')] ?: "application/octet-stream", if (path.endsWith("js") || path.endsWith("html")) "utf-8" else null, 200, "OK", head, body)
        }
        /** Android mató el proceso del WebView, casi siempre por falta de memoria: se cierra el libro, no la app. */
        override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean { l.failed("El libro necesita más memoria de la que hay libre. Cierra otras apps y vuelve a abrirlo."); return true }
    }

    private fun js(f: String, vararg a: JsonElement) = web.evaluateJavascript("Lector.$f(${a.joinToString(",")})", null)
    private fun got(m: JsonObject) { when (m.str("t")) {
        "hello" -> { l.timed("motor"); js("open", buildJsonObject {
            put("url", "/libro"); put("name", l.book.str("name") ?: "libro.${l.format}"); put("format", l.format); l.startAt?.let { put("at", it) }
            put("reading", l.s.prefs.of("reading")); put("themes", l.s.prefs.of("themes")["list"] ?: JsonArray(emptyList())); put("anns", JsonArray(l.anns)); put("wantMeta", l.wantMeta)
            put("fonts", JsonArray(l.s.db.fonts().keys.map { JsonArray(listOf(JsonPrimitive(it), JsonPrimitive("/letras/" + URLEncoder.encode(it, "UTF-8").replace("+", "%20")))) }))
        }) }
        "ready" -> { l.timed("leído"); fixed = m.yes("fixed"); lang = m.str("lang") ?: ""; rtl = m.str("dir") == "rtl"; l.toc = toc(m.objs("toc")) }
        "open" -> { strips = m.yes("pages"); l.opened() }
        "paged" -> l.panel = null
        "loc" -> l.moved(Loc(m.str("cfi") ?: return, m.num("fraction") ?: 0.0, m.long("index").toInt(), m.long("total").toInt(), m.str("chapter") ?: "", m.str("href"), m.long("minutes").toInt(), m.num("end"), m.str("text") ?: "", m.yes("back"), m.yes("last"), m.num("half")?.toInt()))
        "tap" -> l.tap((m.num("x") ?: 0.5).toFloat(), (m.num("y") ?: 0.5).toFloat())
        "sel" -> l.sel = Sel(m.str("text")!!, m.str("cfi")!!, m.long("index").toInt(), m.str("chapter") ?: "", rect(m))
        "unsel" -> if (l.sel?.ann == null) l.sel = null
        "quote" -> l.anns.firstOrNull { it.id == m.str("id") }?.let { a -> l.sel = Sel(a.str("text") ?: "", a.str("cfi") ?: "", a.long("index").toInt(), a.str("chapter") ?: "", rect(m), a) }
        "link" -> l.external(m.str("href") ?: "")
        "meta" -> l.meta(m, m.str("cover")?.let { Base64.decode(it, Base64.DEFAULT) })
        "hits" -> if (m.str("id") == "$searchId") l.hits += m.objs("items").map { Hit(m.str("group") ?: "", it.str("pre") ?: "", it.str("match") ?: "", it.str("post") ?: "", it) }
        "searching" -> if (m.str("id") == "$searchId") l.searching = (m.num("progress") ?: 0.0).toFloat()
        "searched" -> if (m.str("id") == "$searchId") l.searching = null
        "speech" -> speaking?.complete((m["list"] as? JsonArray)?.map { it.jsonPrimitive.content })
        "error" -> if (l.loading) l.failed(m.str("message") ?: "") else { speaking?.complete(null); l.s.toast(m.str("message") ?: "") }
    } }
    private fun rect(m: JsonObject) = m["rect"]!!.jsonObject.let { r -> Rect((r.num("left")!! * density).toFloat(), (r.num("top")!! * density).toFloat(), (r.num("right")!! * density).toFloat(), (r.num("bottom")!! * density).toFloat()) }
    private fun toc(x: List<JsonObject>): List<Toc> = x.map { Toc(it.str("label") ?: "", it.str("href"), toc(it.objs("items"))) }

    @Composable override fun Content(modifier: Modifier) = AndroidView({ (web.parent as? ViewGroup)?.removeView(web); web }, modifier)
    override fun next() = js("next"); override fun prev() = js("prev"); override fun left() = js("left"); override fun right() = js("right"); override fun back() = js("back")
    override fun goTo(target: String) = js("goTo", j(target)); override fun fraction(f: Double) = js("fraction", j(f))
    override fun restyle() = js("style", l.s.prefs.of("reading"), l.s.prefs.of("themes")["list"] ?: JsonArray(emptyList()))
    override fun anns() = js("anns", JsonArray(l.anns)); override fun clearSelection() = js("clear")
    override fun search(query: String) { searchId++; js("search", j(query), j("$searchId")) }
    override fun hit(h: Hit) = js("hit", h.raw); override fun endSearch() { searchId++; js("endSearch") }
    override suspend fun speech(more: Boolean): List<String>? { val d = CompletableDeferred<List<String>?>(); speaking = d; js("speech", j(more)); return d.await() }
    override fun say(i: Int?) = js("say", i?.let { j(it) } ?: JsonNull)
    override fun pages(top: Int?, c: Palette?) = if (top == null || c == null) js("pages", JsonNull) else js("pages", j((top / density).toInt()), buildJsonObject { for ((k, x) in listOf("bg" to c.bg, "fg" to c.fg, "mut" to c.mut, "line" to c.line, "amber" to c.amber)) put(k, "#%06x%02x".format(x.toArgb() and 0xFFFFFF, x.toArgb() ushr 24)) })
    override fun close() { (web.parent as? ViewGroup)?.removeView(web); web.destroy() }
}
