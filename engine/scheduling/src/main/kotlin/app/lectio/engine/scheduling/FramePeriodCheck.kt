package app.lectio.engine.scheduling

import kotlin.math.abs

/**
 * Si el periodo real del display, medido mientras se presenta, es el declarado. Lo usan **los dos
 * sitios que presentan**: una pasada de un ejercicio, con los intervalos de sus puntos de fijación
 * (`drill_result.timingValid`, docs/fase-6-diseno.md §6), y el lector y el marcapasos del modo 1, con
 * los de todo el fragmento ([FrameIntervals], `session_block.framePeriodNanos`). Vive aquí, con la
 * línea temporal, porque es la misma pregunta en los dos: si el refresco declarado no es el real,
 * `frameNanos` miente y con él todos los milisegundos.
 *
 * En la lectura, el jitter de [TimingReport] **no lo ve**: compara los instantes reales con una línea
 * temporal cuantizada con ese mismo periodo declarado, así que un display a 90 Hz declarado a 60 deja
 * los onsets a menos de un fotograma del nominal y el bloque pasa por válido mientras el WPM
 * renormalizado y los milisegundos por palabra están mal en la misma proporción.
 *
 * La comprobación por ensayo (`TrialRun.evaluate`) cuenta fotogramas con el periodo **declarado** y
 * mira además que cada exposición dure lo pedido en tiempo, con `TrialRun.CADENCE_TOLERANCE_NANOS`
 * de tolerancia; un display que va a otro ritmo con una razón no entera —declarado a 60 Hz y
 * yendo a 90, 50 o 48— deja exposiciones que no duran lo pedido, y esos ensayos salen marcados.
 * Lo que la comprobación por ensayo no ve es un ritmo que cuadra: a 120 Hz declarado a 60, un
 * estímulo de 3 fotogramas son 6 refrescos y dura exactamente lo pedido, así que ningún ensayo se
 * marca y los milisegundos son correctos, pero la rejilla de la escalera —un fotograma declarado
 * por casilla— no es la del display, y `frameNanos` y los fotogramas guardados no describen los
 * refrescos que hubo. Ni un desvío más pequeño que la tolerancia: a 96 Hz declarado a 90, un
 * fotograma se separa 0,7 ms. Esto lo detecta con la mediana de los intervalos entre fotogramas
 * de las fijaciones, que resiste los fotogramas perdidos sueltos (un intervalo de dos periodos)
 * mientras sean menos de la mitad.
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

/** La comprobación del periodo real de lo que se presentó; ver [FramePeriodVerdict]. */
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
