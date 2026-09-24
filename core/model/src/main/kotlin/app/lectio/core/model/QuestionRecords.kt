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

/**
 * Una prueba de retención diferida programada (docs/03 §2.5, docs/06 §7). Es el espejo en Kotlin
 * puro de `RetentionProbeEntity`: `:domain` y las pantallas hablan de esto, no de Room.
 *
 * De las cuatro ventanas de docs/06 §7, la fase 7 programa dos: [DelayBucket.HOURS_24] y
 * [DelayBucket.DAYS_7]. La de 10 minutos no se implementa —su bloque anfitrión se fue a la fase 6— y
 * la inmediata no es una sonda: se responde al terminar el bloque y va en [AnswerRecord] con
 * [DelayBucket.IMMEDIATE].
 *
 * Frente a docs/03 §2.5 lleva un campo de más, [originBlockId], porque la retención es **por
 * bloque** (docs/07 §7.1) y [AnswerRecord.blockId] va nulo en las diferidas. El motivo entero está
 * en el KDoc de `RetentionProbeEntity`.
 */
data class RetentionProbeRecord(
    val id: String,
    val originSessionId: String,
    /** El bloque sobre el que pregunta; null cuando pregunta por la sesión entera. */
    val originBlockId: String?,
    /** Fin de la lectura más el nominal de [delayBucket]. */
    val scheduledFor: Instant,
    /** null = sin responder. **No cuenta como fallo** (docs/06 §7): saltarse una sonda no es un cero. */
    val completedAt: Instant?,
    val delayBucket: DelayBucket,
    /**
     * Comprensión bruta de la sonda, 0..1; null = sin medir, que con [completedAt] puesto significa
     * que se respondió sin llegar al suelo de cuatro ítems que puntúen (docs/09 G51).
     */
    val score: Double?,
    val questionSetId: String,
    /** Cuándo avisó la notificación; null mientras no se haya avisado. */
    val notifiedAt: Instant?,
)
