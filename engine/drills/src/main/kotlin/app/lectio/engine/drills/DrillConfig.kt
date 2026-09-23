package app.lectio.engine.drills

import app.lectio.core.model.DrillType
import app.lectio.engine.drills.field.FieldGeometry
import app.lectio.engine.drills.levels.DrillLevels
import app.lectio.engine.drills.levels.LevelParams
import app.lectio.engine.drills.staircase.HarderWhen
import app.lectio.engine.drills.staircase.ParameterUnit
import app.lectio.engine.drills.staircase.StaircaseSpec
import app.lectio.engine.drills.trial.FramePeriodCheck
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Todo lo que cambia el umbral de una pasada, congelado (`drill_result.configJson`, docs/03 y
 * CLAUDE.md, regla 6): el ejercicio y su nivel, lo que el nivel fija, la escalera, la fijación y la
 * máscara, el objetivo, la tolerancia del periodo y, en el campo visual, la geometría de la
 * pantalla con la distancia ojo-pantalla.
 *
 * Lo que no está aquí se guarda en su columna de `drill_result`: el periodo de fotograma
 * (`frameNanos`), la semilla y el conjunto de palabras (`wordPoolId`).
 *
 * El JSON es estable: los campos salen en este orden, con sus valores por defecto, y el nivel lleva
 * su tipo en `kind`. Añadir un campo al final con su valor por defecto no rompe los ya guardados.
 *
 * @property fixationMillis el punto de fijación (500 ms, docs/07 §4).
 * @property maskMillis la máscara (100 ms, docs/10 §116b).
 * @property targetAccuracy la tasa a la que converge la escalera (0,80, docs/04 §8).
 * @property leftTrialEvery en el campo visual, uno de cada tantos ensayos va a la izquierda
 *   (4 🟦: tres de cada cuatro a la derecha, docs/10 §117b). Los de la izquierda no mueven la
 *   escalera, que es la de la derecha: son otra condición.
 * @property generatorVersion la versión de los sorteos (`SeededDraws`) y de los generadores de
 *   estímulos con que se hizo la pasada. La semilla y el `wordPoolId` solo reproducen los
 *   estímulos con los mismos algoritmos y los mismos alfabetos: quien cambie uno sube
 *   [GENERATOR_VERSION]. Un JSON sin el campo es de la versión 1, la primera.
 */
@Serializable
data class DrillConfig(
    val drillType: DrillType,
    val level: Int,
    val levelParams: LevelParams,
    val staircase: StaircaseSpec,
    val fixationMillis: Int = FIXATION_MILLIS,
    val maskMillis: Int = MASK_MILLIS,
    val targetAccuracy: Double = TARGET_ACCURACY,
    val framePeriodTolerance: Double = FramePeriodCheck.DEFAULT_TOLERANCE,
    val minFrameIntervals: Int = FramePeriodCheck.DEFAULT_MIN_INTERVALS,
    val leftTrialEvery: Int = LEFT_TRIAL_EVERY,
    val geometry: FieldGeometry? = null,
    val generatorVersion: Int = FIRST_GENERATOR_VERSION,
) {
    init {
        require(level in 1..DrillLevels.count(drillType)) { "$drillType no tiene nivel $level" }
        require(levelParams::class == DrillLevels.params(drillType, level)::class) {
            "el nivel de $drillType no puede ser un ${levelParams::class.simpleName}"
        }
        require(fixationMillis > 0 && maskMillis > 0) { "fijación y máscara tienen que durar algo" }
        require(targetAccuracy > 0.0 && targetAccuracy < 1.0) { "tasa objetivo fuera de (0, 1)" }
        require(leftTrialEvery >= 2) { "con menos de uno de cada dos a la izquierda no hay asimetría" }
        require(generatorVersion >= FIRST_GENERATOR_VERSION) { "versión de generadores no válida: $generatorVersion" }
    }

    /** El JSON estable de `drill_result.configJson`. */
    fun toJson(): String = JSON.encodeToString(serializer(), this)

    companion object {
        const val FIXATION_MILLIS = 500
        const val MASK_MILLIS = 100
        const val TARGET_ACCURACY = 0.80
        const val LEFT_TRIAL_EVERY = 4

        /** La versión de los generadores de este código; ver [generatorVersion]. */
        const val GENERATOR_VERSION = 1

        private const val FIRST_GENERATOR_VERSION = 1

        private val JSON = Json {
            encodeDefaults = true
            classDiscriminator = "kind"
        }

        /** Lee un `configJson` guardado. */
        fun fromJson(json: String): DrillConfig = JSON.decodeFromString(serializer(), json)

        /**
         * La configuración por defecto de [type] en el nivel [level], con los niveles de
         * [DrillLevels] y las escaleras de [defaultStaircase]. El campo visual necesita [geometry]
         * para poder pasarse; la configuración se puede construir sin ella.
         */
        fun defaultFor(
            type: DrillType,
            level: Int = 1,
            geometry: FieldGeometry? = null,
        ): DrillConfig = DrillConfig(
            drillType = type,
            level = level,
            levelParams = DrillLevels.params(type, level),
            staircase = defaultStaircase(type),
            geometry = geometry,
            generatorVersion = GENERATOR_VERSION,
        )

        /**
         * La escalera por defecto de cada ejercicio (docs/04 §8). Todos los números son conjeturas 🟦
         * a medir con el uso: el punto de partida, del lado fácil de lo que se espera de un adulto
         * pero no lejos —empezar en 250 ms en vez de 150 subía un tercio la desviación típica del
         * umbral del elemento distinto con el observador simulado (de 0,85 a 1,14 fotogramas en 400
         * pasadas), porque las reversiones contadas caían aún en la bajada—; los límites, holgados;
         * el paso inicial, de una casilla o poco más.
         */
        fun defaultStaircase(type: DrillType): StaircaseSpec = when (type) {
            // exposición en ms: de 150 (200 con más distractoras) hacia abajo, hasta un fotograma
            DrillType.ODD_ONE_OUT -> exposure(start = 150.0, ceiling = 500.0)
            DrillType.TARGET_DETECTION -> exposure(start = 200.0, ceiling = 600.0)
            // cantidades: de pocas hacia arriba
            DrillType.NUMBER_FLASH -> count(ParameterUnit.DIGITS, start = 3.0, floor = 2.0, ceiling = 12.0)
            DrillType.LETTER_FLASH -> count(ParameterUnit.LETTERS, start = 3.0, floor = 2.0, ceiling = 10.0)
            // la serie más corta con una palabra tres veces sin repetir seguidas es de cinco
            DrillType.COUNTING -> count(ParameterUnit.ITEMS, start = 5.0, floor = 5.0, ceiling = 20.0, step = 1.0)
            DrillType.WORD_GROUP_FLASH -> count(ParameterUnit.WORDS, start = 2.0, floor = 1.0, ceiling = 8.0)
            // grados, en casillas de medio grado; el tope real lo pone la pantalla
            DrillType.VISUAL_FIELD -> StaircaseSpec(
                unit = ParameterUnit.DEGREES,
                harderWhen = HarderWhen.HIGHER,
                start = 1.0,
                floor = 0.5,
                ceiling = 20.0,
                gridStep = 0.5,
                initialStep = 0.5,
                // los de la izquierda no cuentan: 50 de la derecha son unos 67 ensayos
                maxTrials = 50,
            )
            // ritmo en ms por salto: de 300 hacia abajo; diez saltos por ensayo, así que menos ensayos
            DrillType.COLUMN_SWITCH -> StaircaseSpec(
                unit = ParameterUnit.FRAMES,
                harderWhen = HarderWhen.LOWER,
                start = 300.0,
                floor = 100.0,
                ceiling = 1_000.0,
                initialStep = 25.0,
                maxTrials = 60,
            )
        }

        private fun exposure(
            start: Double,
            ceiling: Double,
        ) = StaircaseSpec(
            unit = ParameterUnit.FRAMES,
            harderWhen = HarderWhen.LOWER,
            start = start,
            floor = 0.0,
            ceiling = ceiling,
            initialStep = 25.0,
        )

        private fun count(
            unit: ParameterUnit,
            start: Double,
            floor: Double,
            ceiling: Double,
            step: Double = 0.5,
        ) = StaircaseSpec(
            unit = unit,
            harderWhen = HarderWhen.HIGHER,
            start = start,
            floor = floor,
            ceiling = ceiling,
            initialStep = step,
        )
    }
}
