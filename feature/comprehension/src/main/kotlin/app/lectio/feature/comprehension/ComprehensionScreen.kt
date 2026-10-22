package app.lectio.feature.comprehension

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
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.ui.layout.contentSideMargin
import app.lectio.feature.comprehension.components.BlockResultCard
import app.lectio.feature.comprehension.components.ConfidenceRow
import app.lectio.feature.comprehension.components.QuestionCard
import app.lectio.feature.comprehension.components.ReviewList
import app.lectio.feature.comprehension.components.TallyCard
import app.lectio.feature.comprehension.components.labelRes

/**
 * El cuestionario de comprensión (docs/07 §5). Sin estado: recibe el [ComprehensionUiState] y
 * devuelve intenciones, así que se puede previsualizar y capturar sin inyección.
 *
 * El de un **paso** de una sesión con plan (con [StepContext]) es el mismo con tres diferencias: el botón
 * del final es «Continuar», porque se sigue con el paso siguiente y no con la fatiga; una retención dice
 * antes de las preguntas hace cuántos minutos se leyó lo que preguntan; y en la corrección, con menos de
 * cuatro ítems, los aciertos van en recuento ([TallyCard]). En unas inmediatas, la corrección y «sin medir»
 * dicen además si la retención de esa lectura queda sin medir.
 */
@Composable
fun ComprehensionScreen(
    state: ComprehensionUiState,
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
                // Gone no se queda en pantalla: la ruta vuelve al anfitrión en cuanto llega
                ComprehensionUiState.Loading, ComprehensionUiState.Gone ->
                    CircularProgressIndicator(Modifier.align(Alignment.Center))

                is ComprehensionUiState.Unmeasured -> UnmeasuredBody(state, onDone)
                is ComprehensionUiState.Answering -> AnsweringBody(state, onIntent)
                is ComprehensionUiState.Reviewed -> ReviewedBody(state, onDone)
                is ComprehensionUiState.Failed -> FailedBody(state, onDone)
            }
        }
    }
}

/** El texto del botón del final: en un paso, «Continuar» con la sesión; si no, «Terminar». */
@Composable
private fun doneLabel(step: StepContext?): String =
    stringResource(if (step != null) R.string.comprehension_step_continue else R.string.comprehension_done)

/**
 * Antes de las preguntas de una retención, hace cuánto se leyó lo que preguntan: los minutos reales
 * (docs/06 §7), no los diez del plan.
 */
@Composable
private fun RetentionHeader(step: StepContext) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(retentionDelayText(step.delayMinutes), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.comprehension_step_retention_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** «Preguntas sobre lo que leíste hace 13 minutos»: el retraso real, en minutos enteros. */
@Composable
private fun retentionDelayText(minutes: Long?): String = when {
    minutes == null -> stringResource(R.string.comprehension_step_retention_earlier)
    minutes < 1 -> stringResource(R.string.comprehension_step_retention_just_now)
    else -> pluralStringResource(R.plurals.comprehension_step_retention_ago, minutes.toInt(), minutes.toInt())
}

/**
 * La cifra de la corrección. Sin paso, o en un paso con cuatro ítems o más, los tres números de docs/10
 * §123. Con menos, el WPM de la lectura con sus aciertos en recuento (G51). En una retención, solo los
 * aciertos, con el retraso real: su comprensión no es la de aquella lectura, y su velocidad ya salió.
 */
@Composable
private fun ReviewedFigures(state: ComprehensionUiState.Reviewed) {
    val step = state.step
    val tally = state.tally
    when {
        step != null && tally != null && step.retention -> TallyCard(
            tally = tally,
            achievedWpm = null,
            label = stringResource(R.string.comprehension_step_retention_label),
            notes = listOf(
                retentionDelayText(step.delayMinutes),
                stringResource(R.string.comprehension_step_retention_note),
            ),
        )

        step != null && tally != null && !tally.measuresAlone -> TallyCard(
            tally = tally,
            achievedWpm = state.result?.achievedWpm,
            label = stringResource(I18nR.string.reader_summary_comprehension),
            notes = listOfNotNull(
                stringResource(R.string.comprehension_step_tally_note),
                if (step.paired) stringResource(R.string.comprehension_step_pair_note) else null,
            ),
        )

        else -> state.result?.let { BlockResultCard(it) }
    }
}

/**
 * En unas inmediatas, que su retención —las preguntas diferidas sobre la misma lectura— queda sin medir, y
 * por qué: el anfitrión no llega nunca a un paso saltado, así que es aquí donde se dice (docs/06 §7).
 */
@Composable
private fun RetentionUnmeasuredNote(step: StepContext?) {
    val reason = step?.retentionUnmeasured ?: return
    val text = if (reason == UnmeasuredReason.NOT_ENOUGH_ITEMS) {
        R.string.comprehension_step_retention_not_enough
    } else {
        R.string.comprehension_step_retention_unmeasured_too
    }
    Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)
}

/**
 * El fallo, con su frase. En un paso, que el paso sigue pendiente y se vuelve a la sesión; en el libre no hay
 * paso ni sesión que siga, y el botón es «Terminar», que sigue a la fatiga como desde «sin medir». Al guardar,
 * el libre dice que la comprensión de esa lectura queda sin medir, porque no se escribió. Al cargar, solo si no
 * se había corregido antes: el fallo puede ser el de leer una corrección ya guardada, y negar esa medida sería
 * el error simétrico de P1.
 */
@Composable
private fun FailedBody(
    state: ComprehensionUiState.Failed,
    onDone: () -> Unit,
) {
    val text = when (state.failure) {
        StepFailure.PREPARE ->
            if (state.ofStep) R.string.comprehension_step_failed else R.string.comprehension_free_failed

        StepFailure.SAVE ->
            if (state.ofStep) R.string.comprehension_step_save_failed else R.string.comprehension_free_save_failed
    }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize()) {
        Text(stringResource(text), style = MaterialTheme.typography.bodyLarge)
        Box(Modifier.weight(1f))
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(if (state.ofStep) R.string.comprehension_step_back else R.string.comprehension_done))
        }
    }
}

@Composable
private fun AnsweringBody(
    state: ComprehensionUiState.Answering,
    onIntent: (ComprehensionIntent) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize()) {
        state.step?.takeIf { it.retention }?.let { RetentionHeader(it) }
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
            Button(
                onClick = { onIntent(ComprehensionIntent.Next) },
                modifier = Modifier.fillMaxWidth(),
            ) {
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
    state: ComprehensionUiState.Reviewed,
    onDone: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize()) {
        Text(stringResource(R.string.comprehension_review_title), style = MaterialTheme.typography.headlineMedium)
        ReviewedFigures(state)
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RetentionUnmeasuredNote(state.step)
            if (state.trapFailed) {
                Text(
                    stringResource(R.string.comprehension_review_trap_failed),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            MissingTypesNotice(state)
            ReviewList(state.items)
        }
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(doneLabel(state.step))
        }
    }
}

/**
 * Lo que el generador no pudo cubrir (docs/06 §3.2). Se dice porque un 100 % sobre cuatro detalles
 * no es el mismo 100 % que sobre dos inferencias y dos detalles, y callarlo sería enseñar un
 * porcentaje que no mide lo que el lector cree.
 */
@Composable
private fun MissingTypesNotice(state: ComprehensionUiState.Reviewed) {
    if (state.missingTypes.isEmpty()) return
    // `stringResource` no se puede llamar dentro del lambda de `joinToString`: se resuelven antes.
    val names = state.missingTypes.keys.map { stringResource(it.labelRes()) }.joinToString(", ")
    Text(
        stringResource(R.string.comprehension_review_missing_types, names),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun UnmeasuredBody(
    state: ComprehensionUiState.Unmeasured,
    onDone: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize()) {
        Text(stringResource(R.string.comprehension_unmeasured_title), style = MaterialTheme.typography.headlineMedium)
        val reason = when (state.reason) {
            UnmeasuredReason.NO_QUESTIONS -> R.string.comprehension_unmeasured_no_questions
            UnmeasuredReason.NO_UNUSED_CURATED -> R.string.comprehension_unmeasured_no_curated
            UnmeasuredReason.NO_PARALLEL_VARIANT -> R.string.comprehension_unmeasured_no_variant
            UnmeasuredReason.CURATED_UNSIGNED -> R.string.comprehension_unmeasured_curated_unsigned
            UnmeasuredReason.BLOCK_INCOMPLETE -> R.string.comprehension_unmeasured_incomplete
            UnmeasuredReason.RESERVED_TEXT -> R.string.comprehension_unmeasured_reserved
            UnmeasuredReason.NOT_ENOUGH_ITEMS -> R.string.comprehension_unmeasured_not_enough
            UnmeasuredReason.SKIPPED -> R.string.comprehension_unmeasured_skipped
        }
        Text(stringResource(reason), style = MaterialTheme.typography.bodyLarge)
        RetentionUnmeasuredNote(state.step)
        // El WPM se sigue viendo, con «sin medir» al lado: es lo que manda la regla 2, y esconderlo
        // no lo haría más honesto, solo menos útil. Una retención no leyó nada y no lleva ninguno.
        state.result?.let { BlockResultCard(it) }
        Box(Modifier.weight(1f))
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(doneLabel(state.step))
        }
    }
}
