package app.lectio.data.sessions

import app.lectio.core.database.dao.AnswerDao
import app.lectio.core.database.dao.QuestionDao
import app.lectio.core.database.entity.AnswerEntity
import app.lectio.core.database.entity.QuestionEntity
import app.lectio.core.database.entity.QuestionSetEntity
import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionSetRecord
import app.lectio.domain.QuestionRepository
import app.lectio.domain.ScoringAnswer
import app.lectio.domain.StoredQuestionSet
import app.lectio.domain.stableIdOf
import app.lectio.domain.stableQuestionIdOf
import app.lectio.qgen.api.GeneratedQuestionSet
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Preguntas y respuestas sobre Room (docs/03 §2.5).
 *
 * Lo único con criterio aquí es [persist]: es idempotente y **no reescribe un conjunto que ya
 * tiene respuestas**. Recargar el corpus con una revisión nueva no puede cambiarle las preguntas
 * a una sesión ya respondida, porque las respuestas guardadas apuntan a los ítems que había,
 * y cambiarlos convertiría una medida en otra cosa sin decirlo.
 */
@Singleton
class RoomQuestionRepository @Inject constructor(
    private val questions: QuestionDao,
    private val answers: AnswerDao,
    private val clock: Clock,
) : QuestionRepository {

    override suspend fun persist(
        set: GeneratedQuestionSet,
        segmentId: String?,
    ): StoredQuestionSet {
        val id = stableIdOf(set)
        val existing = questions.setById(id)
        if (existing != null && questions.answerCount(id) > 0) {
            return StoredQuestionSet(existing.toRecord(), questions.questionsOf(id).map { it.toRecord() })
        }

        val entity = QuestionSetEntity(
            id = id,
            segmentId = segmentId,
            segmentHash = set.segmentHash,
            generatorId = set.generatorId,
            generatorVersion = set.generatorVersion,
            qualityTier = set.qualityTier,
            variant = set.variant,
            // Se conserva la fecha del primero: es cuándo entró este conjunto, no cuándo se releyó.
            createdAt = existing?.createdAt ?: Instant.now(clock),
            language = set.language,
        )
        val rows = set.questions.mapIndexed { index, question ->
            QuestionEntity(
                id = stableQuestionIdOf(id, index),
                questionSetId = id,
                orderIndex = index,
                type = question.type,
                stem = question.stem,
                options = question.options,
                correctIndex = question.correctIndex,
                optionCount = question.options.size,
                sourceCharStart = question.sourceCharStart,
                sourceCharEnd = question.sourceCharEnd,
                isTrap = question.isTrap,
                discriminationHint = null,
            )
        }
        questions.upsert(entity, rows)
        return StoredQuestionSet(entity.toRecord(), rows.map { it.toRecord() })
    }

    override suspend fun load(setId: String): StoredQuestionSet? = questions.setById(setId)
        ?.let { StoredQuestionSet(it.toRecord(), questions.questionsOf(setId).map { q -> q.toRecord() }) }

    override suspend fun setsFor(segmentHash: String): List<StoredQuestionSet> =
        questions.setsForSegment(segmentHash).map { withQuestions(it) }

    override suspend fun unusedSetsFor(segmentHash: String): List<StoredQuestionSet> =
        questions.findUnused(segmentHash, QualityTier.A).map { withQuestions(it) }

    /** Una respuesta sin `answeredAt` se guarda con el instante de guardarla: desde la v7 ninguna fila queda sin él. */
    override suspend fun saveAnswers(answers: List<AnswerRecord>) {
        if (answers.isEmpty()) return
        val now = Instant.now(clock)
        this.answers.insertAnswers(answers.map { it.toEntity(stampedAt = now) })
    }

    override suspend fun answersOf(sessionId: String): List<AnswerRecord> =
        answers.answersOf(sessionId).map { it.toRecord() }

    override suspend fun answersOfBlock(blockId: String): List<AnswerRecord> =
        answers.answersOfBlock(blockId).map { it.toRecord() }

    override suspend fun scoringAnswerCount(sessionId: String): Int =
        answers.scoringAnswerCount(sessionId, DelayBucket.IMMEDIATE)

    override suspend fun scoringAnswersOf(
        sessionId: String,
        stepIndex: Int,
    ): List<ScoringAnswer> = answers.scoringAnswersOf(sessionId, stepIndex, DelayBucket.IMMEDIATE).map {
        ScoringAnswer(type = it.type, isCorrect = it.isCorrect, optionCount = it.optionCount)
    }

    private suspend fun withQuestions(set: QuestionSetEntity) =
        StoredQuestionSet(set.toRecord(), questions.questionsOf(set.id).map { it.toRecord() })
}

internal fun QuestionSetEntity.toRecord() = QuestionSetRecord(
    id = id,
    segmentId = segmentId,
    segmentHash = segmentHash,
    generatorId = generatorId,
    generatorVersion = generatorVersion,
    qualityTier = qualityTier,
    variant = variant,
    createdAt = createdAt,
    language = language,
)

internal fun QuestionEntity.toRecord() = QuestionRecord(
    id = id,
    questionSetId = questionSetId,
    orderIndex = orderIndex,
    type = type,
    stem = stem,
    options = options,
    correctIndex = correctIndex,
    optionCount = optionCount,
    sourceCharStart = sourceCharStart,
    sourceCharEnd = sourceCharEnd,
    isTrap = isTrap,
    discriminationHint = discriminationHint,
)

internal fun AnswerEntity.toRecord() = AnswerRecord(
    sessionId = sessionId,
    blockId = blockId,
    questionId = questionId,
    selectedIndex = selectedIndex,
    isCorrect = isCorrect,
    responseMillis = responseMillis,
    confidence = confidence,
    delayBucket = delayBucket,
    stepIndex = stepIndex,
    answeredAt = answeredAt,
)

/**
 * La fila de una respuesta. Sin `answeredAt`, [stampedAt]: el instante en que se guarda, que es el de
 * entregar el cuestionario (v7); las filas anteriores a la v7 son las únicas que lo tienen nulo.
 */
internal fun AnswerRecord.toEntity(stampedAt: Instant) = AnswerEntity(
    sessionId = sessionId,
    blockId = blockId,
    questionId = questionId,
    selectedIndex = selectedIndex,
    isCorrect = isCorrect,
    responseMillis = responseMillis,
    confidence = confidence,
    delayBucket = delayBucket,
    stepIndex = stepIndex,
    answeredAt = answeredAt ?: stampedAt,
)
