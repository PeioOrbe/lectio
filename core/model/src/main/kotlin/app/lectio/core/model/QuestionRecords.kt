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
    /**
     * Dónde está la respuesta, en `[sourceCharStart, sourceCharEnd)` **del cuerpo del trozo** que se
     * preguntó: índices de `String` sobre `texto.substring(segment.charStart, segment.charEnd)`, sin
     * `trim`. No del documento entero, que solo coincide en el primer trozo
     * (`GeneratedQuestion.sourceCharStart`, docs/06 §2.2). El trozo es el del conjunto
     * ([QuestionSetRecord.segmentId]).
     */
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
    /**
     * Un fragmento de la sesión, si quien responde lo sabe. Hasta la v7 era null en todas las filas
     * (el cuestionario no lo recibía): lo que ata una respuesta a una lectura desde la v7 es [stepIndex].
     */
    val blockId: String?,
    val questionId: String,
    /** null = sin responder. **No es lo mismo que fallar**, y por eso no se guarda como fallo. */
    val selectedIndex: Int?,
    val isCorrect: Boolean,
    val responseMillis: Long,
    /** 1..4, opcional y desactivable (docs/10 §79b): un acierto con confianza baja es azar. */
    val confidence: Int?,
    val delayBucket: DelayBucket,
    /**
     * El paso de **lectura** del que pregunta (v7, docs/fase-6-diseno.md §2.1), no el paso de
     * preguntas: la inmediata y la de diez minutos sobre la misma lectura llevan el mismo, y las
     * distingue [delayBucket]. 0 por defecto, que es el único paso de una sesión de un texto, y 0 en
     * las filas anteriores a la v7, que eran todas de sesiones de un texto. null solo en una respuesta
     * que no pregunta por ninguna lectura de su sesión.
     */
    val stepIndex: Int? = 0,
    /**
     * Reloj de pared: cuándo se respondió (v7). null en las filas anteriores a la v7, que no lo
     * registraron. Si quien guarda no lo da, el repositorio pone el instante en que se guarda, que es
     * el de entregar el cuestionario: desde la v7 ninguna fila nueva queda sin él.
     */
    val answeredAt: Instant? = null,
)
