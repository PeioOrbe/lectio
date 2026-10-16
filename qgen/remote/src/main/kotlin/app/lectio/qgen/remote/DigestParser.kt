package app.lectio.qgen.remote

import app.lectio.core.model.QuestionType
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** Una pregunta tal como la escribió el modelo, antes de ningún filtro. */
internal data class RawQuestion(
    val type: String,
    val stem: String,
    val options: List<String>,
    val correct: Int,
    /** La cita, si se pidió; null si no se pidió o no vino. */
    val quote: String?,
)

/** La respuesta del modelo leída: el resumen y las preguntas que se pudieron leer. */
internal data class RawDigest(
    val summary: String,
    val questions: List<RawQuestion>,
    /**
     * Las que ni se pudieron leer: un elemento que no es un objeto, o sin tipo, enunciado, opciones o
     * correcta. Se cuentan como `MALFORMED`, igual que las que se leen y no tienen la forma pedida.
     */
    val unreadable: Int = 0,
)

/** Una pregunta con la forma pedida y las opciones limpias, o por qué no la tiene. */
internal sealed interface ShapedQuestion {

    data class Ready(
        val type: QuestionType,
        val stem: String,
        val options: List<String>,
        val correct: Int,
        val quote: String?,
    ) : ShapedQuestion

    data class Rejected(val why: RemoteRejection) : ShapedQuestion
}

/**
 * Lee la respuesta del modelo (docs/10 §146). El esquema de `format` la fuerza, así que casi siempre llega
 * bien; esto es para cuando no, y para que una pregunta mal hecha cueste esa pregunta y no el trozo.
 *
 * - Tolera texto alrededor del objeto, como una valla de código (```` ```json ````): se lee del primer `{`
 *   al último `}`.
 * - Sin `resumen` o sin `preguntas`, la respuesta entera no sirve (null). Una lista vacía sí sirve: un
 *   resumen sin preguntas sigue siendo un resumen, y el capítulo lo necesita.
 * - Cada pregunta se lee por separado: la que no se puede leer se cuenta y se sigue con las demás.
 */
internal object DigestParser {

    fun parse(
        content: String,
        withQuote: Boolean,
    ): RawDigest? {
        val root = rootOf(content)
        val summary = root?.string(FIELD_SUMMARY)
        val items = root?.get(FIELD_QUESTIONS) as? JsonArray
        return if (summary == null || items == null) {
            null
        } else {
            val read = items.map { questionOf(it, withQuote) }
            RawDigest(summary, read.filterNotNull(), unreadable = read.count { it == null })
        }
    }

    /** El resumen de una condensación, que no trae preguntas; null si la respuesta no se entiende. */
    fun summaryOf(content: String): String? = rootOf(content)?.string(FIELD_SUMMARY)

    /** La opción que elige una verificación, de −1 a 3 si se entiende; null si no. */
    fun answerOf(content: String): Int? = rootOf(content)?.int(FIELD_ANSWER)

    /**
     * Los pasos (a), (b) y (c) de la criba de una pregunta: un tipo de los tres, exactamente cuatro opciones
     * con la correcta entre 0 y 3, y las opciones sin la marca de su posición.
     */
    fun shape(raw: RawQuestion): ShapedQuestion {
        val type = typeOf(raw.type)
        return when {
            type == null -> ShapedQuestion.Rejected(RemoteRejection.UNKNOWN_TYPE)
            raw.options.size != OPTION_COUNT || raw.correct !in 0 until OPTION_COUNT ->
                ShapedQuestion.Rejected(RemoteRejection.MALFORMED)
            else -> ShapedQuestion.Ready(
                type = type,
                stem = raw.stem.trim(),
                options = raw.options.mapIndexed { index, option -> stripOptionMarker(option, index).trim() },
                correct = raw.correct,
                quote = raw.quote,
            )
        }
    }

    /**
     * Quita la marca que el modelo pone a veces delante de una opción aunque se le pida que no —`a) `,
     * `A) `, `a. `, `(a) `, `a - `, `a: ` o `1) `—, **solo si es la de su posición**: la opción 2 pierde
     * `c) ` o `3) `, y conserva `A) `, que entonces es parte del texto. Tampoco la quita si no queda nada
     * detrás.
     */
    fun stripOptionMarker(
        option: String,
        index: Int,
    ): String {
        val marker = MARKER.find(option)?.takeIf { it.groupValues[1] in markersOf(index) }
        val rest = marker?.let { option.substring(it.range.last + 1) }
        return rest?.takeIf { it.isNotBlank() } ?: option
    }

    /** El tipo por el nombre que ve el modelo en el prompt; null si es otro. */
    fun typeOf(raw: String): QuestionType? = when (raw.trim().uppercase()) {
        TYPE_MAIN_IDEA -> QuestionType.MAIN_IDEA
        TYPE_INFERENCE -> QuestionType.INFERENCE
        TYPE_CAUSAL -> QuestionType.CAUSAL
        else -> null
    }

    private fun rootOf(content: String): JsonObject? {
        val start = content.indexOf('{')
        val end = content.lastIndexOf('}')
        val candidate = if (start in 0 until end) content.substring(start, end + 1) else null
        return candidate?.let { decodeOrNull(JsonObject.serializer(), it) }
    }

    private fun questionOf(
        element: JsonElement,
        withQuote: Boolean,
    ): RawQuestion? = (element as? JsonObject)?.let { item ->
        val type = item.string(FIELD_TYPE)
        val header = item.string(FIELD_STEM)?.let { stem -> type?.let { it to stem } }
        val options = item.strings(FIELD_OPTIONS)
        val correct = item.int(FIELD_CORRECT)
        if (header == null || options == null || correct == null) {
            null
        } else {
            val quote = if (withQuote) item.string(FIELD_QUOTE) else null
            RawQuestion(header.first, header.second, options, correct, quote)
        }
    }

    /** Las marcas de la posición [index]: su letra en minúscula y en mayúscula, y su número desde 1. */
    private fun markersOf(index: Int): String = "${'a' + index}${'A' + index}${'1' + index}"

    /** Una letra o una cifra sola, con su paréntesis, su punto, sus dos puntos o su guion, y espacio detrás. */
    private val MARKER = Regex("""^\s*\(?([A-Za-z0-9])(?:\)|\.|:|\s-)\s+""")
}

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

private fun JsonObject.strings(key: String): List<String>? = (this[key] as? JsonArray)
    ?.map { element -> (element as? JsonPrimitive)?.takeIf { it.isString }?.content }
    ?.takeIf { values -> values.none { it == null } }
    ?.filterNotNull()
