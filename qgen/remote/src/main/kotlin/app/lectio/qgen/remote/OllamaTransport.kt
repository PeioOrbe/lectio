package app.lectio.qgen.remote

import app.lectio.core.model.RemoteEndpoint

/**
 * La capa HTTP, separada para que casi todas las pruebas usen un doble y solo las del transporte abran
 * un socket. La implementación es [UrlConnectionTransport].
 *
 * **Contrato:**
 *  - Antes de abrir nada, comprueba `endpoint.isAllowed`: http solo a la red local (regla 7). Si no se
 *    admite, lanza [TransportFailure.NotAllowed] **sin abrir ningún socket**.
 *  - Un HTTP con estado de error no es un fallo de transporte: vuelve como [HttpReply], con su cuerpo, y
 *    es quien llama el que decide qué significa.
 *  - Lo que impide la conversación —conexión rechazada, host desconocido, tiempo agotado— se lanza como
 *    [TransportFailure.Unreachable].
 *  - Es cancelable: cancelar la corrutina cierra la conexión en curso, y lo que se propaga es la
 *    cancelación. La cola cancela en cuanto empieza una presentación (regla 4).
 */
internal interface OllamaTransport {

    suspend fun get(
        endpoint: RemoteEndpoint,
        path: String,
        readTimeoutMillis: Int,
    ): HttpReply

    suspend fun post(
        endpoint: RemoteEndpoint,
        path: String,
        jsonBody: String,
        readTimeoutMillis: Int,
    ): HttpReply
}

/** Una respuesta HTTP entera: su estado y su cuerpo, leído como UTF-8. */
internal data class HttpReply(
    val status: Int,
    val body: String,
)

/**
 * Por qué no hubo conversación. Son excepciones, y no un resultado, para que la cancelación y estos dos
 * casos viajen por el mismo camino que cualquier fallo de E/S; quien llama las convierte en resultado.
 */
internal sealed class TransportFailure(
    message: String,
    cause: Throwable?,
) : Exception(message, cause) {

    /**
     * El PC apagado, la conexión rechazada, el tiempo agotado. [reason] es un código
     * (`CONNECTION_REFUSED`, `TIMEOUT`…), nunca texto leído de la red.
     */
    class Unreachable(
        val reason: String,
        cause: Throwable? = null,
    ) : TransportFailure(reason, cause)

    /** http a un host que no es de la red local: no se ha abierto ninguna conexión. */
    class NotAllowed(val host: String) : TransportFailure(host, null)
}
