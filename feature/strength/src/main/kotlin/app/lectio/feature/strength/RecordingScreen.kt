package app.lectio.feature.strength

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.lectio.core.designsystem.theme.LectioReaderTheme
import app.lectio.domain.strength.CaptureFailure
import app.lectio.domain.strength.LiveLinkState
import kotlinx.coroutines.launch

/**
 * La pantalla de grabación, sin estado (fase 12, G807 y G817; maquetas «Grabando sin PC», «En serie, B», «Entre
 * series, A» y «La duda»), **en oscuro** con el tema del lector: se mira desde el rack, a un par de metros, y una
 * pantalla clara deslumbra y gasta más.
 *
 * Arriba, que se graba y cómo va el enlace con el PC; abajo, «Mantén pulsado para parar»; y en medio, lo que cuenta el
 * PC en vivo ([LivePanel]):
 *
 * - **Sin recuento**, el tiempo grabado en grande, y por qué no hay recuento: sin PC, o con un PC que todavía no ha
 *   mandado ningún análisis.
 * - **En serie**, el recuento enorme —en curso, no un resultado (G783)—, con el ejercicio y la carga provisionales y de
 *   dónde sale la carga; el tiempo pasa a la cabecera.
 * - **En el descanso**, la serie cerrada arriba, con su origen y «sin confirmar» en lo dudoso, y el descanso corriendo
 *   debajo, con la pausa congelada que la cerró; o, si hay una duda de esa serie, la duda, con el descanso en la
 *   cabecera.
 *
 * Las cifras grandes caben a lo ancho y en su parte de la pantalla ([HERO_FRACTION]), sea cual sea la letra del
 * sistema: ya son enormes, y Android agranda menos lo que ya es grande. Lo que no quepa se desplaza.
 *
 * Parar pide **mantener pulsado** [HOLD_TO_STOP_MILLIS] 🟦: un toque suelto no para una sesión de 45 minutos. El botón
 * se llena mientras se mantiene, y soltar antes lo vacía. Con TalkBack, la acción de mantener pulsado del lector de
 * pantalla lo para igual (`onLongClick` en la semántica).
 */
@Composable
fun RecordingScreen(
    state: RecordingUiState,
    onIntent: (RecordingIntent) -> Unit,
) {
    LectioReaderTheme {
        Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                // La parte de la pantalla de cada cifra grande: una fracción del alto, se agrande o no la letra.
                val screen = maxHeight
                // Repartido a lo alto cuando cabe y con desplazamiento cuando no, que con la letra grande puede pasar.
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = maxHeight)
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Header(state)
                    when (val panel = state.panel) {
                        is LivePanel.InSet -> InSetBody(panel, screen * HERO_FRACTION)
                        is LivePanel.Rest -> {
                            val question = panel.question
                            if (question == null) {
                                RestBody(panel, screen)
                            } else {
                                QuestionBody(question, state, onIntent)
                            }
                        }
                        else -> ClockBody(state)
                    }
                    Bottom(state, onIntent)
                }
            }
        }
    }
}

/**
 * «Grabando» con su punto, o «Parando»; con el tiempo al lado cuando lo grande es el recuento o el descanso, y el
 * descanso a la derecha mientras se pregunta. Debajo, cómo va el enlace.
 */
@Composable
private fun Header(state: RecordingUiState) {
    val panel = state.panel
    val clockAside = panel is LivePanel.InSet || panel is LivePanel.Rest
    val asking = (panel as? LivePanel.Rest)?.takeIf { it.question != null }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!state.stopping) {
                Box(
                    Modifier
                        .size(RECORDING_DOT_DP.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                )
                Spacer(Modifier.width(12.dp))
            }
            Text(
                when {
                    state.stopping -> stringResource(R.string.strength_stopping)
                    clockAside -> stringResource(R.string.strength_recording_at, elapsedClock(state.elapsedMicros))
                    else -> stringResource(R.string.strength_recording)
                },
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            asking?.let {
                Text(
                    elapsedClock(it.restMicros),
                    style = heroStyle().copy(fontSize = 64.sp, color = MaterialTheme.colorScheme.primary),
                )
            }
        }
        Text(
            stringResource(linkText(state.link)),
            style = MaterialTheme.typography.bodyLarge,
            color = secondary(),
        )
    }
}

/** Sin recuento, o esperando la primera serie: el tiempo grabado, tan grande como quepa, y lo que pasa con el PC. */
@Composable
private fun ClockBody(state: RecordingUiState) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        val clockColor = MaterialTheme.colorScheme.onBackground
        BasicText(
            text = elapsedClock(state.elapsedMicros),
            style = MaterialTheme.typography.displayLarge.copy(
                fontFeatureSettings = "tnum",
                textAlign = TextAlign.Center,
            ),
            color = { clockColor },
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = CLOCK_MIN_SP.sp, maxFontSize = CLOCK_MAX_SP.sp),
            modifier = Modifier.fillMaxWidth(),
        )
        when (val panel = state.panel) {
            is LivePanel.NoCount -> NoCountText(panel, state.link)
            LivePanel.Waiting -> Centered(stringResource(R.string.strength_live_waiting), LEAD_SP)
            else -> Unit
        }
        Notes(state)
    }
}

/**
 * Por qué no hay recuento: con el PC enlazado, que todavía no cuenta; sin él, que se graba igual y que, si vuelve, el
 * recuento sigue (la sesión en vivo lo reintenta; tras quedarse el PC sin espacio, ya no).
 */
@Composable
private fun NoCountText(
    panel: LivePanel.NoCount,
    link: LiveLinkState,
) {
    if (panel.pcConnected) {
        Centered(stringResource(R.string.strength_live_not_counting), LEAD_SP)
    } else {
        Centered(stringResource(R.string.strength_live_no_pc), LEAD_SP)
        if (link != LiveLinkState.PC_STORAGE_FULL) {
            Centered(stringResource(R.string.strength_live_no_pc_comeback), NOTE_SP, secondary())
        }
    }
}

/** En serie (maqueta «En serie, B»): el ejercicio arriba, el recuento enorme en medio y la carga abajo. */
@Composable
private fun InSetBody(
    panel: LivePanel.InSet,
    heroHeight: Dp,
) {
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val name = panel.exercise.exercise?.let { exerciseName(it) }
            ?: stringResource(R.string.strength_exercise_unknown).capitalized()
        Centered(name, EXERCISE_SP, weight = FontWeight.Bold)
        val line = if (panel.exercise.unconfirmed && panel.exercise.exercise != null) {
            stringResource(R.string.strength_set_exercise_to_confirm, panel.number)
        } else {
            stringResource(R.string.strength_set_number, panel.number)
        }
        Centered(line, SET_LINE_SP, secondary())
    }
    Hero(panel.reps.toString(), heroHeight, IN_SET_REPS_SP)
    LoadBlock(panel.load, bigSp = IN_SET_LOAD_SP, lineSp = LEAD_SP)
}

/**
 * Entre series (maqueta «Entre series, A»): la serie cerrada arriba —ejercicio, reps, completas si se midieron, y la
 * carga con su origen— y el descanso corriendo debajo, con la pausa congelada que cerró la serie.
 */
@Composable
private fun RestBody(
    panel: LivePanel.Rest,
    screen: Dp,
) {
    val set = panel.set
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Centered(
            stringResource(R.string.strength_set_label, set.number, exerciseLabel(set.exercise)),
            REST_LABEL_SP,
            secondary(),
        )
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Hero(
                set.reps.toString(),
                screen * REST_REPS_FRACTION,
                REST_REPS_SP,
                modifier = Modifier.alignByBaseline(),
                fill = false,
            )
            Text(
                stringResource(R.string.strength_reps),
                style = liveText(REPS_WORD_SP, FontWeight.Bold),
                color = secondary(),
                modifier = Modifier.alignByBaseline(),
            )
        }
        if (set.repsUnconfirmed) Centered(stringResource(R.string.strength_reps_unconfirmed), LEAD_SP, secondary())
        set.fullRange?.let {
            Centered(
                pluralStringResource(R.plurals.strength_full_range, it, it),
                FULL_RANGE_SP,
                secondary(),
                FontWeight.Bold,
            )
        }
        LoadBlock(set.load, bigSp = REST_LOAD_SP, lineSp = REST_LOAD_LINE_SP)
    }
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        HorizontalDivider(Modifier.padding(bottom = 24.dp), thickness = 2.dp, color = secondary().copy(alpha = 0.3f))
        val accent = MaterialTheme.colorScheme.primary
        Text(
            stringResource(R.string.strength_rest).uppercase(screenLocale()),
            style = liveText(REST_TITLE_SP, FontWeight.Bold).copy(letterSpacing = 0.12.em),
            color = accent,
        )
        Hero(elapsedClock(panel.restMicros), screen * REST_CLOCK_FRACTION, REST_CLOCK_SP, color = accent)
        Centered(
            stringResource(R.string.strength_rest_closed_after, secondsText(panel.pauseMillis)),
            NOTE_SP,
            secondary(),
        )
    }
}

/**
 * Una pregunta sobre la serie del descanso: la duda, con cuándo se vuelve a preguntar y cuál es; o la corrección. Sus
 * botones no responden parando ni mientras se guarda una respuesta (L6-1).
 */
@Composable
private fun QuestionBody(
    question: Question,
    state: RecordingUiState,
    onIntent: (RecordingIntent) -> Unit,
) {
    QuestionPanel(
        question = question,
        enabled = !state.stopping && !state.saving,
        failed = state.answerFailed,
        onIntent = { onIntent(RecordingIntent.Ask(it)) },
        modifier = Modifier.padding(top = 24.dp),
    )
    if (question is Question.Doubt) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.strength_question_unanswered),
                style = liveText(24),
                color = secondary(),
            )
            question.ordinal?.let {
                Text(
                    stringResource(R.string.strength_question_ordinal, it, question.maxRestDoubts),
                    style = liveText(NOTE_SP),
                    color = secondary().copy(alpha = TERTIARY_ALPHA),
                )
            }
        }
    }
}

/**
 * La carga: la cifra grande con su origen debajo —«leído en los discos antes de empezar», «carga por confirmar», o la
 * arrastrada de la serie de barra anterior (capa C2a), «los mismos discos que antes»— o, sin cifra, una línea que lo
 * dice —«carga sin medir», «con tu peso, 72,5 kg»—. Mientras se graba, la vista en vivo no trae las demás series, así
 * que una arrastrada no dice de qué número viene.
 */
@Composable
private fun LoadBlock(
    load: LoadView,
    bigSp: Int,
    lineSp: Int,
) {
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val kg = loadKg(load)
        if (kg != null) {
            // la que está por confirmar, en el color de lo secundario: no es una cifra segura
            val color = if (load is LoadView.ToConfirm) secondary() else MaterialTheme.colorScheme.onBackground
            Centered(kgText(kg), bigSp, color, FontWeight.Bold)
            loadOrigin(load)?.let { Centered(it, NOTE_SP, secondary()) }
        } else {
            Centered(loadLine(load).capitalized(), lineSp, secondary())
        }
    }
}

/**
 * Lo de abajo: en serie y en el descanso, lo que pasa con el enlace y la cámara; lo que dice atrás, si se tocó; y la
 * fila de los botones: «Corregir esta serie» en el descanso sin pregunta, y el de parar.
 *
 * **El botón de parar es uno solo y no se mueve** (L6-4): está siempre en el mismo sitio del árbol y de la pantalla, la
 * mitad derecha de la fila, haya o no «Corregir esta serie» en la izquierda. El panel cambia solo —la serie se cierra
 * tras su pausa, una rep abre la siguiente, se contesta la última duda del descanso—, y puede hacerlo mientras se
 * mantiene pulsado: en otra rama del árbol Compose lo descartaría con su espera a medias, y más ancho o más estrecho el
 * dedo podría quedar fuera de él. En los dos casos, al soltar no se habría parado nada y la grabación seguiría.
 */
@Composable
private fun Bottom(
    state: RecordingUiState,
    onIntent: (RecordingIntent) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val panel = state.panel
        if (panel is LivePanel.InSet || panel is LivePanel.Rest) Notes(state)
        if (state.backHint && !state.stopping) {
            Centered(stringResource(R.string.strength_back_hint), NOTE_SP)
        }
        val correctable = panel is LivePanel.Rest && panel.question == null
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            // la mitad izquierda está siempre, con «Corregir esta serie» o vacía: es lo que deja quieto el de parar
            Box(Modifier.weight(1f)) {
                if (correctable) {
                    OutlinedButton(
                        onClick = { onIntent(RecordingIntent.CorrectSet) },
                        enabled = !state.stopping,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = HOLD_HEIGHT_DP.dp),
                    ) { Text(stringResource(R.string.strength_correct_set), style = buttonStyle()) }
                }
            }
            HoldToStopButton(
                enabled = !state.stopping,
                onStop = { onIntent(RecordingIntent.Stop) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * Lo que pasa mientras: el enlace cortado —sin él no llega nada que contar—, otro análisis del PC, los cortes del
 * directo y el fallo de la cámara, si lo hubo.
 */
@Composable
private fun Notes(state: RecordingUiState) {
    val panel = state.panel
    val counting = panel is LivePanel.Waiting || panel is LivePanel.InSet || panel is LivePanel.Rest
    if (counting && state.link != LiveLinkState.SENDING) {
        val text = if (state.link == LiveLinkState.PC_STORAGE_FULL) {
            R.string.strength_live_link_down_final
        } else {
            R.string.strength_live_link_down
        }
        Centered(stringResource(text), NOTE_SP, secondary())
    }
    if (state.detectorChanged) Centered(stringResource(R.string.strength_live_detector_changed), NOTE_SP, secondary())
    if (state.liveGapCount > 0) {
        Centered(
            pluralStringResource(R.plurals.strength_link_gaps, state.liveGapCount, state.liveGapCount),
            NOTE_SP,
            secondary(),
        )
    }
    state.failure?.let {
        Centered(stringResource(failureText(it)), LEAD_SP, MaterialTheme.colorScheme.error)
    }
}

/**
 * Una cifra grande —el recuento, las reps de la serie, el descanso—: tan grande como quepa a lo ancho y en [height],
 * hasta [maxSp].
 */
@Composable
private fun Hero(
    text: String,
    height: Dp,
    maxSp: Int,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onBackground,
    fill: Boolean = true,
) {
    BasicText(
        text = text,
        style = heroStyle(),
        color = { color },
        maxLines = 1,
        softWrap = false,
        autoSize = TextAutoSize.StepBased(minFontSize = HERO_MIN_SP.sp, maxFontSize = maxSp.sp, stepSize = 4.sp),
        modifier = modifier
            .then(if (fill) Modifier.fillMaxWidth() else Modifier)
            .heightIn(max = height),
    )
}

/** Un texto centrado de [sp], para las líneas de la sesión en vivo. */
@Composable
private fun Centered(
    text: String,
    sp: Int,
    color: Color = MaterialTheme.colorScheme.onBackground,
    weight: FontWeight = FontWeight.Normal,
) {
    Text(
        text,
        style = liveText(sp, weight),
        color = color,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** El estilo de las líneas de la sesión en vivo: la letra de la app, al tamaño de la maqueta. */
@Composable
private fun liveText(
    sp: Int,
    weight: FontWeight = FontWeight.Normal,
): TextStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = sp.sp, lineHeight = 1.3.em, fontWeight = weight)

/**
 * «Mantén pulsado para parar»: se llena en [HOLD_TO_STOP_MILLIS] y, lleno, para. La espera corre en el reloj de
 * fotogramas de Compose (`Animatable`), no en un temporizador propio. Soltar antes lo vacía y no hace nada.
 */
@Composable
private fun HoldToStopButton(
    enabled: Boolean,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val stop by rememberUpdatedState(onStop)
    val label = stringResource(R.string.strength_hold_to_stop)
    val action = stringResource(R.string.strength_stop_action)
    val outline = MaterialTheme.colorScheme.onBackground.copy(alpha = if (enabled) OUTLINE_ALPHA else DISABLED_ALPHA)
    val fill = MaterialTheme.colorScheme.primary.copy(alpha = FILL_ALPHA)
    val shape = RoundedCornerShape(percent = 50)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .heightIn(min = HOLD_HEIGHT_DP.dp)
            .clip(shape)
            .drawBehind { drawRect(fill, size = size.copy(width = size.width * progress.value)) }
            .border(2.dp, outline, shape)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                if (enabled) {
                    onLongClick(label = action) {
                        stop()
                        true
                    }
                } else {
                    disabled()
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        val holding = scope.launch {
                            progress.animateTo(1f, tween(HOLD_TO_STOP_MILLIS, easing = LinearEasing))
                            stop()
                        }
                        tryAwaitRelease()
                        if (holding.isActive) {
                            holding.cancel()
                            scope.launch { progress.animateTo(0f, tween(RELEASE_MILLIS)) }
                        }
                    },
                )
            }
            .padding(horizontal = 24.dp, vertical = 12.dp),
    ) {
        Text(label, style = buttonStyle(), textAlign = TextAlign.Center)
    }
}

private fun linkText(link: LiveLinkState): Int = when (link) {
    LiveLinkState.OFFLINE -> R.string.strength_link_offline
    LiveLinkState.SENDING -> R.string.strength_link_sending
    LiveLinkState.DROPPING -> R.string.strength_link_dropping
    LiveLinkState.PC_STORAGE_FULL -> R.string.strength_link_storage_full
}

private fun failureText(failure: CaptureFailure): Int = when (failure) {
    CaptureFailure.Camera -> R.string.strength_failure_camera
    CaptureFailure.Storage -> R.string.strength_failure_storage
}

/** Lo que hay que mantener pulsado para parar 🟦 (contrato §6.1): un segundo. */
internal const val HOLD_TO_STOP_MILLIS = 1_000

/** Lo que tarda en vaciarse al soltar antes de tiempo: lo bastante para que se vea que no paró. */
private const val RELEASE_MILLIS = 150

private const val HOLD_HEIGHT_DP = 72
private const val RECORDING_DOT_DP = 16

/** El reloj, tan grande como quepa a lo ancho entre estos dos tamaños. */
private const val CLOCK_MIN_SP = 48
private const val CLOCK_MAX_SP = 200

/**
 * La parte de la pantalla de cada cifra grande 🟦, medida sobre las maquetas de 1440 de alto: el recuento en serie,
 * 520 de alto; en el descanso, las reps de la serie, 240, y el descanso, 300.
 */
private const val HERO_FRACTION = 0.42f
private const val REST_REPS_FRACTION = 0.19f
private const val REST_CLOCK_FRACTION = 0.23f

/** Los tamaños de las maquetas, en sp: con la letra del sistema crecen, y las cifras grandes caben en su parte. */
private const val HERO_MIN_SP = 40
private const val IN_SET_REPS_SP = 520
private const val IN_SET_LOAD_SP = 96
private const val EXERCISE_SP = 64
private const val SET_LINE_SP = 30
private const val REST_LABEL_SP = 40
private const val REST_REPS_SP = 240
private const val REPS_WORD_SP = 64
private const val FULL_RANGE_SP = 52
private const val REST_LOAD_SP = 52
private const val REST_LOAD_LINE_SP = 36
private const val REST_TITLE_SP = 30
private const val REST_CLOCK_SP = 300
private const val LEAD_SP = 34
private const val NOTE_SP = 22

private const val TERTIARY_ALPHA = 0.8f
private const val OUTLINE_ALPHA = 0.6f
private const val DISABLED_ALPHA = 0.3f
private const val FILL_ALPHA = 0.35f
