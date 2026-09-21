package app.lectio.feature.reader.conventional

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.ReaderColors
import app.lectio.core.designsystem.theme.colors
import app.lectio.feature.reader.R
import app.lectio.feature.reader.components.drawPage
import app.lectio.feature.reader.components.readerGeometry
import app.lectio.feature.reader.components.rememberShownItem

/**
 * **Modo 1 — lectura convencional** (docs/07 §2.4), con o sin marcapasos: la página de texto real,
 * que pasa quien lee deslizando (docs/10 §57b), y nada que se mueva salvo, si lo hay, el resalte del
 * marcapasos.
 *
 * Se le dedica el mismo cuidado tipográfico que a los demás modos, y es literalmente la misma página
 * que la del modo 5 (`PageCompiler`): con una fijación por renglón y guía 0, el modo 5 **es** esto.
 *
 * Un toque en cualquier sitio marca «aquí he releído» (docs/10 §58c) con un destello de 120 ms y una
 * vibración, como cualquier acción del lector (docs/07 §2.5); deslizar pasa la página. El botón de
 * terminar es lo que para el cronómetro.
 */
@Composable
fun ConventionalScreen(
    state: ConventionalUiState,
    onIntent: (ConventionalIntent) -> Unit,
) {
    when (state) {
        ConventionalUiState.Loading, is ConventionalUiState.Measuring ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }

        is ConventionalUiState.Failed ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(state.reason, Modifier.padding(24.dp))
            }

        is ConventionalUiState.Reading -> ReadingPage(state, onIntent)
    }
}

@Composable
private fun ReadingPage(
    state: ConventionalUiState.Reading,
    onIntent: (ConventionalIntent) -> Unit,
) {
    val colors = state.theme.colors()
    val haptics = LocalHapticFeedback.current
    var flashes by remember { mutableStateOf(0) }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .pointerInput(Unit) {
                detectTapGestures {
                    flashes++
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onIntent(ConventionalIntent.RereadMark)
                }
            }
            .pointerInput(Unit) { pageSwipes(onIntent) },
    ) {
        val density = LocalDensity.current
        val geometry = remember(maxWidth, maxHeight) {
            with(density) { readerGeometry(maxWidth.toPx(), maxHeight.toPx(), density, false, SIDE_MARGIN_DP) }
        }
        val pacer = state.pacer
        if (pacer == null) {
            Canvas(Modifier.fillMaxSize()) {
                drawPage(state.block, 0, state.page, colors, geometry, highlight = false)
            }
        } else {
            val shown = rememberShownItem(
                runner = pacer,
                presenting = state.pacerRunning,
                onFrame = {},
                onBlockEnded = { onIntent(ConventionalIntent.PacerEnded) },
            )
            Canvas(Modifier.fillMaxSize()) {
                val i = shown.index.intValue.coerceIn(0, state.block.size - 1)
                drawPage(
                    state.block,
                    i,
                    state.page,
                    colors,
                    geometry,
                    highlight =
                    state.pacerRunning && shown.started.value,
                )
            }
        }
        BottomBar(state, colors, onIntent, Modifier.align(Alignment.BottomCenter))
        MarkFlash(flashes, colors.onBackground)
    }
}

/** Deslizar a la izquierda pasa a la página siguiente; a la derecha, a la anterior. */
private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.pageSwipes(
    onIntent: (ConventionalIntent) -> Unit,
) {
    var dragged = 0f
    detectHorizontalDragGestures(
        onDragStart = { dragged = 0f },
        onDragEnd = {
            val threshold = size.width * SWIPE_FRACTION
            when {
                dragged < -threshold -> onIntent(ConventionalIntent.TurnPage(+1))
                dragged > threshold -> onIntent(ConventionalIntent.TurnPage(-1))
            }
        },
    ) { _, amount -> dragged += amount }
}

@Composable
private fun BottomBar(
    state: ConventionalUiState.Reading,
    colors: ReaderColors,
    onIntent: (ConventionalIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxWidth()
            .systemBarsPadding()
            .padding(horizontal = SIDE_MARGIN_DP.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state.marks == 0 && state.page == 0) {
            Text(
                stringResource(R.string.conventional_mark_hint),
                color = colors.onBackground.copy(alpha = HINT_ALPHA),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            val page = stringResource(R.string.conventional_page, state.page + 1, state.pageCount)
            Text(
                if (state.marks > 0) stringResource(R.string.conventional_marks, page, state.marks) else page,
                color = colors.onBackground,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = { onIntent(ConventionalIntent.Finish) }) {
                Text(stringResource(R.string.conventional_finish))
            }
        }
    }
}

/**
 * El destello de 120 ms que confirma una marca (docs/07 §2.5), por fotogramas y sin `delay()`: el
 * lector entero sigue la regla 4, también en lo que no se mide.
 */
@Composable
private fun MarkFlash(
    count: Int,
    color: Color,
) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(count) {
        if (count == 0) return@LaunchedEffect
        visible = true
        val start = withFrameNanos { it }
        var now = start
        while (now - start < FLASH_NANOS) now = withFrameNanos { it }
        visible = false
    }
    if (visible) {
        Box(Modifier.fillMaxSize().border(FLASH_BORDER_DP.dp, color.copy(alpha = FLASH_ALPHA)))
    }
}

/** Los márgenes de la página, los mismos del lector por defecto. */
private const val SIDE_MARGIN_DP = 24

/** Un deslizamiento de al menos una quinta parte del ancho pasa la página: menos es un toque torcido. */
private const val SWIPE_FRACTION = 0.2f

private const val HINT_ALPHA = 0.6f
private const val FLASH_NANOS = 120_000_000L
private const val FLASH_BORDER_DP = 3
private const val FLASH_ALPHA = 0.5f
