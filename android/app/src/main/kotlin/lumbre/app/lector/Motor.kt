package lumbre.app.lector

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import lumbre.nucleo.Rec

/** Dónde se está. `fraction` y `end` van de 0 a 1; `total` son secciones o, en páginas fijas, páginas. */
class Loc(val cfi: String, val fraction: Double, val index: Int, val total: Int, val chapter: String = "", val href: String? = null, val minutes: Int = 0, val end: Double? = null, val text: String = "", val back: Boolean = false, val last: Boolean = false, val half: Int? = null)
class Toc(val label: String, val target: String?, val items: List<Toc>)
/** Texto elegido, o una cita tocada (`ann`). `rect` en píxeles de la pantalla. `extra` se guarda con la cita. */
class Sel(val text: String, val cfi: String, val index: Int, val chapter: String, val rect: Rect, val ann: Rec? = null, val extra: Map<String, JsonElement> = emptyMap())
class Hit(val group: String, val pre: String, val match: String, val post: String, val raw: JsonObject)

/** Lo que dibuja un libro. Hay dos: páginas fijas (nativo) y texto fluido (WebView). Las barras y los menús son de LectorUi.kt. */
abstract class Motor(protected val l: Lector) {
    /** Páginas fijas: PDF, DJVU, cómic. */
    var fixed = false; protected set
    var lang = ""; protected set
    /** ¿Puede dar miniaturas de sus páginas? */
    open val thumbs = false
    @Composable abstract fun Content(modifier: Modifier)
    abstract fun next(); abstract fun prev(); abstract fun left(); abstract fun right()
    abstract fun back()
    /** Un cfi o el destino de una entrada del índice. */
    abstract fun goTo(target: String)
    abstract fun fraction(f: Double)
    /** Cambiaron los ajustes de lectura. */
    abstract fun restyle()
    /** Cambiaron las citas (l.anns). */
    abstract fun anns()
    abstract fun clearSelection()
    abstract fun search(query: String)
    abstract fun hit(h: Hit)
    abstract fun endSearch()
    /** Frases desde aquí (o de la sección siguiente, con `more`) para leer en voz alta; null al acabar el libro. */
    abstract suspend fun speech(more: Boolean): List<String>?
    /** Señala la frase que suena; null para quitar la marca. */
    abstract fun say(i: Int?)
    /** Miniaturas que dibuja el propio motor, sin `thumb`: se enseñan por debajo de `top` píxeles; null las quita. */
    open val strips = false
    open fun pages(top: Int?, c: lumbre.app.ui.Palette? = null) {}
    open suspend fun thumb(i: Int): ImageBitmap? = null
    /** La página que se ve, a tamaño de carátula, en JPEG. */
    open suspend fun cover(): ByteArray? = null
    abstract fun close()
}
