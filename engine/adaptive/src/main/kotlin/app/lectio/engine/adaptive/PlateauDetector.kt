package app.lectio.engine.adaptive

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Lo que dice la regresión sobre la serie de velocidades sostenibles (docs/04 §6.5). */
data class PlateauResult(
    val detected: Boolean,
    /** WPM por sesión que gana la velocidad sostenible; `null` con menos de tres puntos. */
    val slopePerSession: Double?,
    /** La media de la ventana, solo cuando hay meseta: es lo que se guarda en `plateauWpm`. */
    val plateauWpm: Int?,
) {
    companion object {
        val NONE = PlateauResult(detected = false, slopePerSession = null, plateauWpm = null)
    }
}

/**
 * Capa MACRO, primera mitad: la detección de meseta de docs/04 §6.5. Regresión lineal sobre la
 * velocidad sostenible de las últimas [AdaptiveConfig.plateauWindow] sesiones del bucket; si la
 * pendiente no difiere significativamente de 0 —con la dispersión propia del histórico—, meseta.
 *
 * Dos criterios, y basta con uno:
 * - **Estadístico**, el del documento: la *t* de Student bilateral al 95 % con `n − 2` grados de
 *   libertad, `|pendiente / SE(pendiente)| < t crítico`. Una serie exactamente plana no tiene
 *   error típico y es una meseta por definición; una exactamente lineal con pendiente, tampoco lo
 *   tiene y no lo es.
 * - **Práctico** (🟦 [AdaptiveConfig.plateauSlopeTolerance]): la ganancia en toda la ventana,
 *   `|pendiente| · (n − 1)`, no llega a una fracción de la media. Hace falta porque la serie que
 *   entra no es ruidosa sino **suave**: cada punto es la velocidad sostenible de una curva
 *   reajustada sobre una ventana de observaciones que se solapa casi entera con la anterior, así
 *   que los residuos son minúsculos y la *t* declara tendencia con derivas de un 0,1 % por
 *   sesión, que no son ninguna. Sin él, la meseta no se detectaría cuando de verdad la hay.
 *
 * Con menos puntos que la ventana no se decide: sin ocho sesiones no hay meseta.
 */
object PlateauDetector {

    fun detect(
        sustainableWpms: List<Int>,
        config: AdaptiveConfig,
    ): PlateauResult {
        if (sustainableWpms.size < config.plateauWindow) return PlateauResult.NONE
        val y = sustainableWpms.takeLast(config.plateauWindow).map { it.toDouble() }
        val n = y.size
        val xMean = (n - 1) / 2.0
        val yMean = y.average()
        var sxx = 0.0
        var sxy = 0.0
        for (i in 0 until n) {
            val dx = i - xMean
            sxx += dx * dx
            sxy += dx * (y[i] - yMean)
        }
        val slope = sxy / sxx
        var sse = 0.0
        for (i in 0 until n) {
            val r = y[i] - (yMean + slope * (i - xMean))
            sse += r * r
        }
        val statisticallyFlat = if (sse <= EXACT_FIT) {
            slope == 0.0
        } else {
            val standardError = sqrt(sse / (n - 2) / sxx)
            abs(slope / standardError) < criticalT(n - 2)
        }
        val practicallyFlat = abs(slope) * (n - 1) <= config.plateauSlopeTolerance * abs(yMean)
        val flat = statisticallyFlat || practicallyFlat
        return PlateauResult(
            detected = flat,
            slopePerSession = slope,
            plateauWpm = if (flat) yMean.roundToInt() else null,
        )
    }

    /**
     * *t* crítico bilateral al 95 % por grados de libertad, de 3 a 30; por encima, el valor
     * asintótico. La ventana por defecto da 6 g.l. → 2,447.
     */
    fun criticalT(degreesOfFreedom: Int): Double {
        require(degreesOfFreedom >= 1) { "la t de Student necesita al menos un grado de libertad: $degreesOfFreedom" }
        return when {
            degreesOfFreedom < FIRST_TABULATED -> T_BELOW_TABLE[degreesOfFreedom - 1]
            degreesOfFreedom - FIRST_TABULATED < T_TABLE.size -> T_TABLE[degreesOfFreedom - FIRST_TABULATED]
            else -> T_ASYMPTOTIC
        }
    }

    /** Residuos por debajo de esto son redondeo, no dispersión. */
    private const val EXACT_FIT = 1e-9

    private const val FIRST_TABULATED = 3
    private const val T_ASYMPTOTIC = 1.960

    /** 1 y 2 g.l., por completitud: la ventana mínima ya da 1. */
    private val T_BELOW_TABLE = doubleArrayOf(12.706, 4.303)

    @Suppress("MagicNumber") // la tabla de la t de Student, grado a grado, de 3 a 30
    private val T_TABLE = doubleArrayOf(
        3.182, 2.776, 2.571, 2.447, 2.365, 2.306, 2.262, 2.228, 2.201, 2.179,
        2.160, 2.145, 2.131, 2.120, 2.110, 2.101, 2.093, 2.086, 2.080, 2.074,
        2.069, 2.064, 2.060, 2.056, 2.052, 2.048, 2.045, 2.042,
    )
}
