package app.lectio.feature.profile.session

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lectio.core.model.BlockKind
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.ui.text.drillTypeLabel
import app.lectio.feature.profile.R

/**
 * El anfitrión de una sesión con plan (docs/fase-6-diseno.md §4), sin estado: el paso que toca
 * —«3 de 11 · Campo visual · unos 3 min»— con lo que hay que saber antes de empezarlo, «Empezar», «Saltar»
 * en el calentamiento y «Salir», que pregunta. Rueda entera: con la letra grande no se corta nada (docs/07
 * §10). El único WPM que puede salir es el que fija el plan a una lectura, que es una consigna (docs/10
 * §179a).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrainingSessionScreen(
    state: TrainingSessionUiState,
    onIntent: (TrainingSessionIntent) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(titleOf((state as? TrainingSessionUiState.Ready)?.planKind)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            when (state) {
                TrainingSessionUiState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                is TrainingSessionUiState.Ready -> ReadyBody(state, onIntent)
                TrainingSessionUiState.Finishing -> Column(
                    Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    CircularProgressIndicator()
                    Text(
                        stringResource(R.string.training_session_finishing),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                TrainingSessionUiState.Closed -> Message(R.string.training_session_closed, onIntent, retry = false)
                TrainingSessionUiState.Failed -> Message(R.string.training_session_error, onIntent, retry = true)
            }
        }
    }
}

@Composable
private fun ReadyBody(
    state: TrainingSessionUiState.Ready,
    onIntent: (TrainingSessionIntent) -> Unit,
) {
    val step = state.step
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(header(step), style = MaterialTheme.typography.labelLarge)
            LinearProgressIndicator(
                progress = { step.index.toFloat() / step.total },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.heightIn(min = 4.dp))
            Text(
                label(step),
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.semantics { heading() },
            )
            step.textTitle?.let {
                Text(stringResource(R.string.training_session_text, it), style = MaterialTheme.typography.titleMedium)
            }
            description(step).forEach { line ->
                Text(line, style = MaterialTheme.typography.bodyLarge)
            }
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { onIntent(TrainingSessionIntent.Start) },
                enabled = !state.busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = TOUCH_TARGET_DP.dp),
            ) {
                Text(stringResource(R.string.training_session_start))
            }
            if (step.skippable) {
                OutlinedButton(
                    onClick = { onIntent(TrainingSessionIntent.Skip) },
                    enabled = !state.busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = TOUCH_TARGET_DP.dp),
                ) {
                    Text(stringResource(R.string.training_session_skip))
                }
            }
            TextButton(
                onClick = { onIntent(TrainingSessionIntent.RequestExit) },
                enabled = !state.busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = TOUCH_TARGET_DP.dp),
            ) {
                Text(stringResource(R.string.training_session_exit))
            }
        }
    }
    if (state.confirmingExit) ExitDialog(onIntent)
}

/** Salir cierra la sesión como incompleta: se pregunta antes, y se dice que lo hecho se queda. */
@Composable
private fun ExitDialog(onIntent: (TrainingSessionIntent) -> Unit) {
    AlertDialog(
        onDismissRequest = { onIntent(TrainingSessionIntent.CancelExit) },
        title = { Text(stringResource(R.string.training_session_exit_title)) },
        text = { Text(stringResource(R.string.training_session_exit_body)) },
        confirmButton = {
            TextButton(onClick = { onIntent(TrainingSessionIntent.ConfirmExit) }) {
                Text(stringResource(R.string.training_session_exit_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = { onIntent(TrainingSessionIntent.CancelExit) }) {
                Text(stringResource(R.string.training_session_exit_cancel))
            }
        },
    )
}

/** La sesión cerrada o el fallo: se dice, con la salida al inicio y, en el fallo, reintentar. */
@Composable
private fun Message(
    @StringRes text: Int,
    onIntent: (TrainingSessionIntent) -> Unit,
    retry: Boolean,
) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(text), style = MaterialTheme.typography.bodyLarge)
        Box(Modifier.weight(1f))
        if (retry) {
            Button(onClick = { onIntent(TrainingSessionIntent.Retry) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.training_session_retry))
            }
        }
        OutlinedButton(onClick = { onIntent(TrainingSessionIntent.GoHome) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.training_session_home))
        }
    }
}

@StringRes
private fun titleOf(kind: SessionPlanKind?): Int = when (kind) {
    SessionPlanKind.SHORT -> R.string.training_session_title_short
    SessionPlanKind.BASELINE -> R.string.training_session_title_baseline
    SessionPlanKind.FULL, SessionPlanKind.READING, null -> R.string.training_session_title_full
}

/** «3 de 11 · Campo visual · unos 3 min»; sin minutos en el plan, sin la última parte. */
@Composable
private fun header(step: StepCard): String {
    val minutes = step.plannedMinutes
    return when {
        minutes == null -> stringResource(
            R.string.training_session_header_untimed,
            step.index + 1,
            step.total,
            label(step),
        )
        minutes < 1 -> stringResource(
            R.string.training_session_header,
            step.index + 1,
            step.total,
            label(step),
            stringResource(R.string.training_session_under_a_minute),
        )
        else -> stringResource(
            R.string.training_session_header,
            step.index + 1,
            step.total,
            label(step),
            pluralStringResource(R.plurals.training_session_minutes, minutes, minutes),
        )
    }
}

/** El nombre del paso: el ejercicio por su nombre; lo demás, por lo que es en docs/07 §7.1–7.2. */
@Composable
private fun label(step: StepCard): String {
    step.drillType?.let { return stringResource(drillTypeLabel(it)) }
    return stringResource(
        when (step.kind) {
            BlockKind.WARMUP -> R.string.training_session_step_warmup
            BlockKind.FIXATION -> R.string.training_session_step_fixation
            BlockKind.RSVP -> R.string.training_session_step_rsvp
            BlockKind.RSVP_ORP -> R.string.training_session_step_rsvp_orp
            BlockKind.CHUNKED -> R.string.training_session_step_chunked
            BlockKind.REAL_TEXT ->
                if (step.forLevel) R.string.training_session_step_level else R.string.training_session_step_reading
            BlockKind.COLUMNS -> R.string.training_session_step_columns
            BlockKind.TEST -> if (step.retention) {
                R.string.training_session_step_retention
            } else {
                R.string.training_session_step_questions
            }
            BlockKind.VISUAL_FIELD, BlockKind.DRILL -> R.string.training_session_step_drill
        },
    )
}

/** Qué se hace en el paso y lo que conviene saber antes, en frases cortas. */
@Composable
private fun description(step: StepCard): List<String> = buildList {
    when (step.kind) {
        BlockKind.WARMUP -> add(stringResource(R.string.training_session_warmup_desc))
        BlockKind.FIXATION -> add(stringResource(R.string.training_session_fixation_desc))
        BlockKind.VISUAL_FIELD, BlockKind.DRILL -> add(stringResource(R.string.training_session_drill_desc))
        BlockKind.RSVP -> add(stringResource(R.string.training_session_rsvp_desc))
        BlockKind.RSVP_ORP -> add(stringResource(R.string.training_session_rsvp_orp_desc))
        BlockKind.CHUNKED -> add(stringResource(R.string.training_session_chunked_desc))
        BlockKind.REAL_TEXT -> if (step.forLevel) add(stringResource(R.string.training_session_level_desc))
        BlockKind.COLUMNS -> add(stringResource(R.string.training_session_columns_desc))
        BlockKind.TEST -> questionsLine(step)?.let { add(it) }
    }
    step.targetWpm?.let { wpm ->
        val res = if (step.paired) R.string.training_session_pair_wpm else R.string.training_session_target_wpm
        add(stringResource(res, wpm))
    }
}

/**
 * «Preguntas sobre la lectura del paso 4», o la retención de esa lectura. Sin decir cuántas: el plan dice las
 * que puntúan, pero el cuestionario enseña también la trampa si le toca, que no se sabe hasta prepararlas, y
 * anunciar tres para enseñar cuatro delataría que una es distinta (docs/06 §3.1).
 */
@Composable
private fun questionsLine(step: StepCard): String? {
    val about = step.aboutIndex ?: return null
    val res = if (step.retention) R.string.training_session_retention_desc else R.string.training_session_questions_desc
    return stringResource(res, about + 1)
}

private const val TOUCH_TARGET_DP = 48
