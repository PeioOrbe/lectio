package app.lectio.core.ui.text

import kotlin.math.roundToInt

/**
 * La calidad de la extracción (docs/05 §7) tal como se enseña: un **porcentaje entero**.
 *
 * El informe la da como proporción de 0 a 1 (`ExtractionQualityReport.score`), y la revisión de la
 * importación la escribía con dos decimales («0,61») mientras la ficha del texto decía «(61 %)»: la
 * misma medida en dos unidades. Dos decimales, además, prometen una precisión que la medida no
 * tiene —la fórmula está sin calibrar y sus pesos son una hipótesis de la app—, así que la única
 * forma de decirla es el porcentaje, y sale de aquí para que las dos pantallas no puedan separarse.
 */
fun extractionQualityPercent(score: Double): Int = (score.coerceIn(0.0, 1.0) * PERCENT).roundToInt()

private const val PERCENT = 100
