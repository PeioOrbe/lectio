package app.lectio.qgen.remote

import app.lectio.core.model.RemoteEndpoint
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible

/**
 * [OllamaTransport] sobre `HttpURLConnection`, sin biblioteca de red nueva (docs/10 §146).
 *
 * - **La política de red va primero**: si `endpoint.isAllowed` es falso, [TransportFailure.NotAllowed] sin
 *   abrir ningún socket. Es la misma comprobación que hace `RemoteModelAccess` antes de cada pasada de la
 *   cola, repetida aquí porque el manifiesto permite el texto en claro en toda la app y esta es la última
 *   puerta antes de la red (regla 7).
 * - **No sigue redirecciones**: una respuesta 3xx vuelve tal cual. Seguirla podría llevar la petición, con
 *   el trozo dentro, a un host que nadie ha comprobado.
 * - Conectar tiene 3 s; leer, lo que diga quien llama (`OllamaLimits`).
 * - **Cancelable.** La llamada bloqueante corre en `Dispatchers.IO`; al cancelar la corrutina se cierra la
 *   conexión (`disconnect()`), que desbloquea la lectura en curso, y se propaga la cancelación. Sin eso, un
 *   resumen de veinte segundos seguiría ocupando la GPU con el lector ya presentando palabras (regla 4).
 *
 * Nunca registra nada: ni el cuerpo que envía, que es el texto de un trozo, ni el que recibe.
 *
 * [open] existe para las pruebas: deja comprobar que una dirección no admitida no llega a abrir nada.
 */
internal class UrlConnectionTransport(
    private val connectTimeoutMillis: Int = OllamaLimits.CONNECT_TIMEOUT_MS,
    private val open: (URL) -> HttpURLConnection = ::openHttp,
) : OllamaTransport {

    override suspend fun get(
        endpoint: RemoteEndpoint,
        path: String,
        readTimeoutMillis: Int,
    ): HttpReply = send(endpoint, path, Outgoing(GET, body = null, readTimeoutMillis))

    override suspend fun post(
        endpoint: RemoteEndpoint,
        path: String,
        jsonBody: String,
        readTimeoutMillis: Int,
    ): HttpReply = send(endpoint, path, Outgoing(POST, jsonBody.encodeToByteArray(), readTimeoutMillis))

    private suspend fun send(
        endpoint: RemoteEndpoint,
        path: String,
        outgoing: Outgoing,
    ): HttpReply {
        // Un esquema que no es http ni https no pasa aunque su host sea local: `isAllowed` solo mira el
        // host cuando el esquema no es https, y aquí no se abre otra cosa que HTTP.
        if (!endpoint.isAllowed || endpoint.scheme !in SCHEMES) throw TransportFailure.NotAllowed(endpoint.host)
        val guard = Guard(connectionTo(endpoint, path))
        return coroutineScope {
            val call = async(Dispatchers.IO) { exchangeOrCancelled(guard, outgoing) }
            try {
                call.await()
            } catch (e: CancellationException) {
                // Cerrar la conexión es lo único que desbloquea una lectura de socket: interrumpir el hilo
                // no basta. La cancelación sigue su camino.
                guard.cancel()
                throw e
            }
        }
    }

    /**
     * La llamada bloqueante, fuera del hilo de quien llama. Cerrar el socket para cancelar hace que la lectura
     * en curso falle con un error de E/S; si la corrutina ya está cancelada, lo que sale de aquí es **la
     * cancelación**, no ese error. Si saliera el error, la estructura de corrutinas lo preferiría a la
     * cancelación y quien canceló recibiría un `Unreachable` que no ha pasado: la cola anotaría en la fila un
     * PC apagado cuando lo que hubo es una presentación que empezó (regla 4).
     */
    private suspend fun exchangeOrCancelled(
        guard: Guard,
        outgoing: Outgoing,
    ): HttpReply = try {
        runInterruptible { exchange(guard, outgoing) }
    } catch (e: TransportFailure) {
        currentCoroutineContext().ensureActive()
        throw e
    }

    private fun connectionTo(
        endpoint: RemoteEndpoint,
        path: String,
    ): HttpURLConnection = try {
        open(URI(endpoint.baseUrl + path).toURL())
    } catch (e: IOException) {
        throw TransportFailure.Unreachable(reasonOf(e), e)
    } catch (e: URISyntaxException) {
        throw TransportFailure.Unreachable(BAD_ADDRESS, e)
    }

    /** La parte bloqueante: corre en un hilo de E/S, dentro de `runInterruptible`. */
    private fun exchange(
        guard: Guard,
        outgoing: Outgoing,
    ): HttpReply {
        val connection = guard.connection
        return try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = connectTimeoutMillis
            connection.readTimeout = outgoing.readTimeoutMillis
            connection.useCaches = false
            connection.requestMethod = outgoing.method
            connection.setRequestProperty(ACCEPT, JSON)
            outgoing.body?.let { bytes ->
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.setRequestProperty(CONTENT_TYPE, JSON_UTF8)
            }
            guard.ensureOpen()
            connection.connect()
            guard.ensureOpen()
            outgoing.body?.let { bytes -> connection.outputStream.use { it.write(bytes) } }
            val status = connection.responseCode
            HttpReply(status, readBody(if (status >= HTTP_ERROR) connection.errorStream else connection.inputStream))
        } catch (e: IOException) {
            throw TransportFailure.Unreachable(reasonOf(e), e)
        } finally {
            connection.disconnect()
        }
    }

    /** Lo que se envía, junto: el método, el cuerpo en UTF-8 (null en un GET) y el plazo de lectura. */
    private class Outgoing(
        val method: String,
        val body: ByteArray?,
        val readTimeoutMillis: Int,
    )

    /**
     * Cierra la conexión desde el hilo que cancela, sin carreras con el que conecta.
     *
     * `disconnect()` no hace nada si llega mientras la conexión aún se está abriendo, así que el hilo de E/S
     * mira [ensureOpen] justo después de conectar. Los dos métodos van sincronizados: o la cancelación llega
     * antes de la comprobación y esta la ve, o llega después, cuando la conexión ya existe, y `disconnect()`
     * la cierra.
     */
    private class Guard(val connection: HttpURLConnection) {
        private var cancelled = false

        @Synchronized
        fun cancel() {
            cancelled = true
            connection.disconnect()
        }

        @Synchronized
        fun ensureOpen() {
            if (cancelled) throw CancellationException("la llamada se canceló")
        }
    }

    private companion object {
        const val GET = "GET"
        const val POST = "POST"
        const val ACCEPT = "Accept"
        const val CONTENT_TYPE = "Content-Type"
        const val JSON = "application/json"
        const val JSON_UTF8 = "application/json; charset=utf-8"
        const val HTTP_ERROR = 400
        const val BAD_ADDRESS = "BAD_ADDRESS"
        val SCHEMES = setOf(RemoteEndpoint.HTTP, RemoteEndpoint.HTTPS)
    }
}

/** Abre la conexión sin conectar todavía. Un esquema que no sea HTTP no llega aquí. */
private fun openHttp(url: URL): HttpURLConnection = url.openConnection() as HttpURLConnection

/**
 * El motivo como código: es lo que acaba en el `lastError` de la fila de la cola. Nunca el mensaje entero,
 * que puede traer la dirección y no dice más que el código.
 */
private fun reasonOf(e: IOException): String = when (e) {
    is ConnectException -> "CONNECTION_REFUSED"
    is NoRouteToHostException -> "NO_ROUTE_TO_HOST"
    is UnknownHostException -> "UNKNOWN_HOST"
    is SocketTimeoutException -> "TIMEOUT"
    else -> "IO_ERROR: ${e.javaClass.simpleName}"
}

/**
 * El cuerpo como UTF-8, hasta [MAX_BODY_BYTES]. Una respuesta más grande no es de Ollama: se deja de leer
 * ahí, y lo leído, cortado, no se entiende como JSON. Así un servidor roto de la red no llena la memoria.
 */
private fun readBody(stream: InputStream?): String = stream?.use { input ->
    val bytes = ByteArrayOutputStream()
    val buffer = ByteArray(BUFFER_BYTES)
    var read = input.read(buffer)
    while (read >= 0 && bytes.size() < MAX_BODY_BYTES) {
        bytes.write(buffer, 0, read)
        read = input.read(buffer)
    }
    bytes.toString(Charsets.UTF_8.name())
}.orEmpty()

private const val MAX_BODY_BYTES = 2 * 1024 * 1024
private const val BUFFER_BYTES = 8 * 1024
