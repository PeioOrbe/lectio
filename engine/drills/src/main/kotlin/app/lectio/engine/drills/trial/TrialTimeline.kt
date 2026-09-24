package app.lectio.engine.drills.trial

import app.lectio.engine.scheduling.PresentationScheduler
import kotlin.math.floor

/** Lo que muestra cada ítem de la línea temporal de un ensayo (docs/07 §4 y §5). */
enum class TrialPhase {
    /** El punto de fijación: hay que mirarlo. Es siempre el ítem 0. */
    FIXATION,

    /** Un estímulo. El recuento y las columnas presentan una serie: varios ítems seguidos. */
    STIMULUS,

    /** La máscara (`▨▨▨▨`), el último ítem: corta el procesamiento de la imagen retiniana (§116b). */
    MASK,
}

/**
 * La línea temporal de un ensayo en **fotogramas enteros**: fijación → uno o varios estímulos →
 * máscara, que es la secuencia de docs/07 §4 y §5. Con duraciones que son múltiplos exactos del
 * periodo, la cuantización de [PresentationScheduler] no añade error: cada instante nominal ya cae
 * en un fotograma, y un estímulo de *n* fotogramas se ve exactamente *n* si ningún fotograma se
 * pierde. Por eso un umbral se guarda en fotogramas y en nanosegundos, no en milisegundos redondos:
 * 150 ms no son un número entero de fotogramas a 90 Hz.
 *
 * La fijación es el ítem 0 y no una espera aparte: el primer fotograma, el más irregular, cae en
 * ella, y el origen de la línea temporal es estable cuando llega el estímulo.
 *
 * @param frameNanos el periodo declarado del display, el mismo que recibe el planificador.
 * @param fixationFrames fotogramas del punto de fijación (500 ms, docs/07 §4).
 * @param stimulusFrames fotogramas de cada estímulo de la serie, en orden; al menos uno.
 * @param maskFrames fotogramas de la máscara (100 ms, docs/10 §116b).
 */
data class TrialTimeline(
    val frameNanos: Long,
    val fixationFrames: Int,
    val stimulusFrames: List<Int>,
    val maskFrames: Int,
) {
    init {
        require(frameNanos > 0) { "periodo de fotograma no positivo: $frameNanos" }
        require(fixationFrames >= 1) { "la fijación necesita al menos un fotograma: $fixationFrames" }
        require(stimulusFrames.isNotEmpty()) { "un ensayo sin estímulo" }
        require(stimulusFrames.all { it >= 1 }) { "un estímulo de menos de un fotograma: $stimulusFrames" }
        require(maskFrames >= 1) { "la máscara necesita al menos un fotograma: $maskFrames" }
    }

    /** Ítems de la línea temporal: la fijación, los estímulos y la máscara. */
    val itemCount: Int get() = stimulusFrames.size + 2

    /** El índice de la máscara, el último ítem. */
    val maskItem: Int get() = stimulusFrames.size + 1

    /** Fotogramas pedidos de todos los estímulos juntos (`drill_trial.plannedStimulusFrames`). */
    val plannedStimulusFrames: Int get() = stimulusFrames.sum()

    /** Fotogramas del ensayo entero, de la fijación al final de la máscara. */
    val totalFrames: Int get() = fixationFrames + plannedStimulusFrames + maskFrames

    /** El ítem del estímulo [index] de la serie (0 es el primero). */
    fun stimulusItem(index: Int): Int {
        require(index in stimulusFrames.indices) { "no hay estímulo $index en una serie de ${stimulusFrames.size}" }
        return index + 1
    }

    /** Qué muestra el ítem [item]. */
    fun phaseOf(item: Int): TrialPhase {
        require(item in 0 until itemCount) { "ítem fuera del ensayo: $item" }
        return when (item) {
            FIXATION_ITEM -> TrialPhase.FIXATION
            maskItem -> TrialPhase.MASK
            else -> TrialPhase.STIMULUS
        }
    }

    /** Fotogramas pedidos del ítem [item]. */
    fun framesOf(item: Int): Int = when (phaseOf(item)) {
        TrialPhase.FIXATION -> fixationFrames
        TrialPhase.MASK -> maskFrames
        TrialPhase.STIMULUS -> stimulusFrames[item - 1]
    }

    /** Duración nominal de cada ítem, en nanosegundos: sus fotogramas por el periodo. */
    fun durationsNanos(): LongArray = LongArray(itemCount) { framesOf(it) * frameNanos }

    /** El planificador del ensayo, desde la fijación. Se construye fuera del fotograma. */
    fun scheduler(): PresentationScheduler = PresentationScheduler(durationsNanos(), frameNanos)

    companion object {
        /** La fijación es siempre el primer ítem. */
        const val FIXATION_ITEM = 0

        private const val NANOS_PER_MILLI = 1_000_000.0
        private const val HALF = 0.5

        /**
         * Fotogramas enteros más cercanos a [millis] con un periodo de [frameNanos], y como mínimo
         * uno: `max(1, redondeo)`, con las mitades hacia arriba. A 60, 90, 120 y 144 Hz, 500 ms son
         * 30, 45, 60 y 72 fotogramas, y 100 ms son 6, 9, 12 y 14 (97,2 ms a 144 Hz).
         */
        fun framesFor(
            millis: Double,
            frameNanos: Long,
        ): Int {
            require(frameNanos > 0) { "periodo de fotograma no positivo: $frameNanos" }
            require(millis >= 0.0 && millis.isFinite()) { "duración no válida: $millis ms" }
            return maxOf(1, floor(millis * NANOS_PER_MILLI / frameNanos + HALF).toInt())
        }

        /** Milisegundos que duran [frames] fotogramas de [frameNanos]. */
        fun millisOf(
            frames: Double,
            frameNanos: Long,
        ): Double = frames * frameNanos / NANOS_PER_MILLI

        /**
         * La línea temporal con la fijación de [fixationMillis] y la máscara de [maskMillis]
         * redondeadas a fotogramas ([framesFor]) y los estímulos ya en fotogramas.
         */
        fun of(
            frameNanos: Long,
            fixationMillis: Int,
            stimulusFrames: List<Int>,
            maskMillis: Int,
        ): TrialTimeline = TrialTimeline(
            frameNanos = frameNanos,
            fixationFrames = framesFor(fixationMillis.toDouble(), frameNanos),
            stimulusFrames = stimulusFrames,
            maskFrames = framesFor(maskMillis.toDouble(), frameNanos),
        )
    }
}
