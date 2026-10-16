package app.lectio.domain.strength

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Una sesión de fuerza mientras se graba (fase 12, contrato de la capa B, §8.2): **el dueño de los huecos** del directo
 * y de lo que la pantalla de grabación enseña. La cámara la llama con cada registro ya escrito en el fichero
 * ([onRecord]), y ella decide qué sale por el directo ([LiveSender], G751). La crea [StartStrengthSession] y la cierra
 * [StopStrengthSession]; mientras tanto es la [StrengthRecorder.active].
 *
 * - **Los huecos se guardan en el acto** (`setLiveGapCount`): si el proceso muere a mitad, la sesión que se cierre al
 *   volver dice cuántas veces se cortó el directo.
 * - **Si el canal cae, reintenta** cada [RECONNECT_INTERVAL_MILLIS] con el mismo emparejamiento, sin límite de intentos
 *   mientras se graba; al volver, pide un fotograma clave, que es desde donde se puede seguir (§3.1). **Tras `storage`
 *   no reintenta**: el PC no tiene dónde guardar, y se sube todo después.
 * - **El tiempo grabado** sale del reloj monótono, desde que llegó el primer fotograma (G719): nunca de la hora de
 *   pared ni de la red.
 *
 * Una sesión que empezó sin directo (`OFFLINE`) no intenta conectar mientras graba: en esta capa el PC no cuenta nada
 * en vivo, y un directo empezado a mitad tendría que subirse entero igual (§4.3).
 */
class LiveRecording internal constructor(
    val sessionId: String,
    private val recorder: StrengthRecorder,
    private val connection: LiveConnection?,
    scope: CoroutineScope,
) : RecordListener {
    private val job = SupervisorJob(scope.coroutineContext[Job])
    private val work = CoroutineScope(scope.coroutineContext + job)
    private val mutableStatus = MutableStateFlow(
        RecordingStatus(
            link = if (connection != null) LiveLinkState.SENDING else LiveLinkState.OFFLINE,
            liveGapCount = 0,
            anchorNanos = null,
            failure = null,
            recording = true,
        ),
    )
    private val sender = LiveSender(connection?.channel) { link ->
        mutableStatus.update { it.copy(link = link.state, liveGapCount = link.gaps) }
    }
    private val stopping = Mutex()
    private var stopResult: Result<StoppedStrengthSession>? = null

    /** Lo que enseña la pantalla de grabación: el enlace, los huecos, el ancla del tiempo y el fallo, si lo hubo. */
    val status: StateFlow<RecordingStatus> = mutableStatus.asStateFlow()

    /** Si sigue grabando: deja de hacerlo al pararla, por el motivo que sea. */
    val isRecording: Boolean
        get() = status.value.recording

    /**
     * El tiempo grabado, en micros, desde que llegó el primer fotograma, con el reloj monótono; null antes de él. Es lo
     * que corre en la pantalla, no la duración de la sesión: esa es el `ptsMicros` del último fotograma (§4.3).
     */
    fun elapsedMicros(): Long? =
        status.value.anchorNanos?.let { anchor -> (recorder.monotonic.nanoTime() - anchor) / NANOS_PER_MICRO }

    override fun onRecord(
        bytes: ByteArray,
        isKeyFrame: Boolean,
        ptsMicros: Long,
    ) {
        val record = Outgoing(bytes, isKeyFrame, ptsMicros)
        if (record.isFrame && status.value.anchorNanos == null) anchorAtFirstFrame()
        sender.offer(record)
    }

    /** La cabecera que devolvió `begin`: la primera en salir por el directo. */
    internal fun attach(header: ByteArray) = sender.attach(header)

    /**
     * Pone en marcha lo que corre mientras se graba: los fallos de la cámara, que van al estado; los huecos, que se
     * guardan según se cuentan; y, con directo, quien vigila el canal y reconecta. Las dos primeras se suscriben antes
     * de volver, para que no se pierda nada de lo que pase en `begin`.
     */
    internal fun start() {
        work.launch(start = CoroutineStart.UNDISPATCHED) {
            recorder.camera.failures.collect { failure ->
                mutableStatus.update { if (it.failure == null) it.copy(failure = failure) else it }
            }
        }
        work.launch(start = CoroutineStart.UNDISPATCHED) {
            status.map { it.liveGapCount }
                .filter { it > 0 }
                .distinctUntilChanged()
                .collect { recorder.sessions.setLiveGapCount(sessionId, it) }
        }
        connection?.let { live -> work.launch { supervise(live) } }
    }

    /**
     * Deja de grabar y de mandar, para las corrutinas y dice cómo acabó el directo; la última conexión sigue abierta,
     * para el `stop`, y la cierra quien para. Se puede llamar más de una vez.
     */
    internal suspend fun close(): LinkSummary {
        val summary = sender.close()
        mutableStatus.update { it.copy(recording = false) }
        job.cancelAndJoin()
        return summary
    }

    /**
     * Para una sola vez, aunque lo pidan a la vez quien mantiene pulsado, la batería y un fallo de la cámara: el
     * primero para y los demás reciben lo mismo, también si falló.
     */
    internal suspend fun stopOnce(stop: suspend () -> StoppedStrengthSession): StoppedStrengthSession =
        stopping.withLock {
            val result = stopResult ?: runCatching { stop() }.also { stopResult = it }
            result.getOrThrow()
        }

    private fun anchorAtFirstFrame() {
        val now = recorder.monotonic.nanoTime()
        mutableStatus.update { if (it.anchorNanos == null) it.copy(anchorNanos = now) else it }
    }

    /**
     * Vigila la conexión actual y, cuando acaba, la da por perdida y busca otra; hasta que el PC se quede sin espacio.
     */
    private suspend fun supervise(live: LiveConnection) {
        var current: LiveChannel? = live.channel
        while (current != null) {
            val ended = current.state.first { it is LiveState.Closed || it is LiveState.Failed }
            sender.channelEnded(current, ended.isStorageFull)
            current.cancel()
            current = if (ended.isStorageFull) null else reconnect(live.pairing)
        }
    }

    /**
     * Cada [RECONNECT_INTERVAL_MILLIS], un intento, hasta que uno abra: entonces es la conexión actual y se pide un
     * fotograma clave. null si el PC dice que no tiene espacio, o si se paró mientras se abría.
     */
    private suspend fun reconnect(pairing: PcPairing): LiveChannel? {
        var attempt: LiveAttempt
        do {
            recorder.timer.await(RECONNECT_INTERVAL_MILLIS)
            attempt = recorder.attemptLive(pairing, sessionId)
        } while (attempt == LiveAttempt.Failed)
        val opened = (attempt as? LiveAttempt.Opened)?.channel
        val adopted = opened?.takeIf { sender.adopt(it) }
        when {
            adopted != null -> recorder.camera.requestKeyFrame()
            opened != null -> opened.cancel()
            else -> sender.channelEnded(ended = null, storageFull = true)
        }
        return adopted
    }

    companion object {
        /** Cada cuánto se reintenta el directo cuando cae 🟦 (contrato §8.2). */
        const val RECONNECT_INTERVAL_MILLIS = 10_000L

        private const val NANOS_PER_MICRO = 1_000L
    }
}

/** Lo que la pantalla de grabación enseña de una sesión (contrato §8.2). */
data class RecordingStatus(
    val link: LiveLinkState,
    /** Las veces que se cortó el directo, contadas por transición (G751). */
    val liveGapCount: Int,
    /** `MonotonicClock.nanoTime()` al llegar el primer fotograma: el 0 del tiempo que corre; null antes. */
    val anchorNanos: Long?,
    /** El fallo de la captura que la va a parar, si lo hubo; [StopStrengthSession.onCaptureFailure] lo espera. */
    val failure: CaptureFailure?,
    /** false desde que se paró. */
    val recording: Boolean,
)

/** Cómo va el directo de una sesión que se graba. */
enum class LiveLinkState {
    /** Empezó sin directo: no había PC emparejado en la red local o no se abrió a tiempo («se graba igual»). */
    OFFLINE,

    /** Cada registro sale según llega: «Enviando al PC». */
    SENDING,

    /** Tirando registros hasta el próximo fotograma clave: la cola se llenó o el canal cayó, y se reintenta. */
    DROPPING,

    /** El PC dijo que no tiene dónde guardar: ya no se reintenta, y la grabación se subirá entera. */
    PC_STORAGE_FULL,
}
