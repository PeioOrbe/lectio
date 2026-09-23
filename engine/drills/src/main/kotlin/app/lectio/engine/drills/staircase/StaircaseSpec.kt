package app.lectio.engine.drills.staircase

import app.lectio.engine.drills.trial.TrialTimeline
import kotlinx.serialization.Serializable

/**
 * En qué se mide el parámetro de una escalera (`drill_result.thresholdUnit`, por su nombre).
 * Renombrar una constante invalida los datos guardados; se añade al final.
 */
@Serializable
enum class ParameterUnit {
    /** Fotogramas de exposición o de ritmo; el umbral se da también en milisegundos. */
    FRAMES,
    DIGITS,
    LETTERS,

    /** Elementos de una serie (el recuento). */
    ITEMS,
    WORDS,

    /** Grados de excentricidad (el campo visual). */
    DEGREES,
}

/**
 * La escalera de un ejercicio tal como se congela en `DrillConfig` (docs/04 §8). Los valores van en
 * unidades naturales, que no dependen del display: con [ParameterUnit.FRAMES], [start], [floor],
 * [ceiling] e [initialStep] están en **milisegundos** y [toParams] los pasa a fotogramas con el
 * periodo del display (la casilla es un fotograma); con las demás unidades, en las del parámetro.
 *
 * Los valores de cada ejercicio están en `DrillDefaults` y son conjeturas 🟦, salvo el objetivo
 * (0,80, docs/04 §8) y las dos reversiones descartadas (el enunciado de la fase).
 *
 * @property minStepGrids el paso mínimo, en casillas. Con ¼ y p = 0,80, un fallo facilita una
 *   casilla y cuatro aciertos endurecen una.
 * @property stepDecay por cuánto se multiplica el paso cada dos reversiones (½ 🟦: de un paso
 *   inicial de una casilla al mínimo en cuatro reversiones, y de casilla y media —25 ms a 60 Hz—
 *   en seis). No es el 0,7 de la escalera de comprensión (docs/04 §6.1): con él, los 25 ms del
 *   paso inicial —3,6 fotogramas a 144 Hz— no llegarían al mínimo hasta la reversión 16, la
 *   última, y casi todas las que se promedian caerían con el paso grande.
 * @property minTrialsAtBound ensayos en un extremo que hacen falta, como poco, para declarar el
 *   umbral censurado (5 🟦). La prueba binomial ya pide más: en el extremo difícil, con
 *   [censoringAlpha] = 0,05, 14 de 14, 21 de 22 o 28 de 30.
 * @property maxTrials ensayos que mueven la escalera como mucho (70 🟦: un tope por si las
 *   reversiones tardan; lo normal es acabar antes por ellas, hacia el ensayo 50, unos 3 min a 3 s
 *   por ensayo, el bloque 3 de docs/07 §7.1).
 * @property maxReversals reversiones como mucho (16 🟦: las 2 descartadas y 14 que promediar). Con
 *   el observador simulado de los tests (400 pasadas por ejercicio a 60 Hz), pasar de 12 a 16 baja
 *   la desviación típica del umbral entre un 6 y un 16 % —en el elemento distinto, de 0,99 a 0,85
 *   fotogramas— a cambio de unos 12 ensayos; de 16 a 18, menos de un 5 % por otros 6.
 * @property maxFlaggedTrials la pasada se para al llegar a este número de ensayos marcados (20 🟦,
 *   al menos 1): un display que no puede presentar los estímulos no debe repetir ensayos para siempre.
 * @property censoringAlpha el nivel de la prueba binomial unilateral que declara un umbral censurado
 *   (0,05 🟦; ver `DrillStaircase`): con una tasa verdadera en el extremo justo igual al objetivo, se
 *   declara censurado como mucho una vez de cada veinte, y menos cuanto más lejos esté.
 */
@Serializable
data class StaircaseSpec(
    val unit: ParameterUnit,
    val harderWhen: HarderWhen,
    val start: Double,
    val floor: Double,
    val ceiling: Double,
    val gridStep: Double = 1.0,
    val initialStep: Double,
    val minStepGrids: Double = 0.25,
    val stepDecay: Double = 0.5,
    val discardReversals: Int = 2,
    val minCountedReversals: Int = 4,
    val minTrialsAtBound: Int = 5,
    val maxTrials: Int = 70,
    val maxReversals: Int = 16,
    val maxFlaggedTrials: Int = 20,
    val censoringAlpha: Double = 0.05,
) {
    init {
        require(floor <= ceiling) { "suelo $floor por encima del tope $ceiling" }
        require(gridStep > 0.0 && initialStep > 0.0 && minStepGrids > 0.0) { "pasos no positivos" }
        require(maxFlaggedTrials >= 1) { "la pasada tiene que admitir algún marcado: $maxFlaggedTrials" }
    }

    /**
     * Los parámetros de la escalera para un display de periodo [frameNanos] y una tasa objetivo
     * [target]. [ceilingLimit] rebaja el tope y [floorLimit] sube el suelo (en unidades del
     * parámetro) a lo que cabe en la pantalla: en el campo visual, la excentricidad máxima a la que
     * cabe la palabra y la mínima a la que no pisa lo que el nivel pone en el centro. Los dos se
     * ajustan hacia dentro, a la rejilla del suelo de la especificación.
     */
    fun toParams(
        frameNanos: Long,
        target: Double,
        ceilingLimit: Double? = null,
        floorLimit: Double? = null,
    ): StaircaseParams {
        val frames = unit == ParameterUnit.FRAMES
        val grid = if (frames) 1.0 else gridStep
        fun natural(value: Double): Double =
            if (frames) TrialTimeline.framesFor(value, frameNanos).toDouble() else value
        val base = natural(floor)
        val low = if (floorLimit == null || floorLimit <= base) {
            base
        } else {
            base + Math.ceil((floorLimit - base) / grid - GRID_EPSILON) * grid
        }
        val limit = minOf(natural(ceiling), ceilingLimit ?: Double.POSITIVE_INFINITY)
        require(limit >= low) { "no cabe ni el suelo: tope $limit por debajo de $low" }
        val high = low + Math.floor((limit - low) / grid + GRID_EPSILON) * grid
        val minStep = minStepGrids * grid
        val firstStep = if (frames) initialStep * NANOS_PER_MILLI / frameNanos else initialStep
        return StaircaseParams(
            start = natural(start).coerceIn(low, high),
            floor = low,
            ceiling = high,
            gridStep = grid,
            harderWhen = harderWhen,
            target = target,
            initialStep = maxOf(firstStep, minStep),
            minStep = minStep,
            stepDecay = stepDecay,
            discardReversals = discardReversals,
            minCountedReversals = minCountedReversals,
            minTrialsAtBound = minTrialsAtBound,
            maxTrials = maxTrials,
            maxReversals = maxReversals,
            censoringAlpha = censoringAlpha,
        )
    }

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000.0
        const val GRID_EPSILON = 1e-9
    }
}
