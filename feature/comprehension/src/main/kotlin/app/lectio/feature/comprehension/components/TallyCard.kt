package app.lectio.feature.comprehension.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lectio.core.i18n.R as I18nR
import app.lectio.feature.comprehension.R
import app.lectio.feature.comprehension.Tally
import kotlin.math.roundToInt

/**
 * El resultado de un paso cuando se enseña en **recuento** —«2 de 3»— y no en porcentaje (G51, docs/06
 * §7): unas preguntas inmediatas de menos de cuatro ítems, que son las de cada paso del par, o una
 * retención.
 *
 * Con [achievedWpm], el WPM real de la lectura va al lado de sus aciertos, que son su comprensión (CLAUDE.md,
 * regla 2), y no hay velocidad efectiva: saldría de un porcentaje que tres ítems no dan. Sin él —una
 * retención— no se enseña ninguna velocidad: la de aquella lectura ya salió con su comprensión inmediata.
 * [label] es lo que miden los aciertos: la comprensión o la retención. [notes] va debajo, en letra pequeña.
 */
@Composable
fun TallyCard(
    tally: Tally,
    achievedWpm: Double?,
    label: String,
    notes: List<String>,
    modifier: Modifier = Modifier,
) {
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                if (achievedWpm != null) {
                    TallyFigure(
                        label = stringResource(I18nR.string.reader_summary_wpm_real),
                        value = achievedWpm.roundToInt().toString(),
                    )
                }
                TallyFigure(
                    label = label,
                    value = stringResource(R.string.comprehension_step_tally, tally.correct, tally.scoring),
                )
            }
            notes.forEach { note ->
                Text(
                    note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Una cifra con su etiqueta, leída por TalkBack como una sola cosa: «Comprensión, 2 de 3». */
@Composable
private fun TallyFigure(
    label: String,
    value: String,
) {
    Column(Modifier.semantics(mergeDescendants = true) { contentDescription = "$label, $value" }) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.clearAndSetSemantics {},
        )
        Text(
            text = value,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}
