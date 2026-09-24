package app.lectio.domain

import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionSetRecord
import app.lectio.qgen.api.GeneratedQuestionSet
import java.time.Instant

/**
 * Preguntas y respuestas en memoria, con la semántica que el puerto pide: [persist] idempotente
 * por [stableIdOf] y sin reescribir un conjunto que ya tiene respuestas.
 */
class FakeQuestionRepository : QuestionRepository {

    private val sets = mutableMapOf<String, StoredQuestionSet>()
    private val answers = mutableListOf<AnswerRecord>()

    override suspend fun persist(
        set: GeneratedQuestionSet,
        segmentId: String?,
    ): StoredQuestionSet {
        val id = stableIdOf(set)
        val answered = answers.any { answer -> sets[id]?.questions.orEmpty().any { it.id == answer.questionId } }
        sets[id]?.takeIf { answered }?.let { return it }

        val stored = StoredQuestionSet(
            set = QuestionSetRecord(
                id = id,
                segmentId = segmentId,
                segmentHash = set.segmentHash,
                generatorId = set.generatorId,
                generatorVersion = set.generatorVersion,
                qualityTier = set.qualityTier,
                variant = set.variant,
                createdAt = sets[id]?.set?.createdAt ?: Instant.EPOCH,
                language = set.language,
            ),
            questions = set.questions.mapIndexed { index, question ->
                QuestionRecord(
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
                )
            },
        )
        sets[id] = stored
        return stored
    }

    override suspend fun load(setId: String): StoredQuestionSet? = sets[setId]

    override suspend fun setsFor(segmentHash: String): List<StoredQuestionSet> =
        sets.values.filter { it.set.segmentHash == segmentHash }

    /**
     * Los de **calidad A** sin responder, como pide el puerto (`RoomQuestionRepository` consulta
     * `findUnused(hash, QualityTier.A)`). Sin el filtro de calidad, un conjunto curado de calidad B
     * —que es como viaja el corpus mientras A5 no lo firme— entraba en una línea base en los tests y
     * no en la app.
     */
    override suspend fun unusedSetsFor(segmentHash: String): List<StoredQuestionSet> = setsFor(segmentHash)
        .filter { it.set.qualityTier == QualityTier.A }
        .filter { stored -> answers.none { a -> stored.questions.any { it.id == a.questionId } } }

    override suspend fun saveAnswers(answers: List<AnswerRecord>) {
        this.answers += answers
    }

    override suspend fun answersOf(sessionId: String): List<AnswerRecord> = answers.filter { it.sessionId == sessionId }

    override suspend fun answersOfBlock(blockId: String): List<AnswerRecord> = answers.filter { it.blockId == blockId }

    override suspend fun scoringAnswerCount(sessionId: String): Int {
        val traps = sets.values.flatMap { it.questions }.filter { it.isTrap }.map { it.id }.toSet()
        return answers.count {
            it.sessionId == sessionId && it.questionId !in traps && it.delayBucket == DelayBucket.IMMEDIATE
        }
    }

    /** Como la consulta de Room: las inmediatas del paso, sin la trampa, en el orden de sus preguntas. */
    override suspend fun scoringAnswersOf(
        sessionId: String,
        stepIndex: Int,
    ): List<ScoringAnswer> {
        val questions = sets.values.flatMap { it.questions }.associateBy { it.id }
        return answers
            .filter {
                it.sessionId == sessionId && it.stepIndex == stepIndex && it.delayBucket == DelayBucket.IMMEDIATE
            }
            .mapNotNull { answer -> questions[answer.questionId]?.takeUnless { it.isTrap }?.let { it to answer } }
            .sortedWith(compareBy({ it.first.questionSetId }, { it.first.orderIndex }))
            .map { (question, answer) -> ScoringAnswer(question.type, answer.isCorrect, question.optionCount) }
    }
}
