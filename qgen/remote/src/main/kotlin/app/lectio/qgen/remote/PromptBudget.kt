package app.lectio.qgen.remote

import app.lectio.qgen.api.ChunkDigestRequest
import kotlin.math.ceil

/**
 * Cuánto cabe en el contexto (docs/10 §148b, D21 del contrato de la fase 9): 4096 tokens menos 1024 de
 * salida y 128 de margen dejan **2944 de entrada** ([OllamaLimits.INPUT_BUDGET_TOKENS]).
 *
 * La estimación es por caracteres ([OllamaLimits.CHARS_PER_TOKEN], una cifra 🟦 a la baja), sin el
 * tokenizador del modelo, que el móvil no tiene. Se comprueba **antes** de enviar porque Ollama no avisa
 * cuando algo no cabe: recorta la entrada por el principio y contesta igual, sobre otro texto. Lo que se le
 * escapa a la estimación lo caza después `prompt_eval_count` (`CONTEXT_OVERFLOW`).
 */
internal object PromptBudget {

    fun estimateTokens(text: String): Int = ceil(text.length / OllamaLimits.CHARS_PER_TOKEN).toInt()

    /** El sistema más el mensaje del usuario, en tokens estimados. */
    fun estimate(
        system: String,
        user: String,
    ): Int = estimateTokens(system) + estimateTokens(user)

    fun fits(
        system: String,
        user: String,
    ): Boolean = estimate(system, user) <= OllamaLimits.INPUT_BUDGET_TOKENS

    /**
     * El trozo tal como cabe. Si no cabe entero, se quitan los resúmenes anteriores **de uno en uno,
     * empezando por el más antiguo**, que es el que menos dice de lo que acaba de pasar. Si ni sin ninguno
     * cabe, el trozo es demasiado largo y no cabrá nunca: [ChunkFit.TooLong], que deja la fila fallida a la
     * primera. Pasa a partir de unas mil palabras de prosa, y el lector puede elegir trozos de hasta 4.000
     * (`ChunkSizeLimits`).
     *
     * El cuerpo no se recorta nunca: un trozo cortado tendría preguntas sobre la mitad que se leyó y
     * evidencias sobre un texto que no es el suyo. Y si se quitan todos los resúmenes, el prompt lo dice en
     * vez de afirmar que el trozo abre el capítulo, que no sería verdad.
     */
    fun fitChunk(request: ChunkDigestRequest): ChunkFit {
        val system = Prompts.system(request.language)
        val previous = request.previousSummaries
        val omitted = previous.isNotEmpty()
        val fitted = (previous.size downTo 0).asSequence()
            .map { kept -> request.copy(previousSummaries = previous.takeLast(kept)) }
            .map { trimmed -> ChunkFit.Fits(trimmed, Prompts.chunk(trimmed, previousOmitted = omitted)) }
            .firstOrNull { fits(system, it.user) }
        val bare = Prompts.chunk(request.copy(previousSummaries = emptyList()), previousOmitted = omitted)
        return fitted ?: ChunkFit.TooLong(estimate(system, bare), OllamaLimits.INPUT_BUDGET_TOKENS)
    }
}

/** Cómo cabe un trozo en el contexto. */
internal sealed interface ChunkFit {

    /** Cabe con [request], que puede traer menos resúmenes anteriores que el original, y este es su [user]. */
    data class Fits(
        val request: ChunkDigestRequest,
        val user: String,
    ) : ChunkFit

    /** No cabe ni sin resúmenes anteriores. Las dos cifras, en tokens estimados. */
    data class TooLong(
        val estimatedTokens: Int,
        val budgetTokens: Int,
    ) : ChunkFit
}
