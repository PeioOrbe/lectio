package app.lectio.feature.reader.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import app.lectio.core.designsystem.theme.ReaderColors
import app.lectio.feature.reader.block.BlockRunner

/** El ítem que está en pantalla y si la presentación ya dio su primer fotograma. */
internal class ShownItem(
    val index: MutableIntState,
    val started: MutableState<Boolean>,
)

/**
 * El bucle de fotograma de la presentación (docs/02 §2.3), el mismo para el RSVP y para la página:
 * un `withFrameNanos` por fotograma pregunta al reloj qué ítem toca, y el índice va en un
 * `mutableIntStateOf` que solo lee la fase de dibujo, así que cambiar de ítem redibuja el lienzo y no
 * recompone nada. Está en un solo sitio a propósito: es el código que protege la regla 4, y dos
 * copias acabarían siendo dos relojes.
 *
 * El índice se escribe **dentro** de la lambda de `withFrameNanos`, como hace `Animatable`: así el
 * cambio se dibuja en el mismo fotograma en que el reloj lo registra. Escrito después, en la
 * continuación, salía un fotograma más tarde. Y al empezar a presentar no se dibuja nada hasta el
 * primer fotograma del bucle: si no, el primer ítem salía en el fotograma de la recomposición, antes
 * del origen del reloj, y la verificación con cámara lo veía adelantado.
 */
@Composable
internal fun rememberShownItem(
    runner: BlockRunner,
    presenting: Boolean,
    onFrame: (frameTimeNanos: Long) -> Unit,
    onBlockEnded: () -> Unit,
): ShownItem {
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
    return ShownItem(index, started)
}

/** El carril de progreso de docs/07 §2.1: por ítems, 2 dp de alto, abajo. */
internal fun DrawScope.drawProgressRail(
    size: Int,
    i: Int,
    colors: ReaderColors,
    g: ReaderGeometry,
) {
    val width = g.railRight - g.railLeft
    drawRect(colors.guide, Offset(g.railLeft, g.railY), Size(width, g.railHeight))
    val fraction = if (size == 0) 1f else (i + 1).toFloat() / size
    drawRect(
        colors.onBackground.copy(alpha = RAIL_ALPHA),
        Offset(g.railLeft, g.railY),
        Size(width * fraction, g.railHeight),
    )
}

private const val RAIL_ALPHA = 0.6f
