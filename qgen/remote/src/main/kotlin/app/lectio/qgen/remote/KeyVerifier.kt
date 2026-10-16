package app.lectio.qgen.remote

import app.lectio.core.model.RemoteEndpoint
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.ModelOutcome
import kotlin.random.Random

/** Lo que dice la segunda llamada sobre la clave de una pregunta. */
internal sealed interface VerifyResult {

    /** Eligió la misma opción que marcó la primera. */
    data object Agrees : VerifyResult

    /** Eligió otra, o dijo que el texto no respalda ninguna o respalda más de una. */
    data object Disagrees : VerifyResult

    /** Contestó algo que no se puede leer, o la respuesta no sirve (salida cortada, HTTP 400). */
    data object Unusable : VerifyResult

    /**
     * No se pudo comprobar por algo que no es de la fila —el PC, la red, el modelo o el servidor—: la
     * pregunta no se puede dar por buena, y la unidad entera espera con [outcome], **tal cual**, que es lo
     * que la cola necesita para saber si seguir: un modelo que falta es [ModelOutcome.ModelMissing] y no
     * un PC inalcanzable, y un 5xx lleva su `reachedServer` (R1 de la revisión de la fase 9).
     */
    data class Waiting(val outcome: ModelOutcome) : VerifyResult
}

/**
 * La comprobación de la clave (docs/10 §146, D19 del contrato de la fase 9): **una llamada por pregunta**,
 * con temperatura 0, en la que el modelo responde la pregunta que acaba de escribir sobre la misma fuente,
 * con las opciones **barajadas**. Si elige otra que la marcada, la pregunta no se guarda.
 *
 * Barajar importa: sin barajar, un modelo que tiende a una posición confirmaría sus propias claves por la
 * posición y no por el texto. El barajado sale de `Random(seed)` —nada de aleatoriedad sin semilla—, y la
 * semilla se reconstruye desde la fila de la cola ([Seeds]).
 *
 * La prueba contra Ollama del 30-09-2026 confirmó seis claves de seis con `qwen3.5:9b`, y de allí viene
 * también la respuesta `-1`: «el texto no respalda ninguna o respalda más de una», que tira la pregunta
 * igual que una clave equivocada.
 */
internal class KeyVerifier(private val transport: OllamaTransport) {

    suspend fun verify(
        endpoint: RemoteEndpoint,
        model: String,
        source: String,
        question: GeneratedQuestion,
        seed: Int,
    ): VerifyResult {
        // order[k] es la posición original de la opción que se enseña en el lugar k.
        val order = question.options.indices.shuffled(Random(seed))
        val shown = order.map { question.options[it] }
        val request = chatRequest(
            model = model,
            system = Prompts.VERIFY_SYSTEM,
            user = Prompts.verify(source, question.stem, shown),
            format = Prompts.VERIFY_SCHEMA,
            options = ChatOptions.verify(seed),
        )
        return when (val reply = transport.chat(endpoint, request, OllamaLimits.VERIFY_READ_TIMEOUT_MS)) {
            is ChatReply.Failed -> failureOf(reply.outcome)
            is ChatReply.Answered -> verdictOf(DigestParser.answerOf(reply.content), order, question.correctIndex)
        }
    }

    /**
     * Sin conversación, con el modelo desaparecido entre las dos llamadas o con un servidor que ya no
     * contesta como un Ollama, la unidad entera espera con ese mismo resultado: nunca se guarda una pregunta
     * sin comprobar, y no es culpa de la fila. Lo demás —un 400, una respuesta cortada— tira solo esta
     * pregunta.
     */
    private fun failureOf(outcome: ModelOutcome): VerifyResult = when (outcome) {
        is ModelOutcome.Unreachable,
        is ModelOutcome.ModelMissing,
        is ModelOutcome.ServerIncompatible,
        is ModelOutcome.NotAllowed,
        -> VerifyResult.Waiting(outcome)
        is ModelOutcome.Unusable,
        is ModelOutcome.TooLong,
        is ModelOutcome.Done,
        -> VerifyResult.Unusable
    }

    /** La opción elegida, de vuelta a su posición original. */
    private fun verdictOf(
        answer: Int?,
        order: List<Int>,
        correctIndex: Int,
    ): VerifyResult {
        val original = answer?.let { order.getOrNull(it) }
        return when {
            answer == NO_ANSWER -> VerifyResult.Disagrees
            original == null -> VerifyResult.Unusable
            original == correctIndex -> VerifyResult.Agrees
            else -> VerifyResult.Disagrees
        }
    }
}
