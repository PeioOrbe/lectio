package app.lectio.domain

import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionType
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SummaryLevel
import app.lectio.core.model.TextSegmentRecord
import app.lectio.qgen.api.BookQuestionMarks
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.GeneratedQuestionSet
import app.lectio.qgen.api.GeneratorIds
import app.lectio.qgen.api.Purpose
import app.lectio.qgen.api.QuestionGenerator
import app.lectio.qgen.api.QuestionSpec
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

/**
 * Lo que la caché de conjuntos **no** sirve (`StoredQuestionSetCache`): las preguntas del libro y las de
 * una sonda de retención, que comparten el hash del trozo con las de su lectura.
 *
 * Las del libro las escribe el modelo del PC para el cuestionario del libro (docs/10 §145) y son de
 * calidad B: si la caché las devolviera, le ganarían al C del heurístico local y el resolutor las
 * serviría como preguntas **inmediatas** —moverían el adaptativo y se gastarían antes del cuestionario—.
 * Las de una sonda son las que va a preguntar la sonda. Y las dos se descartan **antes** de quedarse con
 * la primera, porque descartarlas después deja que escondan un conjunto que sí vale.
 */
class BookQuestionCacheTest : StringSpec({

    /**
     * El orden que promete el puerto —de más a menos calidad, y a igual calidad el más reciente primero,
     * como la consulta de Room (`createdAt DESC`)— sobre el doble en memoria, que las da en el orden en que
     * se guardaron. Sin él, el primer conjunto sería siempre el primero que guarda el test, y el filtro de
     * la caché no tendría nada que demostrar.
     */
    class QualityOrdered(
        private val stored: FakeQuestionRepository = FakeQuestionRepository(),
    ) : QuestionRepository by stored {
        override suspend fun setsFor(segmentHash: String): List<StoredQuestionSet> =
            stored.setsFor(segmentHash).asReversed().sortedBy { it.set.qualityTier }
    }

    /** El heurístico local, con un conjunto fijo; cuenta las veces que se le pide. */
    class FixedLocalGenerator(private val result: GeneratedQuestionSet) : QuestionGenerator {
        var calls = 0
            private set

        override val id = GeneratorIds.LOCAL_HEURISTIC
        override val version = result.generatorVersion
        override val qualityTier = QualityTier.C
        override val requiresNetwork = false
        override val requiresDownload = false

        override suspend fun generate(
            text: String,
            segment: TextSegmentRecord,
            spec: QuestionSpec,
        ): Result<GeneratedQuestionSet> {
            calls++
            return Result.success(result)
        }

        override fun canHandle(
            text: String,
            language: String,
        ) = true
    }

    /** Un texto propio: el corpus no tiene nada de él. */
    val noCurated = object : CuratedSource {
        override suspend fun find(segment: TextSegmentRecord): GeneratedQuestionSet? = null

        override suspend fun findUnused(segment: TextSegmentRecord): GeneratedQuestionSet? = null
    }

    val segment = TestRecords.segment("k0", "t", SegmentKind.CHUNK, 0, 0, 400)
    val hash = segment.contentHash

    fun set(
        generatorId: String,
        version: String,
        tier: QualityTier,
    ) = GeneratedQuestionSet(
        segmentHash = hash,
        generatorId = generatorId,
        generatorVersion = version,
        qualityTier = tier,
        language = "es",
        questions = listOf(
            GeneratedQuestion(
                type = QuestionType.INFERENCE,
                stem = "¿Por qué se cierra el pozo al final del fragmento?",
                options = listOf("Por la sequía", "Por la riada", "Por la mina", "Por el pleito"),
                correctIndex = 0,
            ),
        ),
    )

    fun bookSet(level: SummaryLevel) =
        set(GeneratorIds.REMOTE_LLM, BookQuestionMarks.versionOf("ollama-p1", "qwen3.5:9b", level, "t1"), QualityTier.B)

    val local = set(GeneratorIds.LOCAL_HEURISTIC, "LOCAL_1", QualityTier.C)
    val probe = set(GeneratorIds.LOCAL_HEURISTIC, "LOCAL_1${RETENTION_MARK}24h", QualityTier.C)

    "con uno local C y uno del libro B sobre el mismo hash, la caché devuelve el local" {
        val questions = QualityOrdered()
        questions.persist(local, segment.id)
        questions.persist(bookSet(SummaryLevel.CHUNK), segment.id)
        withClue("el del libro sale primero por calidad: es el caso que el filtro existe para cubrir") {
            questions.setsFor(hash).first().set.generatorId shouldBe GeneratorIds.REMOTE_LLM
        }

        StoredQuestionSetCache(questions).find(hash) shouldBe local
    }

    "con solo el del libro no hay nada que servir" {
        val questions = QualityOrdered()
        SummaryLevel.entries.forEach { questions.persist(bookSet(it), segment.id) }

        StoredQuestionSetCache(questions).find(hash).shouldBeNull()
    }

    "un REMOTE_LLM sin la marca del libro sí se sirve: la puerta queda abierta a un remoto en el resolutor" {
        val remote = set(GeneratorIds.REMOTE_LLM, "otro-remoto-1", QualityTier.B)
        val questions = QualityOrdered()
        questions.persist(local, segment.id)
        questions.persist(remote, segment.id)

        StoredQuestionSetCache(questions).find(hash) shouldBe remote
    }

    "los tres niveles con el mismo hash son tres conjuntos distintos" {
        val ids = SummaryLevel.entries.map { stableIdOf(bookSet(it)) }

        ids.toSet() shouldHaveSize 3
        val questions = QualityOrdered()
        SummaryLevel.entries.forEach { questions.persist(bookSet(it), segmentId = null) }
        questions.setsFor(hash) shouldHaveSize 3
    }

    "una sonda que sale primero no esconde el conjunto de la lectura" {
        val questions = QualityOrdered()
        questions.persist(local, segment.id)
        questions.persist(probe, segment.id)
        withClue("a igual calidad sale antes la más reciente, que es la sonda") {
            questions.setsFor(hash).first().set.generatorVersion shouldContain RETENTION_MARK
        }

        StoredQuestionSetCache(questions).find(hash) shouldBe local
    }

    "tampoco lo esconde uno del libro que sale primero, con una sonda detrás" {
        val questions = QualityOrdered()
        questions.persist(local, segment.id)
        questions.persist(probe, segment.id)
        questions.persist(bookSet(SummaryLevel.CHUNK), segment.id)

        StoredQuestionSetCache(questions).find(hash) shouldBe local
    }

    "la marca que lee la caché es la que escribe el resolutor en una sonda" {
        val questions = QualityOrdered()
        val resolver = QuestionResolver(noCurated, FixedLocalGenerator(local), StoredQuestionSetCache(questions))
        val spec = QuestionSpec(count = 1)
        val written = resolver.forSegment("texto", segment, spec, Purpose.RETENTION, DelayBucket.HOURS_24)
        written.shouldNotBeNull()
        withClue("sin esto, la prueba de abajo no ataría las dos copias de la marca") {
            written.generatorVersion shouldBe probe.generatorVersion
        }

        questions.persist(written, segment.id)
        StoredQuestionSetCache(questions).find(hash).shouldBeNull()
        questions.persist(local, segment.id)
        StoredQuestionSetCache(questions).find(hash) shouldBe local
    }

    "entrenando, el resolutor sirve lo guardado de la lectura y no vuelve a generar" {
        val questions = QualityOrdered()
        questions.persist(local, segment.id)
        questions.persist(probe, segment.id)
        questions.persist(bookSet(SummaryLevel.CHUNK), segment.id)
        val generator = FixedLocalGenerator(set(GeneratorIds.LOCAL_HEURISTIC, "LOCAL_2", QualityTier.C))
        val resolver = QuestionResolver(noCurated, generator, StoredQuestionSetCache(questions))

        resolver.forSegment("texto", segment, QuestionSpec(count = 1), Purpose.TRAINING) shouldBe local
        generator.calls shouldBe 0
    }
})
