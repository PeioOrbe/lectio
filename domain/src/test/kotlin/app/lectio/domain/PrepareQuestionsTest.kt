package app.lectio.domain

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionType
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.GeneratedQuestionSet
import app.lectio.qgen.api.GeneratorIds
import app.lectio.qgen.api.Purpose
import app.lectio.qgen.api.QuestionGenerator
import app.lectio.qgen.api.QuestionSetCache
import app.lectio.qgen.api.QuestionSpec
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant

/**
 * **Lo único de la fase que no se puede deshacer**: gastar en una sesión de entrenamiento las
 * preguntas de un texto que la línea base necesita virgen (docs/06 §2.2).
 *
 * La línea base son dos rondas separadas por una semana, cuatro textos que el lector no haya
 * visto. Si un martes cualquiera se entrena con `div-004`, el martes siguiente no hay con qué
 * medir el efecto de práctica de docs/08 §4.4, y eso no se arregla escribiendo otro texto: el
 * lector ya lo ha leído.
 */
class PrepareQuestionsTest : StringSpec({

    val segment = TextSegmentRecord(
        id = "seg-1",
        textId = "txt-1",
        kind = SegmentKind.CHUNK,
        label = "",
        orderIndex = 0,
        charStart = 0,
        charEnd = 400,
        contentHash = "hash-1",
        wordCount = 300,
        syllableCount = 600,
        difficultyScore = 50.0,
        genreOverride = null,
        hasQuestionSet = true,
    )

    fun text(reservedFor: String) = TextRecord(
        id = "txt-1",
        title = "El suelo que baja",
        author = null,
        source = TextSource.CURATED,
        originalUri = null,
        contentPath = "texts/txt-1.txt",
        contentHash = "hash-1",
        language = "es",
        genre = TextGenre.DIVULGACION,
        genreAssignedBy = AssignedBy.CURATED,
        wordCount = 300,
        charCount = 1_500,
        syllableCount = 600,
        sentenceCount = 15,
        paragraphCount = 3,
        inflesz = 60.0,
        fernandezHuerta = 70.0,
        meanWordLength = 4.8,
        meanSentenceLength = 20.0,
        rareWordRatio = null,
        lexiconId = "NONE",
        difficultyScore = 50.0,
        ocrUsed = false,
        extractionQuality = 1.0,
        importedAt = Instant.EPOCH,
        lastOpenedAt = null,
        isCurated = true,
        reservedFor = reservedFor,
        pipelineVersion = ImportProvenance.NONE,
        qualityFormulaId = ImportProvenance.NONE,
        difficultyFormulaId = ImportProvenance.DIFFICULTY_FORMULA,
    )

    val generated = GeneratedQuestionSet(
        segmentHash = segment.contentHash,
        generatorId = GeneratorIds.LOCAL_HEURISTIC,
        generatorVersion = "LOCAL_1",
        qualityTier = QualityTier.C,
        language = "es",
        questions = listOf(
            GeneratedQuestion(
                type = QuestionType.LITERAL,
                stem = "¿Qué le ocurre a la tubería del pozo con los años?",
                options = listOf("Sobresale más", "Se hunde", "Se inclina", "Se oxida"),
                correctIndex = 0,
            ),
        ),
    )

    /** El cuerpo del texto de la prueba. Lo mismo que se guarda y lo que se le pasa al resolutor. */
    val body = "El terreno de alrededor ha bajado."

    class AlwaysCurated(private val set: GeneratedQuestionSet?) : CuratedSource {
        override suspend fun find(segment: TextSegmentRecord) = set

        override suspend fun findUnused(segment: TextSegmentRecord) = set
    }

    class AlwaysLocal(private val set: GeneratedQuestionSet) : QuestionGenerator {
        override val id = GeneratorIds.LOCAL_HEURISTIC
        override val version = "LOCAL_1"
        override val qualityTier = QualityTier.C
        override val requiresNetwork = false
        override val requiresDownload = false

        override fun canHandle(
            text: String,
            language: String,
        ) = true

        override suspend fun generate(
            text: String,
            segment: TextSegmentRecord,
            spec: QuestionSpec,
        ) = Result.success(set)
    }

    class NoCache : QuestionSetCache {
        override suspend fun find(segmentHash: String): GeneratedQuestionSet? = null

        override suspend fun store(
            segmentHash: String,
            set: GeneratedQuestionSet,
        ) = Unit
    }

    /**
     * [curated] a null deja el corpus fuera de la prueba: entonces lo único que puede parar a un
     * propósito es la reserva del texto, y no el «sin medir» con el que el resolutor responde a
     * una sonda sobre texto curado.
     */
    suspend fun prepareWith(
        reservedFor: String,
        purpose: Purpose,
        curated: GeneratedQuestionSet? = generated,
        bucket: DelayBucket = DelayBucket.HOURS_24,
    ): StoredQuestionSet? {
        val texts = FakeTextRepository()
        texts.save(text(reservedFor), body, listOf(segment))
        val questions = FakeQuestionRepository()
        val resolver = QuestionResolver(AlwaysCurated(curated), AlwaysLocal(generated), NoCache())

        return PrepareQuestions(resolver, questions, texts)(
            text = body,
            segment = segment,
            spec = QuestionSpec(seed = 1L),
            purpose = purpose,
            // Una ventana de verdad también en los propósitos que la ignoran: así, lo que para a
            // una sonda en estas pruebas es la reserva del texto y nunca la falta de ventana.
            bucket = bucket,
        )
    }

    "un texto reservado para la línea base no gasta sus preguntas entrenando" {
        prepareWith(CorpusReservation.BASELINE.name, Purpose.TRAINING).shouldBeNull()
    }

    "ni uno reservado para una prueba de transferencia" {
        prepareWith(CorpusReservation.TRANSFER.name, Purpose.TRAINING).shouldBeNull()
    }

    "pero la propia línea base sí puede usar el suyo: para eso está reservado" {
        prepareWith(CorpusReservation.BASELINE.name, Purpose.BASELINE).shouldNotBeNull()
    }

    "y un texto sin reserva se puede entrenar con normalidad" {
        withClue("es el caso de todo lo que el usuario importa") {
            prepareWith(ImportProvenance.NO_RESERVATION, Purpose.TRAINING).shouldNotBeNull()
        }
    }

    "una fila anterior a la versión 5 de la base no está reservada: el centinela no es una reserva" {
        prepareWith(ImportProvenance.UNKNOWN, Purpose.TRAINING).shouldNotBeNull()
    }

    // --- Y una sonda de retención tampoco -----------------------------------------------------

    "una sonda de retención no gasta las preguntas de un texto reservado para la línea base" {
        // Sin corpus por medio a propósito: lo que tiene que parar la sonda es la **reserva**, no
        // el «sin medir» del resolutor. Es el caso de un texto reservado cuyo segmento no está en
        // el corpus —una huella que no casa, una reserva sobre un texto propio—, donde la sonda
        // llegaría a generar preguntas y a responderlas contra un texto que hay que dejar virgen.
        prepareWith(CorpusReservation.BASELINE.name, Purpose.RETENTION, curated = null).shouldBeNull()
    }

    "ni las de uno reservado para una prueba de transferencia" {
        prepareWith(CorpusReservation.TRANSFER.name, Purpose.RETENTION, curated = null).shouldBeNull()
    }

    "pero sobre un texto sin reserva sí puede generar las suyas" {
        withClue("es el caso de docs/06 §7 para los 7 días: texto propio y preguntas generadas") {
            prepareWith(ImportProvenance.NO_RESERVATION, Purpose.RETENTION, curated = null).shouldNotBeNull()
        }
    }

    "la prueba inmediata y las dos ventanas diferidas se guardan como tres conjuntos distintos" {
        // Aquí es donde el defecto se veía de verdad: el resolutor podía devolver ítems distintos
        // y daba igual, porque `persist` deriva la fila de `stableIdOf` —que no mira la semilla— y
        // devolvía el conjunto ya guardado. La sonda acababa sirviendo, palabra por palabra, las
        // preguntas de la prueba inmediata (docs/10 §97b, docs/06 §7).
        val texts = FakeTextRepository()
        texts.save(text(ImportProvenance.NO_RESERVATION), body, listOf(segment))
        val questions = FakeQuestionRepository()
        val resolver = QuestionResolver(AlwaysCurated(null), AlwaysLocal(generated), NoCache())
        val prepare = PrepareQuestions(resolver, questions, texts)

        suspend fun setIdOf(
            purpose: Purpose,
            bucket: DelayBucket?,
        ): String? = prepare(body, segment, QuestionSpec(seed = 1L), purpose, bucket)?.set?.id

        val ids = listOfNotNull(
            setIdOf(Purpose.TRAINING, null),
            setIdOf(Purpose.RETENTION, DelayBucket.HOURS_24),
            setIdOf(Purpose.RETENTION, DelayBucket.DAYS_7),
        )

        withClue("tres conjuntos guardados, no uno servido tres veces: $ids") {
            ids.size shouldBe 3
            ids.toSet().size shouldBe 3
        }
    }
})
