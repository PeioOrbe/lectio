package app.lectio.core.model

import java.time.Instant

/**
 * Un conjunto de preguntas **ya guardado** (docs/03 §2.5). Es el espejo en Kotlin puro de
 * `QuestionSetEntity`: `:domain` y las pantallas hablan de esto, no de Room.
 */
data class QuestionSetRecord(
    val id: String,
    val segmentId: String?,
    val segmentHash: String,
    val generatorId: String,
    val generatorVersion: String,
    val qualityTier: QualityTier,
    val variant: String?,
    val createdAt: Instant,
    val language: String,
)

/**
 * Un ítem guardado. [optionCount] va por fila y no se deduce de [options] porque es la *k* de la
 * corrección por azar de esa pregunta (docs/04 §7.1).
 */
data class QuestionRecord(
    val id: String,
    val questionSetId: String,
    val orderIndex: Int,
    val type: QuestionType,
    val stem: String,
    val options: List<String>,
    val correctIndex: Int,
    val optionCount: Int,
    val sourceCharStart: Int?,
    val sourceCharEnd: Int?,
    val isTrap: Boolean,
    val discriminationHint: Double? = null,
)

/**
 * Una respuesta. [responseMillis] y [confidence] no son adorno: con cuatro opciones el 25 % de
 * aciertos por azar contamina justo el rango que interesa mirar, y son lo que permite filtrarlo
 * después (docs/03 §2.5, docs/06 §9).
 */
data class AnswerRecord(
    val sessionId: String,
    /** El bloque al que se refiere; null en las pruebas diferidas, que van por su propia sonda. */
    val blockId: String?,
    val questionId: String,
    /** null = sin responder. **No es lo mismo que fallar**, y por eso no se guarda como fallo. */
    val selectedIndex: Int?,
    val isCorrect: Boolean,
    val responseMillis: Long,
    /** 1..4, opcional y desactivable (docs/10 §79b): un acierto con confianza baja es azar. */
    val confidence: Int?,
    val delayBucket: DelayBucket,
)
