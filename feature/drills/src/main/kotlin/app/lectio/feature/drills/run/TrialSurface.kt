package app.lectio.feature.drills.run

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.ReaderColors
import app.lectio.core.ui.presentation.FrameAdvancer
import app.lectio.core.ui.presentation.rememberShownItem
import app.lectio.engine.drills.trial.TrialPhase
import app.lectio.engine.drills.trial.TrialRun

/**
 * Un ensayo fotograma a fotograma (docs/07 §4 y §5): fijación, estímulo y máscara con el bucle de
 * `:core:ui`, que pregunta a [run] qué ítem toca en cada `withFrameNanos`. Un solo `Canvas` que lee el
 * índice al dibujar: cambiar de fase redibuja el lienzo y no recompone nada, y todo sale de [compiled],
 * medido antes. Nada de animaciones ni esperas.
 *
 * Con [frozenItem] no se presenta: se dibuja ese ítem quieto, que es como las capturas enseñan una fase
 * (docs/10 §156b). [onEnded] llega en cuanto el reloj del ensayo devuelve -1, al terminar la máscara, que
 * sigue a la vista hasta que la pantalla cambia a la pregunta.
 */
@Composable
fun TrialSurface(
    run: TrialRun,
    compiled: CompiledTrial,
    colors: ReaderColors,
    presenting: Boolean,
    onEnded: () -> Unit,
    modifier: Modifier = Modifier,
    frozenItem: Int? = null,
) {
    val advancer = remember(run) { FrameAdvancer(run::onFrame) }
    val shown = rememberShownItem(
        key = run,
        advancer = advancer,
        firstItem = frozenItem ?: 0,
        presenting = presenting && frozenItem == null,
        onFrame = NO_FRAME_WORK,
        onEnded = onEnded,
    )
    val timeline = run.timeline
    Canvas(modifier.fillMaxSize()) {
        if (!shown.started.value) return@Canvas
        val item = shown.index.intValue.coerceIn(0, timeline.itemCount - 1)
        when (timeline.phaseOf(item)) {
            TrialPhase.FIXATION -> drawFixation(compiled, colors)
            TrialPhase.STIMULUS -> drawStimulus(compiled.stimuli[item - 1], colors)
            TrialPhase.MASK -> compiled.mask.forEach { drawMask(it, colors) }
        }
    }
}

/** Nada que hacer en cada fotograma fuera del reloj del ensayo. */
private val NO_FRAME_WORK: (Long) -> Unit = {}

/** El punto que hay que mirar (docs/07 §4: «hay que mirarlo»). */
private fun DrawScope.drawFixation(
    compiled: CompiledTrial,
    colors: ReaderColors,
) {
    drawCircle(colors.onBackground, radius = FIXATION_RADIUS_DP.dp.toPx(), center = compiled.fixation)
}

private fun DrawScope.drawStimulus(
    frame: StimulusFrame,
    colors: ReaderColors,
) {
    frame.masks.forEach { drawMask(it, colors) }
    // la guía se atenúa con el nivel (docs/07 §4.1): del texto entero a una cuarta parte
    frame.guide?.let { drawGuide(it, colors.onBackground.copy(alpha = frame.guideAlpha)) }
    frame.texts.forEach { drawText(it.layout, color = colors.onBackground, topLeft = it.topLeft) }
}

/**
 * La máscara (`▨▨▨▨`, docs/07 §4): un rayado en dos direcciones que ocupa el sitio del estímulo y corta
 * el procesamiento de la imagen retiniana (docs/10 §116b). Dibujada, no escrita: un carácter de máscara
 * dependería de la fuente.
 */
private fun DrawScope.drawMask(
    rect: Rect,
    colors: ReaderColors,
) {
    val area = rect.inflate(MASK_PADDING_DP.dp.toPx())
    val step = MASK_STEP_DP.dp.toPx()
    val stroke = MASK_STROKE_DP.dp.toPx()
    val color = colors.onBackground.copy(alpha = MASK_ALPHA)
    clipRect(area.left, area.top, area.right, area.bottom) {
        var x = area.left - area.height
        while (x < area.right) {
            drawLine(color, Offset(x, area.bottom), Offset(x + area.height, area.top), stroke)
            drawLine(color, Offset(x, area.top), Offset(x + area.height, area.bottom), stroke)
            x += step
        }
    }
}

/** La guía de ritmo de las columnas (docs/07 §4.1, «▸ libro»): un triángulo a la izquierda de la casilla. */
private fun DrawScope.drawGuide(
    slot: Rect,
    color: Color,
) {
    val size = GUIDE_SIZE_DP.dp.toPx()
    val right = slot.left - GUIDE_GAP_DP.dp.toPx()
    val path = Path().apply {
        moveTo(right - size, slot.center.y - size / 2)
        lineTo(right, slot.center.y)
        lineTo(right - size, slot.center.y + size / 2)
        close()
    }
    drawPath(path, color)
}

private const val FIXATION_RADIUS_DP = 4
private const val MASK_PADDING_DP = 4
private const val MASK_STEP_DP = 5
private const val MASK_STROKE_DP = 1.5f
private const val MASK_ALPHA = 0.85f
private const val GUIDE_SIZE_DP = 10
private const val GUIDE_GAP_DP = 8
