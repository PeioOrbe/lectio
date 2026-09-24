package app.lectio.domain

import app.lectio.core.model.TextSegmentRecord
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.GeneratedQuestionSet
import app.lectio.qgen.api.GeneratorIds
import app.lectio.qgen.api.QuestionSetCache

/**
 * El camino de vuelta: de lo guardado a lo que entienden los puertos de `:qgen:api`.
 *
 * Se pierde el identificador de cada ítem, y no importa: lo que se devuelve así vuelve a pasar por
 * [QuestionRepository.persist], que es idempotente y recupera las mismas filas.
 */
fun StoredQuestionSet.asGenerated(): GeneratedQuestionSet = GeneratedQuestionSet(
    segmentHash = set.segmentHash,
    generatorId = set.generatorId,
    generatorVersion = set.generatorVersion,
    qualityTier = set.qualityTier,
    language = set.language,
    variant = set.variant,
    questions = questions.sortedBy { it.orderIndex }.map { question ->
        GeneratedQuestion(
            type = question.type,
            stem = question.stem,
            options = question.options,
            correctIndex = question.correctIndex,
            sourceCharStart = question.sourceCharStart,
            sourceCharEnd = question.sourceCharEnd,
            isTrap = question.isTrap,
        )
    },
)

/**
 * El corpus curado leído de la base. Filtra por [GeneratorIds.CURATED] y no se fía de la etiqueta
 * de calidad: un conjunto generado con etiqueta A no debería existir, pero si existiera, esto
 * impide que entre en una línea base por la puerta de atrás.
 */
class StoredCuratedSource(private val questions: QuestionRepository) : CuratedSource {

    override suspend fun find(segment: TextSegmentRecord) = questions
        .setsFor(segment.contentHash)
        .firstOrNull { it.set.generatorId == GeneratorIds.CURATED }
        ?.asGenerated()

    override suspend fun findUnused(segment: TextSegmentRecord) = findAllUnused(segment).firstOrNull()

    /** Las dos variantes que gasta una medida comparable (docs/06 §2.4), en el orden del repositorio. */
    override suspend fun findAllUnused(segment: TextSegmentRecord) = questions
        .unusedSetsFor(segment.contentHash)
        .filter { it.set.generatorId == GeneratorIds.CURATED }
        .map { it.asGenerated() }
}

/**
 * La caché de conjuntos generados (docs/06 §1 y §4). Solo devuelve lo **generado**: lo curado ya
 * lo busca antes [QuestionResolver], y devolverlo por aquí escondería de dónde salió.
 */
class StoredQuestionSetCache(private val questions: QuestionRepository) : QuestionSetCache {

    override suspend fun find(segmentHash: String): GeneratedQuestionSet? = questions
        .setsFor(segmentHash)
        .firstOrNull { it.set.generatorId != GeneratorIds.CURATED }
        ?.asGenerated()

    override suspend fun store(
        segmentHash: String,
        set: GeneratedQuestionSet,
    ) {
        questions.persist(set, segmentId = null)
    }
}
