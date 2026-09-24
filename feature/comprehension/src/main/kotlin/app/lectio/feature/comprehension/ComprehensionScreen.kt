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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lectio.feature.comprehension.components.BlockResultCard
import app.lectio.feature.comprehension.components.ConfidenceRow
import app.lectio.feature.comprehension.components.QuestionCard
import app.lectio.feature.comprehension.components.ReviewList
import app.lectio.feature.comprehension.components.labelRes

/**
 * El cuestionario de comprensión (docs/07 §5). Sin estado: recibe el [ComprehensionUiState] y
 * devuelve intenciones, así que se puede previsualizar y capturar sin inyección.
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
                .padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            when (state) {
                ComprehensionUiState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                is ComprehensionUiState.Unmeasured -> UnmeasuredBody(state, onDone)
                is ComprehensionUiState.Answering -> AnsweringBody(state, onIntent)
                is ComprehensionUiState.Reviewed -> ReviewedBody(state, onDone)
            }
        }
    }
}

@Composable
private fun AnsweringBody(
    state: ComprehensionUiState.Answering,
    onIntent: (ComprehensionIntent) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize()) {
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
        BlockResultCard(state.result)
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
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
            Text(stringResource(R.string.comprehension_done))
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
            UnmeasuredReason.BLOCK_INCOMPLETE -> R.string.comprehension_unmeasured_incomplete
            UnmeasuredReason.RESERVED_TEXT -> R.string.comprehension_unmeasured_reserved
        }
        Text(stringResource(reason), style = MaterialTheme.typography.bodyLarge)
        // El WPM se sigue viendo, con «sin medir» al lado: es lo que manda la regla 2, y esconderlo
        // no lo haría más honesto, solo menos útil.
        BlockResultCard(state.result)
        Box(Modifier.weight(1f))
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.comprehension_done))
        }
    }
}
