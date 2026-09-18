package app.lectio.engine.scheduling

import kotlin.math.abs

/**
 * Registro de lo que ocurrió, no de lo que se pidió (docs/02 §2.3): para cada ítem que aparece,
 * el instante de bloque del fotograma en que apareció de verdad. Al cerrar el bloque se calculan
 * el error medio y el jitter **sobre instantes absolutos**: el percentil 95 de
 * |instante real − instante nominal|. Sobre duraciones sueltas se escondería la deriva: un error
 * sistemático de 7,6 ms por palabra pasa el umbral palabra a palabra, pero sobre instantes lo
 * supera a la cuarta.
 *
 * Los instantes son de bloque: sin pausas, que el reloj no cuenta ([PresentationClock]). El
 * primer ítem de cada tramo define el origen del tramo y su error es 0 por construcción: no entra
 * en las estadísticas, porque con muchos retrocesos diluiría el jitter.
 *
 * [onShown] se llama desde el bucle de fotograma y no asigna memoria: [reserve] amplía la
 * capacidad al abrir cada tramo, fuera del fotograma.
 *
 * @param totalItems ítems del texto entero, no del tramo: los ítems se registran por su índice
 *   en el texto.
 */
class TimingRecorder(
    private val totalItems: Int,
    val frameNanos: Long,
) {
    private var capacity = totalItems + INITIAL_SLACK
    private var items = IntArray(capacity)
    private var actual = LongArray(capacity)
    private var nominal = LongArray(capacity)
    private var nominalDuration = LongArray(capacity)

    /** Fin de cada aparición, en tiempo de bloque; -1 mientras sigue en pantalla. */
    private var ends = LongArray(capacity)
    private var truncated = BooleanArray(capacity)
    private var tramoFirst = BooleanArray(capacity)
    private var size = 0

    private val shown = BooleanArray(totalItems)
    private var scheduler: PresentationScheduler? = null
    private var tramoStart = 0L
    private var pendingTramoFirst = false

    /** Número de apariciones registradas. */
    val eventCount: Int get() = size

    /** Asegura sitio para [extra] apariciones más. Se llama al abrir un tramo, nunca en un fotograma. */
    fun reserve(extra: Int) {
        if (size + extra > capacity) grow(size + extra + INITIAL_SLACK)
    }

    /**
     * Empieza un tramo en el instante de bloque [tramoStartNanos]. Si había un ítem en pantalla,
     * su duración real queda cortada por el salto y no se compara con la nominal.
     */
    fun beginTramo(
        scheduler: PresentationScheduler,
        tramoStartNanos: Long,
    ) {
        require(scheduler.totalItems == totalItems) {
            "el tramo es de un texto de ${scheduler.totalItems} ítems y el registro de $totalItems"
        }
        if (size > 0 && ends[size - 1] < 0) {
            ends[size - 1] = tramoStartNanos
            truncated[size - 1] = true
        }
        reserve(scheduler.itemCount)
        this.scheduler = scheduler
        tramoStart = tramoStartNanos
        pendingTramoFirst = true
    }

    /** El ítem [item] apareció en el fotograma del instante de bloque [elapsedNanos]. */
    fun onShown(
        item: Int,
        elapsedNanos: Long,
    ) {
        val s = checkNotNull(scheduler) { "onShown antes de beginTramo" }
        if (size == capacity) grow(capacity * 2) // solo si no se reservó: no debería pasar
        if (size > 0 && ends[size - 1] < 0) ends[size - 1] = elapsedNanos
        items[size] = item
        actual[size] = elapsedNanos
        nominal[size] = tramoStart + s.nominalOnsetOf(item)
        nominalDuration[size] = s.nominalDurationOf(item)
        ends[size] = -1
        truncated[size] = false
        tramoFirst[size] = pendingTramoFirst
        pendingTramoFirst = false
        size++
        shown[item] = true
    }

    /** El bloque terminó en el instante [elapsedNanos]: cierra la duración real del último ítem. */
    fun finish(elapsedNanos: Long) {
        if (size > 0 && ends[size - 1] < 0) ends[size - 1] = elapsedNanos
    }

    /** Si el ítem [item] llegó a verse alguna vez en este bloque. */
    fun wasShown(item: Int): Boolean = shown[item]

    /** Error de instante de la aparición [event]: real − nominal, en ns. */
    fun onsetErrorNanos(event: Int): Long = actual[event] - nominal[event]

    /** Duración real de la aparición [event], o -1 si no se conoce: sigue en pantalla o la cortó un salto. */
    fun actualDurationNanos(event: Int): Long =
        if (truncated[event] || ends[event] < 0) -1 else ends[event] - actual[event]

    fun report(): TimingReport {
        val measured = (0 until size).filter { !tramoFirst[it] }
        if (measured.isEmpty()) return TimingReport(0, 0, 0, 0, 0, frameNanos)
        val n = measured.size
        val errors = LongArray(n) { onsetErrorNanos(measured[it]) }
        val absolute = LongArray(n) { abs(errors[it]) }.also { it.sort() }
        // percentil 95 por rango más cercano: el valor en la posición ceil(0,95·n)
        val p95 = absolute[(P95_PERCENT * n + PERCENT - 1) / PERCENT - 1]
        return TimingReport(
            eventCount = n,
            meanAbsErrorNanos = absolute.sum() / n,
            meanSignedErrorNanos = errors.sum() / n,
            p95AbsErrorNanos = p95,
            maxAbsErrorNanos = absolute.last(),
            frameNanos = frameNanos,
        )
    }

    /**
     * Las apariciones que se guardan en `presentation_sample` (docs/03 §2.4): una de cada
     * [sampleRate] ítems, más todas las que se desviaron del instante nominal más de un fotograma.
     */
    fun samples(sampleRate: Int): List<TimingSample> {
        require(sampleRate >= 1) { "tasa de muestreo no positiva: $sampleRate" }
        return (0 until size)
            .filter { items[it] % sampleRate == 0 || abs(onsetErrorNanos(it)) > frameNanos }
            .map {
                TimingSample(
                    item = items[it],
                    nominalDurationNanos = nominalDuration[it],
                    actualDurationNanos = actualDurationNanos(it),
                    nominalOnsetNanos = nominal[it],
                    onsetOffsetNanos = actual[it],
                )
            }
    }

    private fun grow(newCapacity: Int) {
        capacity = newCapacity
        items = items.copyOf(capacity)
        actual = actual.copyOf(capacity)
        nominal = nominal.copyOf(capacity)
        nominalDuration = nominalDuration.copyOf(capacity)
        ends = ends.copyOf(capacity)
        truncated = truncated.copyOf(capacity)
        tramoFirst = tramoFirst.copyOf(capacity)
    }

    private companion object {
        const val INITIAL_SLACK = 64
        const val P95_PERCENT = 95
        const val PERCENT = 100
    }
}

/**
 * Resumen del timing de un bloque (docs/03 §2.4: `timingErrorMeanNanos`, `timingJitterP95Nanos`).
 * El error medio que se guarda es el absoluto; el firmado dice si hay un sesgo constante.
 * [eventCount] cuenta las apariciones medidas: todas menos la primera de cada tramo.
 */
data class TimingReport(
    val eventCount: Int,
    val meanAbsErrorNanos: Long,
    val meanSignedErrorNanos: Long,
    val p95AbsErrorNanos: Long,
    val maxAbsErrorNanos: Long,
    val frameNanos: Long,
) {
    /**
     * El bloque es válido para análisis si el jitter p95 no pasa de 1,5 fotogramas (docs/02 §2.3).
     * Si lo pasa, cuenta como entrenamiento pero se excluye de los experimentos.
     */
    val timingValid: Boolean get() = p95AbsErrorNanos * 2 <= frameNanos * 3

    val p95Frames: Double get() = p95AbsErrorNanos.toDouble() / frameNanos
    val meanAbsFrames: Double get() = meanAbsErrorNanos.toDouble() / frameNanos
}

/** Una fila de `presentation_sample` en lo que toca al tiempo; la interfaz añade el resto. */
data class TimingSample(
    val item: Int,
    val nominalDurationNanos: Long,
    /** -1 si no se conoce (la aparición la cortó un salto). */
    val actualDurationNanos: Long,
    /** Instante nominal sin cuantizar, desde el inicio del bloque. */
    val nominalOnsetNanos: Long,
    /** Instante real, desde el inicio del bloque y sin pausas. */
    val onsetOffsetNanos: Long,
)
