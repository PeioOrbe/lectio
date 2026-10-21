package app.lectio.data.strength.remote

import app.lectio.domain.strength.CompleteResult
import app.lectio.domain.strength.PcHello
import app.lectio.domain.strength.PcStatus
import app.lectio.domain.strength.UploadResult
import kotlinx.serialization.Serializable

/*
 * Lo que significa para la tableta cada respuesta HTTP del PC (`pc/fuerza/protocol.md` §2, G799). Una respuesta que no
 * trae el cuerpo que el protocolo dice para su estado no es del protocolo, aunque el estado sí lo sea: un `200` sin
 * `received` no dice cuánto tiene el PC, y un `200` sin `{"ok": true}` no dice que la grabación cuadre. Lo que no es
 * del protocolo nunca se toma por un éxito. Las de los clips y el borrado de la grabación (§2.4), en `PcClips.kt`.
 */

private const val HTTP_OK = 200
private const val HTTP_FORBIDDEN = 403
private const val HTTP_CONFLICT = 409
private const val HTTP_UNPROCESSABLE = 422

private const val ERROR_FORBIDDEN = "forbidden"
private const val ERROR_MISMATCH = "mismatch"

/** El motivo de un `200` sin el cuerpo que dice el protocolo. */
private const val BAD_RESPONSE = "bad_response"

/**
 * `GET /v1/hello` (`protocol.md` §2.2).
 *
 * - `200` con `service = "lectio-fuerza"`: el servicio de Lectio. De la v1 trae los cuatro campos, y uno que falte o
 *   tenga otro tipo no es la v1; de **otra versión** del protocolo basta con `service` y `protocol`, porque lo que
 *   cambia en otra versión puede ser justo lo demás, y la tableta no le va a hablar (`PcStatus`). Y si es **el modo de
 *   prueba** (`serve --replay`), lo dice con `"replay": true` (L4-2): el de verdad no lo trae, o trae `false`, y un
 *   campo nuevo no cambia `protocol`. Un `replay` que no se lee como un booleano no es la v1, como cualquier campo suyo
 *   con otro tipo: tomarlo por el PC de verdad sería subirle y ordenarle lo que no es suyo.
 * - `403 {"error": "forbidden"}`: es este servicio, que rechaza la red de la tableta antes de mirar nada más (§2.1).
 *   Es [PcHello.NetworkRejected] y se arregla en el PC (`LECTIO_FUERZA_ALLOW`); no es [PcHello.NotLocal], que lo
 *   decide la tableta de la dirección de destino sin abrir nada, y cuya frase —«esa dirección no es de tu red
 *   local»— aquí sería falsa (L4-3). Un 403 sin ese cuerpo es de otro servidor.
 * - Cualquier otra cosa —otro estado, otro servicio, algo que no es JSON, una redirección que no se siguió— no es el
 *   servicio de Lectio. `401` no puede ser suyo: `hello` es la única ruta pública.
 */
internal fun helloOf(reply: PcReply): PcHello = when (reply.status) {
    HTTP_OK -> lectioOf(reply.body) ?: PcHello.NotLectio
    HTTP_FORBIDDEN -> if (errorOf(reply.body) == ERROR_FORBIDDEN) PcHello.NetworkRejected else PcHello.NotLectio
    else -> PcHello.NotLectio
}

/** `GET …/upload` → `200 {"received": N}`: lo que tiene el PC; null con cualquier otra respuesta (§2.3). */
internal fun uploadedBytesOf(reply: PcReply): Long? = if (reply.status == HTTP_OK) receivedOf(reply.body) else null

/**
 * `PUT …/upload?offset=N` (`protocol.md` §2.3): `200 {"received": M}` es lo que tiene ahora, y `409 {"received": R}`,
 * lo que tenía cuando el `offset` no cuadró. Todo lo demás es un fallo —`408 body_timeout`, `400 incomplete_body`,
 * `500 storage`, `401`—, y ninguno dice cuánto se guardó de verdad: lo dirá el siguiente `GET`, que es por donde
 * empieza siempre la subida (`UploadPendingRecording`).
 */
internal fun uploadResultOf(reply: PcReply): UploadResult {
    val received = receivedOf(reply.body)
    return when {
        reply.status == HTTP_OK && received != null -> UploadResult.Received(received)
        reply.status == HTTP_CONFLICT && received != null -> UploadResult.Conflict(received)
        else -> UploadResult.Failed(failureOf(reply))
    }
}

/**
 * `POST …/upload/complete` (`protocol.md` §2.3): `200 {"ok": true}` cuadra; `422 {"error": "mismatch"}` no cuadra y el
 * PC ya truncó lo suyo a 0. Cualquier otra cosa es un fallo, que se puede repetir: `complete` da lo mismo dos veces.
 */
internal fun completeResultOf(reply: PcReply): CompleteResult = when {
    reply.status == HTTP_OK && okOf(reply.body) -> CompleteResult.Ok
    reply.status == HTTP_UNPROCESSABLE && errorOf(reply.body) == ERROR_MISMATCH -> CompleteResult.Mismatch
    else -> CompleteResult.Failed(failureOf(reply))
}

/** El servicio de Lectio, o null si no lo es (ver [helloOf]). */
private fun lectioOf(body: String): PcHello.Lectio? {
    val hello = orNullIfInvalid { pcJson.decodeFromString(HelloReply.serializer(), body) }
        ?.takeIf { it.service == SERVICE }
    val protocol = hello?.protocol
    return when {
        hello == null || protocol == null -> null
        protocol != PcStatus.PROTOCOL -> PcHello.Lectio(protocol, hello.version.orEmpty(), hello.authorized == true)
        hello.version != null && hello.authorized != null -> PcHello.Lectio(
            protocol = protocol,
            version = hello.version,
            authorized = hello.authorized,
            replay = hello.replay == true,
        )
        else -> null
    }
}

private fun receivedOf(body: String): Long? =
    orNullIfInvalid { pcJson.decodeFromString(ReceivedReply.serializer(), body) }?.received?.takeIf { it >= 0 }

private fun okOf(body: String): Boolean =
    orNullIfInvalid { pcJson.decodeFromString(OkReply.serializer(), body) }?.ok == true

/** El código de un error del PC (`{"error": "<código>"}`, `protocol.md` §2.1), o null si [body] no lo trae. */
internal fun errorOf(body: String): String? =
    orNullIfInvalid { pcJson.decodeFromString(ErrorReply.serializer(), body) }?.error

/** Un código fijo para el registro: el estado, nunca el cuerpo, que es texto de la red. */
internal fun failureOf(reply: PcReply): String = if (reply.status == HTTP_OK) BAD_RESPONSE else "http_${reply.status}"

/**
 * Todo opcional: qué falta lo decide [lectioOf], según la versión del protocolo. [replay] solo lo trae el modo de
 * prueba (L4-2); sin él, o con `false` o `null`, es el PC de verdad.
 */
@Serializable
private data class HelloReply(
    val service: String? = null,
    val protocol: Int? = null,
    val version: String? = null,
    val authorized: Boolean? = null,
    val replay: Boolean? = null,
)

@Serializable
private data class ReceivedReply(val received: Long)

@Serializable
private data class OkReply(val ok: Boolean = false)

@Serializable
private data class ErrorReply(val error: String? = null)
