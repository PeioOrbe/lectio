package app.lectio.feature.stats

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.lectio.core.designsystem.theme.ClaimKind
import app.lectio.core.model.DrillType
import app.lectio.core.ui.claim.ClaimNote
import app.lectio.core.ui.text.DrillThresholdKind
import app.lectio.core.ui.text.DrillThresholdLabel
import app.lectio.core.ui.text.drillThresholdValueText
import app.lectio.core.ui.text.drillTypeLabel
import app.lectio.domain.DashboardTrend
import app.lectio.domain.DrillCard
import app.lectio.domain.DrillThresholdPoint
import app.lectio.engine.drills.levels.DrillLevels
import app.lectio.engine.drills.staircase.ParameterUnit
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * «Ejercicios» (docs/07 §8.2), una tarjeta por ejercicio con alguna pasada: **dos series sobre el mismo eje
 * de tiempo y ningún coeficiente**.
 *
 * **No hay coeficiente de correlación ni valor p**, y no es un olvido: con el suelo de cinco puntos de
 * docs/07 §8.3 un coeficiente sería ruido con tres decimales, y docs/10 §131 recomienda no dar un valor p
 * con N = 1. La tarjeta **no afirma que una serie explique la otra**: enseña si se mueven juntas y deja la
 * conclusión al lector, con el aviso 🟩 de docs/01 §2.6 —lo habitual es mejorar en la tarea entrenada y no
 * en otras—, que el tipo trae como campo (`DrillCard.requiresTransferWarning`) para que haya que leerlo.
 *
 * Las dos series tienen **escalas distintas** y la tarjeta lo dice: se puede comparar la forma, no los
 * valores. La segunda es la **velocidad efectiva** (`wpm × comprensión`, docs/04 §7.2), que es la medida de
 * lectura que lleva su comprensión dentro y por eso puede ir aquí sin saltarse la regla 2; su etiqueta 🟦 de
 * P2 la pone el anfitrión una vez en la pantalla, que es donde docs/07 §7.2 la pide. Y dice **con qué
 * fórmula** se midió: las dos elegibles en Ajustes (docs/10 §122d) dan números distintos del mismo par de
 * velocidad y comprensión, así que mezclarlas daría una forma que no es del lector (`SameScoreFormula`).
 *
 * Y lleva su denominador: **todas** las pasadas guardadas, cuántas están dibujadas y, de las que no, el
 * motivo de cada una (`LeftOutPasses`); un umbral contra un extremo de la rejilla se dibuja **hueco**,
 * porque es un límite y no una medida (docs/01 §2.13).
 */
@Composable
fun CardDrill(
    card: DrillCard,
    modifier: Modifier = Modifier,
) {
    val unit = unitOf(card.thresholds)
    val title = pluralStringResource(
        R.plurals.stats_card_drill_heading,
        card.passes,
        stringResource(drillTypeLabel(card.type)),
        levelName(card.type, card.level),
        card.passes,
    )
    CardFrame(title, modifier) {
        if (card.thresholds.isEmpty()) {
            // Ninguna pasada dejó umbral comparable: se dice, y no se dibuja una serie plana en el 0.
            CardNote(stringResource(R.string.stats_card_drill_no_thresholds))
        } else {
            DrillPlot(card = card, unit = unit)
        }
        DrillTrendNote(card = card, unit = unit)
        LeftOutPassesNote(card)
        CardNote(stringResource(R.string.stats_card_drills_no_coefficient))
        if (card.requiresTransferWarning) {
            ClaimNote(ClaimKind.EVIDENCE, stringResource(R.string.stats_card_drills_evidence))
        }
    }
}

/** Las dos series: los umbrales del ejercicio y la velocidad efectiva de las lecturas del mismo periodo. */
@Composable
private fun DrillPlot(
    card: DrillCard,
    unit: ParameterUnit?,
) {
    val thresholds = card.thresholds.map {
        SeriesDot(x = it.at.epochSecond.toDouble(), y = it.value, limit = it.isLimit)
    }
    val reading = card.reading.map { SeriesDot(x = it.at.epochSecond.toDouble(), y = it.effectiveWpm) }
    CardNote(thresholdAxisText(card, unit))
    TwoSeriesPlot(
        first = thresholds,
        second = reading,
        invertFirst = unit == ParameterUnit.FRAMES,
        description = stringResource(
            R.string.stats_card_drill_description,
            pluralStringResource(R.plurals.stats_card_drill_description_thresholds, thresholds.size, thresholds.size),
            pluralStringResource(R.plurals.stats_card_drill_description_readings, reading.size, reading.size),
        ),
    )
    if (reading.isEmpty()) {
        // Ni «de 0 a 0 sobre 0 lecturas»: no hay ninguna lectura medida en el periodo, y eso es lo que se
        // dice. Un eje que va de cero a cero se lee como una medida plana (docs/00 P1).
        CardNote(stringResource(R.string.stats_card_drill_no_reading))
    } else {
        CardNote(
            stringResource(
                R.string.stats_card_drill_axis_reading,
                // El tope que el dibujo usa de verdad, no el máximo pelado: por debajo del suelo del
                // eje los dos dejan de coincidir y el rótulo declararía un eje que no es el pintado.
                seriesAxisTop(reading).roundToInt(),
                reading.size,
            ),
        )
    }
    ScoreFormulaNote(card.scoreFormulaId, card.otherScoreFormula, card.unknownScoreFormula)
    CardNote(
        stringResource(
            R.string.stats_card_drill_axis_time,
            card.thresholds.first().at.asDrillDate(),
            card.thresholds.last().at.asDrillDate(),
        ),
    )
    if (unit == ParameterUnit.FRAMES) CardNote(stringResource(R.string.stats_card_drill_inverted))
}

/**
 * El eje de los umbrales, **en su unidad cuando se puede escribir**.
 *
 * No se puede en las exposiciones, y eso hay que decirlo en vez de escribir un número con la unidad
 * equivocada: `DrillThresholdPoint` trae el umbral tal como lo movió la escalera —**fotogramas**— y no su
 * duración (`DrillThreshold.millis`, que el agregado no lleva), y una exposición se enseña en milisegundos,
 * nunca en fotogramas, porque los fotogramas no se comparan entre pantallas de refresco distinto (docs/04
 * §8.1). Así que aquí la serie se dibuja por su forma y el valor exacto se lee en «Ejercicios», donde sale
 * de la fila de la pasada y no de este agregado.
 */
@Composable
private fun thresholdAxisText(
    card: DrillCard,
    unit: ParameterUnit?,
): String {
    val top = card.thresholds.maxOf { it.value }
    return if (unit == null || unit == ParameterUnit.FRAMES) {
        stringResource(R.string.stats_card_drill_axis_unreadable)
    } else {
        stringResource(R.string.stats_card_drill_axis_threshold, thresholdText(card.type, unit, top))
    }
}

/**
 * La recta sobre los umbrales que **son una medida** —los límites quedan fuera—, con el suelo de cinco de
 * docs/07 §8.3. Con una unidad que no se puede escribir aquí se dice cuántos puntos tiene la recta y no se
 * inventa un número con unidad: ver [thresholdAxisText].
 */
@Composable
private fun DrillTrendNote(
    card: DrillCard,
    unit: ParameterUnit?,
) {
    when (val trend = card.trend) {
        is DashboardTrend.NotEnoughPoints ->
            CardNote(stringResource(R.string.stats_card_no_trend, DashboardTrend.MIN_POINTS, trend.points))

        is DashboardTrend.Line ->
            if (unit == null || unit == ParameterUnit.FRAMES) {
                CardNote(stringResource(R.string.stats_card_drill_trend_unreadable, trend.points))
            } else {
                CardNote(
                    stringResource(
                        R.string.stats_card_trend,
                        trend.points,
                        thresholdText(card.type, unit, trend.from),
                        thresholdText(card.type, unit, trend.to),
                    ),
                )
            }
    }
}

/**
 * Las pasadas que no están dibujadas, **con el motivo de cada una** (docs/07 §8.3). Los seis recuentos van
 * juntos, porque `pasadas = umbrales + fuera` y así se ve de un vistazo que ninguna se ha perdido. El ahorro
 * de batería va aparte: **no** saca a una pasada de la serie, aunque sí deje fuera del análisis al paso de
 * una sesión que la contenga (docs/10 §106d).
 */
@Composable
private fun LeftOutPassesNote(card: DrillCard) {
    val leftOut = card.leftOut
    if (!leftOut.isEmpty) {
        CardNote(
            stringResource(
                R.string.stats_card_drill_left_out,
                leftOut.total,
                card.passes,
                leftOut.timingNotValid,
                leftOut.stoppedByFlagged,
                leftOut.otherLevel,
                leftOut.otherEyeDistance,
                leftOut.otherStimuli,
                leftOut.withoutThreshold,
                leftOut.unreadableUnit,
            ),
        )
    }
    if (card.passesWithPowerSave > 0) {
        CardNote(
            pluralStringResource(
                R.plurals.stats_card_drill_power_save,
                card.passesWithPowerSave,
                card.passesWithPowerSave,
            ),
        )
    }
}

/** La unidad de la serie, o null si las pasadas no coinciden o su unidad no es de esta versión del motor. */
private fun unitOf(thresholds: List<DrillThresholdPoint>): ParameterUnit? {
    val only = thresholds.map { it.unit }.distinct().singleOrNull() ?: return null
    return ParameterUnit.entries.firstOrNull { it.name == only }
}

/** Un valor en la unidad del umbral, como lo escribe el resumen de una pasada (`:core:ui`). */
@Composable
private fun thresholdText(
    type: DrillType,
    unit: ParameterUnit,
    value: Double,
): String = drillThresholdValueText(DrillThresholdLabel(DrillThresholdKind.of(type, unit), value), value)

/** El nombre del nivel: A–G en el campo visual, el número en los demás. */
private fun levelName(
    type: DrillType,
    level: Int,
): String = DrillLevels.name(type, level.coerceIn(1, DrillLevels.count(type)))

private fun Instant.asDrillDate(): String = DRILL_DATE.format(atZone(ZoneId.systemDefault()))

private val DRILL_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT)
