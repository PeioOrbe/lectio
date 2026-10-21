package app.lectio.data.strength.remote

import app.lectio.domain.strength.FilePassResult
import app.lectio.domain.strength.PcEvent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * La pasada del fichero en el PC (capa C, contrato de la capa C1 §2 y §3.2; `pc/fuerza/protocol.md` §2.5): lo que
 * significa cada respuesta de `GET …/analysis`. **Los eventos se leen con el mismo traductor que el directo**
 * ([eventOf], `PcEvents.kt`), así que una rep que el directo no aceptaría tampoco se acepta aquí, y llega igual:
 * [PcEvent.Malformed]. Como en `PcReplies.kt`, lo que no es del protocolo nunca cuenta como un análisis acabado.
 */

private const val HTTP_OK = 200
private const val HTTP_UNAUTHORIZED = 401
private const val HTTP_NOT_FOUND = 404

private const val ERROR_NO_RECORDING = "no_recording"

private const val STATE = "state"
private const val STATE_DONE = "done"
private const val STATE_QUEUED = "queued"
private const val STATE_RUNNING = "running"
private const val STATE_UNAVAILABLE = "unavailable"
private const val STATE_FAILED = "failed"

private const val ANALYZER = "analyzer"
private const val EVENTS = "events"
private const val TYPE = "type"

/**
 * El `type` con que llega un evento de la lista que no es un objeto con su `type`: dentro de un análisis no puede ser
 * un mensaje nuevo que la tableta no conoce —esos llevan su `type`—, así que es un evento que no se entiende.
 */
private const val UNTYPED_EVENT = "event"

/**
 * `GET …/analysis` (`protocol.md` §2.5).
 *
 * - `200` con `state`: `done` con su `analyzer` y sus `events`; `queued`; `running` con `analyzedUpToMicros`, un
 *   entero; `unavailable`; o `failed` con su `reason`, que es texto del PC para el registro. Otro `state`, o uno de
 *   estos sin lo suyo, no es del protocolo: [FilePassResult.Malformed].
 * - `401`: el PC no acepta el token.
 * - `404 {"error": "no_recording"}`, **con ese cuerpo**: el PC no tiene la grabación subida entera. Un 404 sin él —un
 *   PC de antes de la capa C, que no conoce la ruta— no es eso, y es [FilePassResult.Malformed].
 * - Cualquier otra cosa, también un cuerpo que pasó del tope y llega cortado: [FilePassResult.Malformed].
 */
internal fun analysisResultOf(reply: PcReply): FilePassResult = when {
    reply.status == HTTP_OK -> stateOf(reply.body) ?: FilePassResult.Malformed
    reply.status == HTTP_UNAUTHORIZED -> FilePassResult.Unauthorized
    reply.status == HTTP_NOT_FOUND && errorOf(reply.body) == ERROR_NO_RECORDING -> FilePassResult.NoRecording
    else -> FilePassResult.Malformed
}

/** Lo que dice un `200`, o null si no es del protocolo. */
private fun stateOf(body: String): FilePassResult? {
    val reply = orNullIfInvalid { pcJson.parseToJsonElement(body) } as? JsonObject ?: return null
    return when (reply[STATE].text()) {
        STATE_DONE -> doneOf(reply)
        STATE_QUEUED -> FilePassResult.Queued
        STATE_RUNNING -> microsOf(reply["analyzedUpToMicros"])?.let { FilePassResult.Running(it) }
        STATE_UNAVAILABLE -> FilePassResult.Unavailable
        STATE_FAILED -> FilePassResult.Failed(reply["reason"].text() ?: UNKNOWN_ERROR)
        else -> null
    }
}

/**
 * `{"state": "done", "analyzer": {"id": …, "thresholdsHash": …}, "events": [ … ]}`. El analizador, con las reglas del
 * de un directo —los dos, texto no vacío—; si no las cumple, la respuesta entera no es del protocolo. Cada evento, por
 * el traductor del directo: uno de los cuatro que no se entiende es [PcEvent.Malformed] y va en su sitio, para que la
 * sesión no se haga definitiva con él; uno de un `type` que no se conoce se ignora, como en el directo; y algo que no
 * es un objeto con su `type` es un evento que no se entiende.
 */
private fun doneOf(reply: JsonObject): FilePassResult.Done? {
    val analyzer = (reply[ANALYZER] as? JsonObject)?.let { eventOf(ANALYZER, it) } as? PcEvent.Analyzer
    val events = reply[EVENTS] as? JsonArray
    return if (analyzer == null || events == null) {
        null
    } else {
        FilePassResult.Done(analyzer = analyzer, events = events.mapNotNull(::eventIn))
    }
}

/** Un evento de la lista: el del traductor del directo, null si su `type` no se conoce, o malformado sin `type`. */
private fun eventIn(element: JsonElement): PcEvent? {
    val event = element as? JsonObject
    val type = event?.get(TYPE).text()
    return if (event == null || type == null) PcEvent.Malformed(UNTYPED_EVENT) else eventOf(type, event)
}

/** Un texto entre comillas; ni un número, ni un booleano, ni `null`. */
private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
