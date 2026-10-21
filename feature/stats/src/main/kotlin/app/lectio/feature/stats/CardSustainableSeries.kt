package app.lectio.feature.stats

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.lectio.core.designsystem.theme.ClaimKind
import app.lectio.core.ui.claim.ClaimNote
import app.lectio.domain.DashboardTrend
import app.lectio.domain.SustainableBand
import app.lectio.domain.SustainableSeriesCard
import app.lectio.domain.TargetOfToday
import kotlin.math.roundToInt

/**
 * «Velocidad sostenible» (docs/07 §8.2, primera fila): la serie de lo que el adaptativo decidió en cada
 * cierre del bucket, con su ± y **con el objetivo de comprensión al lado**.
 *
 * Es un WPM y **no es un WPM de resultado**: es la abscisa donde la curva del bucket cruza el objetivo
 * (docs/04 §6.2), así que su comprensión está en la definición y no en una cifra que se pueda quitar. Por
 * eso el objetivo se escribe siempre —en las dos escalas, bruta y corregida (docs/10 §175a)— y por eso la
 * tarjeta dice que es el objetivo de **hoy**: `adaptive_update` no guarda el de cada ajuste
 * (`TargetOfToday`), y si se cambió en Ajustes, la serie tiene un escalón que no es progreso.
 *
 * Lo que esta tarjeta **no** hace:
 * - **no dibuja una banda continua**: un punto sin ± no tiene banda, y pasar una banda por encima de él
 *   inventaría su ancho (`SustainableBand.Unknown` no es un ± 0);
 * - **no rellena los cierres sin sostenible**: no están en la serie, porque una sesión sin medir repetiría
 *   el punto anterior y aplanaría la curva (`ObserveSustainableSeries`);
 * - **no dice si subir es mejorar** (P2). Describe la serie.
 */
@Composable
fun CardSustainableSeries(
    card: SustainableSeriesCard,
    modifier: Modifier = Modifier,
) {
    CardFrame(stringResource(R.string.stats_card_sustainable_title), modifier) {
        CardNote(
            stringResource(
                R.string.stats_card_bucket,
                stringResource(cardModeFamilyLabel(card.bucket.modeFamily)),
                stringResource(cardGenreFamilyLabel(card.bucket.genreFamily)),
            ),
        )
        when (val series = card) {
            // No es «0 WPM sostenidos»: es que ningún cierre de este bucket dejó un punto en la serie.
            is SustainableSeriesCard.NoData ->
                Text(
                    stringResource(R.string.stats_card_sustainable_no_data),
                    style = MaterialTheme.typography.bodyMedium,
                )

            is SustainableSeriesCard.Series -> SustainableSeries(series)
        }
        ClaimNote(ClaimKind.APP_HYPOTHESIS, stringResource(R.string.stats_card_sustainable_definition))
    }
}

/** La serie: el dibujo, el objetivo que la define, su tendencia y lo que no lleva ±. */
@Composable
private fun SustainableSeries(series: SustainableSeriesCard.Series) {
    val dots = series.points.mapIndexed { index, point ->
        val band = point.band
        SeriesDot(
            x = index.toDouble(),
            y = point.wpm.toDouble(),
            // Ligado antes del `when`: `band` es de :domain y una propiedad de otro módulo no admite
            // smart cast. El null es «no se sabe» y deja el punto sin barra (SustainableBand.Unknown).
            plusMinus = (band as? SustainableBand.Of)?.plusMinusWpm?.toDouble(),
        )
    }
    BandedSeriesPlot(
        dots = dots,
        // el extremo lo pone el dibujo y no una segunda cuenta aquí: ver `BandedSeriesPlot`
        yAxis = { top -> stringResource(R.string.stats_card_sustainable_axis_y, top.roundToInt()) },
        xAxis = stringResource(R.string.stats_card_sustainable_axis_x, dots.size),
        description = pluralStringResource(
            R.plurals.stats_card_sustainable_description,
            dots.size,
            dots.size,
            series.points.first().wpm,
            series.points.last().wpm,
        ),
    )
    CardFigure(
        stringResource(R.string.stats_card_sustainable_last),
        stringResource(R.string.stats_card_wpm, series.points.last().wpm),
    )
    TargetFigure(series.target)
    TrendNote(series.trend) { stringResource(R.string.stats_card_wpm, it.roundToInt()) }
    val withoutBand = series.points.count { it.band == SustainableBand.Unknown }
    if (withoutBand > 0) {
        CardNote(pluralStringResource(R.plurals.stats_card_band_unknown, withoutBand, withoutBand))
    }
}

/**
 * El objetivo que define la cifra, **en las dos escalas y con su *k***: la curva se ajusta sobre la
 * comprensión corregida por azar y el objetivo se configura en bruta (docs/10 §175a), así que enseñar solo
 * una de las dos haría creer que la sostenible cruza otra línea.
 *
 * El nombre va **encima** de la cifra y no a su lado como en [CardFigure]: la cifra es una frase entera, y en la
 * fila de [CardFigure] se medía antes que el nombre y se llevaba todo el ancho, así que «Objetivo de comprensión»
 * salía en vertical, una letra por renglón.
 */
@Composable
internal fun TargetFigure(target: TargetOfToday) {
    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.stats_card_target), style = MaterialTheme.typography.bodyMedium)
        Text(
            stringResource(
                R.string.stats_card_target_value,
                percentText(target.target.raw),
                percentText(target.target.corrected),
                target.target.optionCount,
            ),
            style = MaterialTheme.typography.titleSmall,
        )
    }
    // Siempre: el campo es true por construcción y lo que se afirma es que no se sabe si cambió.
    if (target.mayDifferFromEstimates) CardNote(stringResource(R.string.stats_card_target_today))
    if (target.target.mixedOptionCounts) CardNote(stringResource(R.string.stats_card_target_mixed))
}

/**
 * El ± de un ajuste guardado: «± 20 WPM» o «sin ±». **Nunca «± 0»**, que es lo que escribiría un `Int`
 * nullable convertido a la ligera: `SustainableBand.Unknown` es «no se sabe» (docs/00 P1).
 */
@Composable
internal fun bandText(band: SustainableBand): String = when (val value = band) {
    is SustainableBand.Of -> stringResource(R.string.stats_card_band, value.plusMinusWpm)
    SustainableBand.Unknown -> stringResource(R.string.stats_card_band_none)
}

/**
 * La tendencia de una serie con el suelo de cinco puntos de docs/07 §8.3: con menos, se enseñan los puntos
 * y se dice cuántos hay, que es lo contrario de esconder que no hay bastantes. [format] escribe un valor en
 * la unidad de la serie, porque la recta va en la unidad de lo que describe y no en «puntos».
 */
@Composable
internal fun TrendNote(
    trend: DashboardTrend,
    format: @Composable (Double) -> String,
) {
    when (val line = trend) {
        is DashboardTrend.NotEnoughPoints ->
            CardNote(stringResource(R.string.stats_card_no_trend, DashboardTrend.MIN_POINTS, line.points))

        is DashboardTrend.Line ->
            CardNote(stringResource(R.string.stats_card_trend, line.points, format(line.from), format(line.to)))
    }
}
