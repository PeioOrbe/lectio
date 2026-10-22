package app.lectio.data.strength.remote

import app.lectio.core.model.RemoteEndpoint
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/*
 * Lo que comparten el directo y las peticiones del enlace con el PC (fase 12, contrato de la capa B, §4.2; G802): el
 * cliente de OkHttp, la puerta de la regla 7 antes de cada URL, la autorización y la llamada que se puede cancelar.
 */

/** Conectar 🟦 (contrato §4.2): en la red de casa el PC contesta en milisegundos, o no está. */
internal const val CONNECT_TIMEOUT_SECONDS = 3L

/** Leer una respuesta 🟦 (contrato §4.2). No corta el directo: ver [strengthHttpClient]. */
internal const val READ_TIMEOUT_SECONDS = 15L

/**
 * Leer la respuesta de `complete` 🟦 (contrato §4.2): el PC lee la grabación entera para su SHA-256, y con gigas son
 * segundos (`protocol.md` §2.3).
 */
internal const val COMPLETE_READ_TIMEOUT_SECONDS = 300L

/**
 * Leer la respuesta de `POST …/clips` 🟦 (capa E, G826), como la de `complete`: el PC lee la grabación entera y escribe
 * un MP4 por serie antes de contestar (`protocol.md` §2.4). Aparte del de `complete`, porque uno puede cambiar sin el
 * otro.
 */
internal const val CLIPS_READ_TIMEOUT_SECONDS = 300L

/**
 * Escribir: el de fábrica de OkHttp, puesto aquí porque el PC cuenta con él. El PC da por cortado el cuerpo de un `PUT`
 * que deja de llegar 30 s (`pc/fuerza/fuerza/config.py`), por encima de esto: a una tableta que solo va despacio no la
 * corta él, y una que se ha atascado se entera antes por su lado.
 */
internal const val WRITE_TIMEOUT_SECONDS = 10L

/** Un ping del WebSocket 🟦 (contrato §4.2): sin su pong antes del siguiente, OkHttp da el directo por muerto. */
internal const val PING_INTERVAL_SECONDS = 10L

/**
 * Lo más que se lee del cuerpo de una respuesta. Las del protocolo ocupan menos de doscientos bytes —la de los clips,
 * unos ciento cincuenta por serie—; con un tope, un servidor roto de la red no llena la memoria, y lo leído, cortado,
 * no se entiende como JSON. Un clip no pasa por aquí: se descarga en flujo a un fichero (`PcDownload.kt`).
 */
internal const val MAX_REPLY_BYTES = 64L * 1024

/**
 * Lo más que se lee de la respuesta de `GET …/analysis` (capa C, contrato de la capa C1 §3.2) 🟦: **2 MiB**. Trae los
 * eventos de la sesión entera: unos 300 bytes por rep —300 reps en una sesión larga son unos 90 KiB— y unos 50 por
 * `progress`, que salen como mucho uno por segundo. Con 2 MiB caben holgados, y un servidor roto de la red sigue sin
 * poder llenar la memoria. Un cuerpo que pasa del tope se lee cortado, y cortado no es JSON: es `Malformed`, nunca un
 * análisis a medias tomado por entero.
 */
internal const val MAX_ANALYSIS_BYTES = 2L * 1024 * 1024

/** El motivo de un fallo cuando la dirección no es `http` de la red local y no se abrió nada. */
internal const val NOT_LOCAL = "not_local"

private const val AUTHORIZATION = "Authorization"
private const val BEARER = "Bearer"

/**
 * **El único cliente de red de la fase** (contrato §4.2): lo comparten el directo y las peticiones, y con él su reserva
 * de conexiones y sus hilos.
 *
 * - **Sin proxy** (`Proxy.NO_PROXY`): con una Wi-Fi que tenga uno, el socket iría al proxy y no al PC, y lo que mira
 *   [RemoteEndpoint.isLanHttp] es el host de la dirección, no adónde va el socket: la grabación y el token viajarían en
 *   claro hasta un proxy que puede estar en Internet (regla 7; lo mismo hace `:qgen:remote`, R5 de la fase 9).
 * - **Sin seguir redirecciones**, tampoco de http a https: una 3xx llevaría la petición, con el token, a un host que
 *   nadie ha comprobado. Vuelve tal cual, y no es ninguna respuesta del protocolo.
 * - Los plazos de arriba. **El de leer no corta el directo**: OkHttp no lo aplica a la espera del siguiente mensaje de
 *   un WebSocket, solo a leer uno que ya empezó; lo que dice si el PC sigue ahí es el ping.
 * - **Nada se comprime** (`minWebSocketMessageToCompress = Long.MAX_VALUE`): el H.264 no se comprime y desinflarlo
 *   solo gastaría batería y CPU. OkHttp ofrece `permessage-deflate` al abrir, siempre, y el PC no lo acepta
 *   (`protocol.md` §3.1); con este tope, aunque otro servidor lo aceptara, la tableta no comprimiría nada.
 *
 * Deja los reintentos de fábrica de OkHttp —una conexión de la reserva que el PC ya había cerrado, un `408`— para lo
 * que se puede repetir sin coste: `hello`, las preguntas, `complete`, que da lo mismo dos veces (`protocol.md` §2.3),
 * pedir un clip y borrar la grabación (§2.4). El `PUT` de la subida y el corte de los clips van sin ellos
 * (`OkHttpStrengthPcLink.uploadClient` y `clipsClient`). No registra nada: ni cuerpos ni cabeceras, y el token va en
 * una.
 */
internal fun strengthHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .proxy(Proxy.NO_PROXY)
    .followRedirects(false)
    .followSslRedirects(false)
    .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    .pingInterval(PING_INTERVAL_SECONDS, TimeUnit.SECONDS)
    .minWebSocketMessageToCompress(Long.MAX_VALUE)
    .build()

/**
 * La URL de [segments] (y [query], si la hay) en esta dirección, **o null si no se debe abrir**: si no es `http` de la
 * red local ([RemoteEndpoint.isLanHttp], G802), o si no forma una URL —un host o un puerto de una dirección escrita a
 * mano que [RemoteEndpoint.parse] no habría dado—. Es la puerta de la regla 7, y la cruza **cada** petición y cada
 * conexión, aunque los casos de uso ya la hayan mirado: el texto en claro vale para toda la app, y esto no puede
 * depender de quién llama.
 *
 * Cada segmento se codifica como tal: un id de sesión con `/` o `..` no cambia la ruta.
 */
internal fun RemoteEndpoint.lanUrl(
    segments: List<String>,
    query: Pair<String, String>? = null,
): HttpUrl? = if (isLanHttp) {
    try {
        val url = HttpUrl.Builder().scheme(RemoteEndpoint.HTTP).host(host).port(port)
        segments.forEach { url.addPathSegment(it) }
        if (query != null) url.addQueryParameter(query.first, query.second)
        url.build()
    } catch (ignored: IllegalArgumentException) {
        null
    }
} else {
    null
}

/**
 * Una petición a [url] con `Authorization: Bearer <token>`, si hay token y puede ir en una cabecera: ASCII visible y
 * nada más, que es lo único que puede ser el del PC (`secrets.token_urlsafe`, `protocol.md` §2.1). Con otro —una tilde
 * o un espacio de más al copiarlo— va sin cabecera, y el PC contesta lo mismo que a un token que no vale: `401`, o
 * `authorized: false` en `hello`. OkHttp, en cambio, lanzaría con él.
 */
internal fun requestTo(
    url: HttpUrl,
    token: String?,
): Request.Builder {
    val request = Request.Builder().url(url)
    val sendable = token?.takeIf { it.isNotEmpty() && it.all(::isVisibleAscii) }
    if (sendable != null) request.header(AUTHORIZATION, "$BEARER $sendable")
    return request
}

/**
 * Una respuesta del PC: su estado y su cuerpo como texto, como mucho [MAX_REPLY_BYTES] de él —o el tope que se le dé a
 * [exchange]: el análisis de una sesión entera ocupa más ([MAX_ANALYSIS_BYTES])—.
 */
internal class PcReply(
    val status: Int,
    val body: String,
)

/**
 * Hace la petición y espera su respuesta sin ocupar el hilo de quien llama. **Cancelar la corrutina cancela la
 * llamada**, que cierra su socket: un `PUT` de 64 MiB o un `complete` de varios minutos no siguen ocupando la red ni el
 * cerrojo de la sesión en el PC cuando ya nadie los espera.
 *
 * El cuerpo se lee en el hilo de OkHttp y la respuesta se cierra allí mismo, así que lo que vuelve no tiene nada que
 * cerrar, tampoco si la corrutina se canceló mientras llegaba. Lanza `IOException` si no hubo respuesta entera.
 */
internal suspend fun OkHttpClient.exchange(
    request: Request,
    maxBytes: Long = MAX_REPLY_BYTES,
): PcReply = suspendCancellableCoroutine { continuation ->
    val call = newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(ReplyCallback(continuation, maxBytes))
}

/**
 * El motivo de un fallo de red, como código fijo: es para el registro (`UploadResult.Failed.reason`), y el mensaje de
 * la excepción puede traer la dirección sin decir más que esto.
 */
internal fun reasonOf(e: IOException): String = when (e) {
    is SocketTimeoutException -> "timeout"
    is ConnectException -> "connection_refused"
    is NoRouteToHostException -> "no_route_to_host"
    is UnknownHostException -> "unknown_host"
    else -> "io_error"
}

private class ReplyCallback(
    private val continuation: CancellableContinuation<PcReply>,
    private val maxBytes: Long,
) : Callback {
    override fun onFailure(
        call: Call,
        e: IOException,
    ) = continuation.resumeWith(Result.failure(e))

    override fun onResponse(
        call: Call,
        response: Response,
    ) {
        val reply = runCatching { response.use { PcReply(it.code, it.peekBody(maxBytes).string()) } }
        continuation.resumeWith(reply)
    }
}

/** De `!` a `~`: el ASCII visible, sin espacios ni controles. */
private fun isVisibleAscii(c: Char): Boolean = c in '!'..'~'
