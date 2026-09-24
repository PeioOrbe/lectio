@file:UseSerializers(InstantSerializer::class)

package app.lectio.core.model

import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/*
 * Los ejercicios independientes del texto (docs/07 §4–§5, docs/03 §2.8 y docs/04 §8.1), en
 * Kotlin puro: el espejo de `drill_result` y `drill_trial` (v7). Una pasada se guarda entera al
 * terminar, con sus ensayos, o no se guarda: un ejercicio interrumpido se repite.
 */

/** Una pasada de un ejercicio: lo que resume sus ensayos y todo lo que hace falta para repetirla. */
@Serializable
data class DrillResultRecord(
    val id: String,
    /** La sesión con plan de la que es un paso; null en la práctica libre. */
    val sessionId: String?,
    /** Su paso en esa sesión; null en la práctica libre. */
    val stepIndex: Int?,
    val drillType: DrillType,
    val level: Int,
    /** La semilla de los estímulos (CLAUDE.md: nada de aleatoriedad sin semilla). */
    val seed: Long,
    /** De qué lista salieron las palabras (P7): con la semilla, reproduce los estímulos. */
    val wordPoolId: String,
    /** El `DrillConfig` congelado, en JSON: lo que la regla 6 pide para una sesión, aquí por pasada. */
    val configJson: String,
    /** El periodo de fotograma declarado con el que se contaron las exposiciones. */
    val frameNanos: Long,
    val displayRefreshHz: Float,
    /**
     * El móvil con que se midió, como `session.deviceModel`: una pasada de la práctica libre no tiene
     * sesión de la que sacarlo, y un cambio de dispositivo marca una discontinuidad en la serie de
     * umbrales (docs/03 §5.1).
     */
    val deviceModel: String,
    /** La versión de la app que la midió: la del motor que estimó el umbral (docs/03 §2.1). */
    val appVersionCode: Int,
    val fixationFrames: Int,
    val maskFrames: Int,
    /**
     * **Todos** los ensayos de la pasada, marcados incluidos: tantos como filas suyas en `drill_trial`.
     * Los que cuentan son `trialCount - flaggedCount`. Es lo que escribe `:engine:drills`
     * (`DrillPassResult.trialCount`), y el repositorio lo comprueba contra los ensayos al guardar.
     */
    val trialCount: Int,
    /** Aciertos entre los ensayos que cuentan (los no marcados). */
    val correctCount: Int,
    /**
     * Los ensayos que cuentan **y** mueven la escalera: los no marcados con `drill_trial.drivesStaircase`
     * —en el campo visual, los que no fueron a la izquierda—. En los siete ejercicios sin lados son todos
     * los que cuentan, y entonces [staircaseCorrectCount] y [correctCount] coinciden.
     *
     * Van los dos recuentos y no la tasa: así la regla de escritura los comprueba exactos contra las filas
     * de `drill_trial` —una tasa habría que reconstruirla con su división y compararla con tolerancia—, con
     * cero ensayos se distingue «no hay tasa» de un cero, y se puede enseñar «12 de 15» y no solo un
     * porcentaje, que con pocos ensayos finge una resolución que no hay.
     */
    val staircaseTrialCount: Int,
    /**
     * Sus aciertos. Con [staircaseTrialCount], la tasa que lee la regla de parada de niveles
     * (`PassOutcome.staircaseAccuracy`): el 70 % de docs/07 §4 está calibrado contra una escalera que
     * converge al 80 % (docs/04 §8), no contra el acierto de la pasada, que mezcla los dos lados.
     */
    val staircaseCorrectCount: Int,
    /** Ensayos repetidos porque su exposición no fue exactamente la pedida: no cuentan. */
    val flaggedCount: Int,
    val meanResponseMillis: Double,
    /** El umbral de la escalera, en las unidades del parámetro; null = «sin umbral». */
    val thresholdEstimate: Double?,
    /** Las unidades de [thresholdEstimate]. */
    val thresholdUnit: String,
    /** El umbral en milisegundos, si el parámetro es una exposición. */
    val thresholdMillis: Double?,
    /**
     * Si el umbral quedó contra un extremo de la rejilla, por el nombre de `Censoring` de
     * `:engine:drills`: `NONE`, un número normal; `AT_FLOOR`, «≤ suelo»; `AT_CEILING`, «≥ tope». Un
     * umbral censurado no es una medida: [thresholdEstimate] es el extremo, no el umbral
     * (docs/04 §8.1: «el umbral que toca el tope se guarda como tal»).
     */
    val thresholdCensoring: String,
    /**
     * El umbral quedó censurado en el extremo **difícil** de la rejilla —con exposiciones, el suelo; con
     * cantidades y grados, el tope—: el nivel se quedó corto. Es lo que lee la regla de niveles del
     * ejercicio (`PassOutcome.censoredAtHardEnd`), y va aquí porque qué extremo es el difícil depende
     * del parámetro y no solo de [thresholdCensoring].
     */
    val censoredAtHardEnd: Boolean,
    /** Reversiones con que se promedió el umbral, descartadas las primeras: pocas dan «sin umbral». */
    val countedReversals: Int,
    /**
     * Por qué terminó la pasada, por el nombre de `StopReason` de `:engine:drills`: `MAX_TRIALS` y
     * `MAX_REVERSALS` terminaron la escalera; `TOO_MANY_FLAGGED` y `STOPPED_EARLY`, no.
     */
    val stopReason: String,
    /**
     * Aciertos entre ensayos que cuentan, 0..1: `correctCount / (trialCount - flaggedCount)`, 0 sin ninguno.
     * Es el acierto de la pasada, el que se enseña; la regla de parada de niveles lee en cambio la tasa de
     * [staircaseCorrectCount] entre [staircaseTrialCount].
     */
    val accuracy: Double,
    /** El periodo de fotograma medido durante las fijaciones coincidió con el declarado. */
    val timingValid: Boolean,
    /**
     * El ahorro de batería estaba activo en la pasada (docs/10 §106d). Una pasada de **práctica libre**
     * no tiene paso ni sesión de los que sacarlo, y sin esto contaba en la regla de niveles y en el
     * apartado «Ejercicios» de las estadísticas como cualquier otra, sin que nada dijera que el sistema
     * estaba limitando el refresco. Como [deviceModel] y [appVersionCode], que están aquí por lo mismo.
     */
    val powerSaveActive: Boolean,
    /**
     * **No es un resultado.** En el campo visual, la excentricidad máxima que cabía a la derecha del
     * punto de fijación, en grados: el tope de la escalera, que depende de la pantalla y de la
     * distancia (el umbral está en [thresholdEstimate], y si toca ese tope lo dice
     * [thresholdCensoring]). En las columnas, la separación entre ellas, en grados. null en los demás.
     */
    val eccentricityDeg: Double?,
    val eyeDistanceMethod: EyeDistanceMethod?,
    val eyeDistanceCm: Double?,
    /** Reloj de pared. */
    val startedAt: Instant,
    val completedAt: Instant,
)

/** Un ensayo de una pasada, marcado o no. Los marcados no cuentan ni mueven la escalera. */
@Serializable
data class DrillTrialRecord(
    val drillResultId: String,
    val trialIndex: Int,
    /** El valor del parámetro de la escalera en este ensayo. */
    val parameterValue: Double,
    /** Descripción legible y reproducible del estímulo. */
    val stimulus: String,
    val expected: String,
    /** null = sin respuesta. */
    val given: String?,
    val isCorrect: Boolean,
    /** Medido con `nanoTime`, en milisegundos. */
    val responseMillis: Long,
    val plannedStimulusFrames: Int,
    val shownStimulusFrames: Int,
    val stimulusNanos: Long,
    val maskNanos: Long,
    val flagged: Boolean,
    val flagReason: String?,
    val eccentricityDeg: Double?,
    /** `LEFT`, `RIGHT` o `CENTER`; null si el ejercicio no tiene lado. */
    val side: String?,
    /**
     * Si este ensayo movió la escalera —o la habría movido, de no estar [flagged]—, tal como lo decidió
     * `:engine:drills`. **No se deduce de [side]**: hoy coinciden porque solo la izquierda del campo visual
     * queda fuera, pero el que decide es el motor, y `staircaseTrialCount` se comprueba contra esta marca
     * (`SessionWriteRules.requireDrillRun`). Con dos definiciones de lo mismo, un ejercicio futuro con un
     * ensayo que no mueva la escalera y no vaya a la izquierda tiraría al guardar una pasada ya terminada.
     */
    val drivesStaircase: Boolean,
)
