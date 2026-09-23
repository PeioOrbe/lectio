package app.lectio.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionType
import java.time.Instant

/**
 * Las preguntas y lo que se responde (docs/03 §2.5). Nacen en la fase 3, que es cuando la app
 * empieza a medir en vez de solo leer.
 *
 * Un conjunto se ata a un **segmento** y no a un texto: con el hash del texto entero, la caché
 * devolvería las preguntas de otro capítulo del mismo libro.
 */
@Entity(tableName = "question_set", indices = [Index("segmentId"), Index("segmentHash")])
data class QuestionSetEntity(
    @PrimaryKey val id: String,
    val segmentId: String?,
    /**
     * `TextSegment.contentHash`: reutiliza las preguntas si el texto se vuelve a importar, y es
     * lo que hace que un segmento se envíe una sola vez al generador remoto (docs/06 §4).
     */
    val segmentHash: String,
    /** CURATED · LOCAL_HEURISTIC · REMOTE_LLM · ONDEVICE_LLM. */
    val generatorId: String,
    /**
     * Del corpus curado es `"{schemaVersion}.{revision}"` del fichero, así que el cargador sabe si
     * un conjunto guardado se quedó atrás; de un generador, su versión.
     */
    val generatorVersion: String,
    /**
     * A solo si lo revisó una persona (docs/06 §2.4). Es lo que decide para qué sirve: una línea
     * base, una transferencia o un experimento no admiten otra cosa (CLAUDE.md, regla 8).
     */
    val qualityTier: QualityTier,
    /** `"A"`, `"B"` o `"C"` en el corpus curado; null en lo generado. */
    val variant: String?,
    val createdAt: Instant,
    val language: String,
)

/**
 * Un ítem. [optionCount] se guarda por fila y no se deduce de [options] porque es la *k* de la
 * corrección por azar (docs/04 §7.1): si algún día un ítem tuviera tres opciones, su corrección
 * tiene que seguir siendo la suya.
 */
@Entity(tableName = "question", indices = [Index("questionSetId")])
data class QuestionEntity(
    @PrimaryKey val id: String,
    val questionSetId: String,
    val orderIndex: Int,
    val type: QuestionType,
    val stem: String,
    /**
     * Las cuatro opciones, como JSON. Las de ordenar acontecimientos guardan cuatro órdenes
     * candidatos (docs/06 §3.1): así la corrección por azar sigue siendo 1/k y el ítem cabe en el
     * mismo modelo que los demás.
     */
    val options: List<String>,
    val correctIndex: Int,
    val optionCount: Int,
    /** Dónde está la respuesta en el texto; null en `MAIN_IDEA` y en la trampa (docs/06 §2.2). */
    val sourceCharStart: Int?,
    val sourceCharEnd: Int?,
    /**
     * La pregunta trampa (docs/06 §3.1 punto 6): su respuesta correcta es que eso **no** estaba en
     * el texto. No mide comprensión, mide si el usuario está adivinando, y por eso queda fuera del
     * numerador y del denominador. Es un campo y no un séptimo [QuestionType] para no tocar la
     * tabla de pesos de docs/06 §6 (docs/10 §78b).
     */
    val isTrap: Boolean,
    /** Proporción de acierto histórica → calidad del ítem (docs/06 §2.3, filtro 3). */
    val discriminationHint: Double?,
)

/**
 * Una respuesta. [responseMillis] y [confidence] no son adorno: con cuatro opciones, el 25 % de
 * aciertos por azar contamina las comparaciones justo en el rango que interesa mirar, y son lo que
 * permite filtrarlo (docs/03 §2.5, docs/06 §9).
 */
@Entity(tableName = "answer", indices = [Index("sessionId"), Index("blockId"), Index("questionId")])
data class AnswerEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val sessionId: String,
    /**
     * Un fragmento de la sesión, si quien responde lo sabe. Es null en todas las filas anteriores a la
     * v7 —el cuestionario no lo recibía— y no es lo que ata una respuesta a su lectura: eso es [stepIndex].
     */
    val blockId: String?,
    val questionId: String,
    /** null = sin responder. No es lo mismo que fallar. */
    val selectedIndex: Int?,
    val isCorrect: Boolean,
    val responseMillis: Long,
    /** 1..4, opcional y desactivable (docs/10 §79b): un acierto con confianza baja es probablemente azar. */
    val confidence: Int?,
    val delayBucket: DelayBucket,
    /**
     * El paso de **lectura** del que pregunta (v7, docs/fase-6-diseno.md §2.1), no el paso de
     * preguntas: la inmediata y la de diez minutos sobre la misma lectura llevan el mismo y las
     * distingue [delayBucket]. 0 en las filas anteriores, que eran todas de sesiones de un solo paso:
     * es un hecho, no un centinela. Nulable para una respuesta que no pregunte por ninguna lectura.
     */
    val stepIndex: Int?,
    /** Reloj de pared: cuándo se respondió (v7). null en las filas anteriores: no se registró. */
    val answeredAt: Instant?,
)
