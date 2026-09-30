package app.lectio.qgen.api

import app.lectio.core.model.SummaryLevel
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.property.Arb
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.printableAscii
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll

/**
 * Las marcas de los conjuntos del libro y la única regla de forma de sus peticiones.
 *
 * Lo que fijan las filas escritas a mano **acaba guardado**: la versión forma parte del identificador
 * de cada conjunto (`stableIdOf`), así que un cambio de forma dejaría huérfanos los conjuntos ya
 * escritos. Por eso las versiones esperadas van literales y no construidas con [BookQuestionMarks].
 */
class BookQuestionMarksTest : StringSpec({

    // Nombres de modelo como los de Ollama y otros que no debería devolver nunca, pero que escribe
    // el servidor y no se controlan desde aquí: con `#`, con la marca dentro, vacío. Y cualquier
    // cadena ASCII imprimible, que trae `#`, `+`, `:` y `/` a menudo.
    val models: Arb<String> = Arb.choice(
        Arb.element(
            "qwen3.5:9b",
            "gemma4:12b",
            "llama3.1:8b-instruct-q4_K_M",
            "hf.co/bartowski/Qwen3-8B-GGUF:Q4_K_M",
            "modelo#raro",
            "trampa+book-chunk",
            "otro+book-",
            "español:7b",
            "",
        ),
        Arb.string(0..40, Codepoint.printableAscii()),
    )
    val prompts: Arb<String> = Arb.element("ollama-p1", "ollama-p2", "ollama-p10")
    val levels: Arb<SummaryLevel> = Arb.enum<SummaryLevel>()
    val otherGenerators: Arb<String> =
        Arb.element(GeneratorIds.CURATED, GeneratorIds.LOCAL_HEURISTIC, GeneratorIds.ONDEVICE_LLM)

    "la versión de un trozo es la del contrato, con el modelo tal cual" {
        val version = BookQuestionMarks.versionOf("ollama-p1", "qwen3.5:9b", SummaryLevel.CHUNK)

        version shouldBe "ollama-p1/qwen3.5:9b+book-chunk"
    }

    "los otros dos niveles se escriben así, y así quedan guardados" {
        BookQuestionMarks.versionOf("ollama-p1", "qwen3.5:9b", SummaryLevel.CHAPTER) shouldBe
            "ollama-p1/qwen3.5:9b+book-chapter"
        BookQuestionMarks.versionOf("ollama-p1", "qwen3.5:9b", SummaryLevel.BOOK) shouldBe
            "ollama-p1/qwen3.5:9b+book-book"
    }

    "un '#' en el nombre del modelo se sustituye, porque questionSetIdOf corta por él" {
        val version = BookQuestionMarks.versionOf("ollama-p1", "hf.co/u/modelo#q4#k", SummaryLevel.BOOK)

        version shouldBe "ollama-p1/hf.co/u/modelo_q4_k+book-book"
    }

    "ninguna versión lleva '#', sea cual sea el modelo" {
        checkAll(prompts, models, levels) { prompt, model, level ->
            BookQuestionMarks.versionOf(prompt, model, level) shouldNotContain "#"
        }
    }

    "la marca es la que repite a mano la consulta de BookQuizDao" {
        withClue("si cambia, cambia también el LIKE '%+book-%' de observeRemoteQuestionsOf") {
            BookQuestionMarks.MARK shouldBe "+book-"
        }
    }

    "isBookSet es true con el generador remoto y la marca" {
        BookQuestionMarks.isBookSet(GeneratorIds.REMOTE_LLM, "ollama-p1/qwen3.5:9b+book-chunk") shouldBe true
    }

    "la marca sin el generador remoto no basta" {
        BookQuestionMarks.isBookSet(GeneratorIds.LOCAL_HEURISTIC, "ollama-p1/qwen3.5:9b+book-chunk") shouldBe false
    }

    "el generador remoto sin la marca tampoco: sería uno dentro del resolutor" {
        BookQuestionMarks.isBookSet(GeneratorIds.REMOTE_LLM, "ollama-p1/qwen3.5:9b") shouldBe false
    }

    "la marca de una sonda de retención no es la del libro" {
        BookQuestionMarks.isBookSet(GeneratorIds.REMOTE_LLM, "ollama-p1/qwen3.5:9b+retention-24h") shouldBe false
    }

    "todo lo que escribe versionOf se reconoce, y solo con el generador remoto" {
        checkAll(prompts, models, levels, otherGenerators) { prompt, model, level, other ->
            val version = BookQuestionMarks.versionOf(prompt, model, level)

            BookQuestionMarks.isBookSet(GeneratorIds.REMOTE_LLM, version) shouldBe true
            BookQuestionMarks.isBookSet(other, version) shouldBe false
        }
    }

    "levelOf recupera los tres niveles" {
        BookQuestionMarks.levelOf("ollama-p1/qwen3.5:9b+book-chunk") shouldBe SummaryLevel.CHUNK
        BookQuestionMarks.levelOf("ollama-p1/qwen3.5:9b+book-chapter") shouldBe SummaryLevel.CHAPTER
        BookQuestionMarks.levelOf("ollama-p1/qwen3.5:9b+book-book") shouldBe SummaryLevel.BOOK
    }

    "sin la marca, levelOf devuelve null" {
        BookQuestionMarks.levelOf("ollama-p1/qwen3.5:9b") shouldBe null
        BookQuestionMarks.levelOf("local-h1+retention-24h") shouldBe null
        BookQuestionMarks.levelOf("") shouldBe null
    }

    "con la marca y algo que no es un nivel, levelOf no adivina" {
        BookQuestionMarks.levelOf("ollama-p1/qwen3.5:9b+book-") shouldBe null
        BookQuestionMarks.levelOf("ollama-p1/qwen3.5:9b+book-page") shouldBe null
        BookQuestionMarks.levelOf("ollama-p1/qwen3.5:9b+book-CHUNK") shouldBe null
        BookQuestionMarks.levelOf("ollama-p1/qwen3.5:9b+book-chunk+retention-24h") shouldBe null
    }

    "levelOf deshace versionOf con cualquier modelo, también con la marca dentro del nombre" {
        checkAll(prompts, models, levels) { prompt, model, level ->
            BookQuestionMarks.levelOf(BookQuestionMarks.versionOf(prompt, model, level)) shouldBe level
        }
    }

    "los tres niveles de una misma unidad dan tres versiones distintas" {
        // Es la razón de la marca: en un texto de un solo trozo, el hash del trozo, el del capítulo y
        // el del libro coinciden, y sin el nivel los tres conjuntos tendrían el mismo identificador.
        checkAll(prompts, models) { prompt, model ->
            val versions = SummaryLevel.entries.map { BookQuestionMarks.versionOf(prompt, model, it) }

            versions.distinct().size shouldBe SummaryLevel.entries.size
        }
    }

    "un DigestRequest de trozo no se puede construir: un trozo va con su cuerpo" {
        shouldThrow<IllegalArgumentException> {
            digestRequest(SummaryLevel.CHUNK)
        }
    }

    "uno de capítulo o de libro sí" {
        digestRequest(SummaryLevel.CHAPTER).level shouldBe SummaryLevel.CHAPTER
        digestRequest(SummaryLevel.BOOK).level shouldBe SummaryLevel.BOOK
    }
})

private fun digestRequest(level: SummaryLevel): DigestRequest = DigestRequest(
    level = level,
    bookTitle = "La niebla del valle",
    chapterLabel = if (level == SummaryLevel.BOOK) "" else "Capítulo 1 — El rocío",
    parts = listOf(
        DigestPart(label = "Trozo 1", summary = "El aire se enfría al anochecer y el vapor se condensa."),
        DigestPart(label = "Trozo 2", summary = "«¿Por qué aquí y no en la ladera?», pregunta el guarda."),
    ),
    language = "es",
    segmentHash = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08",
    attempt = 0,
)
