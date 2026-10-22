package app.lectio.feature.stats

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.lectio.domain.TransferCard
import kotlin.math.roundToInt

/**
 * «Transferencia» (docs/07 §8.2, docs/08 §4.3): la **velocidad efectiva** en texto convencional no
 * entrenado, en **serie** contra las sesiones de entrenamiento anteriores a cada prueba, con la línea base
 * marcada.
 *
 * No son barras pre/post: con seis pruebas, dos barras esconden justo lo de en medio (docs/08 §4.3). La
 * medida es `wpm × comprensión` (docs/04 §7.2) —su etiqueta 🟦 de P2 la pone el anfitrión una vez debajo de
 * las cuatro tarjetas de lecturas—, y lleva su comprensión dentro; aun así cada punto la enseña en su
 * sector: así el gráfico se puede leer sin creer que una subida de la velocidad efectiva es siempre una
 * subida del WPM.
 *
 * La **nota de un solo usuario** de docs/08 §4.3 va siempre con el gráfico, y no es decorativa: sin grupo
 * de control, esto es una observación y no una demostración. El tipo la trae como campo
 * (`TransferCard.requiresSingleUserNote`) justo para que haya que leerla.
 *
 * Y dice **con qué fórmula** se midió la velocidad efectiva de la serie, porque la serie no encadena dos:
 * las dos elegibles en Ajustes (docs/10 §122d) dan números distintos del mismo par de velocidad y
 * comprensión, así que un cambio de fórmula dejaría un escalón que se leería como progreso del lector
 * (`SameScoreFormula`).
 */
@Composable
fun CardTransfer(
    card: TransferCard,
    modifier: Modifier = Modifier,
) {
    CardFrame(stringResource(R.string.stats_card_transfer_title), modifier) {
        if (card.points.isEmpty()) {
            // No es un cero: es que todavía no se ha medido ninguna prueba de transferencia.
            Text(
                stringResource(R.string.stats_card_transfer_no_points),
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            val dots = card.points.map { point ->
                ComprehensionDot(
                    x = point.trainingSessionsBefore.toDouble(),
                    y = point.reading.effectiveWpm,
                    comprehension = point.reading.comprehensionRaw,
                    marked = point.isBaseline,
                )
            }
            ComprehensionScatter(
                dots = dots,
                // los dos extremos salen del tope que se dibuja, no de los datos: ver `ComprehensionScatter`
                yAxis = { top -> stringResource(R.string.stats_card_transfer_axis_y, top.roundToInt()) },
                xAxis = { top -> stringResource(R.string.stats_card_transfer_axis_x, top.roundToInt()) },
                // el tope del eje es una velocidad efectiva y TalkBack lo lee; la comprensión está en el
                // sector del punto, que no lee, así que el tramo va en la descripción (docs/00 P1)
                description = pluralStringResource(
                    R.plurals.stats_card_transfer_description,
                    dots.size,
                    dots.size,
                    dots.count { it.marked },
                    comprehensionRangeText(dots),
                ),
            )
            ComprehensionDotKey()
            // sin puntos de la línea base no hay cuadro que explicar
            val baseline = dots.count { it.marked }
            if (baseline > 0) {
                CardNote(pluralStringResource(R.plurals.stats_card_transfer_baseline, baseline, baseline))
            }
        }
        ScoreFormulaNote(card.scoreFormulaId, card.otherScoreFormula, card.unknownScoreFormula)
        if (card.requiresSingleUserNote) CardNote(stringResource(R.string.stats_card_transfer_single_user))
        LeftOutNote(card.leftOut)
    }
}
