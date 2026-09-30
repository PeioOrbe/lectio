package app.lectio.qgen.api

import app.lectio.core.model.SummaryLevel
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.property.Arb
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.printableAscii
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.util.UUID

/**
 * Las marcas de los conjuntos del libro y la única regla de forma de sus peticiones.
 *
 * Lo que fijan las filas escritas a mano **acaba guardado**: la versión forma parte del identificador
 * de cada conjunto (`stableIdOf`), así que un cambio de forma dejaría huérfanos los conjuntos ya
 * escritos. Por eso las versiones esperadas van literales y no construidas con [BookQuestionMarks]. La
 * forma es la de la R4 de la revisión de la fase 9: `"$promptVersion/$model@$textId+book-$level"`.
 */
class BookQuestionMarksTest : StringSpec({

    // Nombres de modelo como los de Ollama y otros que no debería devolver nunca, pero que escribe
    // el servidor y no se controlan desde aquí: con `#`, con la marca dentro, con `@`, vacío. Y
    // cualquier cadena ASCII imprimible, que trae `#`, `+`, `@`, `:` y `/` a menudo.
    val models: Arb<String> = Arb.choice(
        Arb.element(
            "qwen3.5:9b",
            "gemma4:12b",
            "llama3.1:8b-instruct-q4_K_M",
            "hf.co/bartowski/Qwen3-8B-GGUF:Q4_K_M",
            "modelo#raro",
            "trampa+book-chunk",
            "otro+book-",
            "con@arroba",
            "español:7b",
            "",
        ),
        Arb.string(0..40, Codepoint.printableAscii()),
    )
    val prompts: Arb<String> = Arb.element("ollama-p1", "ollama-p2", "ollama-p10")
    val levels: Arb<SummaryLevel> = Arb.enum<SummaryLevel>()
    val otherGenerators: Arb<String> =
        Arb.element(GeneratorIds.CURATED, GeneratorIds.LOCAL_HEURISTIC, GeneratorIds.ONDEVICE_LLM)

    // Los identificadores de texto que da la app son UUID; los demás, por si un día no lo son.
    val uuids: Arb<String> = Arb.bind(Arb.long(), Arb.long()) { high, low -> UUID(high, low).toString() }
    val textIds: Arb<String> = Arb.choice(
        uuids,
        Arb.element("t1", "texto+book-chunk", "a#b", "a@b", "a/b", "+book-", ""),
        Arb.string(0..40, Codepoint.printableAscii()),
    )

    "la versión de un trozo es la del contrato: prompts, modelo, texto y nivel" {
        val version = BookQuestionMarks.versionOf("ollama-p1", "qwen3.5:9b", SummaryLevel.CHUNK, TEXT_A)

        version shouldBe "ollama-p1/qwen3.5:9b@7c9e6679-7425-40de-944b-e07fc1f90ae7+book-chunk"
    }

    "los otros dos niveles se escriben así, y así quedan guardados" {
        BookQuestionMarks.versionOf("ollama-p1", "qwen3.5:9b", SummaryLevel.CHAPTER, TEXT_A) shouldBe
            "ollama-p1/qwen3.5:9b@7c9e6679-7425-40de-944b-e07fc1f90ae7+book-chapter"
        BookQuestionMarks.versionOf("ollama-p1", "qwen3.5:9b", SummaryLevel.BOOK, TEXT_A) shouldBe
            "ollama-p1/qwen3.5:9b@7c9e6679-7425-40de-944b-e07fc1f90ae7+book-book"
    }

    "un '#' en el nombre del modelo se sustituye, porque questionSetIdOf corta por él" {
        val version = BookQuestionMarks.versionOf("ollama-p1", "hf.co/u/modelo#q4#k", SummaryLevel.BOOK, "t1")

        version shouldBe "ollama-p1/hf.co/u/modelo_q4_k@t1+book-book"
    }

    "del identificador del texto, '#', '+', '@' y '/' pasan a '_'; del modelo, solo '#'" {
        BookQuestionMarks.versionOf("ollama-p1", "m+x@y/z", SummaryLevel.CHUNK, "a#b+c@d/e") shouldBe
            "ollama-p1/m+x@y/z@a_b_c_d_e+book-chunk"
        withClue("un texto cuyo identificador trae la marca no la deja en la versión") {
            BookQuestionMarks.versionOf("ollama-p1", "qwen3.5:9b", SummaryLevel.BOOK, "x+book-chunk") shouldBe
                "ollama-p1/qwen3.5:9b@x_book-chunk+book-book"
        }
    }

    "el mismo trozo en dos textos da dos versiones: sus conjuntos no se pisan (R4, hallazgo 10)" {
        // Dos importaciones del mismo PDF con otro rango de páginas dejan idénticos los capítulos que no
        // tocan, y el hash de un trozo es el de su cuerpo: sin el texto en la versión, el conjunto de B
        // tendría el identificador del de A y `persist` le cambiaría el `segmentId`.
        val inA = BookQuestionMarks.versionOf("ollama-p1", "qwen3.5:9b", SummaryLevel.CHUNK, TEXT_A)
        val inB = BookQuestionMarks.versionOf("ollama-p1", "qwen3.5:9b", SummaryLevel.CHUNK, TEXT_B)

        inA shouldNotBe inB
    }

    "propiedad: dos textos distintos nunca comparten versión, sea cual sea el modelo y el nivel" {
        checkAll(prompts, models, levels, uuids, uuids) { prompt, model, level, a, b ->
            if (a != b) {
                BookQuestionMarks.versionOf(prompt, model, level, a) shouldNotBe
                    BookQuestionMarks.versionOf(prompt, model, level, b)
            }
        }
    }

    "ninguna versión lleva '#', sea cual sea el modelo o el texto" {
        checkAll(prompts, models, levels, textIds) { prompt, model, level, textId ->
            BookQuestionMarks.versionOf(prompt, model, level, textId) shouldNotContain "#"
        }
    }

    "lo que sigue al último '@' es el texto, y no trae ni '+' ni '/'" {
        checkAll(prompts, models, levels, textIds) { prompt, model, level, textId ->
            val version = BookQuestionMarks.versionOf(prompt, model, level, textId)
            val textPart = version.substringAfterLast('@').substringBeforeLast(BookQuestionMarks.MARK)

            textPart shouldNotContain "+"
            textPart shouldNotContain "/"
            textPart.length shouldBe textId.length
        }
    }

    "la marca es la que repite a mano la consulta de BookQuizDao" {
        withClue("si cambia, cambia también el LIKE '%+book-%' de observeRemoteQuestionsOf") {
            BookQuestionMarks.MARK shouldBe "+book-"
        }
    }

    "isBookSet es true con el generador remoto y la marca" {
        BookQuestionMarks.isBookSet(GeneratorIds.REMOTE_LLM, "ollama-p1/qwen3.5:9b@t1+book-chunk") shouldBe true
    }

    "la marca sin el generador remoto no basta" {
        BookQuestionMarks.isBookSet(GeneratorIds.LOCAL_HEURISTIC, "ollama-p1/qwen3.5:9b@t1+book-chunk") shouldBe false
    }

    "el generador remoto sin la marca tampoco: sería uno dentro del resolutor" {
        BookQuestionMarks.isBookSet(GeneratorIds.REMOTE_LLM, "ollama-p1/qwen3.5:9b") shouldBe false
    }

    "la marca de una sonda de retención no es la del libro" {
        BookQuestionMarks.isBookSet(GeneratorIds.REMOTE_LLM, "ollama-p1/qwen3.5:9b+retention-24h") shouldBe false
    }

    "todo lo que escribe versionOf se reconoce, y solo con el generador remoto" {
        checkAll(prompts, models, levels, textIds, otherGenerators) { prompt, model, level, textId, other ->
            val version = BookQuestionMarks.versionOf(prompt, model, level, textId)

            BookQuestionMarks.isBookSet(GeneratorIds.REMOTE_LLM, version) shouldBe true
            BookQuestionMarks.isBookSet(other, version) shouldBe false
        }
    }

    "levelOf recupera los tres niveles" {
        BookQuestionMarks.levelOf("ollama-p1/qwen3.5:9b@t1+book-chunk") shouldBe SummaryLevel.CHUNK
        BookQuestionMarks.levelOf("ollama-p1/qwen3.5:9b@t1+book-chapter") shouldBe SummaryLevel.CHAPTER
        BookQuestionMarks.levelOf("ollama-p1/qwen3.5:9b@t1+book-book") shouldBe SummaryLevel.BOOK
    }

    "sin la marca, levelOf devuelve null" {
        BookQuestionMarks.levelOf("ollama-p1/qwen3.5:9b") shouldBe null
        BookQuestionMarks.levelOf("local-h1+retention-24h") shouldBe null
        BookQuestionMarks.levelOf("") shouldBe null
    }

    "con la marca y algo que no es un nivel, levelOf no adivina" {
        BookQuestionMarks.levelOf("ollama-p1/qwen3.5:9b@t1+book-") shouldBe null
        BookQuestionMarks.levelOf("ollama-p1/qwen3.5:9b@t1+book-page") shouldBe null
        BookQuestionMarks.levelOf("ollama-p1/qwen3.5:9b@t1+book-CHUNK") shouldBe null
        BookQuestionMarks.levelOf("ollama-p1/qwen3.5:9b@t1+book-chunk+retention-24h") shouldBe null
    }

    "levelOf deshace versionOf con cualquier modelo y cualquier texto, también con la marca dentro" {
        checkAll(prompts, models, levels, textIds) { prompt, model, level, textId ->
            BookQuestionMarks.levelOf(BookQuestionMarks.versionOf(prompt, model, level, textId)) shouldBe level
        }
    }

    "los tres niveles de una misma unidad dan tres versiones distintas" {
        // Es la razón de la marca: en un texto de un solo trozo, el hash del trozo, el del capítulo y
        // el del libro coinciden, y sin el nivel los tres conjuntos tendrían el mismo identificador.
        checkAll(prompts, models, textIds) { prompt, model, textId ->
            val versions = SummaryLevel.entries.map { BookQuestionMarks.versionOf(prompt, model, it, textId) }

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

private const val TEXT_A = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
private const val TEXT_B = "9b2f4c1e-0d3a-4e8b-a6f1-2c5d7e9f0a13"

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
