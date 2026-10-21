package app.lectio.domain.strength

import app.lectio.core.model.StrengthSessionRecord
import app.lectio.domain.IdSource
import app.lectio.engine.strength.BodyWeights
import java.time.Clock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch

/**
 * Lo que comparten las grabaciones de la fuerza de un proceso (fase 12, G808 y G816): los puertos con que graba,
 * transmite y escribe lo que cuenta en vivo, **la grabación en curso**, que es una sola, y **la sesión en vivo de la
 * última parada**, mientras pueda contestar sus dudas del final. Lo usan [StartStrengthSession], [StopStrengthSession],
 * [BatteryGuard], [AnswerStrengthDoubt] y [CloseInterruptedStrengthSessions], y la app lo tiene como `@Singleton`:
 * como la cámara (`StrengthCameraController`, §4.1), la grabación vive en el proceso y no en una pantalla, y una
 * pantalla que se vuelve a crear la encuentra en [active] o en [lastStopped].
 *
 * **Lo que no hace**: no decide nada de una sesión —eso es de los casos de uso— ni sobrevive a la muerte del proceso,
 * que deja la sesión abierta, y sus dudas pendientes, para [CloseInterruptedStrengthSessions].
 */
@Suppress("LongParameterList") // los puertos de la grabación y los de la sesión en vivo, cada uno con su nombre
class StrengthRecorder(
    internal val camera: StrengthCamera,
    internal val sessions: StrengthSessionRepository,
    private val pairings: PcPairingStore,
    internal val link: StrengthPcLink,
    internal val monotonic: MonotonicClock,
    internal val timer: StrengthTimer,
    /** Donde la sesión en vivo escribe sus series, sus reps y sus dudas (capa D). */
    internal val liveStore: StrengthLiveStore,
    private val bodyWeights: BodyWeightSource,
    /** La hora de pared de las respuestas: cuándo se enseñó una duda y cuándo se contestó. */
    internal val clock: Clock,
    /** Los ids de las series y de las dudas. */
    internal val ids: IdSource,
) {
    private val current = MutableStateFlow<LiveRecording?>(null)
    private val starting = MutableStateFlow<String?>(null)
    private val stopped = MutableStateFlow<LiveSession?>(null)

    /** La grabación en curso, ya empezada; null si no hay ninguna. */
    val active: StateFlow<LiveRecording?> = current.asStateFlow()

    /**
     * La sesión en vivo de la última grabación parada, **mientras pueda contestar** sus dudas del final, con las
     * lecturas en memoria (contrato de la capa D, §4.3): hasta que «Sesión terminada» llame a
     * [LiveSession.endQuestions] o hasta que empiece otra sesión. Solo una; null si no hay ninguna.
     */
    val lastStopped: StateFlow<LiveSession?> = stopped.asStateFlow()

    /**
     * La sesión que no hay que tomar por interrumpida: la de [active] o la que se está abriendo ahora, que ya tiene
     * fila y todavía no es activa. La lee [CloseInterruptedStrengthSessions].
     */
    val activeSessionId: String?
        get() = current.value?.sessionId ?: starting.value

    /**
     * El directo de una sesión nueva: con un PC emparejado cuya dirección es `http` de la red local, el emparejamiento
     * y el canal si el PC saluda como el servicio de Lectio y se abre antes de [OPEN_WAIT_MILLIS] ([attemptLive]) —si
     * no, la sesión será `OFFLINE` (§4.3), y la grabación lo seguirá intentando con ese emparejamiento—. null sin un
     * emparejamiento así: entonces no se intenta nada.
     */
    internal suspend fun connect(sessionId: String): LiveConnection? {
        val pairing = pairings.read()?.takeIf { it.endpoint.isLanHttp } ?: return null
        val attempt = attemptLive(pairing, sessionId)
        return LiveConnection(
            pairing = pairing,
            channel = (attempt as? LiveAttempt.Opened)?.channel,
            storageFull = attempt == LiveAttempt.StorageFull,
        )
    }

    /**
     * Un intento de abrir el directo, **saludando antes** (L4-4): `hello`, y el WebSocket solo si el PC es el servicio
     * de Lectio de esta versión con el token bueno —[PcState.Responds], o [PcState.Replay], que es para lo que existe
     * el modo de prueba—. Con cualquier otra respuesta —otra versión del protocolo, que la tableta no habla
     * (`protocol.md` §2.2); otro token; otro servicio; un PC que no contesta o que no admite la red de la tableta— no
     * se abre nada, como con el PC apagado, y quien llama lo vuelve a intentar a su ritmo. **El saludo y la apertura
     * comparten el plazo** de [OPEN_WAIT_MILLIS], que no cambia: «Grabar» no espera más que antes.
     *
     * Devuelve el canal abierto, que pasa a ser de quien llama; o por qué no, y entonces el canal, si llegó a pedirse,
     * ya está cancelado. Tampoco queda ninguno colgando si cancelan a quien espera.
     */
    internal suspend fun attemptLive(
        pairing: PcPairing,
        sessionId: String,
    ): LiveAttempt {
        var channel: LiveChannel? = null
        var kept = false
        try {
            val settled = timer.resultWithin(OPEN_WAIT_MILLIS) {
                if (greets(pairing)) {
                    val requested = link.openLive(pairing, sessionId).also { channel = it }
                    requested.state.first { it != LiveState.Connecting }
                } else {
                    null
                }
            }
            val opened = channel
            kept = settled == LiveState.Open && opened != null
            return when {
                kept -> LiveAttempt.Opened(checkNotNull(opened))
                settled.isStorageFull -> LiveAttempt.StorageFull
                else -> LiveAttempt.Failed
            }
        } finally {
            if (!kept) channel?.cancel()
        }
    }

    /**
     * Si el PC saluda como un servicio de Lectio al que se le habla en directo: el de verdad o el modo de prueba, de
     * esta versión y con el token bueno. Un `hello` que falla es que no saluda.
     */
    private suspend fun greets(pairing: PcPairing): Boolean {
        val pc = attempt { checkPc(link, pairing.endpoint, pairing.token) }.getOrNull()
        return pc == PcState.Responds || pc == PcState.Replay
    }

    /** Aparta [sessionId] mientras se abre: [activeSessionId] la nombra antes de que tenga grabación. */
    internal fun reserve(sessionId: String) {
        starting.value = sessionId
    }

    internal fun unreserve(sessionId: String) {
        starting.compareAndSet(sessionId, null)
    }

    /**
     * Una grabación nueva de [session], con sus corrutinas ya en marcha en [scope]; todavía no es la activa. El peso
     * corporal vigente se lee aquí, una vez (contrato de la capa D, §4.2): si no se puede leer, como si no hubiera
     * ninguno, que es lo que la tableta sabe de él.
     */
    internal suspend fun recording(
        session: StrengthSessionRecord,
        connection: LiveConnection?,
        scope: CoroutineScope,
    ): LiveRecording {
        val entries = attempt { bodyWeights.entries() }.getOrDefault(emptyList())
        val bodyWeight = BodyWeights.validFor(session.startedAt, entries, session.config.bodyWeightValidityDays)
        return LiveRecording(session, this, connection, bodyWeight, scope).also { it.start() }
    }

    internal fun publish(recording: LiveRecording) {
        current.value = recording
    }

    /** Ya no es la activa. No toca la que haya si es otra. */
    internal fun release(recording: LiveRecording) {
        current.compareAndSet(recording, null)
    }

    /**
     * [live], de una grabación que se acaba de parar, sigue contestando sus dudas del final. Va **antes** de que su
     * grabación deje de ser la activa ([release]): así no hay ningún momento en que su sesión no sea ni la activa ni la
     * que pregunta, y [CloseInterruptedStrengthSessions] no le cierra las dudas a medias. Si había otra, ya no hay
     * quien pregunte las suyas: se cierran y su sesión en vivo acaba. Si no se pueden cerrar, se quedan pendientes y
     * las cierra [CloseInterruptedStrengthSessions], porque esa ya no es la que pregunta: parar esta no puede fallar
     * por las dudas de otra.
     */
    internal suspend fun park(live: LiveSession) {
        val previous = stopped.getAndUpdate { live }
        // Una que acabó antes de llegar aquí no contesta nada: no se queda como la que pregunta.
        if (live.ended) stopped.compareAndSet(live, null)
        if (previous != null && previous !== live) {
            attempt { previous.endQuestions() }
            previous.cancel()
        }
    }

    /** [live] acabó —sus preguntas o su actor—: si era la que preguntaba, ya no lo es. */
    internal fun forget(live: LiveSession) {
        stopped.compareAndSet(live, null)
    }

    companion object {
        /**
         * Cuánto se espera a que se abra el directo, al empezar y en cada reintento 🟦 (G808), **con el saludo dentro**
         * (L4-4). El enlace conecta en 3 s como mucho (§4.2), y con un PC que acaba de responder a `hello` el WebSocket
         * se abre en milisegundos; pasado esto, la sesión empieza sin directo en vez de dejar «Grabar» colgado.
         */
        const val OPEN_WAIT_MILLIS = 5_000L
    }
}

/**
 * El directo de una sesión al empezar: el emparejamiento con que se intentó, para reconectar con el mismo; el canal,
 * si se abrió; y si el PC dijo que no tiene espacio, que es lo único que impide volver a intentarlo.
 */
internal data class LiveConnection(
    val pairing: PcPairing,
    val channel: LiveChannel?,
    val storageFull: Boolean,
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
 * Lo que da [block], o null si no acaba en [millis] de este reloj; entonces se cancela, y lo que esperaba con él. Es la
 * hermana de `within`, que solo dice si acabó. El plazo corre en el reloj, así que en los tests es tiempo virtual. Es
 * el plazo de un intento de abrir el directo: el saludo y el primer estado del canal que no es [LiveState.Connecting]
 * ([StrengthRecorder.attemptLive]).
 */
internal suspend fun <T : Any> StrengthTimer.resultWithin(
    millis: Long,
    block: suspend () -> T?,
): T? = coroutineScope {
    val result = CompletableDeferred<T?>()
    val running = launch { result.complete(block()) }
    val expiring = launch {
        this@resultWithin.await(millis)
        result.complete(null)
    }
    try {
        result.await()
    } finally {
        running.cancel()
        expiring.cancel()
    }
}
