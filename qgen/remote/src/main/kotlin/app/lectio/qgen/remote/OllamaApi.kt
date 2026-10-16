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

/**
 * El cuerpo de error de Ollama: `{"error": "…"}`. Solo sirve para reconocer «modelo no encontrado», que
 * Ollama escribe como `model "x" not found, try pulling it first`; no se guarda ni se enseña.
 */
@Serializable
internal data class ErrorResponse(val error: String? = null)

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
 * Envía [request] y clasifica lo que vuelve (docs/10 §146 y R1 de la revisión de la fase 9). La culpa
 * decide si la fila de la cola gasta un intento, y lo que no es de la fila decide además si la pasada
 * sigue:
 *
 *  - Ninguna conversación: [ModelOutcome.Unreachable], con `reachedServer` según el transporte.
 *  - 5xx: [ModelOutcome.Unreachable] con `reachedServer = true`: el PC contestó, con un error.
 *  - 404 cuyo error es el de Ollama para un modelo que no tiene: [ModelOutcome.ModelMissing].
 *  - 3xx, 401, 403, 405 o un 404 que no es de modelo: [ModelOutcome.ServerIncompatible]. Fallarían igual
 *    con cualquier fila.
 *  - 400 con que un Ollama anterior a la 0.5 rechaza el esquema de `format` ([FORMAT_NOT_SUPPORTED]) o con
 *    que Ollama dice que el modelo no sabe hacer lo que se le pide, como conversar un modelo de embeddings
 *    ([MODEL_UNSUPPORTED]): [ModelOutcome.ServerIncompatible]. Son del servidor y del modelo de Ajustes, no
 *    de la fila, y fallarían igual con todas.
 *  - Otro estado que no sea 2xx —el resto de los 400, entre ellos—: [ModelOutcome.Unusable].
 *  - 2xx cuyo **sobre** no es una respuesta de chat de Ollama —no es JSON, o no trae `message` con su
 *    `content`—: [ModelOutcome.ServerIncompatible]. Lo que no se entienda **dentro** de `content` es del
 *    contenido y lo decide quien lo lee.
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
    is TransportFailure.Unreachable -> ModelOutcome.Unreachable(reason, reachedServer)
    is TransportFailure.NotAllowed -> ModelOutcome.NotAllowed(host)
}

private fun replyOf(
    reply: HttpReply,
    request: ChatRequest,
): ChatReply {
    val failure = statusFailureOf(reply, request.model)
    val response = if (failure == null) decodeOrNull(ChatResponse.serializer(), reply.body) else null
    val content = response?.message?.content
    return when {
        failure != null -> ChatReply.Failed(failure)
        response == null || content == null -> ChatReply.Failed(ModelOutcome.ServerIncompatible(NOT_A_CHAT_REPLY))
        else -> answered(request, response, content)
    }
}

/** Un sobre de chat bueno: sirve, salvo que Ollama haya recortado la entrada o la salida sin avisar. */
private fun answered(
    request: ChatRequest,
    response: ChatResponse,
    content: String,
): ChatReply {
    val overflowAt = request.options.numCtx - request.options.numPredict
    val truncated = when {
        response.doneReason == DONE_LENGTH -> "OUTPUT_TRUNCATED"
        (response.promptEvalCount ?: 0) >= overflowAt -> "CONTEXT_OVERFLOW"
        else -> null
    }
    return truncated?.let { ChatReply.Failed(ModelOutcome.Unusable(it)) } ?: ChatReply.Answered(response, content)
}

/** Lo que dice el estado HTTP por sí solo, o null con un 2xx. */
private fun statusFailureOf(
    reply: HttpReply,
    model: String,
): ModelOutcome? {
    val status = reply.status
    val code = "HTTP $status"
    return when {
        status in HTTP_OK -> null
        status == HTTP_NOT_FOUND && isModelNotFound(reply.body) -> ModelOutcome.ModelMissing(model)
        status == HTTP_BAD_REQUEST && isSchemaFormatRejected(reply.body) ->
            ModelOutcome.ServerIncompatible("$code: $FORMAT_NOT_SUPPORTED")
        status == HTTP_BAD_REQUEST && isModelUnsupported(reply.body) ->
            ModelOutcome.ServerIncompatible("$code: $MODEL_UNSUPPORTED")
        status >= HTTP_SERVER_ERROR -> ModelOutcome.Unreachable(code, reachedServer = true)
        status in HTTP_REDIRECT || status in HTTP_NOT_THIS_SERVER -> ModelOutcome.ServerIncompatible(code)
        else -> ModelOutcome.Unusable(code)
    }
}

/**
 * Si el cuerpo es el error con que Ollama dice que no tiene un modelo: JSON con `error`, y en él
 * `model` y `not found`. Un «404 page not found» a secas es una ruta que no existe —otro servidor, o un
 * Ollama demasiado viejo—, no un modelo que falta: pedir `ollama pull` no lo arreglaría.
 */
private fun isModelNotFound(body: String): Boolean {
    val error = decodeOrNull(ErrorResponse.serializer(), body)?.error?.lowercase().orEmpty()
    return MODEL_NOT_FOUND in error && MODEL in error
}

/**
 * Si el cuerpo es el 400 con que un Ollama anterior a la 0.5 rechaza un esquema JSON en `format`: lo espera
 * como cadena («json: cannot unmarshal object into … format of type string»). No es del contenido de la
 * fila —fallaría igual con todas— sino del servidor, y lo que lo arregla es actualizar Ollama.
 */
private fun isSchemaFormatRejected(body: String): Boolean {
    val error = decodeOrNull(ErrorResponse.serializer(), body)?.error?.lowercase().orEmpty()
    return "unmarshal" in error && "format" in error
}

/**
 * Si el cuerpo es el 400 con que Ollama dice que el modelo no sabe hacer lo que se le pide: comprueba las
 * capacidades del modelo antes de cargarlo y contesta `"<modelo>" does not support chat` a un modelo que no
 * conversa (uno de embeddings); también puede decirlo de `thinking` o de `tools`. «Probar conexión» no lo ve,
 * porque solo mira `/api/tags`. No es del contenido de la fila —fallaría igual con todas— sino del modelo de
 * Ajustes, y lo que lo arregla es elegir uno de conversación. Si Ollama cambia la frase, vuelve a ser un 400
 * cualquiera ([ModelOutcome.Unusable]), que es la conducta de antes, sin empeorarla.
 */
private fun isModelUnsupported(body: String): Boolean {
    val error = decodeOrNull(ErrorResponse.serializer(), body)?.error?.lowercase().orEmpty()
    return DOES_NOT_SUPPORT in error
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
private val HTTP_REDIRECT = 300..399
private const val HTTP_NOT_FOUND = 404
private const val HTTP_BAD_REQUEST = 400

/** El detalle de un 400 de un Ollama que no admite esquemas en `format` (anterior a la 0.5). */
internal const val FORMAT_NOT_SUPPORTED = "FORMAT_NOT_SUPPORTED"

/** El detalle de un 400 de un Ollama cuyo modelo no sabe hacer lo que se le pide (no conversa). */
internal const val MODEL_UNSUPPORTED = "MODEL_UNSUPPORTED"
private const val DOES_NOT_SUPPORT = "does not support"
private const val HTTP_SERVER_ERROR = 500

/**
 * 401 y 403, una puerta con credenciales que `RemoteEndpoint` no admite; 405, algo que no acepta `POST` en
 * esa ruta; y el 404 que no es de modelo, que [statusFailureOf] ya ha apartado cuando lo es.
 */
private val HTTP_NOT_THIS_SERVER = setOf(401, 403, 405, HTTP_NOT_FOUND)
private const val MODEL_NOT_FOUND = "not found"
private const val MODEL = "model"
private const val DONE_LENGTH = "length"

/** Un 2xx que no es una respuesta de `/api/chat`: ni JSON, ni `message` con `content`. */
private const val NOT_A_CHAT_REPLY = "NOT_A_CHAT_REPLY"
