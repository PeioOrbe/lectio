package app.lectio.domain.strength

import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.core.model.StrengthUploadState
import app.lectio.engine.strength.SessionRecords
import java.time.Clock
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Ordenar lo que queda de las sesiones definitivas (fase 12, capa E, G824; contrato de la capa E, §3.3): sus clips en
 * el PC y el borrado de la grabación entera, en el PC y en la tableta. Para cada sesión `DEFINITIVE` con alguna serie,
 * la grabación sin borrar (`videoDeletedAt` nulo) y la subida `NOT_NEEDED` o `DONE`, con el PC de verdad respondiendo
 * y sin grabar:
 *
 * 1. **Los clips.** Pide de una vez los de las series que todavía no tienen —**todas, también las que no eran una
 *    serie**— y guarda el nombre y el SHA-256 de los que lleguen. «No era una serie» se puede deshacer después desde el
 *    registro («Corregir esta serie»), y esa serie volvería a contar sin vídeo en ningún sitio si se hubiera borrado la
 *    grabación sin su clip (L1-3). Son unos segundos de MP4 cada una.
 * 2. **El borrado en el PC** (`DELETE …/recording`), solo si **todas** las series tienen ya su clip. Se mira en lo
 *    escrito, leído otra vez justo antes, y no en lo que se acaba de guardar.
 * 3. **El borrado en la tableta**, solo si el PC confirmó el suyo y la sesión, leída otra vez justo antes, sigue
 *    definitiva y con la subida `NOT_NEEDED` o `DONE`: el `.lfz` y `videoDeletedAt`. `videoFileName` se queda, como el
 *    nombre de lo que hubo.
 *
 * **Una definitiva sin ninguna serie no se ordena**: ni clips que pedir ni borrado (L1-3). Su grabación es lo único que
 * queda de ella —si el detector no vio nada, el usuario estaba fuera de cuadro o la cámara se movió—, y ninguna
 * corrección puede añadirle series. Antes iba directa al borrado, y se borraba el único rastro de la sesión.
 *
 * **Solo con el PC de verdad** ([PcState.Responds]), también si quien lo pide no lo ha mirado: con el modo de prueba
 * delante ([PcState.Replay], L4-2) no se le piden clips —se cortarían en su carpeta, que el PC de verdad no tiene— ni
 * se borra nada.
 *
 * **El orden es lo que impide perder un clip**: hasta que el PC los tiene todos, su grabación y la de la tableta son de
 * donde salen los que faltan, y la de la tableta es la última en irse. Si el PC dice que **no tiene de dónde cortar**
 * (`NoRecording`, o algún clip `missing`), no se borra nada en ningún lado —la grabación de la tableta es la única
 * copia de esos clips— y la sesión vuelve a `PENDING` para que [UploadPendingRecording] la suba entera: la pasada
 * siguiente corta de esa subida. **Cualquier fallo deja la sesión para la próxima vez sin deshacer nada**, y cada paso
 * se puede repetir: el PC devuelve el clip que ya cortó y borra con éxito lo que ya no tiene, y la tableta da por
 * borrado lo que ya no está. Por eso se puede parar en cualquier punto.
 *
 * Las de subida `PENDING` esperan a su subida, que es lo único que les puede dar lo que falta: cortar antes solo
 * volvería a dar `missing`, y escribiría la subida de la fila a la vez que [UploadPendingRecording]. Las `LOST` no
 * tienen en la tableta nada que subir, y no se tocan: lo que el PC guarde de ellas se queda allí.
 *
 * - **Una pasada a la vez** (un `Mutex`; la app lo tiene como `@Singleton`): la lanzan Fuerza al abrirse y la grabación
 *   cuando una parada vuelve definitiva. La segunda espera a la primera y vuelve a mirar.
 * - **No corre mientras se graba o se empieza a grabar** ([StrengthRecorder.activeSessionId]), ni empieza ni sigue: se
 *   mira antes de empezar, antes de cada sesión y antes de cada paso. Cortar lee gigas en el PC, que en una sesión
 *   nueva está analizando el directo, y borrar un `.lfz` de gigas es disco que le quita a la cámara.
 * - **Se cancela al tocar «Grabar»** ([cancel]), que llega antes de que la grabación tenga su sesión: lo que esté en
 *   curso se deja donde esté y las pasadas que esperaban ya no empiezan.
 * - **No lanza**: es trabajo de fondo, y un fallo de la base o de la red se queda en su resultado ([TidyOutcome]).
 */
class TidyDefinitiveSessions(
    private val history: StrengthHistory,
    private val files: RecordingFiles,
    private val pairings: PcPairingStore,
    /** Si se graba ([StrengthRecorder.activeSessionId]), y la base y el enlace de la grabación. */
    private val recorder: StrengthRecorder,
    /** La hora de pared de `videoDeletedAt`. */
    private val clock: Clock,
) {
    private val single = Mutex()
    private val cancellations = AtomicLong()
    private val running = AtomicReference<Job?>(null)

    /** Una pasada; espera a la que haya en curso. */
    suspend operator fun invoke(): TidyOutcome {
        val asked = cancellations.get()
        return single.withLock {
            when {
                // Se canceló mientras esperaba a la de antes: «Grabar» ya se tocó.
                cancellations.get() != asked -> TidyOutcome.Cancelled
                recorder.activeSessionId != null -> TidyOutcome.NotRun(TidySkip.RECORDING)
                else -> cancellable(asked)
            }
        }
    }

    /**
     * «Grabar»: la pasada en curso, si la hay, se para donde esté —lo hecho, hecho está, y se puede repetir—, y las que
     * esperaban a ella no empiezan. Las que se pidan después corren, si no se está grabando.
     */
    fun cancel() {
        cancellations.incrementAndGet()
        running.get()?.cancel()
    }

    /**
     * La pasada, en una corrutina propia para que [cancel] la pare a ella y no a quien la pidió, que sigue con su
     * resultado: [TidyOutcome.Cancelled] si se paró.
     */
    private suspend fun cancellable(asked: Long): TidyOutcome = coroutineScope {
        var outcome: TidyOutcome = TidyOutcome.Cancelled
        val pass = launch(start = CoroutineStart.LAZY) { outcome = tidyAll() }
        running.set(pass)
        try {
            // Un cancel que llegó entre la comprobación de invoke y apuntar la pasada se ve aquí.
            if (cancellations.get() != asked) pass.cancel()
            pass.join()
        } finally {
            running.compareAndSet(pass, null)
        }
        outcome
    }

    private suspend fun tidyAll(): TidyOutcome {
        val candidates = attempt { history.definitiveWithVideo() }
            .getOrElse { return TidyOutcome.NotRun(TidySkip.UNREADABLE) }
            // Una sin ninguna serie no se ordena nunca (L1-3): su grabación es lo único que queda de ella.
            .filter { it.session.uploadState in CONFIRMED_UPLOADS && it.sets.isNotEmpty() }
            .sortedBy { it.session.startedAt }
        // Sin nada que ordenar no se pregunta al PC: es lo normal, y Fuerza lo pide cada vez que se abre.
        val pairing = if (candidates.isEmpty()) null else attempt { pairings.read() }.getOrNull()
        val pc = pairing?.let { attempt { checkPc(recorder.link, it.endpoint, it.token) }.getOrNull() }
        return when {
            candidates.isEmpty() -> TidyOutcome.NotRun(TidySkip.NOTHING_TO_DO)
            pairing == null -> TidyOutcome.NotRun(TidySkip.NOT_PAIRED)
            pc == PcState.Replay -> TidyOutcome.NotRun(TidySkip.REPLAY)
            pc != PcState.Responds -> TidyOutcome.NotRun(TidySkip.PC_UNAVAILABLE)
            else -> TidyOutcome.Ran(candidates.associate { it.session.id to tidySession(it, pairing) })
        }
    }

    /** Los tres pasos de una sesión; un fallo la deja para la próxima vez, y la pasada sigue con la siguiente. */
    private suspend fun tidySession(
        records: SessionRecords,
        pairing: PcPairing,
    ): SessionTidy {
        keepGoing()
        return attempt {
            val sessionId = records.session.id
            val pending = records.sets.filter { it.needsClip }.sortedBy { it.orderIndex }
            val clips = if (pending.isEmpty()) Clips.ALL else cut(sessionId, pending.map(::requestOf), pairing)
            when (clips) {
                Clips.ALL -> deleteEverywhere(sessionId, pairing)
                Clips.NOWHERE_TO_CUT -> requeue(sessionId)
                Clips.INCOMPLETE -> SessionTidy.INCOMPLETE
                Clips.FAILED -> SessionTidy.FAILED
            }
        }.getOrDefault(SessionTidy.FAILED)
    }

    /** El paso 1: pide los clips de [requests] y guarda los que llegan, uno a uno; dice si están todos. */
    private suspend fun cut(
        sessionId: String,
        requests: List<ClipRequest>,
        pairing: PcPairing,
    ): Clips {
        keepGoing()
        return when (val result = recorder.link.cutClips(pairing, sessionId, requests)) {
            ClipsResult.NoRecording -> Clips.NOWHERE_TO_CUT
            is ClipsResult.Failed -> Clips.FAILED
            is ClipsResult.Cut -> {
                val asked = requests.mapTo(HashSet()) { it.setId }
                val arrived = result.clips
                    .filter { it.setId in asked && it.name.isNotBlank() && it.sha256.isNotBlank() }
                    .distinctBy { it.setId }
                arrived.forEach { history.setClip(it.setId, it.name, it.sha256) }
                clipsVerdict(asked = asked, arrived = arrived.mapTo(HashSet()) { it.setId }, missing = result.missing)
            }
        }
    }

    /**
     * Los pasos 2 y 3: el PC primero, y la tableta solo si el PC confirmó el suyo. Antes de nada se vuelven a leer las
     * series de la sesión, y **una sola sin clip** no deja borrar nada —tampoco que ya no tenga ninguna—: manda lo
     * escrito, no lo que se acaba de guardar.
     */
    private suspend fun deleteEverywhere(
        sessionId: String,
        pairing: PcPairing,
    ): SessionTidy {
        keepGoing()
        val sets = history.observeSession(sessionId).first()?.records?.sets
        val clipMissing = sets.isNullOrEmpty() || sets.any { it.needsClip }
        val pcDeleted = !clipMissing && recorder.link.deleteRecording(pairing, sessionId)
        return when {
            clipMissing -> SessionTidy.INCOMPLETE
            !pcDeleted -> SessionTidy.FAILED
            else -> deleteOnTablet(sessionId)
        }
    }

    /**
     * El paso 3, tras el que ya no queda ninguna copia de la grabación entera: la sesión se lee otra vez justo antes, y
     * su grabación solo se borra si sigue definitiva y con la subida `NOT_NEEDED` o `DONE`. Sin nombre de grabación no
     * hay nada en la tableta que borrar, y se apunta igual: el vídeo entero ya no está en ningún lado.
     */
    private suspend fun deleteOnTablet(sessionId: String): SessionTidy {
        keepGoing()
        val session = recorder.sessions.session(sessionId)?.takeIf { it.tabletCopyMayGo }
            ?: return SessionTidy.KEPT_ON_TABLET
        val gone = session.videoFileName?.let { files.delete(it) } ?: true
        if (gone) history.markVideoDeleted(sessionId, clock.instant())
        return if (gone) SessionTidy.DELETED else SessionTidy.FAILED
    }

    /**
     * El PC no tiene de dónde cortar algún clip: no se borra nada, y la sesión vuelve a `PENDING` con sus intentos, su
     * último código y su hora como estaban, porque volver a la cola no es un intento de subirla.
     */
    private suspend fun requeue(sessionId: String): SessionTidy {
        val session = recorder.sessions.session(sessionId) ?: return SessionTidy.FAILED
        recorder.sessions.setUpload(
            id = session.id,
            state = StrengthUploadState.PENDING,
            attempts = session.uploadAttempts,
            lastError = session.uploadLastError,
            lastAttemptAt = session.uploadLastAttemptAt,
        )
        return SessionTidy.REQUEUED
    }

    /** Para la pasada si se graba o se empieza a grabar —ni empieza ni sigue—, o si la cancelaron. */
    private suspend fun keepGoing() {
        val context = currentCoroutineContext()
        if (recorder.activeSessionId != null) context.cancel(CancellationException("se graba: la pasada para aquí"))
        context.ensureActive()
    }
}

/** Cómo acabó una pasada ([TidyDefinitiveSessions]). */
sealed interface TidyOutcome {
    /** No se hizo nada, y [reason] dice por qué. */
    data class NotRun(val reason: TidySkip) : TidyOutcome

    /** Lo que quedó de cada sesión que se miró, por su id y en el orden en que se miró: de la más vieja a la nueva. */
    data class Ran(val sessions: Map<String, SessionTidy>) : TidyOutcome

    /** Se paró —«Grabar», o se empezó a grabar—: lo hecho, hecho está, y la próxima sigue desde ahí. */
    data object Cancelled : TidyOutcome
}

/** Por qué no corrió una pasada. */
enum class TidySkip {
    /** Se graba, o se está empezando a grabar. */
    RECORDING,

    /** No hay ninguna sesión que ordenar, y no se preguntó al PC. */
    NOTHING_TO_DO,

    /** No hay PC emparejado, o el emparejamiento guardado no se pudo leer. */
    NOT_PAIRED,

    /** El PC no responde, no es el servicio de Lectio o de esta versión, no acepta el token o no es de la red local. */
    PC_UNAVAILABLE,

    /** Las sesiones no se pudieron leer de la base. */
    UNREADABLE,

    /**
     * El PC que responde es el modo de prueba (`serve --replay`, L4-2): no tiene la grabación de verdad de ninguna
     * sesión, así que no se le piden clips ni se borra nada.
     */
    REPLAY,
}

/** Lo que quedó de una sesión en una pasada. */
enum class SessionTidy {
    /** Tiene todos sus clips, y la grabación entera ya no está ni en el PC ni en la tableta. */
    DELETED,

    /** El PC no tenía de dónde cortar algún clip: no se borró nada, y la sesión vuelve a `PENDING` para subirla. */
    REQUEUED,

    /** Falta algún clip sin que el PC diga que no puede cortarlo: no se borró nada, y se pide otra vez la próxima. */
    INCOMPLETE,

    /** Algo falló —el corte, un borrado, la base—: se queda para la próxima vez, con lo hecho hecho. */
    FAILED,

    /** El PC ya no tiene su grabación, pero la tableta guarda la suya: la sesión dejó de poder perderla. */
    KEPT_ON_TABLET,
}

/** Lo que dio el paso 1 de una sesión. */
private enum class Clips {
    /** Todas las series que lo necesitan tienen su clip. */
    ALL,

    /** El PC no tiene de dónde cortar alguno: `NoRecording`, o algún pedido `missing`. */
    NOWHERE_TO_CUT,

    /** Falta alguno sin que el PC diga que no puede cortarlo. */
    INCOMPLETE,

    /** El corte no contestó lo del protocolo: la red, el disco del PC, sin PyAV. */
    FAILED,
}

/** Las subidas con las que la grabación de la tableta ya no es la única copia que el PC necesitaría. */
private val CONFIRMED_UPLOADS = setOf(StrengthUploadState.NOT_NEEDED, StrengthUploadState.DONE)

/** Si la grabación de la tableta se puede borrar, mirado justo antes de hacerlo. */
private val StrengthSessionRecord.tabletCopyMayGo: Boolean
    get() = registryState == StrengthRegistryState.DEFINITIVE && uploadState in CONFIRMED_UPLOADS

/**
 * Si la serie no tiene su clip: sin el nombre o sin el SHA-256 del suyo. **Cualquier serie**, también una que no lo era
 * (L1-3): eso se puede corregir después, y sin clip se quedaría sin vídeo en ningún sitio.
 */
private val StrengthSetRecord.needsClip: Boolean
    get() = clipName == null || clipSha256 == null

/**
 * Lo que dicen los clips que llegaron de los pedidos: todos, o alguno que el PC no puede cortar ([missing], de los que
 * no llegaron), o alguno que falta sin más.
 */
private fun clipsVerdict(
    asked: Set<String>,
    arrived: Set<String>,
    missing: List<String>,
): Clips {
    val absent = asked - arrived
    return when {
        absent.isEmpty() -> Clips.ALL
        missing.any { it in absent } -> Clips.NOWHERE_TO_CUT
        else -> Clips.INCOMPLETE
    }
}

private fun requestOf(set: StrengthSetRecord): ClipRequest = ClipRequest(
    setId = set.id,
    orderIndex = set.orderIndex,
    startMicros = set.startMicros,
    endMicros = set.endMicros,
)
