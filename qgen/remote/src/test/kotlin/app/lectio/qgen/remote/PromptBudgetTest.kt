package app.lectio.qgen.remote

import app.lectio.qgen.api.ChunkDigestRequest
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.random.Random

/**
 * El presupuesto de contexto (docs/10 §148b, D21 del contrato de la fase 9): 2944 tokens de entrada, a 2,8
 * caracteres por token. Ollama no avisa cuando algo no cabe —recorta la entrada y contesta igual—, así que
 * esto se comprueba antes de enviar.
 */
class PromptBudgetTest : StringSpec({

    "la entrada son 4096 menos 1024 de salida y 128 de margen" {
        OllamaLimits.INPUT_BUDGET_TOKENS shouldBe 2944
        PromptBudget.estimateTokens("a".repeat(28)) shouldBe 10
        PromptBudget.estimateTokens("a".repeat(29)) shouldBe 11
    }

    "un trozo de 600 palabras con tres resúmenes anteriores cabe entero" {
        val request = request(words = 600, previous = 3)

        val fit = PromptBudget.fitChunk(request).shouldBeInstanceOf<ChunkFit.Fits>()

        fit.request shouldBe request
    }

    "uno de 4.000 palabras no cabe ni sin resúmenes" {
        val fit = PromptBudget.fitChunk(request(words = 4_000, previous = 3)).shouldBeInstanceOf<ChunkFit.TooLong>()

        fit.budgetTokens shouldBe OllamaLimits.INPUT_BUDGET_TOKENS
        fit.estimatedTokens shouldBeGreaterThan OllamaLimits.INPUT_BUDGET_TOKENS
    }

    "lo primero que se quita son los resúmenes, de uno en uno y empezando por el más antiguo; el cuerpo, nunca" {
        // El trozo más largo que cabe con un solo resumen anterior: con los tres ya no cabe.
        val words = (600..1_500).last { n -> fits(request(words = n, previous = 1)) }
        val full = request(words = words, previous = 3)
        withClue("con sus tres resúmenes no cabe") { fits(full) shouldBe false }

        val fit = PromptBudget.fitChunk(full).shouldBeInstanceOf<ChunkFit.Fits>()

        fit.request.body shouldBe full.body
        val kept = fit.request.previousSummaries.size
        withClue("se quita alguno, pero no todos: con uno cabía") { (kept in 1..2) shouldBe true }
        withClue("se quedan los más recientes, que son los que dicen qué acaba de pasar") {
            fit.request.previousSummaries shouldBe full.previousSummaries.takeLast(kept)
        }
        withClue("y con uno más ya no cabría: se ha quitado lo justo") {
            fits(full.copy(previousSummaries = full.previousSummaries.takeLast(kept + 1))) shouldBe false
        }
        fit.user shouldBe Prompts.chunk(fit.request)
    }

    "si no cabe ninguno, el prompt dice que lo anterior no cabe, no que el trozo abra el capítulo" {
        // El más largo que cabe sin resúmenes y con el aviso de que se quitaron, que ocupa lo suyo.
        val words = (600..1_500).last { n ->
            val user = Prompts.chunk(request(words = n, previous = 0), previousOmitted = true)
            PromptBudget.fits(Prompts.system("es"), user)
        }

        val fit = PromptBudget.fitChunk(request(words = words, previous = 3)).shouldBeInstanceOf<ChunkFit.Fits>()

        fit.request.previousSummaries shouldBe emptyList()
        fit.user shouldContain "(no cabe aquí: resume solo este fragmento)"
        fit.user shouldNotContain "(el fragmento abre el capítulo)"
    }
})

/**
 * Prosa en español con la mezcla de una página de verdad: muchas palabras función cortas y algunas
 * largas, algo más de cuatro letras de media.
 */
private val VOCABULARY = listOf(
    "el", "la", "de", "que", "y", "en", "a", "los", "se", "del", "las", "un", "por", "con", "no", "una",
    "su", "para", "es", "al", "lo", "como", "más", "pero", "agua", "acuífero", "baja", "cuando", "bombea",
    "deprisa", "lluvia", "repone", "granos", "terreno", "pierde", "altura", "arcillas", "láminas", "Sabina",
    "niño", "otoño", "después", "tapia", "mirlo", "ordenación", "encajadas",
)

private fun prose(
    words: Int,
    seed: Int,
): String {
    val random = Random(seed)
    return (1..words).joinToString(" ") { i ->
        VOCABULARY[random.nextInt(VOCABULARY.size)] + if (i % 15 == 0) "." else ""
    }
}

/** Un resumen de 80 palabras, el límite que pide el prompt. Todos miden lo mismo. */
private val SUMMARY = prose(OllamaLimits.CHUNK_SUMMARY_WORDS, seed = 7)

private fun request(
    words: Int,
    previous: Int,
) = ChunkDigestRequest(
    body = prose(words, seed = words),
    chapterLabel = "Capítulo 3. Las aguas de abajo",
    previousSummaries = (1..previous).map { "($it) $SUMMARY" },
    language = "es",
    segmentHash = "hash",
    attempt = 0,
)

private fun fits(request: ChunkDigestRequest): Boolean =
    PromptBudget.fits(Prompts.system(request.language), Prompts.chunk(request))
