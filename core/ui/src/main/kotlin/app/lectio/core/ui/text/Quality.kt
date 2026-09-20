package app.lectio.core.ui.text

import kotlin.math.floor

/**
 * La calidad de la extracción (docs/05 §7) tal como se enseña: un **porcentaje entero**.
 *
 * El informe la da como proporción de 0 a 1 (`ExtractionQualityReport.score`), y la revisión de la
 * importación la escribía con dos decimales («0,61») mientras la ficha del texto decía «(61 %)»: la
 * misma medida en dos unidades. Dos decimales, además, prometen una precisión que la medida no
 * tiene —la fórmula está sin calibrar y sus pesos son una hipótesis de la app—, así que la única
 * forma de decirla es el porcentaje, y sale de aquí para que las dos pantallas no puedan separarse.
 *
 * Se **trunca**, no se redondea: el umbral del aviso es 0,8 (`QualityConfig.DEFAULT_LOW_THRESHOLD`),
 * y redondeando, una puntuación de 0,798 —baja, con su aviso y con la sesión marcada
 * `extractionQualityLow`— se escribía «80 %» justo al lado de un aviso de estar por debajo del 80 %.
 * Truncar mantiene la regla del resto del KDoc: la cifra nunca promete más de lo que hay.
 *
 * El [TOLERANCE] es contra el binario, no contra la medida: 0,29 × 100 es 28,999999999999996 en
 * coma flotante y truncar a secas diría «28 %». Es siete órdenes de magnitud menor que el 0,01 que
 * separa un porcentaje del siguiente, así que solo mueve la cifra de una puntuación que ya era
 * exactamente el borde: 0,799 sigue siendo «79 %».
 */
fun extractionQualityPercent(score: Double): Int = floor(score.coerceIn(0.0, 1.0) * PERCENT + TOLERANCE).toInt()

private const val PERCENT = 100

/** Margen contra el error de representación de los `Double`, no contra la medida. */
private const val TOLERANCE = 1e-9
