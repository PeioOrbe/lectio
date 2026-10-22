package app.lectio.feature.comprehension

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lectio.core.model.DelayBucket
import app.lectio.core.ui.layout.contentSideMargin
import app.lectio.domain.ProbeUnmeasuredReason
import app.lectio.domain.ProbeUnusableReason
import app.lectio.domain.RetentionCurvePoint
import app.lectio.feature.comprehension.components.ConfidenceRow
import app.lectio.feature.comprehension.components.QuestionCard
import app.lectio.feature.comprehension.components.ReviewList
import app.lectio.feature.comprehension.components.TallyCard
import java.time.Duration

/**
 * La pantalla de una sonda de retención diferida (docs/06 §7). Sin estado: recibe el
 * [RetentionProbeUiState] y devuelve intenciones, así que se puede previsualizar y capturar sin inyección.
 *
 * Lo que la pantalla dice siempre, porque es lo que hace que una sonda signifique algo: **de qué texto es
 * y cuánto ha pasado** desde que se leyó. Lo que no dice nunca: ningún WPM —no se acaba de leer nada, y la
 * velocidad de aquella lectura salió con su comprensión inmediata— y ningún porcentaje de comprensión: una
 * sonda trae tres o cuatro ítems y no llega al suelo de cuatro que un porcentaje necesita (G51), así que se
 * enseña en recuento, como la retención de un paso.
 *
 * Y lo que **no promete**: que esto valga como la prueba del día de la lectura. Son medidas distintas, en
 * momentos distintos; esta se guarda en su propia fila y no reescribe la de la sesión (G311).
 */
@Composable
fun RetentionProbeScreen(
    state: RetentionProbeUiState,
    onIntent: (ComprehensionIntent) -> Unit,
    onDone: () -> Unit,
) {
    Scaffold { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = contentSideMargin(24.dp), vertical = 16.dp),
        ) {
            when (state) {
                RetentionProbeUiState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                is RetentionProbeUiState.Answering -> AnsweringBody(state, onIntent)
                is RetentionProbeUiState.Reviewed -> ReviewedBody(state, onDone)
                is RetentionProbeUiState.Unmeasured -> UnmeasuredBody(state, onDone)
                is RetentionProbeUiState.AlreadyAnswered -> AlreadyAnsweredBody(state, onDone)
                is RetentionProbeUiState.Unusable -> UnusableBody(state.reason, onDone)
                is RetentionProbeUiState.Failed -> FailedBody(state.failure, onDone)
            }
        }
    }
}

/**
 * La cabecera: la ventana que se pidió, de qué texto es y cuánto ha pasado.
 *
 * **La frase del retraso la decide el tipo del retraso** ([ProbeDelay]) y no un parámetro de aquí. Antes era
 * un booleano `answering`, y el estado «sin medir» —que no está respondido— pasaba `false`: la cabecera
 * pintaba «Comprensión no medida» y «Respondida hace 7 días» a la vez (docs/00 P1). Con el tipo, decir
 * «respondida» de una sonda sin responder no compila.
 */
@Composable
private fun ProbeHeader(context: ProbeContext) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.retention_probe_window, stringResource(bucketLabel(context.bucket))),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        context.textTitle?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
        Text(delayLine(context.delay), style = MaterialTheme.typography.bodyMedium)
        if (context.late) {
            Text(
                stringResource(R.string.retention_probe_late),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Qué mide una sonda y qué no toca. **Solo donde hay medida**: en «sin medir» y en «ya la respondiste» no
 * se dice «mide lo que te queda», porque ahí no se está midiendo nada y decirlo sería afirmar de más
 * (docs/00 P1).
 */
@Composable
private fun ProbeNote() {
    Text(
        stringResource(R.string.retention_probe_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * «Han pasado 1 día desde que terminaste de leerlo» mientras la cuenta corre, o «Respondida 1 día después de
 * leerlo» cuando ya está fechada. Sin retraso derivable se dice eso mismo y no un cero (docs/00 P1): un cero
 * pondría una sonda de siete días en el origen de la curva, que es el error concreto que docs/07 §8.2 manda
 * evitar.
 *
 * El `when` sobre el sellado es lo que hace imposible el defecto que tenía: una rama por caso, y ningún
 * llamador que pueda elegir la frase que no es.
 */
@Composable
private fun delayLine(delay: ProbeDelay?): String {
    // Una propiedad pública de otro fichero no admite smart cast: el retraso va a un local antes del `when`.
    val amount = delay ?: return stringResource(R.string.retention_probe_delay_unknown)
    val line = when (amount) {
        is ProbeDelay.SoFar -> R.string.retention_probe_delay_so_far
        is ProbeDelay.WhenAnswered -> R.string.retention_probe_delay_answered
    }
    return stringResource(line, delayAmount(amount.elapsed))
}

/** El retraso ya decidido ([delayAmountOf]), resuelto con el idioma del sistema. */
@Composable
private fun delayAmount(delay: Duration): String = when (val amount = delayAmountOf(delay)) {
    is DelayAmount.Fixed -> stringResource(amount.res)
    is DelayAmount.Plural -> pluralStringResource(amount.res, amount.quantity, amount.quantity)
}

/**
 * El nombre de cada ventana (docs/06 §7). Las cuatro, aunque por aquí solo pasen las dos diferidas: el enum
 * se guarda y es exhaustivo, y una fila con una ventana que no es una cita se dice con su nombre en vez de
 * con un hueco.
 */
@StringRes
private fun bucketLabel(bucket: DelayBucket): Int = when (bucket) {
    DelayBucket.IMMEDIATE -> R.string.retention_probe_window_immediate
    DelayBucket.MIN_10 -> R.string.retention_probe_window_min_10
    DelayBucket.HOURS_24 -> R.string.retention_probe_window_hours_24
    DelayBucket.DAYS_7 -> R.string.retention_probe_window_days_7
}

@Composable
private fun AnsweringBody(
    state: RetentionProbeUiState.Answering,
    onIntent: (ComprehensionIntent) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize()) {
        ProbeHeader(state.context)
        ProbeNote()
        Text(
            stringResource(R.string.comprehension_question_of, state.index + 1, state.total),
            style = MaterialTheme.typography.labelLarge,
        )
        LinearProgressIndicator(
            progress = { (state.index + 1).toFloat() / state.total },
            modifier = Modifier.fillMaxWidth(),
        )
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            QuestionCard(
                question = state.current,
                selected = state.currentSelection,
                onSelect = { onIntent(ComprehensionIntent.Select(it)) },
            )
            if (state.askConfidence) {
                ConfidenceRow(
                    value = state.currentConfidence,
                    onRate = { onIntent(ComprehensionIntent.Rate(it)) },
                )
            }
            Text(
                stringResource(R.string.comprehension_skip_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = { onIntent(ComprehensionIntent.Next) }, modifier = Modifier.fillMaxWidth()) {
                val label = if (state.isLast) R.string.comprehension_finish else R.string.comprehension_next
                Text(stringResource(label))
            }
            if (state.index > 0) {
                OutlinedButton(
                    onClick = { onIntent(ComprehensionIntent.Previous) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.comprehension_previous))
                }
            }
        }
    }
}

@Composable
private fun ReviewedBody(
    state: RetentionProbeUiState.Reviewed,
    onDone: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize()) {
        Text(stringResource(R.string.comprehension_review_title), style = MaterialTheme.typography.headlineMedium)
        ProbeHeader(state.context)
        ProbeNote()
        val tally = state.tally
        if (tally == null) {
            // Se respondió y no hubo nada que puntuar: «sin medir», no un cero (docs/00 P1).
            Text(stringResource(R.string.retention_probe_unscored), style = MaterialTheme.typography.bodyLarge)
        } else {
            TallyCard(
                tally = tally,
                // Sin WPM: esta pantalla no mide ninguna lectura, y el de aquella salió con su
                // comprensión inmediata (CLAUDE.md, regla 2).
                achievedWpm = null,
                label = stringResource(R.string.comprehension_step_retention_label),
                notes = listOf(stringResource(R.string.retention_probe_tally_note)),
            )
        }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ReviewList(state.items)
        }
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.comprehension_done))
        }
    }
}

/** Se puede abrir y no hay nada que preguntar: el resultado es «sin medir» con su motivo (docs/00 P1). */
@Composable
private fun UnmeasuredBody(
    state: RetentionProbeUiState.Unmeasured,
    onDone: () -> Unit,
) {
    // Los tres motivos de una sonda son los mismos que los del cuestionario inmediato, así que se dicen con
    // las mismas frases: dos textos distintos para el mismo hecho se acabarían contradiciendo.
    val reason = when (state.reason) {
        ProbeUnmeasuredReason.NO_PARALLEL_VARIANT -> R.string.comprehension_unmeasured_no_variant
        ProbeUnmeasuredReason.RESERVED_TEXT -> R.string.comprehension_unmeasured_reserved
        ProbeUnmeasuredReason.NO_QUESTIONS -> R.string.comprehension_unmeasured_no_questions
    }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize()) {
        Text(
            stringResource(R.string.comprehension_unmeasured_title),
            style = MaterialTheme.typography.headlineMedium,
        )
        ProbeHeader(state.context)
        Text(stringResource(reason), style = MaterialTheme.typography.bodyLarge)
        Text(
            stringResource(R.string.retention_probe_stays_pending),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(Modifier.weight(1f))
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.comprehension_done))
        }
    }
}

/**
 * Ya estaba respondida. Se dice **si midió algo o no** y no su número: `retention_probe` no guarda cuántos
 * ítems puntuaron, así que aquí no se puede saber si el resultado llega al suelo de cuatro de G51, y un
 * porcentaje sobre tres ítems fingiría una resolución que no hay.
 */
@Composable
private fun AlreadyAnsweredBody(
    state: RetentionProbeUiState.AlreadyAnswered,
    onDone: () -> Unit,
) {
    // Una propiedad de otro módulo no admite smart cast: el punto va a un local antes del `when`.
    val point = state.point
    val outcome = when (point) {
        is RetentionCurvePoint.Measured -> R.string.retention_probe_already_measured
        is RetentionCurvePoint.Unscored -> R.string.retention_probe_already_unscored
    }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize()) {
        Text(
            stringResource(R.string.retention_probe_already_title),
            style = MaterialTheme.typography.headlineMedium,
        )
        ProbeHeader(state.context)
        Text(stringResource(outcome), style = MaterialTheme.typography.bodyLarge)
        Text(
            stringResource(R.string.retention_probe_already_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(Modifier.weight(1f))
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.comprehension_done))
        }
    }
}

/**
 * Falta una fila que la propia app escribió. **No es «sin medir»**, y el título lo dice: «sin medir» habla
 * del material —el texto es del corpus y su tercera tanda no existe— y esto habla de un hueco en los datos.
 * Presentar lo segundo como lo primero convertiría un fallo de la app en una propiedad de la medida
 * (docs/00 P1).
 */
@Composable
private fun UnusableBody(
    reason: ProbeUnusableReason,
    onDone: () -> Unit,
) {
    val text = when (reason) {
        ProbeUnusableReason.NO_PROBE -> R.string.retention_probe_unusable_no_probe
        ProbeUnusableReason.NO_SESSION -> R.string.retention_probe_unusable_no_session
        ProbeUnusableReason.NO_READING_STEP -> R.string.retention_probe_unusable_no_reading
        ProbeUnusableReason.NO_SEGMENT -> R.string.retention_probe_unusable_no_segment
        ProbeUnusableReason.NO_TEXT -> R.string.retention_probe_unusable_no_text
        ProbeUnusableReason.NOT_A_DEFERRED_WINDOW -> R.string.retention_probe_unusable_not_deferred
    }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize()) {
        Text(
            stringResource(R.string.retention_probe_unusable_title),
            style = MaterialTheme.typography.headlineMedium,
        )
        Text(stringResource(text), style = MaterialTheme.typography.bodyLarge)
        Text(
            stringResource(R.string.retention_probe_stays_pending),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(Modifier.weight(1f))
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.comprehension_done))
        }
    }
}

@Composable
private fun FailedBody(
    failure: ProbeFailure,
    onDone: () -> Unit,
) {
    val text = when (failure) {
        ProbeFailure.OPEN -> R.string.retention_probe_failed_open
        ProbeFailure.SAVE -> R.string.retention_probe_failed_save
    }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize()) {
        Text(stringResource(text), style = MaterialTheme.typography.bodyLarge)
        Box(Modifier.weight(1f))
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.comprehension_done))
        }
    }
}
