package app.lectio.qgen.remote

import app.lectio.core.model.RemoteEndpoint
import app.lectio.qgen.api.ModelOutcome
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/*
 * La API propia de Ollama, no la compatible con OpenAI (docs/10 §146): `POST /api/chat` con `format`
 * admite un esquema JSON entero y lo impone con una gramática, y `think = false` apaga el razonamiento de
 * los modelos que lo tienen. `GET /api/version` y `GET /api/tags` son lo único que pide «Probar conexión».
 */

internal const val CHAT_PATH = "/api/chat"
internal const val VERSION_PATH = "/api/version"
internal const val TAGS_PATH = "/api/tags"

internal const val ROLE_SYSTEM = "system"
internal const val ROLE_USER = "user"

/**
 * `encodeDefaults` **no es opcional**: sin él, `stream = false`, `think = false` y `keep_alive` no se
 * escribirían —son valores por defecto— y Ollama contestaría en streaming, que este cliente no lee.
 */
internal val ollamaJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

@Serializable
internal data class ChatRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val stream: Boolean = false,
    val think: Boolean = false,
    val format: JsonObject,
    val options: ChatOptions,
    @SerialName("keep_alive") val keepAlive: String = OllamaLimits.KEEP_ALIVE,
)

@Serializable
internal data class ChatMessage(
    val role: String,
    val content: String,
)

/**
 * [seed] hace reproducible el muestreo: nada de aleatoriedad sin semilla (CLAUDE.md), y la semilla no
 * necesita columna porque se reconstruye desde la fila de la cola ([Seeds]).
 */
@Serializable
internal data class ChatOptions(
    @SerialName("num_ctx") val numCtx: Int,
    val temperature: Double,
    @SerialName("num_predict") val numPredict: Int,
    val seed: Int,
) {
    companion object {
        /** Un resumen con sus preguntas, o una condensación. */
        fun digest(seed: Int): ChatOptions = ChatOptions(
            numCtx = OllamaLimits.NUM_CTX,
            temperature = OllamaLimits.TEMPERATURE_DIGEST,
            numPredict = OllamaLimits.NUM_PREDICT_DIGEST,
            seed = seed,
        )

        /** La segunda llamada, la que comprueba una clave. */
        fun verify(seed: Int): ChatOptions = ChatOptions(
            numCtx = OllamaLimits.NUM_CTX,
            temperature = OllamaLimits.TEMPERATURE_VERIFY,
            numPredict = OllamaLimits.NUM_PREDICT_VERIFY,
            seed = seed,
        )
    }
}

/**
 * Lo que interesa de la respuesta de `/api/chat`. [model] es el nombre con el que contestó el servidor, y
 * es el que se guarda. [promptEvalCount] y [doneReason] son los dos testigos de que Ollama recortó algo sin
 * avisar: la entrada, si no cabía en el contexto, o la salida, si llegó a `num_predict`.
 */
@Serializable
internal data class ChatResponse(
    val model: String = "",
    val message: ChatMessage? = null,
    val done: Boolean = false,
    @SerialName("done_reason") val doneReason: String? = null,
    @SerialName("prompt_eval_count") val promptEvalCount: Int? = null,
    @SerialName("eval_count") val evalCount: Int? = null,
)

@Serializable
internal data class VersionResponse(val version: String = "")

@Serializable
internal data class TagsResponse(val models: List<TagModel> = emptyList())

@Serializable
internal data class TagModel(
    val name: String,
    val model: String? = null,
)

/** Una petición al chat con su mensaje de sistema y el del usuario. */
internal fun chatRequest(
    model: String,
    system: String,
    user: String,
    format: JsonObject,
    options: ChatOptions,
): ChatRequest = ChatRequest(
    model = model,
    messages = listOf(ChatMessage(ROLE_SYSTEM, system), ChatMessage(ROLE_USER, user)),
    format = format,
    options = options,
)

/** Cómo acabó una llamada al chat, antes de mirar qué dice el modelo. */
internal sealed interface ChatReply {

    /** Contestó entera: [content] es el texto del mensaje, que el esquema hace JSON. */
    data class Answered(
        val response: ChatResponse,
        val content: String,
    ) : ChatReply

    /** No sirve, y [outcome] dice de quién es la culpa (`ModelOutcome`). */
    data class Failed(val outcome: ModelOutcome) : ChatReply
}

/**
 * Envía [request] y clasifica lo que vuelve (docs/10 §146). La culpa decide si la fila de la cola gasta
 * un intento:
 *
 *  - 404 con «not found» en el cuerpo: el servidor no tiene ese modelo ([ModelOutcome.ModelMissing]).
 *  - 5xx, o ninguna conversación: [ModelOutcome.Unreachable], que no gasta intento.
 *  - Otro estado que no sea 2xx: [ModelOutcome.Unusable].
 *  - 2xx con la salida cortada (`done_reason = "length"`) o con la entrada que llenó el contexto
 *    (`prompt_eval_count` ≥ contexto − salida, el recorte silencioso de Ollama): [ModelOutcome.Unusable].
 *
 * La cancelación no se toca: se propaga.
 */
internal suspend fun OllamaTransport.chat(
    endpoint: RemoteEndpoint,
    request: ChatRequest,
    readTimeoutMillis: Int,
): ChatReply = try {
    val body = ollamaJson.encodeToString(ChatRequest.serializer(), request)
    replyOf(post(endpoint, CHAT_PATH, body, readTimeoutMillis), request)
} catch (e: TransportFailure) {
    ChatReply.Failed(e.toOutcome())
}

internal fun TransportFailure.toOutcome(): ModelOutcome = when (this) {
    is TransportFailure.Unreachable -> ModelOutcome.Unreachable(reason)
    is TransportFailure.NotAllowed -> ModelOutcome.NotAllowed(host)
}

private fun replyOf(
    reply: HttpReply,
    request: ChatRequest,
): ChatReply {
    val ok = reply.status in HTTP_OK
    val response = if (ok) decodeOrNull(ChatResponse.serializer(), reply.body) else null
    val content = response?.message?.content
    val overflowAt = request.options.numCtx - request.options.numPredict
    val modelMissing = reply.status == HTTP_NOT_FOUND && MODEL_NOT_FOUND in reply.body.lowercase()
    val failure = when {
        modelMissing -> ModelOutcome.ModelMissing(request.model)
        reply.status >= HTTP_SERVER_ERROR -> ModelOutcome.Unreachable("HTTP ${reply.status}")
        !ok -> ModelOutcome.Unusable("HTTP ${reply.status}")
        response?.doneReason == DONE_LENGTH -> ModelOutcome.Unusable("OUTPUT_TRUNCATED")
        (response?.promptEvalCount ?: 0) >= overflowAt -> ModelOutcome.Unusable("CONTEXT_OVERFLOW")
        else -> null
    }
    return when {
        failure != null -> ChatReply.Failed(failure)
        response != null && content != null -> ChatReply.Answered(response, content)
        else -> ChatReply.Failed(ModelOutcome.Unusable("MALFORMED_RESPONSE"))
    }
}

/** El JSON de [text] como [T], o null si no lo es. `SerializationException` es una `IllegalArgumentException`. */
internal fun <T> decodeOrNull(
    serializer: KSerializer<T>,
    text: String,
): T? = try {
    ollamaJson.decodeFromString(serializer, text)
} catch (ignored: IllegalArgumentException) {
    null
}

internal val HTTP_OK = 200..299
private const val HTTP_NOT_FOUND = 404
private const val HTTP_SERVER_ERROR = 500
private const val MODEL_NOT_FOUND = "not found"
private const val DONE_LENGTH = "length"
