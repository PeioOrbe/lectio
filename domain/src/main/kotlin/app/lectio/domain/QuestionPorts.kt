package app.lectio.domain

import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionSetRecord
import app.lectio.core.model.QuestionType
import app.lectio.qgen.api.GeneratedQuestionSet

/**
 * Un conjunto guardado con sus ítems: lo que hace falta para poder **registrar respuestas**, que
 * necesitan el identificador de cada pregunta.
 */
data class StoredQuestionSet(
    val set: QuestionSetRecord,
    val questions: List<QuestionRecord>,
) {
    /** Los que puntúan: la trampa no está entre ellos (docs/06 §3.1). */
    val scoring: List<QuestionRecord> get() = questions.filterNot { it.isTrap }

    val trap: QuestionRecord? get() = questions.firstOrNull { it.isTrap }
}

/**
 * Preguntas y respuestas en la base (docs/03 §2.5). Lo implementa `:data:sessions` sobre Room.
 */
interface QuestionRepository {

    /**
     * Guarda un conjunto y devuelve sus filas. **Idempotente**: el mismo conjunto guardado dos
     * veces devuelve la misma fila y no duplica nada, porque su identificador se deriva de lo que
     * lo define ([stableIdOf]) y no de un sorteo.
     *
     * Un conjunto que **ya tiene respuestas no se reescribe**: si el corpus se recarga con una
     * revisión nueva, las preguntas que alguien ya respondió se quedan como estaban, porque las
     * respuestas guardadas se refieren a ellas (docs/06 §2.2).
     */
    suspend fun persist(
        set: GeneratedQuestionSet,
        segmentId: String?,
    ): StoredQuestionSet

    suspend fun load(setId: String): StoredQuestionSet?

    /** Los conjuntos de ese segmento, de más a menos calidad. */
    suspend fun setsFor(segmentHash: String): List<StoredQuestionSet>

    /** Los de calidad A de ese segmento de los que nadie ha respondido nada (docs/06 §1). */
    suspend fun unusedSetsFor(segmentHash: String): List<StoredQuestionSet>

    suspend fun saveAnswers(answers: List<AnswerRecord>)

    suspend fun answersOf(sessionId: String): List<AnswerRecord>

    suspend fun answersOfBlock(blockId: String): List<AnswerRecord>

    /**
     * Cuántas respuestas de una sesión **puntúan**: sin la trampa (docs/06 §3.1) y solo las de la
     * ventana inmediata, que es la que mide la comprensión de la sesión. Es el peso con que su
     * observación entra en la curva (docs/04 §6.2).
     */
    suspend fun scoringAnswerCount(sessionId: String): Int

    /**
     * Las respuestas de un **paso de lectura** que puntúan (docs/04 §6.6): las de la
     * ventana inmediata que cuelgan de él (`answer.stepIndex`), sin la trampa (docs/06 §3.1), con lo
     * que la medida necesita de su pregunta. Cuántas son es el peso con que el paso entra en la curva
     * (docs/04 §6.2); juntas, las de los dos pasos del par dan la comprensión de su observación, que es
     * una sola. Las de retención (`MIN_10` y posteriores) no dicen cómo se leyó y no salen. En una
     * sesión de un texto todas cuelgan del paso 0, y son las de [scoringAnswerCount].
     */
    suspend fun scoringAnswersOf(
        sessionId: String,
        stepIndex: Int,
    ): List<ScoringAnswer>
}

/**
 * Una respuesta que puntúa, con lo que la medida necesita de su pregunta: su tipo, que la pondera
 * (docs/06 §6), si acertó, y la *k* de su corrección por azar (docs/04 §7.1).
 */
data class ScoringAnswer(
    val type: QuestionType,
    val isCorrect: Boolean,
    val optionCount: Int,
)

/**
 * El identificador de un conjunto, **derivado de lo que lo define**: quién lo escribió, con qué
 * versión, sobre qué contenido y qué variante.
 *
 * No es un sorteo ni un autoincremento, y eso es lo que hace idempotente a
 * [QuestionRepository.persist]: recargar el corpus o volver a resolver el mismo segmento no
 * duplica conjuntos, y un conjunto del corpus conserva su fila —y sus respuestas— entre arranques.
 *
 * **La semilla no entra**, y eso tiene una consecuencia que no se ve desde aquí: dos conjuntos
 * pedidos al mismo generador para el mismo segmento con semillas distintas tienen **el mismo
 * identificador**, así que el segundo no se guarda: [QuestionRepository.persist] devuelve el
 * primero. Quien necesite que dos conjuntos convivan tiene que distinguirlos por uno de estos
 * cuatro campos; es lo que hace `QuestionResolver.forRetention` con `generatorVersion` para que la
 * sonda de las 24 h, la de los 7 días y la prueba inmediata no sean la misma fila (docs/06 §7).
 */
fun stableIdOf(set: GeneratedQuestionSet): String =
    "${set.generatorId}:${set.generatorVersion}:${set.segmentHash}:${set.variant ?: "-"}"

/** El de una pregunta dentro de su conjunto. Determinista por la misma razón. */
fun stableQuestionIdOf(
    setId: String,
    orderIndex: Int,
): String = "$setId#$orderIndex"

/**
 * El conjunto de una pregunta, a partir de su identificador: el inverso de [stableQuestionIdOf].
 * Lo usa un paso de preguntas para volver a cargar las que enseña (`session_step.questionIds`,
 * docs/06 §7), que en la línea base son de dos variantes. Un identificador de
 * conjunto no lleva `#` ([stableIdOf]: generador, versión, hash hexadecimal y variante).
 */
fun questionSetIdOf(questionId: String): String = questionId.substringBeforeLast('#')
