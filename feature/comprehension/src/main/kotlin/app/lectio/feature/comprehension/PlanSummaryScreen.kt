package app.lectio.feature.comprehension

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lectio.core.ui.text.genreLabel
import app.lectio.feature.comprehension.components.BlockResultCard

/**
 * El resumen de una sesión con plan (docs/07 §7.4, docs/fase-6-diseno.md §3–§5), de arriba abajo: la
 * cabecera con la clase de sesión y el nivel; el texto del nivel con los tres números de docs/10 §123,
 * la efectiva destacada; los pasos, cada lectura con su WPM **y** su comprensión o «sin medir» sin WPM
 * (regla 2), cada ejercicio con su umbral en su unidad y el calentamiento hecho o saltado; el par con y
 * sin ORP en recuentos, con lo que hay que saber para leerlo; la retención; la fatiga declarada; «Qué
 * cambia», un apartado por bucket; y el nivel, con su propuesta de bajar.
 */
@Composable
internal fun PlanBody(
    state: AdjustmentUiState.PlanReady,
    onIntent: (AdjustmentIntent) -> Unit,
    onDone: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize()) {
        Text(stringResource(R.string.adjustment_title), style = MaterialTheme.typography.headlineMedium)
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PlanHeader(state)
            state.principal?.let { PrincipalReadingCard(it) }
            StepsSection(state.steps)
            state.pair?.let { PairSection(it) }
            state.retention?.let { Text(retentionLine(it).text(), style = MaterialTheme.typography.bodyMedium) }
            // la fatiga antes de «Qué cambia»: es una variable de control del ajuste (docs/04 §6.4)
            Text(declaredFatigueParts(state.fatigue).joined(), style = MaterialTheme.typography.bodyMedium)
            HorizontalDivider()
            Text(stringResource(R.string.adjustment_section_change), style = MaterialTheme.typography.titleMedium)
            if (state.changes.isEmpty()) {
                Text(stringResource(R.string.plan_no_adaptive), style = MaterialTheme.typography.bodyLarge)
            }
            state.changes.forEach { BucketSection(it) }
            state.level?.let { level ->
                HorizontalDivider()
                LevelSection(level, onIntent)
            }
        }
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.adjustment_done))
        }
    }
}

/** «Sesión completa · Nivel 3» y, si algún paso quedó a medias, que la sesión cuenta como incompleta. */
@Composable
private fun PlanHeader(state: AdjustmentUiState.PlanReady) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(planHeaderLine(state.kind, state.levelId).text(), style = MaterialTheme.typography.titleMedium)
        if (!state.completed) {
            Text(
                stringResource(R.string.plan_incomplete),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** El texto del nivel: su título, «Texto del nivel · modo · género» y sus tres números (docs/10 §123). */
@Composable
private fun PrincipalReadingCard(principal: PrincipalReading) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (principal.title.isNotEmpty()) Text(principal.title, style = MaterialTheme.typography.titleSmall)
        Text(
            stringResource(
                R.string.plan_principal,
                stringResource(modeLabel(principal.mode)),
                stringResource(genreLabel(principal.genre)),
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        BlockResultCard(principal.figures)
    }
}

@Composable
private fun StepsSection(steps: List<StepSummary>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.plan_section_steps), style = MaterialTheme.typography.titleMedium)
        steps.forEach { step ->
            // un nodo para TalkBack por paso: «RSVP, 320 WPM · 2 de 3»
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(stepTitleLine(step).text(), style = MaterialTheme.typography.titleSmall)
                Text(
                    stepDetailParts(step).joined(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** La línea del par en recuentos y, debajo, lo que hay que saber para leerla (docs/fase-6-diseno.md §3.4). */
@Composable
private fun PairSection(pair: PairSummary) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(pairParts(pair).joined(), style = MaterialTheme.typography.titleSmall)
        pairNotes(pair).forEach {
            Text(
                it.text(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Un apartado de «Qué cambia»: el bucket, «Palabra a palabra · textos informativos», y su ajuste. */
@Composable
private fun BucketSection(change: BucketChange) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(bucketLine(change).text(), style = MaterialTheme.typography.titleSmall)
        ChangeSection(change.change)
    }
}
