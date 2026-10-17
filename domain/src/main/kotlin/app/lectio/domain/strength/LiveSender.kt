package app.lectio.domain.strength

import app.lectio.domain.strength.lfz.Lfz1

/**
 * Las reglas de los huecos del directo (G751; contrato de la capa B, §8.2 y §3.1): la parte de [LiveRecording] que no
 * espera nada. La llaman a la vez el hilo de vaciado del códec ([offer]) y las corrutinas del enlace ([attach],
 * [channelEnded], [adopt], [close]), así que todo va bajo un cerrojo; y nada de lo de dentro bloquea, porque mandar a
 * OkHttp es encolar.
 *
 * - **Mandar.** Con el canal abierto y como mucho [MAX_QUEUED_BYTES] en su cola, cada registro sale según llega, y
 *   delante de todos la cabecera.
 * - **El hueco.** Si no —el canal no está abierto, la cola pasa del tope o `send` dice que no—, ese registro y los
 *   siguientes se tiran hasta un **fotograma clave**, se manda `gap` si el canal sigue abierto, y se cuenta **un
 *   hueco por transición**: de mandar a tirar, ni por registro tirado ni por reintento.
 * - **Volver.** En un fotograma clave, con el canal abierto y la cola en el tope o por debajo: la cabecera, si esta
 *   conexión todavía no la tiene; el último registro de configuración; y el fotograma (`protocol.md` §3.2). Mandar la
 *   configuración también al volver en la misma conexión no cuesta nada y deja cada trozo decodificable solo. No hay
 *   histéresis: con la Wi-Fi justo en el límite, cada vuelta puede acabar en otro hueco, y cada uno cuenta.
 *
 * **Lo que no hace**: abrir conexiones ni esperar plazos (eso es de [LiveRecording]) ni escribir nada en la base.
 */
internal class LiveSender(
    initial: LiveChannel?,
    private val onChange: (LiveLinkSnapshot) -> Unit,
) {
    private val lock = Any()
    private var channel: LiveChannel? = initial
    private var header: ByteArray? = null

    /** Lo que llega antes de la cabecera: `begin` puede dar registros antes de volver (§8.1). */
    private val held = ArrayList<Outgoing>()
    private var heldBytes = 0L
    private var headerSentOnChannel = false
    private var sending = initial != null
    private var lastConfig: ByteArray? = null
    private var lastSentFramePts = 0L
    private var gaps = 0
    private var connections = if (initial != null) 1 else 0
    private var storageFull = false
    private var closed = false

    /**
     * Un registro del códec, ya escrito en el fichero. La configuración se recuerda **aunque no haya canal**: una
     * sesión que empezó sin directo la recibe antes de que se adopte ninguna conexión, y volver sin ella mandaría
     * fotogramas que el PC no puede decodificar (capa D, §4.3).
     */
    fun offer(record: Outgoing) {
        synchronized(lock) {
            if (closed) return
            if (record.isConfig) lastConfig = record.bytes
            val current = channel ?: return
            val knownHeader = header
            when {
                knownHeader == null && sending -> hold(record)
                // Tirando y sin cabecera todavía: no hay desde dónde volver hasta tenerla.
                knownHeader == null -> Unit
                sending -> forward(current, record)
                record.isKeyFrame -> resume(current, record, knownHeader)
            }
        }
    }

    /** La cabecera que dio `begin`: sale la primera y, detrás, lo que llegó antes que ella. */
    fun attach(bytes: ByteArray) {
        synchronized(lock) {
            if (closed || header != null) return
            header = bytes
            val current = channel ?: return
            headerSentOnChannel = current.canTake() && current.send(bytes)
            if (!headerSentOnChannel) enterGap()
            val pending = held.toList()
            held.clear()
            heldBytes = 0
            pending.forEach { record ->
                when {
                    sending -> forward(current, record)
                    record.isKeyFrame -> resume(current, record, bytes)
                }
            }
        }
    }

    /**
     * El canal [ended] se cerró o falló: si era el actual, es un hueco (si no lo había ya). [storageFull], que el PC
     * dijo que no le queda espacio, deja el enlace en [LiveLinkState.PC_STORAGE_FULL], de donde ya no se sale.
     */
    fun channelEnded(
        ended: LiveChannel?,
        storageFull: Boolean,
    ) {
        synchronized(lock) {
            if (closed) return
            if (ended != null && ended === channel) enterGap()
            if (storageFull) {
                this.storageFull = true
                publish()
            }
        }
    }

    /**
     * Una conexión nueva tras reconectar, o la primera de una sesión que empezó sin directo: sin cabecera todavía, que
     * irá con el próximo fotograma clave, delante de la última configuración.
     */
    fun adopt(next: LiveChannel): Boolean = synchronized(lock) {
        if (!closed) {
            channel = next
            headerSentOnChannel = false
            connections += 1
            publish()
        }
        !closed
    }

    /** Deja de mandar para siempre y dice cómo acabó el enlace. Se puede llamar más de una vez. */
    fun close(): LinkSummary = synchronized(lock) {
        closed = true
        LinkSummary(channel = channel, connections = connections, gaps = gaps, headerSent = headerSentOnChannel)
    }

    private fun hold(record: Outgoing) {
        if (heldBytes + record.bytes.size <= MAX_QUEUED_BYTES) {
            held += record
            heldBytes += record.bytes.size
        } else {
            held.clear()
            heldBytes = 0
            enterGap()
        }
    }

    private fun forward(
        current: LiveChannel,
        record: Outgoing,
    ) {
        if (current.canTake() && current.send(record.bytes)) {
            if (record.isFrame) lastSentFramePts = record.ptsMicros
        } else {
            enterGap()
        }
    }

    private fun resume(
        current: LiveChannel,
        keyFrame: Outgoing,
        header: ByteArray,
    ) {
        if (!current.canTake()) return
        if (!headerSentOnChannel) headerSentOnChannel = current.send(header)
        val config = lastConfig
        val resumed = headerSentOnChannel && (config == null || current.send(config)) && current.send(keyFrame.bytes)
        if (resumed) {
            sending = true
            lastSentFramePts = keyFrame.ptsMicros
            publish()
        }
    }

    /**
     * De mandar a tirar: un hueco, guardado en el acto por quien escucha [onChange], y el `gap` al PC si el canal sigue
     * abierto, con el instante del último fotograma mandado (la configuración no tiene instante propio).
     */
    private fun enterGap() {
        if (!sending) return
        sending = false
        gaps += 1
        val current = channel
        if (current != null && current.state.value == LiveState.Open) current.sendGap(lastSentFramePts)
        publish()
    }

    private fun publish() {
        val state = when {
            connections == 0 -> LiveLinkState.OFFLINE
            storageFull -> LiveLinkState.PC_STORAGE_FULL
            sending -> LiveLinkState.SENDING
            else -> LiveLinkState.DROPPING
        }
        onChange(LiveLinkSnapshot(state, gaps, connections))
    }

    companion object {
        /**
         * Lo más que puede tener la cola del canal para mandar un registro más 🟦 (contrato §8.2): con 8 Mb/s son unos
         * 4 s de vídeo. Por encima, la Wi-Fi no da abasto y esperar solo haría crecer la memoria y el retraso.
         */
        const val MAX_QUEUED_BYTES: Long = 4L * 1024 * 1024
    }
}

/** Si el canal puede llevar un registro más: abierto, y con la cola en el tope o por debajo (§8.2). */
private fun LiveChannel.canTake(): Boolean =
    state.value == LiveState.Open && queuedBytes() <= LiveSender.MAX_QUEUED_BYTES

/** Un registro del códec camino del directo: sus bytes `LFZ1` y lo que de ellos importa para decidir. */
internal class Outgoing(
    val bytes: ByteArray,
    keyFrameFlag: Boolean,
    val ptsMicros: Long,
) {
    private val kind = Lfz1.kindOf(bytes)

    val isConfig: Boolean = kind == Lfz1.KIND_CONFIG

    val isFrame: Boolean = kind == Lfz1.KIND_FRAME

    /** Solo un fotograma es clave (`protocol.md` §1.4). */
    val isKeyFrame: Boolean = isFrame && keyFrameFlag
}

/** El estado del enlace que enseña la grabación. */
internal data class LiveLinkSnapshot(
    val state: LiveLinkState,
    val gaps: Int,
    val connections: Int,
)

/** Cómo acabó el directo de una sesión, para decidir si hace falta subirla (§4.3). */
internal data class LinkSummary(
    /** La última conexión; null sin directo. */
    val channel: LiveChannel?,
    /** Las conexiones que llegaron a abrirse: 0 sin directo, 1 sin reconectar nunca. */
    val connections: Int,
    val gaps: Int,
    /** Si la última conexión recibió la cabecera: sin ella no se le manda `stop`. */
    val headerSent: Boolean,
)
