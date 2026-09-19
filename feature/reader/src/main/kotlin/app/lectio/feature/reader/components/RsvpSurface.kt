package app.lectio.feature.reader.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.ReaderColors
import app.lectio.feature.reader.block.BlockRunner
import app.lectio.feature.reader.block.CompiledBlock

/**
 * La palabra en su sitio, fotograma a fotograma (docs/02 §2.3 y §5). Un `withFrameNanos` por
 * fotograma pregunta al reloj qué ítem toca; el índice va en un `mutableIntStateOf` que solo
 * lee la fase de dibujo, así que cambiar de palabra redibuja el lienzo y no recompone nada. El
 * texto se dibuja con `drawText` sobre el `TextLayoutResult` cacheado en [CompiledBlock].
 *
 * El índice se escribe **dentro** de la lambda de `withFrameNanos`, como hace `Animatable`: así el
 * cambio se dibuja en el mismo fotograma en que el reloj lo registra. Escrito después, en la
 * continuación, salía un fotograma más tarde. Y al empezar a presentar no se dibuja nada hasta el
 * primer fotograma del bucle: si no, el primer ítem salía en el fotograma de la recomposición,
 * antes del origen del reloj, y la verificación con cámara lo veía adelantado.
 *
 * [onFrame] recibe la marca de cada fotograma mientras se presenta, para el marcador de tiempo
 * y la atenuación; quien lo implemente no debe escribir estado en cada llamada. Con [marker], el
 * bloque de calibración (docs/08 §7) pinta en el mismo lienzo, y por tanto en el mismo fotograma
 * que la palabra, una marca de alto contraste que alterna en cada ítem.
 *
 * Con [showContent] a falso (cuenta atrás y punto de fijación) solo quedan el carril de progreso
 * y las guías: la palabra no se ve antes de su turno (docs/10 §38) y la marca tampoco, así que
 * en la grabación el primer cambio de la marca es la aparición del primer ítem.
 */
@Composable
fun RsvpSurface(
    compiled: CompiledBlock,
    runner: BlockRunner,
    presenting: Boolean,
    colors: ReaderColors,
    orpEnabled: Boolean,
    guidesVisible: Boolean,
    geometry: ReaderGeometry,
    onBlockEnded: () -> Unit,
    onFrame: (frameTimeNanos: Long) -> Unit,
    modifier: Modifier = Modifier,
    showContent: Boolean = true,
    marker: Boolean = false,
) {
    val index = remember(runner) { mutableIntStateOf(runner.currentItem) }
    // sin presentar (pausa, panel) se ve lo que haya; al empezar a presentar, nada hasta que el reloj arranca
    val started = remember(runner, presenting) { mutableStateOf(!presenting) }

    LaunchedEffect(runner, presenting) {
        if (!presenting) return@LaunchedEffect
        while (true) {
            val i = withFrameNanos { frameTime ->
                val shown = runner.clock.onFrame(frameTime)
                onFrame(frameTime)
                if (shown >= 0 && shown != index.intValue) index.intValue = shown
                if (!started.value) started.value = true
                shown
            }
            if (i < 0) {
                onBlockEnded()
                break
            }
        }
    }

    Canvas(modifier.fillMaxSize()) {
        val i = index.intValue.coerceIn(0, compiled.size - 1)
        drawProgressRail(compiled, i, colors, geometry)
        if (orpEnabled && guidesVisible) drawGuides(colors, geometry)
        if (showContent && started.value) {
            if (compiled.isPause(i)) {
                drawPause(compiled.isParagraphPause(i), colors, geometry)
            } else {
                drawWord(compiled, i, colors, orpEnabled, geometry)
            }
            if (marker) drawMarker(i, geometry)
        }
    }
}

private fun DrawScope.drawWord(
    compiled: CompiledBlock,
    i: Int,
    colors: ReaderColors,
    orpEnabled: Boolean,
    g: ReaderGeometry,
) {
    val layout = compiled.layouts[i]
    val topLeft = Offset(compiled.offsetPx[i], g.baselineY - layout.firstBaseline)
    drawText(layout, color = colors.onBackground, topLeft = topLeft)
    val anchor = compiled.anchorDisplayIndex[i]
    if (orpEnabled && anchor >= 0) {
        val left = topLeft.x + compiled.anchorGlyphLeftPx[i]
        val right = topLeft.x + compiled.anchorGlyphRightPx[i]
        clipRect(left = left, top = 0f, right = right, bottom = size.height) {
            drawText(layout, color = colors.anchor, topLeft = topLeft)
        }
    }
}

/** Punto de fijación tenue en la pausa (docs/10 §37c); tras un párrafo, además una raya (§36b). */
private fun DrawScope.drawPause(
    paragraph: Boolean,
    colors: ReaderColors,
    g: ReaderGeometry,
) {
    val dot = colors.onBackground.copy(alpha = PAUSE_DOT_ALPHA)
    drawCircle(dot, radius = g.dotRadius, center = Offset(g.anchorX, g.baselineY - g.dotRadius * 2))
    if (paragraph) {
        val y = g.baselineY + g.paragraphRuleOffset
        drawLine(
            dot,
            Offset(g.anchorX - g.paragraphRuleHalfWidth, y),
            Offset(g.anchorX + g.paragraphRuleHalfWidth, y),
            g.guideWidth,
        )
    }
}

private fun DrawScope.drawGuides(
    colors: ReaderColors,
    g: ReaderGeometry,
) {
    val top = g.baselineY - g.guideGap
    drawLine(colors.guide, Offset(g.anchorX, top - g.guideLength), Offset(g.anchorX, top), g.guideWidth)
    val bottom = g.baselineY + g.guideGap
    drawLine(colors.guide, Offset(g.anchorX, bottom), Offset(g.anchorX, bottom + g.guideLength), g.guideWidth)
}

/** Progreso de 2 dp (docs/07 §2.1): por ítems, que es lo que avanza. */
private fun DrawScope.drawProgressRail(
    compiled: CompiledBlock,
    i: Int,
    colors: ReaderColors,
    g: ReaderGeometry,
) {
    val width = g.railRight - g.railLeft
    drawRect(colors.guide, Offset(g.railLeft, g.railY), Size(width, g.railHeight))
    val fraction = if (compiled.size == 0) 1f else (i + 1).toFloat() / compiled.size
    drawRect(
        colors.onBackground.copy(alpha = RAIL_ALPHA),
        Offset(g.railLeft, g.railY),
        Size(width * fraction, g.railHeight),
    )
}

/**
 * La marca del bloque de calibración (docs/08 §7): un cuadrado arriba a la izquierda, blanco en
 * los ítems pares y negro en los impares, para que la cámara a 240 fps vea cada cambio.
 */
private fun DrawScope.drawMarker(
    i: Int,
    g: ReaderGeometry,
) {
    val side = MARKER_SIDE_DP.dp.toPx()
    drawRect(if (i % 2 == 0) Color.White else Color.Black, Offset(g.railLeft, side), Size(side, side))
}

private const val PAUSE_DOT_ALPHA = 0.45f
private const val RAIL_ALPHA = 0.6f
private const val MARKER_SIDE_DP = 48
