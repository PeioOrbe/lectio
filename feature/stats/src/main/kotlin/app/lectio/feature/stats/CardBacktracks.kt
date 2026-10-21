package app.lectio.feature.stats

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.lectio.domain.BacktrackCard
import kotlin.math.roundToInt

/**
 * «Retrocesos» (docs/07 §8.2): retrocesos por cada 100 palabras frente al WPM **pedido**.
 *
 * El eje de abscisas es el WPM **pedido**, que es un control y no un resultado (docs/10 §179a), así que
 * puede ir solo; y aun así **la comprensión va en el punto**, porque la frase que la tarjeta quiere poder
 * decir —si los retrocesos suben con la velocidad, la velocidad es prestada— es una frase **sobre la
 * comprensión**: sin ella en el gráfico no se puede decir (docs/07 §8.2 y §8.3).
 *
 * Lo que la tarjeta dice y no dibuja, cada cosa con su motivo: las lecturas de un modo que **no mide**
 * retrocesos —el modo 1 y su marcapasos, cuyas marcas de relectura no son retrocesos—, para que la
 * condición de control no parezca estar en el 0 por no retroceder nunca; y las de un modo que sí los mide
 * **sin WPM pedido** —una página libre sin marcapasos—, que no tienen abscisa y no se llevan al 0, que
 * diría «se pidió leer a cero». Los sondeos sí se dibujan, marcados con un cuadro: la frase de arriba se
 * apoya justo en las lecturas rápidas.
 */
@Composable
fun CardBacktracks(
    card: BacktrackCard,
    modifier: Modifier = Modifier,
) {
    CardFrame(stringResource(R.string.stats_card_backtracks_title), modifier) {
        if (card.points.isEmpty()) {
            Text(
                stringResource(R.string.stats_card_backtracks_no_points),
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            val dots = card.points.map { point ->
                ComprehensionDot(
                    x = point.requestedWpm.toDouble(),
                    y = point.backtracksPer100Words,
                    comprehension = point.reading.comprehensionRaw,
                    marked = point.reading.context.isProbe,
                )
            }
            ComprehensionScatter(
                dots = dots,
                // los dos extremos salen del tope que se dibuja, no de los datos: ver `ComprehensionScatter`
                yAxis = { top -> stringResource(R.string.stats_card_backtracks_axis_y, top) },
                xAxis = { top -> stringResource(R.string.stats_card_backtracks_axis_x, top.roundToInt()) },
                // el tope del eje es un control y se lee en voz alta; la comprensión está en el sector del
                // punto, que TalkBack no lee, así que el tramo va en la descripción (docs/00 P1)
                description = pluralStringResource(
                    R.plurals.stats_card_backtracks_description,
                    dots.size,
                    dots.size,
                    dots.count { it.marked },
                    comprehensionRangeText(dots),
                ),
            )
            ComprehensionDotKey()
            val probes = card.points.count { it.reading.context.isProbe }
            if (probes > 0) CardNote(pluralStringResource(R.plurals.stats_card_probes_drawn, probes, probes))
        }
        CardNote(
            stringResource(
                R.string.stats_card_backtracks_left_out,
                card.modesWithoutBacktracks,
                card.withoutRequestedWpm,
            ),
        )
        LeftOutNote(card.leftOut)
    }
}
