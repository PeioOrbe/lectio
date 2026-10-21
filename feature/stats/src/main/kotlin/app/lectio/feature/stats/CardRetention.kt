package app.lectio.feature.stats

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lectio.core.model.DelayBucket
import app.lectio.domain.CensusReach
import app.lectio.domain.RetentionCard
import app.lectio.domain.RetentionCensus
import app.lectio.domain.RetentionPoint
import app.lectio.domain.RetentionWindowSeries
import app.lectio.engine.metrics.RetentionGroup
import app.lectio.engine.metrics.RetentionWindows
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * «Retención» (docs/07 §8.2): la curva de olvido, con **su denominador**.
 *
 * Las tres cosas que esta tarjeta no puede hacer mal:
 *
 * 1. **El eje es el retraso efectivo**, desde el fin de la lectura hasta la respuesta, **nunca la etiqueta
 *    de la ventana** (docs/07 §8.2): una sonda de 7 días respondida puntual vale 7 días, y una de 24 h
 *    respondida a las 40 h vale 40 h. Lo calcula `:engine:metrics` y aquí solo se dibuja.
 * 2. **Las tres maneras de estar vacía se dicen distinto**, porque no son lo mismo
 *    (`RetentionWindowSeries`): la que se pidió y **puede** puntuar pero aún no tiene puntos; la que **no se
 *    ha pedido** nunca; y la que **con el reparto que tiene no va a dar un punto jamás** —la de diez
 *    minutos, que con el reparto 3 + 3 se queda en tres ítems y el suelo son cuatro (G51)—. Enseñar las tres
 *    igual sería decir «aún no hay datos» de una que nunca los tendrá, y decir lo contrario de una que sí
 *    puede medir es el mismo error al revés (G315).
 * 3. **Cada ventana lleva su censo**: cuántas se pidieron, cuántas se respondieron, cuántas no midieron
 *    nada, cuántas llegaron fuera de plazo —que no se descartan (docs/10 §95b)—, cuántas quedan fuera del
 *    análisis y, si las hay, cuántas se respondieron tras releer su trozo en páginas, que no están en la
 *    curva (G596). Una media dibujada solo con los supervivientes está sesgada, y el tipo no deja dar la
 *    media sin el censo.
 *
 * Y dice lo que hoy **no** se mide: en la fase 7 ninguna de las dos ventanas diferidas se mide sobre texto
 * curado, porque les tocaría la variante C y la C no está escrita (`RetentionCard.deferredOnOwnTextsOnly`).
 */
@Composable
fun CardRetention(
    card: RetentionCard,
    modifier: Modifier = Modifier,
) {
    CardFrame(stringResource(R.string.stats_card_retention_title), modifier) {
        val points = card.windows
            .filterIsInstance<RetentionWindowSeries.Measurable>()
            .flatMap { it.points }
        ForgettingCurve(points)
        card.windows.forEach { RetentionWindowRow(it) }
        if (card.deferredOnOwnTextsOnly) CardNote(stringResource(R.string.stats_card_retention_own_texts))
    }
}

/**
 * La curva: un punto por prueba medida, con su comprensión **en el punto** —que aquí es además la ordenada,
 * así que el sector y la altura dicen lo mismo— y las de fuera de plazo marcadas con un cuadro, nunca
 * descartadas (docs/10 §95b).
 */
@Composable
private fun ForgettingCurve(points: List<RetentionPoint>) {
    if (points.isEmpty()) {
        // Sin ningún punto no se dibuja una curva: lo que hay que decir está en cada ventana, con su motivo.
        Text(
            stringResource(R.string.stats_card_retention_no_points),
            style = MaterialTheme.typography.bodyMedium,
        )
        return
    }
    val dots = points.map { point ->
        ComprehensionDot(
            x = point.effectiveDelay.asHours(),
            y = point.comprehensionRaw,
            comprehension = point.comprehensionRaw,
            marked = point.group.late,
        )
    }
    ComprehensionScatter(
        dots = dots,
        yAxis = { stringResource(R.string.stats_card_retention_axis_y) },
        // El extremo sale del tope que **se dibuja** y no del dato: hoy solo la ventana inmediata tiene
        // puntos y el retraso máximo son minutos, así que el eje se dibuja con el mínimo de una hora y
        // rotularlo con el dato declararía un eje que no es el del dibujo (ver `ComprehensionScatter`).
        xAxis = { top -> stringResource(R.string.stats_card_retention_axis_x, top) },
        description = pluralStringResource(
            R.plurals.stats_card_retention_description,
            dots.size,
            dots.size,
            dots.count { it.marked },
            comprehensionRangeText(dots),
        ),
        yTop = 1.0,
    )
    ComprehensionDotKey()
    val late = dots.count { it.marked }
    if (late > 0) CardNote(pluralStringResource(R.plurals.stats_card_retention_late, late, late))
}

/** Una ventana: su nombre, lo que es de ella —de las tres maneras— y su censo. */
@Composable
private fun RetentionWindowRow(window: RetentionWindowSeries) {
    Column(
        Modifier.fillMaxWidth().padding(top = ROW_GAP),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(windowName(window.group), style = MaterialTheme.typography.titleSmall)
        when (val series = window) {
            is RetentionWindowSeries.Measurable -> {
                val mean = series.mean
                if (mean == null) {
                    // Pedida y sin ningún punto todavía: «aún no hay nada medido», que no es un 0.
                    CardNote(stringResource(R.string.stats_card_retention_measurable_empty))
                } else {
                    CardFigure(
                        stringResource(R.string.stats_card_retention_mean),
                        stringResource(
                            R.string.stats_card_retention_mean_value,
                            percentText(mean.comprehensionRaw),
                            mean.points,
                        ),
                    )
                }
                CensusNote(series.census)
            }

            is RetentionWindowSeries.NeverAsked -> {
                CardNote(stringResource(R.string.stats_card_retention_never_asked))
                if (series.elapsedWithoutNotice > 0) {
                    CardNote(
                        pluralStringResource(
                            R.plurals.stats_card_retention_without_notice,
                            series.elapsedWithoutNotice,
                            series.elapsedWithoutNotice,
                        ),
                    )
                }
            }

            is RetentionWindowSeries.BelowFloor -> {
                CardNote(
                    stringResource(
                        R.string.stats_card_retention_below_floor,
                        series.mostItemsPossible,
                        series.floor,
                    ),
                )
                series.census?.let { CensusNote(it) }
            }
        }
    }
}

/**
 * El censo de una ventana: el denominador y qué fue de cada prueba pedida. Los recuentos de una ventana con
 * cita —las pedidas y las que vencieron sin aviso— son de la **ventana** y van iguales en sus dos filas: no
 * se suman (`RetentionCensus`).
 */
@Composable
private fun CensusNote(census: RetentionCensus) {
    CardNote(
        stringResource(
            R.string.stats_card_retention_census,
            census.requested,
            census.answered,
            census.unscored,
            census.inCount,
            census.late,
            census.withoutKnownDelay,
            census.excludedFromAnalysis,
        ),
    )
    // null es «esta ventana no se avisa» y no un 0 de avisos: la inmediata la responde el lector al
    // terminar y la de diez minutos la sirve la propia sesión.
    val notified = census.notified
    if (notified != null) {
        CardNote(stringResource(R.string.stats_card_retention_notified, notified, census.requested))
    }
    if (census.elapsedWithoutNotice > 0) {
        CardNote(
            pluralStringResource(
                R.plurals.stats_card_retention_without_notice,
                census.elapsedWithoutNotice,
                census.elapsedWithoutNotice,
            ),
        )
    }
    // Solo si las hay (G596): una sonda respondida tras releer su trozo en páginas no está en la curva, y sin
    // esto la diferencia entre pedidas y respondidas se leería como sondas que nadie contestó.
    if (census.rereadInPages > 0) {
        CardNote(
            pluralStringResource(
                R.plurals.stats_card_retention_reread_in_pages,
                census.rereadInPages,
                census.rereadInPages,
            ),
        )
    }
    when (val reach = census.reach) {
        CensusReach.Complete -> Unit
        is CensusReach.Capped ->
            CardNote(stringResource(R.string.stats_card_retention_capped, reach.limit, reach.from.asCensusDate()))
    }
}

/**
 * El nombre de una ventana **con el dentro/fuera de plazo pegado** cuando la ventana es una cita: «24 h» de
 * una respuesta que llegó a las 40 h la presentaría como una medida de 24 h, que es justo lo que
 * `RetentionGroup` existe para impedir. Las dos ventanas sin cita no tienen plazo que incumplir y no llevan
 * sufijo.
 */
@Composable
private fun windowName(group: RetentionGroup): String {
    val name = stringResource(bucketLabel(group.bucket))
    if (RetentionWindows.nominalOf(group.bucket) == null) return name
    return stringResource(
        if (group.late) R.string.stats_card_retention_out_of_time else R.string.stats_card_retention_in_time,
        name,
    )
}

@StringRes
private fun bucketLabel(bucket: DelayBucket): Int = when (bucket) {
    DelayBucket.IMMEDIATE -> R.string.stats_card_retention_immediate
    DelayBucket.MIN_10 -> R.string.stats_card_retention_min_10
    DelayBucket.HOURS_24 -> R.string.stats_card_retention_hours_24
    DelayBucket.DAYS_7 -> R.string.stats_card_retention_days_7
}

/** El retraso en horas, que es el eje: se saca de los minutos para que diez minutos no caigan en 0. */
private fun Duration.asHours(): Double = toMinutes() / MINUTES_IN_HOUR

private fun Instant.asCensusDate(): String = CENSUS_DATE.format(atZone(ZoneId.systemDefault()))

private const val MINUTES_IN_HOUR = 60.0
private val CENSUS_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT)
private val ROW_GAP = 6.dp
