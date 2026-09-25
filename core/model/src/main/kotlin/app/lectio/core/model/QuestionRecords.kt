@file:UseSerializers(InstantSerializer::class)

package app.lectio.core.model

import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/**
 * Un conjunto de preguntas **ya guardado** (docs/03 §2.5). Es el espejo en Kotlin puro de
 * `QuestionSetEntity`: `:domain` y las pantallas hablan de esto, no de Room.
 */
@Serializable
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
@Serializable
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
@Serializable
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
     * El paso de **lectura** del que pregunta (v7, docs/03 §2.4), no el paso de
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
@Serializable
data class RetentionProbeRecord(
    val id: String,
    val originSessionId: String,
    /** El bloque sobre el que pregunta; null cuando pregunta por la sesión entera. */
    val originBlockId: String?,
    /**
     * Fin de la lectura más el nominal de [delayBucket], que lo pone `RetentionWindows.nominalOf`
     * (`:engine:metrics`) y nadie más: [delayBucket] es una etiqueta de plan y no lleva duración.
     *
     * De aquí sale el retraso de la respuesta, **sin columna que lo guarde**: lo deshace la misma pieza
     * que puso el nominal (`RetentionWindows.effectiveDelay`), y de qué depende que esa resta sea exacta
     * está en el KDoc de `RetentionProbeEntity.scheduledFor`, que es el contrato canónico.
     */
    val scheduledFor: Instant,
    /** null = sin responder. **No cuenta como fallo** (docs/06 §7): saltarse una sonda no es un cero. */
    val completedAt: Instant?,
    val delayBucket: DelayBucket,
    /**
     * Comprensión bruta de la sonda, 0..1; null = sin medir, que con [completedAt] puesto significa
     * que se respondió sin llegar al suelo de cuatro ítems que puntúen (docs/09 G51).
     */
    val score: Double?,
    /**
     * **El conjunto que gastó la prueba inmediata de esa lectura**, no el que la sonda va a preguntar:
     * es procedencia y lo que **no** hay que repetir (docs/10 §97b). La sonda resuelve el suyo al
     * abrirse, con `Purpose.RETENTION` y su ventana. El motivo entero, en el KDoc de
     * `RetentionProbeEntity.questionSetId`.
     */
    val questionSetId: String,
    /** Cuándo avisó la notificación; null mientras no se haya avisado. */
    val notifiedAt: Instant?,
)
