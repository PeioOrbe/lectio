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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.ClaimKind
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.ui.claim.ClaimNote
import app.lectio.feature.comprehension.BlockResult
import app.lectio.feature.comprehension.R
import app.lectio.feature.comprehension.ResultFigures
import kotlin.math.roundToInt

/**
 * **Los tres números de docs/10 §123**: WPM real, comprensión y velocidad efectiva, juntos y con
 * la efectiva destacada.
 *
 * Juntos no es una decisión de maquetación. Es la regla 2 de `CLAUDE.md`: un WPM de resultado no
 * se enseña sin su comprensión, y cuando la comprensión no se midió se dice **«sin medir»** en
 * lugar de dejar el hueco o poner un cero. Un cero significaría que no se entendió nada.
 *
 * La velocidad efectiva va destacada porque es la única de las tres que dice algo de la sesión
 * entera, y debajo lleva su aviso: es una **métrica interna de esta aplicación**, sirve para
 * comparar tus sesiones entre sí y no para compararte con nadie (docs/04 §7.2).
 */
@Composable
fun BlockResultCard(
    result: BlockResult,
    modifier: Modifier = Modifier,
) = BlockResultCard(result.figures, modifier)

/** La misma tarjeta desde los tres números sueltos: es como la pinta el resumen de la sesión (docs/07 §7.4). */
@Composable
fun BlockResultCard(
    figures: ResultFigures,
    modifier: Modifier = Modifier,
) {
    Card(modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Headline(figures)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Figure(
                    label = stringResource(I18nR.string.reader_summary_wpm_real),
                    value = figures.achievedWpm.roundToInt().toString(),
                )
                Figure(
                    label = stringResource(I18nR.string.reader_summary_comprehension),
                    value = figures.comprehensionRaw
                        ?.let { stringResource(R.string.comprehension_percent, (it * PERCENT).roundToInt()) }
                        ?: stringResource(I18nR.string.reader_summary_comprehension_unmeasured),
                )
            }
        }
    }
}

/**
 * La efectiva arriba y grande. Sin comprensión no hay efectiva que enseñar, y entonces lo que se
 * dice es que no se midió: inventar un número aquí sería exactamente lo que docs/00 P1 prohíbe.
 */
@Composable
private fun Headline(figures: ResultFigures) {
    val effective = figures.effectiveWpm
    Column {
        Text(
            text = if (effective == null) {
                stringResource(R.string.comprehension_effective_unmeasured)
            } else {
                stringResource(R.string.comprehension_effective_value, effective.roundToInt())
            },
            style = MaterialTheme.typography.displaySmall,
        )
        Text(
            text = stringResource(R.string.comprehension_effective_label),
            style = MaterialTheme.typography.bodyMedium,
        )
        // P2 (docs/00 §3): la velocidad efectiva es una **hipótesis de esta app** —una manera
        // nuestra de combinar velocidad y comprensión, no una medida reconocida— y lleva su
        // etiqueta como la lleva la dificultad en la revisión de la importación.
        ClaimNote(
            kind = ClaimKind.APP_HYPOTHESIS,
            text = stringResource(R.string.comprehension_effective_caveat),
        )
    }
}

@Composable
private fun Figure(
    label: String,
    value: String,
) {
    Column(
        horizontalAlignment = Alignment.Start,
        // Una sola etiqueta para TalkBack: «Comprensión, 67 %» y no dos nodos sueltos.
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = "$label, $value" },
    ) {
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

private const val PERCENT = 100
