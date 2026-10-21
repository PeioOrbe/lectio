package app.lectio.feature.stats

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.lectio.domain.FatiguePoint
import app.lectio.domain.FatigueVsSpeedCard
import kotlin.math.roundToInt

/**
 * «Fatiga vs. velocidad» (docs/07 §8.2): la dispersión que contesta *«¿a qué velocidad mantengo comprensión
 * sin disparar la fatiga?»*.
 *
 * **La comprensión va en el punto** (docs/07 §8.3): sin ella la pregunta de la tarjeta no se puede
 * contestar y el gráfico sería un WPM de resultado suelto. Va en la **geometría** del punto —el sector
 * relleno de [ComprehensionScatter]—, no en su color, para que se lea también en escala de grises.
 *
 * Dos dibujos y no uno: la fatiga **visual** y la **mental** se declaran por separado (docs/03 §2.6) y no
 * se promedian, porque la media de las dos no es ninguna de las dos.
 *
 * Lo que la tarjeta dice y no dibuja: las lecturas medidas cuya sesión **no declaró fatiga** —la pantalla
 * se puede saltar, y sin fatiga el punto no tiene ordenada; no van al 0, que diría «sin fatiga»—, cuántos
 * puntos comparten una sola declaración —la fatiga es de la sesión y una completa tiene varias lecturas— y
 * cuántos son **sondeos**, que sí se dibujan porque aquí no se promedia nada, y se marcan con un cuadro.
 */
@Composable
fun CardFatigueVsSpeed(
    card: FatigueVsSpeedCard,
    modifier: Modifier = Modifier,
) {
    CardFrame(stringResource(R.string.stats_card_fatigue_title), modifier) {
        if (card.points.isEmpty()) {
            Text(
                stringResource(R.string.stats_card_fatigue_no_points),
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            FatiguePlot(points = card.points, visual = true)
            FatiguePlot(points = card.points, visual = false)
            ComprehensionDotKey()
            SharedReportNote(card.points)
        }
        if (card.withoutReport > 0) {
            CardNote(
                pluralStringResource(
                    R.plurals.stats_card_fatigue_without_report,
                    card.withoutReport,
                    card.withoutReport,
                ),
            )
        }
        LeftOutNote(card.leftOut)
    }
}

/** Una de las dos dispersiones: el WPM real de cada lectura contra la fatiga que declaró su sesión. */
@Composable
private fun FatiguePlot(
    points: List<FatiguePoint>,
    visual: Boolean,
) {
    val dots = points.map { point ->
        ComprehensionDot(
            x = point.reading.context.achievedWpm,
            y = (if (visual) point.visualFatigue else point.mentalFatigue).toDouble(),
            comprehension = point.reading.comprehensionRaw,
            marked = point.reading.context.isProbe,
        )
    }
    ComprehensionScatter(
        dots = dots,
        // los dos extremos salen del tope que se dibuja, no de los datos: ver `ComprehensionScatter`
        yAxis = { top ->
            stringResource(
                if (visual) R.string.stats_card_fatigue_axis_visual else R.string.stats_card_fatigue_axis_mental,
                top.roundToInt(),
            )
        },
        xAxis = { top -> stringResource(R.string.stats_card_fatigue_axis_wpm, top.roundToInt()) },
        // el tope del eje es un WPM de resultado y TalkBack lo lee; la comprensión vive en el sector del
        // punto, que no lee, así que el tramo va aquí o el gráfico se oye como un WPM suelto (docs/00 P1)
        description = pluralStringResource(
            R.plurals.stats_card_fatigue_description,
            dots.size,
            dots.size,
            dots.count { it.marked },
            comprehensionRangeText(dots),
        ),
        yTop = FATIGUE_TOP,
    )
}

/**
 * Cuántos puntos comparten una declaración de fatiga. Sin esto, cuatro puntos en la misma altura se leen
 * como cuatro medidas independientes, y son una sola (docs/03 §2.6).
 */
@Composable
private fun SharedReportNote(points: List<FatiguePoint>) {
    val shared = points.count { it.sharedWith > 1 }
    if (shared > 0) CardNote(stringResource(R.string.stats_card_fatigue_shared, shared))
    val probes = points.count { it.reading.context.isProbe }
    if (probes > 0) CardNote(pluralStringResource(R.plurals.stats_card_probes_drawn, probes, probes))
}

/** La escala de los dos deslizadores de fatiga (docs/03 §2.6): 0 a 10, aunque nadie haya declarado un 10. */
private const val FATIGUE_TOP = 10.0
