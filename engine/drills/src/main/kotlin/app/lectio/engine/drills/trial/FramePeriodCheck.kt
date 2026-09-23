package app.lectio.engine.drills.trial

import kotlin.math.abs

/**
 * Si el periodo real del display, medido durante los puntos de fijación de una pasada, es el
 * declarado (`drill_result.timingValid`, docs/fase-6-diseno.md §6).
 *
 * La comprobación por ensayo ([TrialRun.evaluate]) cuenta fotogramas con el periodo **declarado**:
 * si el display va de verdad a otro ritmo —refresco adaptativo, ahorro de batería, el
 * `displayRefreshHz` leído antes de que el modo pedido se aplique—, un estímulo de 3 fotogramas
 * declarados a 60 Hz puede verse 6 a 120 Hz y durar lo pedido en tiempo, y ningún ensayo sale
 * marcado; pero todos los milisegundos de la pasada estarían mal. Esto lo detecta con la mediana
 * de los intervalos entre fotogramas de las fijaciones, que resiste los fotogramas perdidos
 * sueltos (un intervalo de dos periodos) mientras sean menos de la mitad.
 *
 * @property medianIntervalNanos la mediana medida, o null si no hubo ningún intervalo.
 * @property tolerance la desviación relativa admitida (🟦, ver [DEFAULT_TOLERANCE]).
 */
data class FramePeriodVerdict(
    val declaredFrameNanos: Long,
    val medianIntervalNanos: Long?,
    val intervalCount: Int,
    val tolerance: Double,
    val minIntervals: Int,
) {
    /** (mediana − declarado) / declarado; null sin intervalos. */
    val relativeDeviation: Double?
        get() = medianIntervalNanos?.let { (it - declaredFrameNanos).toDouble() / declaredFrameNanos }

    /** Hay bastantes intervalos y su mediana está dentro de la tolerancia. */
    val valid: Boolean
        get() = intervalCount >= minIntervals && relativeDeviation?.let { abs(it) <= tolerance } == true
}

/** La comprobación del periodo real de una pasada; ver [FramePeriodVerdict]. */
object FramePeriodCheck {
    /**
     * 🟦 La mediana puede separarse del periodo declarado un 2 % como mucho. Por qué ese número:
     * - los modos de refresco entre los que un móvil puede saltar (48, 50, 60, 72, 90, 96, 120,
     *   144, 165 Hz) distan un 4 % como poco (48 frente a 50): cualquier cambio de modo lo supera;
     * - el periodo declarado a partir de `refreshRate` difiere del real un 0,1 % en los displays de
     *   59,94 Hz, y la mediana de cientos de intervalos con ±0,5 ms de ruido tiene un error típico
     *   por debajo del 0,5 % a 120 Hz: una pasada buena no se invalida por azar;
     * - un 2 % de error en el periodo es un 2 % en los milisegundos: 1 ms en un umbral de 50 ms,
     *   muy por debajo de un fotograma.
     */
    const val DEFAULT_TOLERANCE = 0.02

    /** 🟦 Por debajo de 20 intervalos (menos de una fijación de 500 ms a 60 Hz) no se afirma nada. */
    const val DEFAULT_MIN_INTERVALS = 20

    /** Evalúa los intervalos [intervalsNanos] de todas las fijaciones de una pasada. */
    fun evaluate(
        intervalsNanos: Collection<Long>,
        declaredFrameNanos: Long,
        tolerance: Double = DEFAULT_TOLERANCE,
        minIntervals: Int = DEFAULT_MIN_INTERVALS,
    ): FramePeriodVerdict {
        require(declaredFrameNanos > 0) { "periodo declarado no positivo: $declaredFrameNanos" }
        require(tolerance >= 0.0) { "tolerancia negativa: $tolerance" }
        return FramePeriodVerdict(
            declaredFrameNanos = declaredFrameNanos,
            medianIntervalNanos = if (intervalsNanos.isEmpty()) null else median(intervalsNanos),
            intervalCount = intervalsNanos.size,
            tolerance = tolerance,
            minIntervals = minIntervals,
        )
    }

    /** La mediana; con un número par de valores, la media de los dos centrales (redondeada hacia abajo). */
    fun median(values: Collection<Long>): Long {
        require(values.isNotEmpty()) { "la mediana de nada" }
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else Math.floorDiv(sorted[mid - 1] + sorted[mid], 2L)
    }
}
