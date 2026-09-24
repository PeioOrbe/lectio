package app.lectio.engine.drills

import app.lectio.core.model.DrillType
import app.lectio.engine.drills.levels.PassOutcome
import app.lectio.engine.drills.staircase.Censoring
import app.lectio.engine.drills.staircase.ParameterUnit
import app.lectio.engine.drills.trial.FramePeriodVerdict

/**
 * Un ensayo tal como se guarda: todos los campos de `drill_trial` (docs/fase-6-diseno.md §2.1)
 * salvo el identificador de su pasada, que pone quien graba.
 *
 * @property parameterValue el valor de la escalera en sus unidades (fotogramas, cifras, grados…);
 *   en los ensayos a la izquierda del campo visual, la excentricidad a la que fueron.
 * @property given lo que se respondió: el texto de la opción, la posición («1»…), lo tecleado o la
 *   selección de `AnswerSpec.encodeSelection`; null si no hubo respuesta.
 * @property stimulusNanos y [maskNanos]: lo medido entre marcas de fotograma, o -1 si no se sabe
 *   (el ensayo se cortó con la fase en pantalla; va marcado).
 * @property side el nombre de `Side`, o null fuera del campo visual.
 * @property drivesStaircase si movió (o habría movido, de no estar marcado) la escalera. Tiene columna
 *   (`drill_trial.drivesStaircase`) y **no** se deduce de [side]: hoy son lo mismo —solo la izquierda del
 *   campo visual queda fuera—, pero quien lo decide es el motor, y la regla de escritura comprueba
 *   `staircaseTrialCount` contra esta marca, no contra el lado.
 */
data class DrillTrialRecord(
    val trialIndex: Int,
    val parameterValue: Double,
    val stimulus: String,
    val expected: String,
    val given: String?,
    val isCorrect: Boolean,
    val responseMillis: Long,
    val plannedStimulusFrames: Int,
    val shownStimulusFrames: Int,
    val stimulusNanos: Long,
    val maskNanos: Long,
    val flagged: Boolean,
    val flagReason: String?,
    val eccentricityDeg: Double?,
    val side: String?,
    val drivesStaircase: Boolean,
)

/** Por qué terminó una pasada. */
enum class StopReason {
    /** La escalera llegó a su número máximo de ensayos. */
    MAX_TRIALS,

    /** La escalera llegó a su número máximo de reversiones. */
    MAX_REVERSALS,

    /** Demasiados ensayos marcados: el display no está presentando lo que se le pide. */
    TOO_MANY_FLAGGED,

    /** La pantalla la paró antes: el tiempo máximo del bloque, o quien entrena. */
    STOPPED_EARLY,
}

/**
 * El umbral de una pasada con su unidad (docs/04 §8).
 *
 * @property value en las unidades del parámetro (`drill_result.thresholdEstimate`); null = «sin
 *   umbral» (menos de cuatro reversiones contadas y sin censura).
 * @property millis el mismo umbral en milisegundos si el parámetro es de fotogramas
 *   (`drill_result.thresholdMillis`): una exposición, o el ritmo de las columnas en ms por salto
 *   (CLAUDE.md, regla 2: el ritmo de las columnas se enseña así, no en WPM).
 * @property censoring si es un extremo de la rejilla: «≤ suelo» o «≥ tope», no un número normal.
 */
data class DrillThreshold(
    val value: Double?,
    val unit: ParameterUnit,
    val millis: Double?,
    val censoring: Censoring,
    val censoredAtHardEnd: Boolean,
    val countedReversals: Int,
)

/**
 * El resultado de una pasada: todos los campos de `drill_result` que salen del motor
 * (docs/fase-6-diseno.md §2.1) y sus ensayos. Los que no —`id`, `sessionId`, `stepIndex`,
 * `displayRefreshHz`, `eyeDistanceMethod`, `startedAt`, `completedAt`— los pone quien graba.
 *
 * Los **ensayos que cuentan** son todos los no marcados, de los dos lados en el campo visual: una sola
 * definición, la de `drill_result` (docs/fase-6-diseno.md §2.1), la misma que guarda `RecordDrillRun` y
 * enseña el resumen. La escalera y su umbral, en cambio, solo los mueven los de la derecha: los de
 * la izquierda son otra condición (docs/10 §117b), y el acierto de cada lado por separado se deduce de
 * las filas de `drill_trial` por su `side`.
 *
 * **Dos aciertos, cada uno para lo suyo** (decisión de integración del 24-09-2026): [accuracy] es el de la
 * pasada entera y es el que se guarda y se enseña; [staircaseAccuracy] es el de los ensayos que además
 * mueven la escalera, y es el que lee la regla de parada de niveles, porque el 70 % está calibrado contra
 * una escalera que converge al 80 % (docs/04 §8). En los siete ejercicios sin lados los dos son el mismo.
 *
 * @property trialCount todos los ensayos, marcados incluidos (las filas de `drill_trial`).
 * @property correctCount los aciertos de los ensayos que cuentan.
 * @property accuracy [correctCount] entre los ensayos que cuentan, `correctCount / (trialCount −
 *   flaggedCount)`; 0 si no hubo ninguno.
 * @property staircaseTrialCount los ensayos que cuentan **y** mueven la escalera: los no marcados que no
 *   fueron a la izquierda del campo visual.
 * @property staircaseCorrectCount sus aciertos.
 * @property meanResponseMillis la media del tiempo de respuesta de los ensayos que cuentan y se
 *   respondieron; 0 si no hubo ninguno.
 * @property timingValid el periodo de fotograma medido en las fijaciones es el declarado
 *   ([framePeriod]). Si no, la rejilla de la escalera —un fotograma declarado por casilla— no es la
 *   del display y los fotogramas guardados no son los refrescos que hubo; los ensayos cuya
 *   exposición no duró lo pedido en tiempo ya van marcados. Los ensayos marcados no lo invalidan:
 *   no cuentan y se repitieron.
 * @property eccentricityDeg en el campo visual, la excentricidad máxima que cabía a la derecha (el
 *   tope de la escalera); en las columnas, la separación entre ellas en grados; null en los demás.
 * @property eyeDistanceCm la distancia ojo-pantalla con que se calcularon los grados, si se usó.
 * @property reachesAdvance el umbral alcanza el de subir de nivel (`DrillConfig.reachesAdvance`). No
 *   tiene columna: sale de `configJson` y del umbral.
 */
data class DrillPassResult(
    val drillType: DrillType,
    val level: Int,
    val seed: Long,
    val wordPoolId: String,
    val configJson: String,
    val frameNanos: Long,
    val fixationFrames: Int,
    val maskFrames: Int,
    val trialCount: Int,
    val correctCount: Int,
    val staircaseTrialCount: Int,
    val staircaseCorrectCount: Int,
    val flaggedCount: Int,
    val meanResponseMillis: Double,
    val threshold: DrillThreshold,
    val accuracy: Double,
    val timingValid: Boolean,
    val framePeriod: FramePeriodVerdict,
    val eccentricityDeg: Double?,
    val eyeDistanceCm: Double?,
    val stopReason: StopReason,
    val trials: List<DrillTrialRecord>,
    val reachesAdvance: Boolean,
) {
    /** `drill_result.thresholdEstimate`. */
    val thresholdEstimate: Double? get() = threshold.value

    /** `drill_result.thresholdUnit`: el nombre de la unidad. */
    val thresholdUnit: String get() = threshold.unit.name

    /** `drill_result.thresholdMillis`. */
    val thresholdMillis: Double? get() = threshold.millis

    /**
     * La tasa de acierto de los ensayos que cuentan **y** mueven la escalera, la que lee la regla de
     * parada: null —«sin medir», no un cero— si no hubo ninguno, que es lo único que dice una pasada
     * cortada antes de su primer ensayo válido.
     */
    val staircaseAccuracy: Double?
        get() = if (staircaseTrialCount == 0) null else staircaseCorrectCount.toDouble() / staircaseTrialCount

    /** Lo que la regla de niveles lee de esta pasada. */
    fun levelOutcome(): PassOutcome = PassOutcome(
        level = level,
        accuracy = accuracy,
        staircaseAccuracy = staircaseAccuracy,
        reachesAdvance = reachesAdvance,
        timingValid = timingValid,
        tooManyFlagged = stopReason == StopReason.TOO_MANY_FLAGGED,
    )
}
