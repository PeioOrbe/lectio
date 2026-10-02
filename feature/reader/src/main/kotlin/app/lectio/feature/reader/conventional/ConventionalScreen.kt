package app.lectio.feature.reader.conventional

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.LocalReaderColors
import app.lectio.core.designsystem.theme.ReaderColors
import app.lectio.core.designsystem.theme.colors
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.ui.presentation.rememberShownItem
import app.lectio.feature.reader.R
import app.lectio.feature.reader.block.PagedBlock
import app.lectio.feature.reader.components.drawPage
import app.lectio.feature.reader.components.readerGeometry
import app.lectio.feature.reader.messageRes

/**
 * **Modo 1 — lectura convencional** (docs/07 §2.4), con o sin marcapasos: la página de texto real,
 * que pasa quien lee deslizando (docs/10 §57b), y nada que se mueva salvo, si lo hay, el resalte del
 * marcapasos.
 *
 * Se le dedica el mismo cuidado tipográfico que a los demás modos, y es literalmente la misma página
 * que la del modo 5 (`PageCompiler`): con una fijación por renglón y guía 0, el modo 5 **es** esto.
 *
 * Un toque en cualquier sitio marca «aquí he releído» (docs/10 §58c) con un destello de 120 ms y,
 * si está activada, una vibración, como cualquier acción del lector (docs/07 §2.5); deslizar pasa la
 * página. El botón de terminar es lo que para el cronómetro, y sale al llegar a la última página.
 * Atrás pregunta antes de tirar la lectura.
 *
 * Con TalkBack, la página se lee como texto y tiene sus acciones: pasar página y marcar relectura.
 */
@Composable
fun ConventionalScreen(
    state: ConventionalUiState,
    onIntent: (ConventionalIntent) -> Unit,
) {
    // el fondo del lector también mientras se maqueta: si no, la página salta de claro a oscuro
    val background = LocalReaderColors.current.background
    when (state) {
        ConventionalUiState.Loading, is ConventionalUiState.Measuring ->
            Box(Modifier.fillMaxSize().background(background), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }

        is ConventionalUiState.Failed -> FailedBody(state, background, onIntent)

        is ConventionalUiState.Reading -> {
            ReadingPage(state, onIntent)
            if (state.exitRequested) ExitDialog(state.planned, onIntent)
        }
    }
}

/**
 * No se puede leer: la frase del motivo, la misma que en el lector ([messageRes]), y nunca el mensaje de una
 * excepción. «Atrás» pide salir, que sin lectura en marcha sale sin preguntar.
 */
@Composable
private fun FailedBody(
    state: ConventionalUiState.Failed,
    background: Color,
    onIntent: (ConventionalIntent) -> Unit,
) {
    Box(Modifier.fillMaxSize().background(background).systemBarsPadding().padding(24.dp)) {
        Text(
            stringResource(state.reason.messageRes()),
            color = LocalReaderColors.current.onBackground,
            modifier = Modifier.align(Alignment.Center),
        )
        TextButton(
            onClick = { onIntent(ConventionalIntent.RequestExit) },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Text(stringResource(I18nR.string.common_back))
        }
    }
}

@Composable
private fun ReadingPage(
    state: ConventionalUiState.Reading,
    onIntent: (ConventionalIntent) -> Unit,
) {
    val colors = state.theme.colors()
    val haptics = LocalHapticFeedback.current
    var flashes by remember { mutableIntStateOf(0) }
    val mark = {
        flashes++
        // la vibración de los ajustes, congelada en la sesión: sin ella, la marca se ve y no se siente
        if (state.hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        onIntent(ConventionalIntent.RereadMark)
    }
    val currentMark by rememberUpdatedState(mark)
    // El cronómetro es la medida de este modo, y mide desde que la página se ve: el primer fotograma en
    // que este contenido se dibuja, no la emisión del estado (docs/07 §2.4). Un solo fotograma y ya está.
    LaunchedEffect(state.block) { onIntent(ConventionalIntent.PageShown(withFrameNanos { it })) }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .pointerInput(Unit) { detectTapGestures { currentMark() } }
            .pointerInput(Unit) { pageSwipes(onIntent) }
            .pageSemantics(state, onIntent, mark),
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
                clock = pacer.clock,
                firstItem = pacer.currentItem,
                // el diálogo de salir para el reloj (docs/07 §2.7, G16): el resalte no avanza debajo de él
                presenting = state.pacerRunning && !state.exitRequested,
                onFrame = {},
                onEnded = { onIntent(ConventionalIntent.PacerEnded) },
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

/**
 * El contador y, en la última página, «He terminado». En un solo renglón, porque la página solo
 * reserva ese hueco: la pista de qué hace un toque, que antes iba aquí, tapaba el último renglón con
 * la letra del sistema grande, y ya la da la ficha del texto junto al botón que abre este modo.
 */
@Composable
private fun BottomBar(
    state: ConventionalUiState.Reading,
    colors: ReaderColors,
    onIntent: (ConventionalIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .systemBarsPadding()
            .padding(horizontal = SIDE_MARGIN_DP.dp, vertical = 12.dp),
    ) {
        val page = stringResource(R.string.conventional_page, state.page + 1, state.pageCount)
        Text(
            if (state.marks > 0) {
                pluralStringResource(R.plurals.conventional_marks, state.marks, page, state.marks)
            } else {
                page
            },
            color = colors.onBackground,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (state.reachedEnd) {
            Button(onClick = { onIntent(ConventionalIntent.Finish) }) {
                Text(stringResource(R.string.conventional_finish), maxLines = 1)
            }
        }
    }
}

/**
 * Lo que TalkBack necesita de una página que se dibuja en un lienzo: su texto, y las acciones que los
 * gestos dan a quien ve. Un doble toque marca la relectura, como un toque.
 */
private fun Modifier.pageSemantics(
    state: ConventionalUiState.Reading,
    onIntent: (ConventionalIntent) -> Unit,
    mark: () -> Unit,
): Modifier = composed {
    val next = stringResource(R.string.conventional_a11y_next_page)
    val previous = stringResource(R.string.conventional_a11y_previous_page)
    val markLabel = stringResource(R.string.conventional_a11y_mark)
    val text = remember(state.block, state.page) { pageText(state.block, state.page) }
    semantics {
        this.text = AnnotatedString(text)
        onClick(label = markLabel) {
            mark()
            true
        }
        customActions = listOf(
            CustomAccessibilityAction(next) {
                onIntent(ConventionalIntent.TurnPage(+1))
                true
            },
            CustomAccessibilityAction(previous) {
                onIntent(ConventionalIntent.TurnPage(-1))
                true
            },
        )
    }
}

/** El texto de la página [page], del primer carácter de su primer renglón al último del último. */
private fun pageText(
    block: PagedBlock,
    page: Int,
): String {
    val layout = block.paged.layout
    val lines = block.paged.linesOf(page)
    if (layout.lineCount == 0 || lines.isEmpty()) return ""
    val all = layout.layoutInput.text.text
    return all.substring(layout.getLineStart(lines.first), layout.getLineEnd(lines.last)).trim()
}

/** Salir sin terminar. En un paso de una sesión con plan, lo que se cierra es la sesión entera. */
@Composable
private fun ExitDialog(
    planned: Boolean,
    onIntent: (ConventionalIntent) -> Unit,
) {
    AlertDialog(
        onDismissRequest = { onIntent(ConventionalIntent.CancelExit) },
        title = { Text(stringResource(R.string.conventional_exit_title)) },
        text = {
            Text(stringResource(if (planned) R.string.reader_exit_step_body else R.string.conventional_exit_body))
        },
        confirmButton = {
            TextButton(onClick = { onIntent(ConventionalIntent.ConfirmExit) }) {
                Text(stringResource(R.string.conventional_exit_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = { onIntent(ConventionalIntent.CancelExit) }) {
                Text(stringResource(R.string.conventional_exit_cancel))
            }
        },
    )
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

private const val FLASH_NANOS = 120_000_000L
private const val FLASH_BORDER_DP = 3
private const val FLASH_ALPHA = 0.5f
