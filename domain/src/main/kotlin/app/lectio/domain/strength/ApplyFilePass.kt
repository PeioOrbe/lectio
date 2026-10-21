package app.lectio.domain.strength

import app.lectio.core.model.StrengthDefinitions
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthUploadState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * La pasada del fichero en la tableta (fase 12, capa C; contrato de la capa C1 §3.3): recoger lo que el PC vio al
 * analizar la grabación subida entera de una sesión y hacer con ello **lo que habría hecho el directo** (G758). Para
 * cada sesión cerrada, con la subida `DONE`, el registro `PROVISIONAL` y sin el analizador del modo de prueba, de la
 * más antigua a la más reciente:
 *
 * 1. **Pregunta al PC** cómo va su análisis (`StrengthPcLink.analysis`). En la cola o analizándose, nada: se mira la
 *    próxima vez. Un PC que no analiza, o que no pudo con ese fichero, tampoco cambia nada, y la sesión sigue
 *    provisional. Si el PC dice que **no tiene la grabación** subida, la sesión vuelve a `PENDING` para que
 *    [UploadPendingRecording] la suba otra vez, como hace [TidyDefinitiveSessions] cuando no tiene de dónde cortar.
 * 2. **Con el análisis acabado**, sus eventos por el mismo motor que el directo ([FilePassPlanner]): las series las
 *    cierra el mismo segmentador y las juzga `SetJudge` con el congelado de la sesión; lo contestado se conserva si su
 *    serie se vuelve a encontrar en el mismo instante del vídeo, con la tolerancia congelada, y si no, se vuelve a
 *    preguntar **al terminar**, enlazando la anterior.
 * 3. **Lo escribe en una transacción** (`StrengthLiveStore.applyFilePass`): las series, sus reps, las dudas, el
 *    analizador y, solo si la pasada está completa —el último `progress` llega al final de la grabación y nada se
 *    salió del protocolo— y su detector está calibrado, el registro **definitivo**. Si no, se queda provisional, y lo
 *    dice ([SessionFilePass]). La de un detector sin calibrar (`StrengthDefinitions.UNCALIBRATED_ANALYZER_PREFIX`) se
 *    escribe igual y no se hace definitiva nunca: así su grabación no se borra, y un análisis de otro analizador la
 *    vuelve a pasar.
 *
 * Repetirla no cambia nada: si lo escrito ya es esta pasada, no se sustituye ni se pregunta nada otra vez, y solo se
 * hace definitiva si toca.
 *
 * - **Solo con el PC de verdad** ([PcState.Responds]): el modo de prueba no recibe subidas, así que no tiene de qué
 *   analizar nada (G778).
 * - **Nunca mientras se graba ni con la sesión que todavía pregunta** en «Sesión terminada»
 *   ([StrengthRecorder.lastStopped]): mientras haya una sesión en vivo, es ella la única que escribe la suya.
 * - **Una pasada a la vez** (un `Mutex`; la app lo tiene como `@Singleton`). La lanza Fuerza al abrirse, detrás de la
 *   subida y delante de ordenar las definitivas, que es lo que la vuelve útil: una sesión que esto hace definitiva se
 *   ordena en la misma pasada.
 * - **No lanza**: es trabajo de fondo, y un fallo de la base o de la red se queda en su resultado.
 */
class ApplyFilePass(
    private val history: StrengthHistory,
    private val pairings: PcPairingStore,
    /** Si se graba, la sesión que pregunta, y la base, el enlace, el reloj y los ids de la grabación. */
    private val recorder: StrengthRecorder,
) {
    private val single = Mutex()

    /** Una pasada; espera a la que haya en curso. */
    suspend operator fun invoke(): FilePassOutcome = single.withLock {
        if (recorder.activeSessionId != null) FilePassOutcome.NotRun(FilePassSkip.RECORDING) else passAll()
    }

    private suspend fun passAll(): FilePassOutcome {
        val candidates = attempt { recorder.sessions.awaitingFilePass() }
            .getOrElse { return FilePassOutcome.NotRun(FilePassSkip.UNREADABLE) }
            .filter(::awaitsFilePass)
        // Sin nada que recoger no se pregunta al PC: es lo normal, y Fuerza lo pide cada vez que se abre.
        val pairing = if (candidates.isEmpty()) null else attempt { pairings.read() }.getOrNull()
        val pc = pairing?.let { attempt { checkPc(recorder.link, it.endpoint, it.token) }.getOrNull() }
        return when {
            candidates.isEmpty() -> FilePassOutcome.NotRun(FilePassSkip.NOTHING_TO_DO)
            pairing == null -> FilePassOutcome.NotRun(FilePassSkip.NOT_PAIRED)
            pc == PcState.Replay -> FilePassOutcome.NotRun(FilePassSkip.REPLAY)
            pc != PcState.Responds -> FilePassOutcome.NotRun(FilePassSkip.PC_UNAVAILABLE)
            else -> FilePassOutcome.Ran(passEach(candidates, pairing))
        }
    }

    /**
     * Una a una; para en cuanto se empieza a grabar —lo hecho, hecho está— o el PC deja de responder, que vale para
     * todas. La sesión que todavía pregunta en «Sesión terminada» se salta: la recogerá la próxima pasada.
     */
    private suspend fun passEach(
        candidates: List<StrengthSessionRecord>,
        pairing: PcPairing,
    ): Map<String, SessionFilePass> {
        val results = LinkedHashMap<String, SessionFilePass>()
        val asking = recorder.lastStopped.value?.sessionId
        for (session in candidates.filter { it.id != asking }) {
            if (recorder.activeSessionId != null || SessionFilePass.PC_UNAVAILABLE in results.values) break
            results[session.id] = attempt { passOne(session.id, pairing) }.getOrDefault(SessionFilePass.NOT_WRITTEN)
        }
        return results
    }

    private suspend fun passOne(
        sessionId: String,
        pairing: PcPairing,
    ): SessionFilePass = when (val result = recorder.link.analysis(pairing, sessionId)) {
        is FilePassResult.Done -> apply(sessionId, result)
        FilePassResult.Queued -> SessionFilePass.QUEUED
        is FilePassResult.Running -> SessionFilePass.RUNNING
        FilePassResult.Unavailable -> SessionFilePass.UNAVAILABLE
        is FilePassResult.Failed -> SessionFilePass.FAILED
        FilePassResult.NoRecording -> requeue(sessionId)
        FilePassResult.Unauthorized, FilePassResult.Unreachable -> SessionFilePass.PC_UNAVAILABLE
        FilePassResult.Malformed -> SessionFilePass.MALFORMED
    }

    /**
     * El análisis acabado de [sessionId], aplicado. La sesión se vuelve a leer justo antes, con sus series, sus reps y
     * sus dudas en una sola lectura, y solo se toca si sigue esperando la pasada. Un analizador del modo de prueba no
     * es una medida, y no sustituye nada.
     */
    private suspend fun apply(
        sessionId: String,
        done: FilePassResult.Done,
    ): SessionFilePass {
        val detail = history.observeSession(sessionId).first() ?: return SessionFilePass.SKIPPED
        return when {
            !awaitsFilePass(detail.records.session) -> SessionFilePass.SKIPPED
            done.analyzer.id.startsWith(StrengthDefinitions.REPLAY_ANALYZER_PREFIX) -> SessionFilePass.REPLAY
            else -> write(detail, done)
        }
    }

    private suspend fun write(
        detail: SessionDetail,
        done: FilePassResult.Done,
    ): SessionFilePass {
        val sessionId = detail.records.session.id
        val now = recorder.clock.instant()
        val plan = FilePassPlanner.plan(detail, done, recorder.ids, now)
        val write = plan.write
        return when {
            write != null -> {
                recorder.liveStore.applyFilePass(write)
                if (plan.definitive) SessionFilePass.DEFINITIVE else SessionFilePass.PROVISIONAL
            }
            plan.definitive -> {
                recorder.liveStore.markDefinitive(sessionId, now, done.analyzer.id, done.analyzer.thresholdsHash)
                SessionFilePass.DEFINITIVE
            }
            else -> SessionFilePass.UNCHANGED
        }
    }

    /**
     * El PC no tiene la grabación subida de [sessionId]: la sesión vuelve a `PENDING`, con sus intentos, su último
     * código y su hora como estaban —volver a la cola no es un intento de subirla—, y la subida la volverá a mandar.
     * Solo si sigue esperando la pasada.
     */
    private suspend fun requeue(sessionId: String): SessionFilePass {
        val session = recorder.sessions.session(sessionId)?.takeIf(::awaitsFilePass) ?: return SessionFilePass.SKIPPED
        recorder.sessions.setUpload(
            id = session.id,
            state = StrengthUploadState.PENDING,
            attempts = session.uploadAttempts,
            lastError = session.uploadLastError,
            lastAttemptAt = session.uploadLastAttemptAt,
        )
        return SessionFilePass.REQUEUED
    }
}

/**
 * Si [session] espera la pasada del fichero: cerrada, con la subida confirmada, el registro provisional y sin el
 * analizador del modo de prueba, que no es una medida (G757).
 */
private fun awaitsFilePass(session: StrengthSessionRecord): Boolean = session.endedAt != null &&
    session.uploadState == StrengthUploadState.DONE &&
    session.registryState == StrengthRegistryState.PROVISIONAL &&
    session.analyzerId?.startsWith(StrengthDefinitions.REPLAY_ANALYZER_PREFIX) != true

/** Cómo acabó una pasada ([ApplyFilePass]). */
sealed interface FilePassOutcome {
    /** No se hizo nada, y [reason] dice por qué. */
    data class NotRun(val reason: FilePassSkip) : FilePassOutcome

    /** Lo que quedó de cada sesión que se miró, por su id y en el orden en que se miró: de la más vieja a la nueva. */
    data class Ran(val sessions: Map<String, SessionFilePass>) : FilePassOutcome
}

/** Por qué no corrió una pasada. */
enum class FilePassSkip {
    /** Se graba, o se está empezando a grabar. */
    RECORDING,

    /** Ninguna sesión espera la pasada del fichero, y no se preguntó al PC. */
    NOTHING_TO_DO,

    /** No hay PC emparejado, o el emparejamiento guardado no se pudo leer. */
    NOT_PAIRED,

    /** El PC no responde, no es el servicio de Lectio o de esta versión, no acepta el token o no es de la red local. */
    PC_UNAVAILABLE,

    /** Las sesiones no se pudieron leer de la base. */
    UNREADABLE,

    /** El PC que responde es el modo de prueba: no recibe subidas, así que no ha analizado ninguna. */
    REPLAY,
}

/** Lo que quedó de una sesión en una pasada. */
enum class SessionFilePass {
    /** Sus series son ya las de la grabación entera, y su registro es definitivo. */
    DEFINITIVE,

    /**
     * Sus series son ya las de la grabación entera, pero el análisis no está completo —no llega al final, o algo no se
     * entendió— o es de un detector sin calibrar: el registro **sigue provisional**.
     */
    PROVISIONAL,

    /** Lo escrito ya era esta pasada, y sigue provisional: no se cambió nada. */
    UNCHANGED,

    /** En la cola del PC: se mira la próxima vez. */
    QUEUED,

    /** El PC la está analizando: se mira la próxima vez. */
    RUNNING,

    /** Este PC no analiza: sin modelos o sin gráfica. Sigue provisional. */
    UNAVAILABLE,

    /** El PC no pudo analizar esa grabación. Sigue provisional. */
    FAILED,

    /** El PC no tiene la grabación subida: vuelve a `PENDING`, para subirla otra vez. */
    REQUEUED,

    /** El PC contestó algo que no es del protocolo. Sigue provisional, y se pregunta la próxima vez. */
    MALFORMED,

    /** El PC dejó de responder, o no acepta el token: la pasada para aquí. */
    PC_UNAVAILABLE,

    /** El análisis viene del modo de prueba: un guion, no una medida. No se sustituye nada. */
    REPLAY,

    /** Al volver a leerla, ya no esperaba la pasada —o ya no está—: no se tocó. */
    SKIPPED,

    /** No se pudo leer o escribir: se queda como estaba, para la próxima vez. */
    NOT_WRITTEN,
}
