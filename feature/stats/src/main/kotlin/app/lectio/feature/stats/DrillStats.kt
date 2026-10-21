package app.lectio.feature.stats

import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillType
import app.lectio.core.ui.text.DrillThresholdLabel
import app.lectio.domain.DrillProgress
import app.lectio.engine.drills.levels.DrillLevels

/*
 * El apartado «Ejercicios» de las estadísticas (docs/07 §4–§5 y §8.3, docs/04 §8.1): de cada ejercicio,
 * su último umbral y cuántas pasadas lleva, y una tendencia solo con cinco pasadas comparables o más. No
 * se cruza con la lectura: esa correlación es de la tarjeta «Ejercicios» del panel (docs/07 §8.2, fase 7),
 * y la pantalla lo deja con su aviso de docs/01 §2.6.
 */

/**
 * Un ejercicio con alguna pasada.
 *
 * @property passes todas sus pasadas guardadas, libres y de sesión, cuenten o no.
 * @property last el último umbral **que cuenta** —con el periodo de fotograma declarado y sin pararse por
 *   ensayos marcados (`PassOutcome.counts`)—, con el nivel en que se midió: los umbrales de niveles
 *   distintos no se comparan (docs/04 §8.1). null si ninguna cuenta.
 * @property measures los umbrales que se comparan con el último y son una medida: de pasadas del mismo
 *   nivel, con el mismo método de distancia si son grados, que cuentan (`DrillProgress.series`), y ni
 *   «sin umbral» ni un límite censurado, que no son un número.
 * @property trend la recta ajustada a esos umbrales, solo si son [MIN_TREND_POINTS] o más (docs/07 §8.3).
 */
data class DrillStat(
    val type: DrillType,
    val passes: Int,
    val last: LastThreshold?,
    val measures: Int,
    val trend: ThresholdTrend?,
)

/** Un umbral con el nivel en que se midió: A–G en el campo visual, el número en los demás. */
data class LastThreshold(
    val levelName: String,
    val label: DrillThresholdLabel,
)

/**
 * La tendencia de una serie de umbrales: la recta de mínimos cuadrados sobre su orden, en la unidad del
 * umbral, de su valor en la primera pasada ([from]) a su valor en la última ([to]). Describe la serie;
 * no dice si eso es mejorar ni por qué (P2).
 *
 * @property points las medidas sobre las que se ajustó.
 */
data class ThresholdTrend(
    val from: Double,
    val to: Double,
    val points: Int,
)

/** Menos puntos no hacen una tendencia (docs/07 §8.3: «No muestra tendencias con menos de 5 puntos»). */
const val MIN_TREND_POINTS = 5

/** El orden de la lista: el campo visual y las columnas, y los de docs/07 §5 en su orden. */
val DRILL_ORDER: List<DrillType> = listOf(
    DrillType.VISUAL_FIELD,
    DrillType.COLUMN_SWITCH,
    DrillType.ODD_ONE_OUT,
    DrillType.TARGET_DETECTION,
    DrillType.NUMBER_FLASH,
    DrillType.LETTER_FLASH,
    DrillType.COUNTING,
    DrillType.WORD_GROUP_FLASH,
    DrillType.AGREEMENT,
    DrillType.SCATTERED_SERIES,
)

/** Los ejercicios con alguna pasada, en [DRILL_ORDER], de sus historiales en orden cronológico. */
fun drillStatsOf(histories: Map<DrillType, List<DrillResultRecord>>): List<DrillStat> = DRILL_ORDER.mapNotNull { type ->
    histories[type].orEmpty().filter { it.drillType == type }.takeIf { it.isNotEmpty() }?.let { drillStatOf(type, it) }
}

private fun drillStatOf(
    type: DrillType,
    history: List<DrillResultRecord>,
): DrillStat {
    val last = history.lastOrNull { DrillProgress.outcomeOf(it).counts }
    val series = last?.let { DrillProgress.series(history, type, it.level, it.eyeDistanceMethod) }.orEmpty()
    val measures = series.mapNotNull { DrillThresholdLabel.of(it) }.filter { it.isMeasure }.mapNotNull { it.value }
    return DrillStat(
        type = type,
        passes = history.size,
        last = last?.let { record ->
            DrillThresholdLabel.of(record)?.let { label ->
                LastThreshold(DrillLevels.name(type, record.level.coerceIn(1, DrillLevels.count(type))), label)
            }
        },
        measures = measures.size,
        trend = trendOf(measures),
    )
}

/** La recta de mínimos cuadrados sobre el orden de [values], o null con menos de [MIN_TREND_POINTS]. */
internal fun trendOf(values: List<Double>): ThresholdTrend? {
    if (values.size < MIN_TREND_POINTS) return null
    val n = values.size
    val meanX = (n - 1) / 2.0
    val meanY = values.average()
    val sxx = values.indices.sumOf { (it - meanX) * (it - meanX) }
    val sxy = values.indices.sumOf { (it - meanX) * (values[it] - meanY) }
    val slope = sxy / sxx
    return ThresholdTrend(from = meanY - slope * meanX, to = meanY + slope * (n - 1 - meanX), points = n)
}
