package app.lectio.domain

import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionType
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.corpus.CORPUS_SCHEMA_VERSION
import app.lectio.core.model.corpus.CorpusLicense
import app.lectio.core.model.corpus.CorpusQuestion
import app.lectio.core.model.corpus.CorpusQuestionSet
import app.lectio.core.model.corpus.CorpusText
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.GeneratedQuestionSet
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first

/**
 * El otro origen de los offsets: el corpus curado (`CorpusQuestion.sourceCharStart`). Los del fichero
 * son índices del **cuerpo del fichero**, y lo que los convierte en los del **cuerpo del trozo** —la
 * única convención, la que enseña la corrección (`GeneratedQuestion.sourceCharStart`)— es que
 * [ImportCuratedText] cargue el texto como **un solo trozo que empieza en 0**. Eso es lo que se fija
 * aquí: si el corpus se troceara, la evidencia de estas preguntas dejaría de apuntar donde dice, y
 * esto lo diría antes.
 */
class CuratedOffsetConventionTest : StringSpec({

    "un texto del corpus es un trozo que empieza en cero, y así sus offsets son los del trozo" {
        val loaded = load()

        withClue("el cuerpo no se normaliza: los offsets del fichero apuntan a ese texto exacto") {
            loaded.content shouldBe BODY
        }
        withClue("un solo trozo, el texto entero (ImportCuratedText)") {
            loaded.segments shouldHaveSize 1
            loaded.segment.charStart shouldBe 0
            loaded.segment.charEnd shouldBe loaded.content.length
        }
        withClue("el cuerpo del trozo es el cuerpo del fichero: la misma cadena, no una equivalente") {
            loaded.body shouldBe BODY
        }
    }

    "el tramo leído sobre el cuerpo del trozo es el pasaje que cita el ítem" {
        val loaded = load()
        val cited = loaded.questions.filter { it.sourceCharStart != null }

        cited shouldHaveSize 1
        val question = cited.single()
        withClue("el tramo respalda la respuesta, y no un pasaje de otra parte del texto") {
            loaded.body.substring(question.sourceCharStart!!, question.sourceCharEnd!!) shouldBe CITED
        }
    }
})

/** El texto cargado y lo que hace falta para leer un tramo: su cuerpo, su trozo y sus preguntas. */
private class Loaded(
    val content: String,
    val segments: List<TextSegmentRecord>,
    val questions: List<QuestionRecord>,
) {
    val segment: TextSegmentRecord get() = segments.first()

    /** Lo que la corrección tiene que recortar: `[charStart, charEnd)` del cuerpo. */
    val body: String get() = content.substring(segment.charStart, segment.charEnd)
}

private suspend fun load(): Loaded {
    val texts = FakeTextRepository()
    val questions = FakeQuestionRepository()
    val import = ImportCuratedText(
        texts = texts,
        questions = questions,
        reader = SingleSetReader,
        profile = SpanishProfile(),
        clock = Clock.fixed(Instant.parse("2026-09-24T09:00:00Z"), ZoneOffset.UTC),
        ids = CountingIds("c"),
    )

    val load = import(DOCUMENT)
    check(load is CorpusLoad.Loaded) { "el fichero no se cargó: $load" }

    val record = texts.observeAll().first().single()
    val stored = questions.setsFor(record.contentHash).single()
    return Loaded(texts.content(record.id), texts.segments(record.id, SegmentKind.CHUNK), stored.questions)
}

/** Lo que hace `CorpusMapping` en `:qgen:curated`, que `:domain` no puede nombrar (docs/02 §6). */
private object SingleSetReader : CorpusReader {
    override fun rejectionOf(text: CorpusText): String? = null

    override fun setsOf(
        text: CorpusText,
        segmentHash: String,
    ): List<GeneratedQuestionSet> = text.questionSets.map { set ->
        GeneratedQuestionSet(
            segmentHash = segmentHash,
            generatorId = "curated",
            generatorVersion = "${text.schemaVersion}.${text.revision}",
            qualityTier = QualityTier.B,
            language = text.language,
            variant = set.variant,
            questions = set.questions.map { q ->
                GeneratedQuestion(
                    type = q.type,
                    stem = q.stem,
                    options = q.options,
                    correctIndex = q.correctIndex,
                    sourceCharStart = q.sourceCharStart,
                    sourceCharEnd = q.sourceCharEnd,
                    isTrap = q.trap,
                )
            },
        )
    }

    override fun demotionsOf(text: CorpusText): List<String> = emptyList()
}

/** El pasaje que cita el único ítem con offsets. Va en el segundo párrafo, no en el primero. */
private const val CITED = "el limo levantó el suelo doce centímetros"

private val BODY = """
    La estación de aforo del Duero registró en 1987 la crecida más alta del siglo. El agua llegó a la
    altura del segundo escalón y la vega quedó cubierta durante cuatro días.

    La vega de Tudela no recuperó su forma anterior: $CITED en las parcelas bajas, y el canal quedó
    por debajo de la cota que necesitaba para regar.
""".trimIndent()

private val DOCUMENT = CorpusText(
    schemaVersion = CORPUS_SCHEMA_VERSION,
    revision = 1,
    id = "div-900",
    title = "La vega",
    author = null,
    genre = TextGenre.DIVULGACION,
    language = "es",
    license = CorpusLicense.PROPIO,
    attribution = "Escrito para el corpus de Lectio",
    sourceUrl = null,
    text = BODY,
    questionSets = listOf(
        CorpusQuestionSet(
            variant = "A",
            questions = listOf(
                CorpusQuestion(
                    id = "div-900-A-1",
                    type = QuestionType.DETAIL,
                    stem = "¿Cuánto levantó el limo el suelo de las parcelas bajas?",
                    options = listOf("Doce centímetros", "Dos metros", "Un palmo", "Nada"),
                    correctIndex = 0,
                    sourceCharStart = BODY.indexOf(CITED),
                    sourceCharEnd = BODY.indexOf(CITED) + CITED.length,
                    answerableWithoutText = false,
                ),
            ),
        ),
    ),
)
