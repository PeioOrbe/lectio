package app.lectio.domain.strength

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Lo que comparten las grabaciones de la fuerza de un proceso (fase 12, G751): los puertos con que graba y transmite,
 * y **la grabación en curso**, que es una sola. Lo usan [StartStrengthSession], [StopStrengthSession] y [BatteryGuard],
 * y la app lo tiene como `@Singleton`: como la cámara (`StrengthCameraController`, §4.1), la grabación vive en el
 * proceso y no en una pantalla, y una pantalla que se vuelve a crear la encuentra en [active].
 *
 * **Lo que no hace**: no decide nada de una sesión —eso es de los casos de uso— ni sobrevive a la muerte del proceso,
 * que deja la sesión abierta para [CloseInterruptedStrengthSessions].
 */
class StrengthRecorder(
    internal val camera: StrengthCamera,
    internal val sessions: StrengthSessionRepository,
    private val pairings: PcPairingStore,
    internal val link: StrengthPcLink,
    internal val monotonic: MonotonicClock,
    internal val timer: StrengthTimer,
) {
    private val current = MutableStateFlow<LiveRecording?>(null)
    private val starting = MutableStateFlow<String?>(null)

    /** La grabación en curso, ya empezada; null si no hay ninguna. */
    val active: StateFlow<LiveRecording?> = current.asStateFlow()

    /**
     * La sesión que no hay que tomar por interrumpida: la de [active] o la que se está abriendo ahora, que ya tiene
     * fila y todavía no es activa. Es lo que se le pasa a [CloseInterruptedStrengthSessions].
     */
    val activeSessionId: String?
        get() = current.value?.sessionId ?: starting.value

    /**
     * El directo de una sesión nueva, abierto: con un PC emparejado cuya dirección es `http` de la red local, si el
     * canal se abre antes de [OPEN_WAIT_MILLIS]. null en cualquier otro caso, y la sesión será `OFFLINE` (§4.3).
     */
    internal suspend fun connect(sessionId: String): LiveConnection? {
        val pairing = pairings.read()?.takeIf { it.endpoint.isLanHttp } ?: return null
        val attempt = attemptLive(pairing, sessionId)
        return (attempt as? LiveAttempt.Opened)?.let { LiveConnection(pairing, it.channel) }
    }

    /**
     * Un intento de abrir el directo: el canal abierto, que pasa a ser de quien llama; o por qué no, y entonces el
     * canal ya está cancelado. Tampoco queda ninguno colgando si cancelan a quien espera.
     */
    internal suspend fun attemptLive(
        pairing: PcPairing,
        sessionId: String,
    ): LiveAttempt {
        val channel = link.openLive(pairing, sessionId)
        var kept = false
        try {
            val settled = channel.settledWithin(timer, OPEN_WAIT_MILLIS)
            kept = settled == LiveState.Open
            return when {
                kept -> LiveAttempt.Opened(channel)
                settled.isStorageFull -> LiveAttempt.StorageFull
                else -> LiveAttempt.Failed
            }
        } finally {
            if (!kept) channel.cancel()
        }
    }

    /** Aparta [sessionId] mientras se abre: [activeSessionId] la nombra antes de que tenga grabación. */
    internal fun reserve(sessionId: String) {
        starting.value = sessionId
    }

    internal fun unreserve(sessionId: String) {
        starting.compareAndSet(sessionId, null)
    }

    /** Una grabación nueva, con sus corrutinas ya en marcha en [scope]; todavía no es la activa. */
    internal fun recording(
        sessionId: String,
        connection: LiveConnection?,
        scope: CoroutineScope,
    ): LiveRecording = LiveRecording(sessionId, this, connection, scope).also { it.start() }

    internal fun publish(recording: LiveRecording) {
        current.value = recording
    }

    /** Ya no es la activa. No toca la que haya si es otra. */
    internal fun release(recording: LiveRecording) {
        current.compareAndSet(recording, null)
    }

    companion object {
        /**
         * Cuánto se espera a que se abra el directo, al empezar y en cada reintento 🟦 (G751). El enlace conecta en 3 s
         * como mucho (§4.2), y con un PC que acaba de responder a `hello` el WebSocket se abre en milisegundos; pasado
         * esto, la sesión empieza sin directo en vez de dejar «Grabar» colgado.
         */
        const val OPEN_WAIT_MILLIS = 5_000L
    }
}

/** El directo abierto de una sesión, con el emparejamiento con que se abrió, para reconectar con el mismo. */
internal data class LiveConnection(
    val pairing: PcPairing,
    val channel: LiveChannel,
)

/** Cómo acabó un intento de abrir el directo ([StrengthRecorder.attemptLive]). */
internal sealed interface LiveAttempt {
    data class Opened(val channel: LiveChannel) : LiveAttempt

    /** El PC dijo que no le queda espacio: no se reintenta (§3.1). */
    data object StorageFull : LiveAttempt

    /** No se abrió, o no a tiempo: se puede reintentar. */
    data object Failed : LiveAttempt
}

/** Si el canal acabó porque el PC no tiene espacio (`storage`), que es lo único que para los reintentos. */
internal val LiveState?.isStorageFull: Boolean
    get() = this is LiveState.Failed && storageFull

/**
 * El primer estado del canal que no es [LiveState.Connecting], o null si no llega en [millis]. El plazo corre en el
 * [timer], así que en los tests es tiempo virtual.
 */
internal suspend fun LiveChannel.settledWithin(
    timer: StrengthTimer,
    millis: Long,
): LiveState? = coroutineScope {
    val settled = CompletableDeferred<LiveState?>()
    val watching = launch { settled.complete(state.first { it != LiveState.Connecting }) }
    val expiring = launch {
        timer.await(millis)
        settled.complete(null)
    }
    try {
        settled.await()
    } finally {
        watching.cancel()
        expiring.cancel()
    }
}
