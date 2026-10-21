package app.lectio.data.strength.remote

import app.lectio.domain.strength.LiveAck
import app.lectio.domain.strength.PcEvent
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * Los mensajes de texto del protocolo de la fuerza (`pc/fuerza/protocol.md` §2.3 y §3, G799), los que salen y los que
 * se entienden; desde la capa D, también los cuatro eventos del detector (§3.4, G813), que se leen en `PcEvents.kt`.
 * Los nombres de los campos son **exactamente** los de protocol.md: las pruebas comparan lo que sale de aquí con los
 * ejemplos de `pc/fuerza/protocol/examples`, que el lado del PC compara con lo suyo, y así los dos lados no se pueden
 * separar sin que falle un test.
 *
 * Lo que el PC escribe en `message` —un texto en español para su registro— no se lee nunca: la tableta no lo enseña ni
 * lo interpreta (protocol.md §2.1). Y ningún motivo de fallo de este módulo es un texto leído de la red.
 */

/**
 * El JSON del protocolo. Lee sin exigir lo que no usa: un campo nuevo no rompe nada, y un `type` nuevo tampoco
 * (protocol.md §2.2 y §3.4). Escribe compacto y con los `null` explícitos: un `stop` sin fotogramas lleva
 * `"recordedDurationMicros": null`, no le falta el campo.
 */
internal val pcJson: Json = Json { ignoreUnknownKeys = true }

/** El nombre con que contesta `hello` el servicio de Lectio (`protocol.md` §2.2; `pc/fuerza/fuerza/__init__.py`). */
internal const val SERVICE = "lectio-fuerza"

/** El código de error del PC que dice que no tiene dónde guardar: tras él no se reconecta (`protocol.md` §3.4). */
internal const val ERROR_STORAGE = "storage"

/** El motivo de un `error` del PC con un código que no es ninguno de los de `protocol.md` §3.4, o sin código. */
internal const val UNKNOWN_ERROR = "error"

private const val TYPE_ACK = "ack"
private const val TYPE_ERROR = "error"
private const val TYPE_GAP = "gap"
private const val TYPE_STOP = "stop"

/** Los cuatro códigos de `error` de `protocol.md` §3.4: el motivo de un fallo es uno de estos o [UNKNOWN_ERROR]. */
private val LIVE_ERROR_CODES = setOf("bad_header", "bad_record", ERROR_STORAGE, "replaced")

/** Lo que la tableta entiende de un mensaje de texto del PC; lo que no es esto se ignora (`protocol.md` §3.4). */
internal sealed interface PcMessage {
    data class Ack(val ack: LiveAck) : PcMessage

    /** Un `error`: el PC cierra detrás. [code] es uno de los de `protocol.md` §3.4 o [UNKNOWN_ERROR]. */
    data class Error(val code: String) : PcMessage

    /** Uno de los cuatro eventos del detector, o uno de ellos que no se entiende ([PcEvent.Malformed]). */
    data class Event(val event: PcEvent) : PcMessage
}

/**
 * Lo que dice un mensaje de texto del PC, o null si se ignora: un `type` desconocido, un texto que no es un objeto
 * JSON con `type`, o un `ack` al que le falta un recuento o lo trae con otro tipo. Un `error` vale aunque su código no
 * se entienda: el PC cierra detrás de él igual. Y un evento del detector **no se ignora nunca**: si no se entiende,
 * llega como [PcEvent.Malformed] ([pcEventOf]). El texto se lee una sola vez, sea lo que sea.
 */
internal fun pcMessageOf(text: String): PcMessage? {
    val message = orNullIfInvalid { pcJson.parseToJsonElement(text) } as? JsonObject
    val type = message?.typeOf()
    return if (message != null && type != null) messageOf(type, message) else null
}

/**
 * Uno de los cuatro eventos del detector —`analyzer`, `rep`, `load` y `progress` (`protocol.md` §3.4, G813)— en los
 * tipos del motor, o null si [text] no es ninguno de ellos: un `ack` o un `error` ([pcMessageOf]), otro `type`, o algo
 * que no es un objeto JSON con `type`. El ack final llega a `LiveChannel.events` por otro sitio: lo pone el canal
 * ([OkHttpLiveChannel]), que es quien sabe cuál es el final.
 *
 * **Uno de los cuatro que no se entiende no es null: es [PcEvent.Malformed]** con su `type`. Le falta un campo —también
 * uno de los que admiten `null`: no traerlo no es traerlo nulo—, lo trae con otro tipo —un instante con decimales, con
 * exponente o entre comillas; un booleano por un número; un número por un booleano—, trae un número que no es finito o
 * un ejercicio que no es de los tres, o trae algo que el constructor del motor rechaza: un giro fuera de su rep, una
 * confianza fuera de 0..1, un disco que no pesa. Los campos que no conoce, los ignora.
 */
internal fun pcEventOf(text: String): PcEvent? = (pcMessageOf(text) as? PcMessage.Event)?.event

/** Lo que dice el mensaje [type] del PC, ya leído como [message]; null si [type] no es de la tableta. */
private fun messageOf(
    type: String,
    message: JsonObject,
): PcMessage? = when (type) {
    TYPE_ACK -> orNullIfInvalid { pcJson.decodeFromJsonElement(AckMessage.serializer(), message) }
        ?.let { PcMessage.Ack(it.toLiveAck()) }
    TYPE_ERROR -> {
        val code = orNullIfInvalid { pcJson.decodeFromJsonElement(ErrorMessage.serializer(), message) }?.code
        PcMessage.Error(code?.takeIf { it in LIVE_ERROR_CODES } ?: UNKNOWN_ERROR)
    }
    else -> eventOf(type, message)?.let { PcMessage.Event(it) }
}

/** `{"type": "gap", "afterPtsMicros": P}` (`protocol.md` §3.2). */
internal fun gapText(afterPtsMicros: Long): String =
    pcJson.encodeToString(GapMessage.serializer(), GapMessage(TYPE_GAP, afterPtsMicros))

/**
 * `{"type": "stop", "recordedDurationMicros": N, "records": R, "bytes": B}` (`protocol.md` §3.2): la duración grabada
 * —`null` sin ningún fotograma— y los recuentos del **fichero de la tableta**.
 */
internal fun stopText(
    recordedDurationMicros: Long?,
    records: Long,
    bytes: Long,
): String = pcJson.encodeToString(
    StopMessage.serializer(),
    StopMessage(TYPE_STOP, recordedDurationMicros, records, bytes),
)

/** El cuerpo de `POST …/upload/complete`: `{"bytes": N, "sha256": "…"}` (`protocol.md` §2.3). */
internal fun completeBody(
    bytes: Long,
    sha256: String,
): String = pcJson.encodeToString(CompleteRequest.serializer(), CompleteRequest(bytes, sha256))

/**
 * Lo que da [decode], o null si lo que llegó no es lo que el protocolo dice: JSON roto, un campo que falta o que
 * tiene otro tipo. Todo eso es `SerializationException`, que es un `IllegalArgumentException`.
 */
internal inline fun <T> orNullIfInvalid(decode: () -> T): T? = try {
    decode()
} catch (ignored: IllegalArgumentException) {
    null
}

private fun JsonObject.typeOf(): String? = (get("type") as? JsonPrimitive)?.takeIf { it.isString }?.content

@Serializable
private data class GapMessage(
    val type: String,
    val afterPtsMicros: Long,
)

@Serializable
private data class StopMessage(
    val type: String,
    val recordedDurationMicros: Long?,
    val records: Long,
    val bytes: Long,
)

@Serializable
private data class CompleteRequest(
    val bytes: Long,
    val sha256: String,
)

/** Un `ack` del PC (`protocol.md` §3.4): el periódico no trae `sha256` ni `final`, y se leen como null y false. */
@Serializable
private data class AckMessage(
    val records: Long,
    val bytes: Long,
    val lastPtsMicros: Long? = null,
    val sha256: String? = null,
    val final: Boolean = false,
) {
    fun toLiveAck(): LiveAck = LiveAck(records, bytes, lastPtsMicros, sha256, final)
}

/** Un `error` del PC; su `message` no se lee (`protocol.md` §2.1). */
@Serializable
private data class ErrorMessage(val code: String? = null)
