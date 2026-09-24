package app.lectio.core.database.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import app.lectio.core.model.DrillType
import app.lectio.core.model.EyeDistanceMethod
import java.time.Instant

/**
 * Una pasada de un ejercicio independiente del texto (v7; docs/07 §4–§5, docs/fase-6-diseno.md
 * §2.1 y §6). Va en `lectio.db` y no en `timing.db`: es la medida, no una auditoría del timing.
 *
 * Se escribe **una vez, entera, al terminar**, con sus ensayos y —si es un paso de una sesión— su
 * fragmento y el paso `DONE`, en una transacción (`DrillDao.saveRun`). Un ejercicio interrumpido no
 * deja nada y se repite. Nace vacía: antes de la v7 no había ejercicios.
 *
 * [sessionId] no es clave ajena, como en `answer` y en `fatigue_report`: un resultado de la práctica
 * libre no tiene sesión.
 */
@Entity(
    tableName = "drill_result",
    indices = [Index("completedAt"), Index("drillType"), Index("sessionId")],
)
data class DrillResultEntity(
    @PrimaryKey val id: String,
    /** La sesión con plan de la que es un paso; null en la práctica libre. */
    val sessionId: String?,
    val stepIndex: Int?,
    val drillType: DrillType,
    val level: Int,
    /** La semilla de los estímulos (`SplitMix64Random`): con [wordPoolId], los reproduce. */
    val seed: Long,
    /** De qué lista salieron las palabras (P7). */
    val wordPoolId: String,
    /** El `DrillConfig` congelado, en JSON. */
    val configJson: String,
    /** El periodo de fotograma declarado con el que se contaron las exposiciones. */
    val frameNanos: Long,
    val displayRefreshHz: Float,
    /** Como en `session`: la práctica libre no tiene sesión, y cambiar de móvil corta la serie (docs/03 §5.1). */
    val deviceModel: String,
    val appVersionCode: Int,
    val fixationFrames: Int,
    val maskFrames: Int,
    /** **Todos** los ensayos, marcados incluidos (las filas de `drill_trial`); cuentan `trialCount - flaggedCount`. */
    val trialCount: Int,
    /** Aciertos entre los ensayos que cuentan. */
    val correctCount: Int,
    /**
     * Los ensayos que cuentan **y** mueven la escalera (`drill_trial.side != 'LEFT'`), con sus aciertos en
     * [staircaseCorrectCount]: su tasa es la que lee la regla de parada de niveles, porque el 70 % de
     * docs/07 §4 está calibrado contra una escalera que converge al 80 % (docs/04 §8). En los siete
     * ejercicios sin lados coinciden con `trialCount - flaggedCount` y [correctCount].
     */
    val staircaseTrialCount: Int,
    val staircaseCorrectCount: Int,
    val flaggedCount: Int,
    val meanResponseMillis: Double,
    /** El umbral de la escalera en las unidades de [thresholdUnit]; null = «sin umbral». */
    val thresholdEstimate: Double?,
    val thresholdUnit: String,
    /** El umbral en milisegundos, si el parámetro es una exposición. */
    val thresholdMillis: Double?,
    /** `NONE`, `AT_FLOOR` («≤ suelo») o `AT_CEILING` («≥ tope»): un umbral censurado no es una medida. */
    val thresholdCensoring: String,
    /** Censurado en el extremo difícil: lo que lee la regla de niveles del ejercicio. */
    val censoredAtHardEnd: Boolean,
    val countedReversals: Int,
    /** `MAX_TRIALS`, `MAX_REVERSALS`, `TOO_MANY_FLAGGED` o `STOPPED_EARLY`. */
    val stopReason: String,
    /** El acierto de la pasada, de los dos lados: el que se enseña. La parada la decide la tasa de la escalera. */
    val accuracy: Double,
    /** El periodo de fotograma medido en las fijaciones coincidió con el declarado. */
    val timingValid: Boolean,
    /**
     * El ahorro de batería estaba activo en la pasada (docs/10 §106d). En una pasada de un paso lo dice
     * además `session_step`; en la **práctica libre** no hay paso, y sin esto no quedaba rastro de que el
     * sistema estuviera limitando el refresco, aunque la pasada cuente para la regla de niveles y para el
     * apartado «Ejercicios» de las estadísticas. Por lo mismo están aquí [deviceModel] y [appVersionCode].
     */
    val powerSaveActive: Boolean,
    /** No es un resultado: el tope de la escalera del campo visual, o la separación de las columnas, en grados. */
    val eccentricityDeg: Double?,
    /** Las medidas con métodos distintos no se comparan en el mismo gráfico (docs/04 §8). */
    val eyeDistanceMethod: EyeDistanceMethod?,
    val eyeDistanceCm: Double?,
    /** Reloj de pared. */
    val startedAt: Instant,
    val completedAt: Instant,
)

/**
 * Un ensayo de una pasada (v7), marcado o no: un ensayo cuya exposición no fue exactamente la pedida
 * queda [flagged], no mueve la escalera y se repite con otro estímulo (docs/fase-6-diseno.md §6).
 * Cuelga de su pasada como `block_segment` de su fragmento.
 */
@Entity(
    tableName = "drill_trial",
    primaryKeys = ["drillResultId", "trialIndex"],
    foreignKeys = [
        ForeignKey(DrillResultEntity::class, ["id"], ["drillResultId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class DrillTrialEntity(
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
    /** `LEFT`, `RIGHT` o `CENTER`. */
    val side: String?,
    /**
     * Si el ensayo movió la escalera, o la habría movido de no estar [flagged]: lo que decidió el motor, no
     * lo que se deduzca de [side]. `DrillResultEntity.staircaseTrialCount` son los no marcados con esta
     * marca, y así una condición futura que no vaya a la izquierda y tampoco mueva la escalera se guarda
     * como es.
     */
    val drivesStaircase: Boolean,
)
