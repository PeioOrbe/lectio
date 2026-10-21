package app.lectio.feature.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.ReaderColors
import app.lectio.core.designsystem.theme.colors
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.GuideLevel
import app.lectio.core.ui.text.toLabel
import app.lectio.domain.groupsWords
import app.lectio.feature.reader.block.CompiledBlock
import app.lectio.feature.reader.block.PagedBlock
import app.lectio.feature.reader.components.BlockSummaryScreen
import app.lectio.feature.reader.components.BookPlaceLine
import app.lectio.feature.reader.components.ChapterCard
import app.lectio.feature.reader.components.ChunkPositionLabel
import app.lectio.feature.reader.components.ControlSheet
import app.lectio.feature.reader.components.Countdown
import app.lectio.feature.reader.components.FixationHold
import app.lectio.feature.reader.components.PagedSurface
import app.lectio.feature.reader.components.ReaderGeometry
import app.lectio.feature.reader.components.RsvpSurface
import app.lectio.feature.reader.components.SittingSummaryScreen
import app.lectio.feature.reader.components.readerGeometry
import app.lectio.feature.reader.components.readerTextStyle
import kotlin.math.abs

/**
 * La pantalla de lectura (docs/07 §2): texto sobre fondo y nada más. Sin estado propio salvo lo
 * efímero de la interfaz (marcador atenuado, destello); recibe el estado y devuelve intents.
 *
 * Leyendo de corrido (fase 9) cambia poco y fuera del bloque: antes de cada trozo, el lugar en el libro en
 * vez del trozo, y el título del capítulo si el trozo lo abre; salir es «¿Parar aquí?», y al parar o al
 * acabar el libro, el resumen de la tanda ([SittingSummaryScreen]).
 */
@Composable
fun ReaderScreen(
    state: ReaderUiState,
    onIntent: (ReaderIntent) -> Unit,
    onOpenSettings: () -> Unit,
) {
    when (state) {
        ReaderUiState.Loading -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        is ReaderUiState.Warnings -> WarningsDialog(state, onIntent)
        is ReaderUiState.Reading -> ReadingSurface(state, onIntent, onOpenSettings)
        is ReaderUiState.Finished -> BlockSummaryScreen(state.summary, onIntent)
        is ReaderUiState.SittingEnded -> SittingSummaryScreen(state.summary, onIntent)
        // el paso ya está cerrado y la navegación sustituye al lector: el fondo, sin nada que tocar
        ReaderUiState.StepDone -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        is ReaderUiState.Error -> ErrorScreen(state.reason, onIntent)
    }
}

@Composable
private fun ReadingSurface(
    state: ReaderUiState.Reading,
    onIntent: (ReaderIntent) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val colors = state.theme.colors()
    val haptics = LocalHapticFeedback.current
    val feedback = remember { InteractionFeedback() }
    // lo que esta lectura no atiende (la velocidad en el par, lo congelado en un paso) ni destella ni vibra
    val act: (ReaderIntent) -> Unit = { intent ->
        if (!state.refuses(intent)) {
            feedback.touched()
            if (state.hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onIntent(intent)
        }
    }
    BackHandler { onIntent(ReaderIntent.RequestExit) }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .readerGestures(state, act)
            .readerKeys(state, act),
    ) {
        val density = LocalDensity.current
        val geometry = remember(maxWidth, maxHeight, state.orpEnabled, state.snapshot.horizontalMarginDp) {
            with(density) {
                readerGeometry(
                    maxWidth.toPx(),
                    maxHeight.toPx(),
                    density,
                    state.orpEnabled,
                    state.snapshot.horizontalMarginDp,
                )
            }
        }
        PresentedSurface(state, colors, geometry, feedback, onIntent)
        Readout(state, feedback, colors.onBackground, Modifier.align(Alignment.BottomCenter))
        FeedbackFlash(feedback, colors.onBackground)
        // con un diálogo encima no corre ni la cuenta atrás ni la fijación: al cerrarlo, empiezan de cero
        if (!state.modal) {
            when (state.phase) {
                Phase.COUNTDOWN -> {
                    // solo en la cuenta atrás del principio: después ya es «durante el bloque» (§2.1)
                    if (!state.started) StartLabels(state, colors.onBackground, geometry)
                    Countdown(
                        key = state.runner to state.phase,
                        style = readerTextStyle(state.snapshot),
                        color = colors.onBackground,
                        geometry = geometry,
                        onFinished = { onIntent(ReaderIntent.CountdownFinished) },
                    )
                }
                Phase.FIXATION -> FixationHold(
                    key = state.runner to state.phase,
                    color = colors.onBackground,
                    geometry = geometry,
                    onFinished = { onIntent(ReaderIntent.CountdownFinished) },
                    showDot = state.compiled !is PagedBlock,
                )
                Phase.PAUSED -> PausedLabel(colors.onBackground) { onIntent(ReaderIntent.OpenPanel) }
                Phase.PANEL -> ControlSheet(state, onIntent, onOpenSettings)
                Phase.PRESENTING -> Unit
            }
        }
        if (state.confirmExit) ExitDialog(state.planned, state.continuous, onIntent)
        if (state.showShortcuts) ShortcutsDialog(onIntent)
    }
}

/**
 * Lo que se dice antes de empezar, sobre la cuenta atrás del principio y nunca después (docs/07 §2.1).
 *
 * Trozo a trozo, qué trozo es ([ChunkPositionLabel]), como siempre. Leyendo de corrido (fase 9) el trozo
 * deja de ser la unidad que importa: arriba, dónde va la lectura en el libro —capítulo, página y
 * porcentaje, en la palabra por la que empieza— y, si el trozo abre un capítulo con título, el título en
 * grande encima del ancla ([ChapterCard]), que es la única señal de un capítulo nuevo cuando no hay
 * resumen entre trozos. Se lee una vez al componer la cuenta atrás: el runner no se mueve en ella.
 */
@Composable
private fun BoxScope.StartLabels(
    state: ReaderUiState.Reading,
    color: Color,
    geometry: ReaderGeometry,
) {
    val book = state.book
    if (state.continuous && book != null) {
        BookPlaceLine(book.placeAt(state.runner.currentWord).toLabel(), color, Modifier.align(Alignment.TopStart))
        state.chapterCard?.let { title -> ChapterCard(title, color, geometry, readerTextStyle(state.snapshot)) }
    } else {
        state.chunk?.let { chunk -> ChunkPositionLabel(chunk, color, Modifier.align(Alignment.TopStart)) }
    }
}

/**
 * Estado efímero de la interfaz: cuándo fue la última interacción (para atenuar el marcador a
 * los 4 s, docs/07 §2.1), los segundos que quedan y el destello de 120 ms (§2.5). Se escribe
 * solo cuando cambia algo que se ve, no en cada fotograma.
 */
private class InteractionFeedback {
    var dimmed by mutableStateOf(false)
    var remainingSeconds by mutableIntStateOf(0)
    var flashCount by mutableIntStateOf(0)
    private var lastTouchNanos = 0L
    private var lastFrameNanos = 0L

    fun touched() {
        lastTouchNanos = lastFrameNanos
        dimmed = false
        flashCount++
    }

    fun onFrame(
        frameNanos: Long,
        remainingNanos: Long,
    ) {
        lastFrameNanos = frameNanos
        if (lastTouchNanos == 0L) lastTouchNanos = frameNanos
        if (!dimmed && frameNanos - lastTouchNanos > DIM_AFTER_NANOS) dimmed = true
        val seconds = (remainingNanos / NANOS_PER_SECOND).toInt()
        if (seconds != remainingSeconds) remainingSeconds = seconds
    }

    companion object {
        const val DIM_AFTER_NANOS = 4_000_000_000L
        const val NANOS_PER_SECOND = 1_000_000_000L
    }
}

/**
 * WPM y tiempo que queda, al 30 % tras 4 s sin tocar. No desaparecen: saber a qué velocidad vas es
 * parte del entrenamiento (docs/07 §2.1).
 */
/**
 * La superficie de lo que se presenta: el RSVP y los grupos en el centro de la pantalla, o la página
 * del modo 5 con su zona. Las dos corren con el mismo bucle de fotograma y la misma línea temporal.
 */
@Composable
private fun PresentedSurface(
    state: ReaderUiState.Reading,
    colors: ReaderColors,
    geometry: ReaderGeometry,
    feedback: InteractionFeedback,
    onIntent: (ReaderIntent) -> Unit,
) {
    when (val presented = state.compiled) {
        is CompiledBlock -> RsvpSurface(
            compiled = presented,
            runner = state.runner,
            presenting = state.presenting,
            colors = colors,
            orpEnabled = state.orpEnabled,
            guidesVisible = state.snapshot.centerGuideVisible,
            geometry = geometry,
            onBlockEnded = { onIntent(ReaderIntent.BlockEnded) },
            onFrame = { frame -> feedback.onFrame(frame, state.runner.remainingNanos) },
            showContent = state.phase != Phase.COUNTDOWN && state.phase != Phase.FIXATION,
            marker = state.calibration,
            // docs/07 §2.2: en el modo 4, con guía 2 o más, un punto tenue marca dónde mirar
            fixationPoint = state.snapshot.groupsWords && state.snapshot.guideLevel >= GuideLevel.ZONE.level,
        )
        // en la pausa de 1 s al reanudar la página sigue: la zona es la señal de dónde volver
        is PagedBlock -> PagedSurface(
            block = presented,
            runner = state.runner,
            presenting = state.presenting,
            colors = colors,
            geometry = geometry,
            onBlockEnded = { onIntent(ReaderIntent.BlockEnded) },
            onFrame = { frame -> feedback.onFrame(frame, state.runner.remainingNanos) },
            showContent = state.phase != Phase.COUNTDOWN,
        )
    }
}

@Composable
private fun Readout(
    state: ReaderUiState.Reading,
    feedback: InteractionFeedback,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val seconds = feedback.remainingSeconds
    Row(
        modifier
            .fillMaxWidth()
            .systemBarsPadding()
            .padding(horizontal = state.snapshot.horizontalMarginDp.dp, vertical = 20.dp)
            .alpha(if (feedback.dimmed) DIMMED_ALPHA else 1f),
    ) {
        Text(
            readoutLabel(state),
            color = color,
            style = MaterialTheme.typography.labelLarge,
        )
        Box(Modifier.weight(1f))
        Text(
            "%d:%02d".format(seconds / SECONDS_PER_MINUTE, seconds % SECONDS_PER_MINUTE),
            color = color,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

/**
 * Lo que dice abajo la pantalla de lectura: el WPM y, en el modo 4, las palabras por fijación, como
 * el dibujo de docs/07 §2.2 («380 WPM · 3 palabras/fijación»). Es un tope y no una media: un grupo
 * puede llevar menos si sus palabras son largas, nunca más.
 *
 * En un bloque de un experimento el WPM no se ve (docs/10 §179c) y queda la palanca sola —«3
 * palabras/fijación»—, que no es un WPM sino un control (§179a). Sin palanca no queda nada: la línea
 * sigue enseñando el tiempo que falta, que tampoco lo es.
 */
@Composable
private fun readoutLabel(state: ReaderUiState.Reading): String = when {
    // docs/07 §2.3: «340 WPM · 3 fijaciones/línea»
    state.compiled is PagedBlock -> withWpm(
        state,
        I18nR.string.reader_wpm_per_line,
        R.string.reader_readout_fixations_per_line,
        state.snapshot.fixationsPerLine,
    )
    state.snapshot.groupsWords -> withWpm(
        state,
        I18nR.string.reader_wpm_per_fixation,
        R.string.reader_readout_words_per_fixation,
        state.snapshot.wordsPerFixation,
    )
    else -> wpmLabel(state).orEmpty()
}

/** La palanca [count] con el WPM delante ([both]) o sola ([alone]), según se pueda enseñar la cifra. */
@Composable
private fun withWpm(
    state: ReaderUiState.Reading,
    both: Int,
    alone: Int,
    count: Int,
): String {
    val wpm = wpmLabel(state)
    return if (wpm == null) stringResource(alone, count) else stringResource(both, wpm, count)
}

/**
 * El WPM pedido y, si la renormalización no llega a él (§32c, límite de G2), también el que resulta.
 *
 * **Null en un bloque de un experimento** (docs/10 §179c): es el único sitio donde se decide si la
 * cifra se enseña, y quien la pinta sabe qué poner en su lugar. Fuera de ahí no cambia nada.
 */
@Composable
internal fun wpmLabel(state: ReaderUiState.Reading): String? = when {
    !state.wpmVisible -> null
    state.resultingWpm != state.wpm ->
        stringResource(I18nR.string.reader_wpm_resulting, state.wpm, state.resultingWpm)
    else -> stringResource(I18nR.string.reader_wpm, state.wpm)
}

/** Un borde tenue durante 120 ms tras cada gesto (docs/07 §2.5), por fotogramas. */
@Composable
private fun FeedbackFlash(
    feedback: InteractionFeedback,
    color: Color,
) {
    var visible by remember { mutableStateOf(false) }
    val count = feedback.flashCount
    LaunchedEffect(count) {
        if (count == 0) return@LaunchedEffect
        visible = true
        val start = withFrameNanos { it }
        while (withFrameNanos { it } - start < FLASH_NANOS) Unit
        visible = false
    }
    if (visible) {
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind { drawRect(color.copy(alpha = FLASH_ALPHA), size = size) },
        )
    }
}

/**
 * La pausa: «toca para seguir» y, debajo, el panel (docs/10 §107d). La «d» es la pulsación larga,
 * que sigue, **y** abrir el panel al pausar; se lee como un botón que aparece con la pausa y no
 * como abrirlo solo, porque un panel abierto se cierra con la cuenta atrás de 3·2·1 y §38c deja a
 * propósito un punto de 1 s tras un toque: cada pausa costaría tres segundos.
 */
@Composable
private fun PausedLabel(
    color: Color,
    onOpenPanel: () -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(bottom = 100.dp)) {
            Text(
                stringResource(I18nR.string.reader_paused),
                color = color.copy(alpha = DIMMED_ALPHA),
                style = MaterialTheme.typography.labelLarge,
            )
            TextButton(onClick = onOpenPanel) {
                Text(stringResource(I18nR.string.reader_paused_panel), color = color)
            }
        }
    }
}

/** Gestos de docs/07 §2.5, con zona muerta de 48 dp abajo (docs/10 §98d). */
private fun Modifier.readerGestures(
    state: ReaderUiState.Reading,
    act: (ReaderIntent) -> Unit,
): Modifier = this
    .pointerInput(state.runner) {
        val deadZone = size.height - DEAD_ZONE_DP.dp.toPx()
        detectTapGestures(
            onTap = { if (it.y < deadZone) act(ReaderIntent.TogglePause) },
            onDoubleTap = { if (it.y < deadZone) act(ReaderIntent.RestartBlock) },
            onLongPress = { if (it.y < deadZone) act(ReaderIntent.OpenPanel) },
        )
    }
    .pointerInput(state.runner) {
        val deadZone = size.height - DEAD_ZONE_DP.dp.toPx()
        val threshold = SWIPE_THRESHOLD_DP.dp.toPx()
        val paragraphSwipe = size.width * PARAGRAPH_SWIPE_FRACTION
        var total = Offset.Zero
        var inDeadZone = false
        detectDragGestures(
            onDragStart = { start ->
                total = Offset.Zero
                inDeadZone = start.y >= deadZone
            },
            onDrag = { _, delta -> total += delta },
            onDragEnd = {
                if (!inDeadZone) swipeIntent(total, threshold, paragraphSwipe)?.let(act)
            },
        )
    }

/** Qué gesto es un deslizamiento de [total]: manda el eje que domina; un tirón largo a la izquierda es un párrafo. */
private fun swipeIntent(
    total: Offset,
    threshold: Float,
    paragraphSwipe: Float,
): ReaderIntent? {
    val dx = total.x
    val dy = total.y
    val horizontal = abs(dx) >= abs(dy)
    return when {
        horizontal && dx <= -paragraphSwipe -> ReaderIntent.BackParagraph
        horizontal && dx <= -threshold -> ReaderIntent.BackSentence
        horizontal && dx >= threshold -> ReaderIntent.ForwardSentence
        !horizontal && dy <= -threshold -> ReaderIntent.SpeedUp
        !horizontal && dy >= threshold -> ReaderIntent.SpeedDown
        else -> null
    }
}

/** Atajos de docs/07 §2.6 con `onPreviewKeyEvent`, los de la fase 4 incluidos (G y 1–9). */
@Composable
private fun Modifier.readerKeys(
    state: ReaderUiState.Reading,
    act: (ReaderIntent) -> Unit,
): Modifier {
    val requester = remember { FocusRequester() }
    LaunchedEffect(requester) { requester.requestFocus() }
    val longPress = LocalViewConfiguration.current.longPressTimeoutMillis
    val back = remember(longPress) { BackKeyPress(longPress) }
    return this
        .focusRequester(requester)
        .focusable()
        .onPreviewKeyEvent { event ->
            if (event.key == Key.DirectionLeft) {
                // ← se decide al soltar o al hacerse larga (docs/10 §39d): se queda con las dos mitades
                backKeyIntent(event, back)?.let(act)
                true
            } else {
                event.type == KeyEventType.KeyDown && keyIntent(event, state)?.let(act) != null
            }
        }
}

/** La flecha izquierda, con su pulsación corta y su pulsación larga: [BackKeyPress]. */
private fun backKeyIntent(
    event: KeyEvent,
    back: BackKeyPress,
): ReaderIntent? {
    val native = event.nativeKeyEvent
    return when (event.type) {
        KeyEventType.KeyDown -> back.onDown(native.repeatCount, native.eventTime - native.downTime, native.isLongPress)
        KeyEventType.KeyUp -> back.onUp()
        else -> null
    }
}

/** Por carácter los imprimibles y por código el resto: [ReaderShortcuts]. */
private fun keyIntent(
    event: KeyEvent,
    state: ReaderUiState.Reading,
): ReaderIntent? = ReaderShortcuts.intentFor(
    char = event.utf16CodePoint.toChar(),
    key = event.key,
    fontSizeSp = state.snapshot.fontSizeSp,
    volumeKeysAdjustWpm = state.volumeKeysAdjustWpm,
    guided = state.compiled is PagedBlock,
    program = state.programLevel != null,
)?.takeUnless(state::refuses)

/**
 * Salir sin terminar. En un paso de una sesión con plan, lo que se cierra es la sesión entera.
 *
 * Leyendo de corrido (fase 9) es **parar**, con su propio texto: no se sale del lector sino al resumen de la
 * tanda, la palabra por la que vas queda guardada para «Seguir leyendo», y no hay medida que perder. El
 * texto de salir de siempre diría que la sesión «queda fuera de las estadísticas», que leyendo de corrido
 * no es lo que importa. Un paso nunca va de corrido (`ContinuousReading.applies`), y aun así manda el paso.
 */
@Composable
private fun ExitDialog(
    planned: Boolean,
    continuous: Boolean,
    onIntent: (ReaderIntent) -> Unit,
) {
    val stop = continuous && !planned
    val title = if (stop) R.string.reader_continuous_stop_title else I18nR.string.reader_exit_title
    val body = when {
        planned -> R.string.reader_exit_step_body
        stop -> R.string.reader_continuous_stop_body
        else -> I18nR.string.reader_exit_body
    }
    val confirm = if (stop) R.string.reader_continuous_stop_confirm else I18nR.string.reader_exit_confirm
    AlertDialog(
        onDismissRequest = { onIntent(ReaderIntent.CancelExit) },
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(body)) },
        confirmButton = {
            TextButton(onClick = {
                onIntent(ReaderIntent.ConfirmExit)
            }) { Text(stringResource(confirm)) }
        },
        dismissButton = {
            TextButton(onClick = {
                onIntent(ReaderIntent.CancelExit)
            }) { Text(stringResource(I18nR.string.reader_exit_cancel)) }
        },
    )
}

@Composable
private fun ShortcutsDialog(onIntent: (ReaderIntent) -> Unit) {
    AlertDialog(
        onDismissRequest = { onIntent(ReaderIntent.ToggleShortcuts) },
        title = { Text(stringResource(I18nR.string.reader_shortcuts_title)) },
        text = { Text(stringResource(I18nR.string.reader_shortcuts_body)) },
        confirmButton = {
            TextButton(onClick = {
                onIntent(ReaderIntent.ToggleShortcuts)
            }) { Text(stringResource(I18nR.string.common_close)) }
        },
    )
}

/**
 * Avisos previos: ahorro de batería (docs/10 §106d), animaciones desactivadas (docs/02 §2.3) y un lector de
 * pantalla que explora al tacto, que durante la presentación no puede decir las palabras (docs/07 §10). Uno
 * por párrafo, en ese orden; el del lector de pantalla describe la incompatibilidad y nada más.
 */
@Composable
private fun WarningsDialog(
    state: ReaderUiState.Warnings,
    onIntent: (ReaderIntent) -> Unit,
) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
    AlertDialog(
        onDismissRequest = { onIntent(ReaderIntent.DismissWarnings) },
        title = { Text(stringResource(I18nR.string.reader_warning_title)) },
        text = {
            Text(
                listOfNotNull(
                    when {
                        !state.powerSaveActive -> null
                        // la calibración no deja sesión que marcar: dice qué hacer, no cómo cuenta
                        state.calibration -> stringResource(I18nR.string.reader_calibration_warning_power_save)
                        else -> stringResource(I18nR.string.reader_warning_power_save)
                    },
                    if (state.animationsDisabled) stringResource(I18nR.string.reader_warning_animations) else null,
                    if (state.screenReaderActive) {
                        stringResource(I18nR.string.reader_warning_screen_reader)
                    } else {
                        null
                    },
                ).joinToString("\n\n"),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                onIntent(ReaderIntent.DismissWarnings)
            }) { Text(stringResource(I18nR.string.reader_warning_ok)) }
        },
    )
}

@Composable
private fun ErrorScreen(
    reason: ErrorReason,
    onIntent: (ReaderIntent) -> Unit,
) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(reason.messageRes()))
        TextButton(onClick = { onIntent(ReaderIntent.Leave) }, modifier = Modifier.align(Alignment.BottomCenter)) {
            Text(stringResource(I18nR.string.common_back))
        }
    }
}

/**
 * La frase de cada [ErrorReason], que dice lo que pasó y nunca el mensaje de una excepción. La comparten
 * el lector y el modo 1, para que el mismo fallo se diga igual en las dos pantallas.
 */
internal fun ErrorReason.messageRes(): Int = when (this) {
    ErrorReason.TEXT_NOT_FOUND -> I18nR.string.reader_error_not_found
    ErrorReason.EMPTY_TEXT -> I18nR.string.reader_error_empty
    ErrorReason.STEP_UNAVAILABLE -> R.string.reader_error_step_unavailable
    ErrorReason.BODY_MISSING -> R.string.reader_error_body_missing
    ErrorReason.SAVE_FAILED -> R.string.reader_error_save_failed
}

private const val DIMMED_ALPHA = 0.3f
private const val FLASH_ALPHA = 0.08f
private const val FLASH_NANOS = 120_000_000L
private const val DEAD_ZONE_DP = 48
private const val SWIPE_THRESHOLD_DP = 48
private const val PARAGRAPH_SWIPE_FRACTION = 0.4f
private const val SECONDS_PER_MINUTE = 60
