package app.lectio.engine.drills.staircase

import kotlin.math.abs
import kotlin.math.max
import kotlinx.serialization.Serializable

/** En qué sentido se endurece un parámetro. */
@Serializable
enum class HarderWhen {
    /** Menos es más difícil: fotogramas de exposición, fotogramas por salto de las columnas. */
    LOWER,

    /** Más es más difícil: cifras, letras, longitud de la serie, palabras, grados de excentricidad. */
    HIGHER,
}

/** Si el umbral quedó fuera de la rejilla y en qué extremo. */
enum class Censoring {
    /** Un número normal: la media de las reversiones. */
    NONE,

    /** «≤ suelo»: el umbral está en el valor más bajo de la rejilla o por debajo. */
    AT_FLOOR,

    /** «≥ tope»: el umbral está en el valor más alto de la rejilla o por encima. */
    AT_CEILING,
}

/**
 * Los números de una escalera ya en las unidades del parámetro y sobre su rejilla: `floor + k·gridStep`,
 * con `k` de 0 a [gridSize] − 1. Se obtienen de [StaircaseSpec.toParams]; los fotogramas ya están
 * convertidos con el periodo del display.
 *
 * @property target la tasa de acierto a la que converge (0,80, docs/04 §8).
 * @property initialStep el paso de endurecer al empezar; un fallo facilita `target/(1 − target)` veces más.
 * @property minStep el paso mínimo, al que se llega multiplicando por [stepDecay] cada dos reversiones.
 * @property discardReversals las primeras reversiones, que no entran en el umbral (2).
 * @property minCountedReversals las que tiene que haber después para dar un número (4).
 * @property minTrialsAtBound los ensayos en un extremo que hacen falta para declarar el umbral censurado.
 */
data class StaircaseParams(
    val start: Double,
    val floor: Double,
    val ceiling: Double,
    val gridStep: Double,
    val harderWhen: HarderWhen,
    val target: Double,
    val initialStep: Double,
    val minStep: Double,
    val stepDecay: Double,
    val discardReversals: Int,
    val minCountedReversals: Int,
    val minTrialsAtBound: Int,
    val maxTrials: Int,
    val maxReversals: Int,
) {
    init {
        require(gridStep > 0.0) { "casilla no positiva: $gridStep" }
        require(ceiling >= floor) { "tope $ceiling por debajo del suelo $floor" }
        val cells = (ceiling - floor) / gridStep
        require(abs(cells - Math.round(cells)) < GRID_EPSILON) {
            "el tope $ceiling no cae en la rejilla de $floor + k·$gridStep"
        }
        require(target > 0.0 && target < 1.0) { "tasa objetivo fuera de (0, 1): $target" }
        require(minStep > 0.0 && initialStep >= minStep) { "pasos no válidos: $initialStep, mínimo $minStep" }
        require(stepDecay > 0.0 && stepDecay <= 1.0) { "factor de paso fuera de (0, 1]: $stepDecay" }
        require(discardReversals >= 0 && minCountedReversals >= 1) { "reversiones no válidas" }
        require(minTrialsAtBound >= 1 && maxTrials >= 1 && maxReversals >= 1) { "límites no válidos" }
    }

    /** Valores de la rejilla. */
    val gridSize: Int get() = Math.round((ceiling - floor) / gridStep).toInt() + 1

    /** El valor de la casilla [index]. */
    fun valueAt(index: Int): Double = if (index == gridSize - 1) ceiling else floor + index * gridStep

    /** La casilla más cercana a [value], dentro de la rejilla. */
    fun indexOf(value: Double): Int = Math.floor((value - floor) / gridStep + HALF).toInt().coerceIn(0, gridSize - 1)

    /** La casilla más difícil: el suelo si endurecer es bajar, el tope si es subir. */
    val hardIndex: Int get() = if (harderWhen == HarderWhen.LOWER) 0 else gridSize - 1

    /** La casilla más fácil. */
    val easyIndex: Int get() = if (harderWhen == HarderWhen.LOWER) gridSize - 1 else 0

    private companion object {
        const val GRID_EPSILON = 1e-6
        const val HALF = 0.5
    }
}

/**
 * El umbral de una pasada (docs/04 §8): la media de las reversiones sin las [StaircaseParams.discardReversals]
 * primeras, o `null` («sin umbral») si quedan menos de [StaircaseParams.minCountedReversals]; o, si la
 * escalera se quedó contra un extremo de la rejilla, ese extremo **censurado**, que no es un número
 * normal: «≥ tope» o «≤ suelo».
 */
data class ThresholdEstimate(
    val value: Double?,
    val censoring: Censoring,
    val countedReversals: Int,
    val harderWhen: HarderWhen,
) {
    val censored: Boolean get() = censoring != Censoring.NONE

    /**
     * La escalera pedía algo más difícil de lo que cabe en la rejilla: el nivel se quedó corto
     * (docs/07 §4). Con exposiciones es el suelo; con cantidades y grados, el tope.
     */
    val censoredAtHardEnd: Boolean
        get() = when (censoring) {
            Censoring.NONE -> false
            Censoring.AT_FLOOR -> harderWhen == HarderWhen.LOWER
            Censoring.AT_CEILING -> harderWhen == HarderWhen.HIGHER
        }
}

/**
 * La escalera ponderada de Kaernbach (1991) de un ejercicio, sobre un parámetro discreto con límites
 * (docs/04 §6.1 y §8).
 *
 * **Por qué Kaernbach para todos los parámetros**, y no una escalera transformada (3 abajo–1 arriba,
 * que converge al 79,4 %) para los de pocos valores enteros: con un valor interno continuo y un paso
 * mínimo de un cuarto de casilla, un fallo facilita exactamente una casilla y cuatro aciertos
 * endurecen una, que es la misma sensación que 3–1 pero converge al 80 % pedido y no al 79,4 %. Y
 * tiene una propiedad que la transformada no tiene: con el paso constante, cada acierto suma `s` y
 * cada fallo resta `4s` al valor interno, así que en cualquier tramo largo sin tocar los extremos
 * `aciertos·s − fallos·4s` es el desplazamiento neto, acotado; la tasa de acierto tiende a 0,80 sea
 * cual sea la curva del observador. La transformada depende de la pendiente (entre 0,75 y 0,83).
 *
 * Cómo se mueve: el valor interno es continuo; se presenta la casilla más cercana. Un acierto lo
 * endurece `step`; un fallo lo facilita `step·p/(1 − p)` (4 veces con p = 0,80). Cada cambio de
 * sentido es una reversión, anotada en el valor **presentado** en ese ensayo, y cada dos el paso se
 * multiplica por `stepDecay` hasta `minStep`. Los ensayos marcados no llegan aquí: no mueven la escalera.
 *
 * **Censura.** Si en la casilla más difícil hubo al menos [StaircaseParams.minTrialsAtBound] ensayos y
 * su tasa de acierto llega al objetivo, el umbral es esa casilla o algo más difícil: se devuelve
 * censurado en el extremo difícil. Si en la casilla más fácil la tasa no llega al objetivo, censurado
 * en el fácil. Un umbral cerca de un extremo que no cumple esto es un número normal: la escalera fue
 * y volvió.
 *
 * Mutable y de una sola pasada: no se guarda; lo que se guarda son los ensayos.
 */
class DrillStaircase(val params: StaircaseParams) {
    private val sign = if (params.harderWhen == HarderWhen.HIGHER) 1 else -1
    private val easierRatio = params.target / (1.0 - params.target)

    /** El valor interno continuo, en las unidades del parámetro. */
    var internalValue: Double = params.start.coerceIn(params.floor, params.ceiling)
        private set

    /** El paso de endurecer vigente. */
    var step: Double = params.initialStep
        private set

    /** Ensayos registrados (los que movieron la escalera). */
    var trialCount: Int = 0
        private set

    private val reversals = ArrayList<Double>()
    private var lastDirection = 0
    private var hardTrials = 0
    private var hardCorrect = 0
    private var easyTrials = 0
    private var easyCorrect = 0

    /** La casilla que se presenta en el próximo ensayo. */
    val gridIndex: Int get() = params.indexOf(internalValue)

    /** El valor que se presenta en el próximo ensayo, en las unidades del parámetro. */
    val value: Double get() = params.valueAt(gridIndex)

    val reversalCount: Int get() = reversals.size

    /** Los valores presentados en cada reversión, en orden. */
    val reversalValues: List<Double> get() = reversals.toList()

    /** La escalera llegó a su número máximo de ensayos o de reversiones. */
    val isFinished: Boolean get() = trialCount >= params.maxTrials || reversals.size >= params.maxReversals

    /** Registra la respuesta al ensayo presentado en [value] y mueve la escalera. */
    fun record(correct: Boolean) {
        check(!isFinished) { "la escalera ya terminó" }
        val tested = gridIndex
        if (tested == params.hardIndex) {
            hardTrials++
            if (correct) hardCorrect++
        }
        if (tested == params.easyIndex) {
            easyTrials++
            if (correct) easyCorrect++
        }
        val direction = if (correct) HARDER else EASIER
        val delta = if (correct) step else step * easierRatio
        internalValue = (internalValue + sign * direction * delta).coerceIn(params.floor, params.ceiling)
        if (lastDirection != 0 && direction != lastDirection) {
            reversals += params.valueAt(tested)
            if (reversals.size % REVERSALS_PER_DECAY == 0) step = max(params.minStep, step * params.stepDecay)
        }
        lastDirection = direction
        trialCount++
    }

    /** El umbral hasta ahora; ver [ThresholdEstimate]. */
    fun estimate(): ThresholdEstimate {
        val counted = reversals.drop(params.discardReversals)
        val censoring = when {
            hardTrials >= params.minTrialsAtBound && rate(hardCorrect, hardTrials) >= params.target - EPSILON ->
                if (params.hardIndex == 0) Censoring.AT_FLOOR else Censoring.AT_CEILING
            easyTrials >= params.minTrialsAtBound && rate(easyCorrect, easyTrials) < params.target - EPSILON ->
                if (params.easyIndex == 0) Censoring.AT_FLOOR else Censoring.AT_CEILING
            else -> Censoring.NONE
        }
        val value = when (censoring) {
            Censoring.AT_FLOOR -> params.floor
            Censoring.AT_CEILING -> params.ceiling
            Censoring.NONE -> counted.takeIf { it.size >= params.minCountedReversals }?.average()
        }
        return ThresholdEstimate(value, censoring, counted.size, params.harderWhen)
    }

    private fun rate(
        correct: Int,
        trials: Int,
    ): Double = correct.toDouble() / trials

    private companion object {
        const val HARDER = 1
        const val EASIER = -1

        /** El paso se reduce cada dos reversiones, como en la escalera de comprensión (docs/04 §6.1). */
        const val REVERSALS_PER_DECAY = 2

        /** Que 4 de 5 cuente como el 80 % aunque 0,8 no sea exacto en binario. */
        const val EPSILON = 1e-9
    }
}
