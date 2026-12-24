package lumbre.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

// La barra lateral para recorrer listas largas: se arrastra con el dedo y dice por dónde va.

/** Lo que la barra necesita de una lista o de una cuadrícula. */
private class Track(val total: () -> Int, val first: () -> Float, val shown: () -> Int, val moving: () -> Boolean, val go: (Int) -> Unit)

/** Lista con barra. `label` dice qué hay en ese puesto (cuenta también las cabeceras); si da null, la barra no enseña burbuja. */
@Composable
fun Quick(label: (Int) -> String? = { null }, modifier: Modifier = Modifier.fillMaxSize(), state: LazyListState = rememberLazyListState(), content: @Composable (LazyListState) -> Unit) = Box(modifier) {
    content(state)
    Handle(remember(state) { Track({ state.layoutInfo.totalItemsCount }, { state.layoutInfo.visibleItemsInfo.firstOrNull()?.let { it.index + if (it.size > 0) (-it.offset).coerceAtLeast(0) / it.size.toFloat() else 0f } ?: 0f },
        { state.layoutInfo.visibleItemsInfo.size }, { state.isScrollInProgress }, { state.requestScrollToItem(it) }) }, label)
}
@Composable
fun QuickGrid(label: (Int) -> String? = { null }, modifier: Modifier = Modifier.fillMaxSize(), state: LazyGridState = rememberLazyGridState(), content: @Composable (LazyGridState) -> Unit) = Box(modifier) {
    content(state)
    Handle(remember(state) { Track({ state.layoutInfo.totalItemsCount }, { state.layoutInfo.visibleItemsInfo.let { l -> l.firstOrNull()?.let { f -> f.index + if (f.size.height > 0) (-f.offset.y).coerceAtLeast(0) / f.size.height.toFloat() * l.count { it.row == f.row } else 0f } } ?: 0f },
        { state.layoutInfo.visibleItemsInfo.size }, { state.isScrollInProgress }, { state.requestScrollToItem(it) }) }, label)
}

@Composable
private fun BoxScope.Handle(t: Track, label: (Int) -> String?) {
    // solo en listas de más de tres pantallas: en las cortas estorbaría
    val long by remember(t) { derivedStateOf { t.total() > 20 && t.total() > t.shown() * 3 } }
    if (!long) return
    var drag by remember(t) { mutableStateOf<Float?>(null) }
    val moving by remember(t) { derivedStateOf { t.moving() || drag != null } }
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(moving) { if (moving) visible = true else { delay(2500); visible = false } }
    val alpha by animateFloatAsState(if (visible) 1f else 0f, label = "barra")
    var height by remember { mutableIntStateOf(0) }; val thumb = with(LocalDensity.current) { 56.dp.roundToPx() }
    fun room() = (t.total() - t.shown()).coerceAtLeast(1)
    fun at() = drag ?: (t.first() / room()).coerceIn(0f, 1f)
    fun y() = (at() * (height - thumb).coerceAtLeast(0)).roundToInt()
    // acaba por encima del botón + y de la barra del sistema
    Box(Modifier.align(Alignment.TopEnd).fillMaxHeight().padding(top = 4.dp, bottom = 88.dp).navigationBarsPadding().onSizeChanged { height = it.height }) {
        if (visible) {
            val drags = rememberDraggableState { d ->
                val f = (at() + d / (height - thumb).coerceAtLeast(1)).coerceIn(0f, 1f); drag = f
                t.go(if (f > .995f) t.total() - 1 else (f * room()).roundToInt())
            }
            Box(Modifier.align(Alignment.TopEnd).offset { IntOffset(0, y()) }.size(36.dp, 56.dp).systemGestureExclusion()
                .draggable(drags, Orientation.Vertical, startDragImmediately = true, onDragStarted = { drag = at() }, onDragStopped = { drag = null })
                .semantics { contentDescription = "Barra rápida" }.graphicsLayer { this.alpha = alpha }) {
                Box(Modifier.align(Alignment.CenterEnd).padding(end = 4.dp).size(if (drag != null) 10.dp else 6.dp, 52.dp).clip(CircleShape).background(pal.acc))
            }
            val text by remember(t, label) { derivedStateOf { drag?.let { f -> label((f * room()).roundToInt().coerceIn(0, (t.total() - 1).coerceAtLeast(0))) } } }
            text?.let { Text(it, Modifier.align(Alignment.TopEnd).offset { IntOffset(0, y()) }.padding(end = 48.dp).padding(vertical = 4.dp).clip(RoundedCornerShape(24.dp)).background(pal.bar).padding(18.dp, 9.dp).widthIn(max = 220.dp), Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

// ---- Qué dice la burbuja ----

private val MONTH = java.time.format.DateTimeFormatter.ofPattern("MMM yyyy", java.util.Locale.forLanguageTag("es"))
fun monthOf(t: Long): String = if (t <= 0) "Sin fecha" else java.time.Instant.ofEpochMilli(t).atZone(java.time.ZoneId.systemDefault()).format(MONTH).replaceFirstChar { it.uppercase() }
/** «Ñ» sigue siendo «Ñ», «Á» es «A» y lo que no empieza por letra es «#». */
fun letterOf(s: String): String {
    val c = s.firstOrNull { it.isLetterOrDigit() } ?: return "#"
    return if (!c.isLetter()) "#" else if (c == 'ñ' || c == 'Ñ') "Ñ" else lumbre.app.datos.fold("$c").uppercase()
}
