package app.lectio.core.model

import java.time.Instant

/*
 * Los ejercicios independientes del texto (docs/07 §4–§5, docs/fase-6-diseno.md §2.1 y §6), en
 * Kotlin puro: el espejo de `drill_result` y `drill_trial` (v7). Una pasada se guarda entera al
 * terminar, con sus ensayos, o no se guarda: un ejercicio interrumpido se repite.
 */

/** Una pasada de un ejercicio: lo que resume sus ensayos y todo lo que hace falta para repetirla. */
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
    val fixationFrames: Int,
    val maskFrames: Int,
    /** Ensayos que cuentan: los marcados se repitieron y no entran aquí. */
    val trialCount: Int,
    val correctCount: Int,
    /** Ensayos repetidos porque su exposición no fue exactamente la pedida. */
    val flaggedCount: Int,
    val meanResponseMillis: Double,
    /** El umbral de la escalera, en las unidades del parámetro; null = «sin umbral». */
    val thresholdEstimate: Double?,
    /** Las unidades de [thresholdEstimate]. */
    val thresholdUnit: String,
    /** El umbral en milisegundos, si el parámetro es una exposición. */
    val thresholdMillis: Double?,
    /** Aciertos entre ensayos que cuentan, 0..1. */
    val accuracy: Double,
    /** El periodo de fotograma medido durante las fijaciones coincidió con el declarado. */
    val timingValid: Boolean,
    /** Campo visual: la excentricidad alcanzada, en grados. */
    val eccentricityDeg: Double?,
    val eyeDistanceMethod: EyeDistanceMethod?,
    val eyeDistanceCm: Double?,
    /** Reloj de pared. */
    val startedAt: Instant,
    val completedAt: Instant,
)

/** Un ensayo de una pasada, marcado o no. Los marcados no cuentan ni mueven la escalera. */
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
)
