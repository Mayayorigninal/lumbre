package lumbre.app.ui

import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.serialization.json.jsonObject
import lumbre.nucleo.*

/** Una web abierta dentro de Lumbre. Comparte las cookies con las fuentes: si pide comprobar que no eres un robot, después ya se puede leer. */
class Web(val url: String, val agent: String?, val onClose: () -> Unit)

/** Abre un manga, o uno de sus capítulos, en la web de su fuente. `then` se llama al volver. */
fun Estado.openWeb(m: Rec, chapter: String? = null, then: () -> Unit = {}) = task {
    val r = source("web", "source" to m["source"]!!, "manga" to m["url"]!!, "url" to j(chapter ?: "")).jsonObject; val u = r.str("url") ?: ""
    if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(u)) throw Exception("Esta fuente no dice cuál es su web")
    web = Web(u, r.str("agent")?.ifEmpty { null }, then)
}
@Composable
fun WebScreen(s: Estado, w: Web) {
    var title by remember { mutableStateOf(android.net.Uri.parse(w.url).host ?: "") }; var view by remember { mutableStateOf<WebView?>(null) }
    val close = { CookieManager.getInstance().flush(); s.web = null; w.onClose() }
    BackHandler { view?.takeIf { it.canGoBack() }?.goBack() ?: close() }
    Column(Modifier.fillMaxSize().background(pal.bg)) {
        Row(Modifier.fillMaxWidth().background(pal.bar).statusBarsPadding().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn("close", "Volver a Lumbre", tint = Color.White) { close() }; Text(title, Modifier.weight(1f), Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis); IconBtn("sync", "Recargar", tint = Color.White) { view?.reload() }
        }
        AndroidView({ c -> WebView(c).apply {
            settings.run { javaScriptEnabled = true; domStorageEnabled = true; useWideViewPort = true; loadWithOverviewMode = true; builtInZoomControls = true; displayZoomControls = false; allowFileAccess = false; allowContentAccess = false; w.agent?.let { userAgentString = it } }
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true) // muchas comprobaciones de «no soy un robot» vienen de otra dirección
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, r: android.webkit.WebResourceRequest) = r.url.scheme !in setOf("http", "https") // nada de abrir otras apps desde aquí
                /** Android puede cerrar el proceso de la web si falta memoria: sin esto cerraría también Lumbre. */
                override fun onRenderProcessGone(v: WebView, d: android.webkit.RenderProcessGoneDetail): Boolean { view = null; s.web = null; s.toast("La web se ha cerrado porque falta memoria. Vuelve a abrirla."); return true }
                override fun onPageFinished(v: WebView, u: String) { title = android.net.Uri.parse(u).host ?: title }
            }
            loadUrl(w.url); view = this
        } }, Modifier.weight(1f).fillMaxWidth().navigationBarsPadding(), onRelease = { it.destroy() })
    }
}
