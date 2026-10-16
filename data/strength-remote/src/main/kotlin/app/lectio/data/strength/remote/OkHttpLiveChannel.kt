package app.lectio.data.strength.remote

import app.lectio.domain.strength.LiveAck
import app.lectio.domain.strength.LiveChannel
import app.lectio.domain.strength.LiveState
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString

/**
 * La cola de mensajes de un WebSocket de OkHttp. Si un mensaje la llevara por encima, OkHttp **no lo encola y cierra
 * el WebSocket** con 1001 (`RealWebSocket.send`), y ese cierre se vería como un corte de la red.
 */
internal const val OKHTTP_MAX_QUEUE_BYTES = 16L * 1024 * 1024

/**
 * Lo que se le deja a OkHttp por debajo de su tope cuando se encola un registro: el sitio de los `gap` y del `stop`,
 * que son de texto y caben siempre detrás de los registros, y de cualquier cuenta de más que una versión futura de
 * OkHttp hiciera de su cola. No es una medida: con el tope de 4 MiB de `LiveSender`, la tableta no llega aquí.
 */
internal const val QUEUE_MARGIN_BYTES = 1L * 1024 * 1024

/** El tope de la cola, con lo que ya hay en ella, para encolar un registro más. */
internal const val MAX_RECORD_QUEUE_BYTES = OKHTTP_MAX_QUEUE_BYTES - QUEUE_MARGIN_BYTES

/** El motivo del fallo de un canal cerrado desde la tableta con [LiveChannel.cancel]. */
internal const val CANCELLED = "cancelled"

private const val NORMAL_CLOSURE = 1000

/** Los `ack` que esperan a quien los lee; con más, se pierden los viejos: cada uno dice todo lo anterior. */
private const val ACK_BUFFER = 16

/**
 * Una conexión del directo de una sesión sobre el WebSocket de OkHttp (`pc/fuerza/protocol.md` §3; contrato de la
 * capa B, §3.1 y §4.2; G742 y G745). **No decide nada** (`LiveChannel`): manda lo que le dan si el canal está abierto
 * y cabe, dice cuánto tiene sin enviar y en qué estado está. Qué es un hueco, cuándo se reconecta y si el PC tiene la
 * grabación entera lo deciden `LiveSender`, `LiveRecording` y `StopStrengthSession`.
 *
 * El estado, que solo avanza, y del que [LiveState.Closed] y [LiveState.Failed] no salen nunca:
 * - [LiveState.Connecting] al nacer, y [LiveState.Open] cuando OkHttp abre el WebSocket. Un canal que se abre **siempre
 *   sale** de `Connecting`: por los plazos de OkHttp (conectar 3 s, leer la respuesta 15 s, [strengthHttpClient]) o
 *   porque lo cancela quien espera, `StrengthRecorder.attemptLive`, y [cancel] lo deja final en el acto.
 * - [LiveState.Closed] con el código y la razón **del PC** cuando él cierra: tras el ack final, con 1000
 *   (`protocol.md` §3.3), o al pararse el servicio. Se le contesta el cierre en el acto, como pide RFC 6455.
 * - [LiveState.Failed] cuando la conexión falla —el motivo es un código fijo: `handshake_<estado>` si el PC no lo abrió
 *   (`401`, `403`…), o el de la red, `timeout` incluido el ping sin respuesta—; tras un `error` del PC, con su código
 *   (`protocol.md` §3.4) y `storageFull` si es `storage`, que es lo único que para los reintentos; y tras [cancel].
 *
 * **Mandar.** [send] encola un mensaje binario en OkHttp, que no espera a la red: lo llama el hilo de vaciado del
 * códec, que no puede bloquearse (`RecordListener`). Lo rechaza, y devuelve false, si el canal no está abierto o si con
 * él la cola pasaría de [MAX_RECORD_QUEUE_BYTES]: pasar de [OKHTTP_MAX_QUEUE_BYTES] cerraría el WebSocket entero, y un
 * registro rechazado aquí es un hueco que `LiveSender` sabe contar y del que sabe volver. Encolar y comprobar la cola
 * van bajo el mismo cerrojo, así que entre las dos nadie más la llena.
 *
 * **Lo que llega del PC** son mensajes de texto (`protocol.md` §3.4): cada `ack` sale por [acks], un flujo caliente sin
 * repetición —un `ack` que llega sin nadie escuchando se pierde, y no importa: cada uno dice todo lo anterior—, y el
 * final, además, por lo que espera [stop], que así no se lo puede perder. Un `type` desconocido se ignora; un mensaje
 * binario del PC no existe en la v1 y también se ignora. [acks] no se acaba cuando el canal se acaba.
 *
 * **Lo que no hace**: reconectar, pedir un fotograma clave, contar huecos ni mirar qué hay dentro de los registros. Ni
 * registra nada: ni lo que manda ni lo que recibe.
 */
internal class OkHttpLiveChannel(connect: (WebSocketListener) -> WebSocket) : LiveChannel {
    private val mutableState = MutableStateFlow<LiveState>(LiveState.Connecting)
    private val mutableAcks = MutableSharedFlow<LiveAck>(
        extraBufferCapacity = ACK_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** El ack final, o null si el canal se acabó sin él; lo primero que llegue de las dos cosas. */
    private val finalAck = CompletableDeferred<LiveAck?>()
    private val sending = Any()
    private var stopSent = false

    override val state: StateFlow<LiveState> = mutableState.asStateFlow()

    override val acks: Flow<LiveAck> = mutableAcks.asSharedFlow()

    /** Lo último: OkHttp puede llamar a [Events] desde su hilo antes de que esto vuelva, y lo de arriba ya está. */
    private val socket: WebSocket = connect(Events())

    override fun queuedBytes(): Long = socket.queueSize()

    override fun send(bytes: ByteArray): Boolean =
        enqueue(bytes.size.toLong(), MAX_RECORD_QUEUE_BYTES) { socket.send(bytes.toByteString()) }

    override fun sendGap(afterPtsMicros: Long) {
        sendText(gapText(afterPtsMicros))
    }

    /**
     * Manda `stop` una sola vez y espera el ack final hasta [timeoutMillis]. Vuelve antes, con null, si el canal se
     * acaba sin él —un `error` del PC al cerrar su fichero, un corte— y en el acto si `stop` no se pudo mandar.
     */
    override suspend fun stop(
        recordedDurationMicros: Long?,
        records: Long,
        bytes: Long,
        timeoutMillis: Long,
    ): LiveAck? {
        val text = stopText(recordedDurationMicros, records, bytes)
        val sent = synchronized(sending) {
            if (!stopSent) stopSent = sendText(text)
            stopSent
        }
        return if (sent) withTimeoutOrNull(timeoutMillis) { finalAck.await() } else null
    }

    /** Cierra en el acto, sin esperar a lo que quede en cola: el estado pasa a final antes de cerrar el socket. */
    override fun cancel() {
        end(LiveState.Failed(CANCELLED, storageFull = false))
        socket.cancel()
    }

    /** Un texto del protocolo; los textos sí pueden usar el margen de [QUEUE_MARGIN_BYTES]. */
    private fun sendText(text: String): Boolean =
        enqueue(text.encodeToByteArray().size.toLong(), OKHTTP_MAX_QUEUE_BYTES) { socket.send(text) }

    /** Lo que hace [offer] si el canal está abierto y, con lo que ya hay en cola, no pasa de [limit]. */
    private inline fun enqueue(
        size: Long,
        limit: Long,
        offer: () -> Boolean,
    ): Boolean = synchronized(sending) {
        state.value == LiveState.Open && socket.queueSize() + size <= limit && offer()
    }

    /** El estado final [next], si no lo era ya; y lo que espera [stop] ya no va a llegar. */
    private fun end(next: LiveState) {
        mutableState.update { current -> if (current.isFinal) current else next }
        finalAck.complete(null)
    }

    private fun received(message: PcMessage) {
        when (message) {
            is PcMessage.Ack -> {
                mutableAcks.tryEmit(message.ack)
                // Antes que el cierre que viene detrás: OkHttp entrega los mensajes en orden, en el mismo hilo.
                if (message.ack.final) finalAck.complete(message.ack)
            }
            is PcMessage.Error -> end(LiveState.Failed(message.code, storageFull = message.code == ERROR_STORAGE))
        }
    }

    /** Lo que OkHttp cuenta del WebSocket, desde su hilo. Nada de aquí bloquea ni lanza. */
    private inner class Events : WebSocketListener() {
        override fun onOpen(
            webSocket: WebSocket,
            response: Response,
        ) {
            mutableState.compareAndSet(LiveState.Connecting, LiveState.Open)
        }

        override fun onMessage(
            webSocket: WebSocket,
            text: String,
        ) {
            pcMessageOf(text)?.let { received(it) }
        }

        override fun onClosing(
            webSocket: WebSocket,
            code: Int,
            reason: String,
        ) {
            end(LiveState.Closed(code, reason))
            // OkHttp no contesta solo el cierre del otro lado; sin esto el PC esperaría el suyo hasta su plazo.
            webSocket.close(NORMAL_CLOSURE, null)
        }

        override fun onClosed(
            webSocket: WebSocket,
            code: Int,
            reason: String,
        ) = end(LiveState.Closed(code, reason))

        override fun onFailure(
            webSocket: WebSocket,
            t: Throwable,
            response: Response?,
        ) = end(LiveState.Failed(failureCauseOf(t, response), storageFull = false))
    }
}

/**
 * El directo que no se abre porque la dirección no es `http` de la red local (G745): nace en [LiveState.Failed] y no
 * abre nada, ni lo intenta. Así [OkHttpStrengthPcLink.openLive] no lanza nunca, como pide el puerto.
 */
internal class RefusedLiveChannel(cause: String) : LiveChannel {
    override val state: StateFlow<LiveState> = MutableStateFlow(LiveState.Failed(cause, storageFull = false))

    override val acks: Flow<LiveAck> = emptyFlow()

    override fun queuedBytes(): Long = 0

    override fun send(bytes: ByteArray): Boolean = false

    override fun sendGap(afterPtsMicros: Long) = Unit

    override suspend fun stop(
        recordedDurationMicros: Long?,
        records: Long,
        bytes: Long,
        timeoutMillis: Long,
    ): LiveAck? = null

    override fun cancel() = Unit
}

private val LiveState.isFinal: Boolean
    get() = this is LiveState.Closed || this is LiveState.Failed

/** Un código fijo: el estado de la respuesta si el PC no abrió el WebSocket, o el de la red. */
private fun failureCauseOf(
    t: Throwable,
    response: Response?,
): String = when {
    response != null -> "handshake_${response.code}"
    t is IOException -> reasonOf(t)
    else -> UNKNOWN_ERROR
}
