package app.lectio.feature.strength

import androidx.camera.core.SurfaceRequest
import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.CaptureFormat
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.RemoteEndpoint
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthPreferences
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthRepRecord
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.DeviceContext
import app.lectio.domain.IdSource
import app.lectio.domain.strength.AnswerStrengthDoubt
import app.lectio.domain.strength.ApplyFilePass
import app.lectio.domain.strength.BarRig
import app.lectio.domain.strength.BatteryGuard
import app.lectio.domain.strength.BodyWeightLog
import app.lectio.domain.strength.BodyWeightSource
import app.lectio.domain.strength.CaptureFailure
import app.lectio.domain.strength.ClipDownload
import app.lectio.domain.strength.ClipRequest
import app.lectio.domain.strength.ClipsResult
import app.lectio.domain.strength.CloseInterruptedStrengthSessions
import app.lectio.domain.strength.ColorSampler
import app.lectio.domain.strength.CompleteResult
import app.lectio.domain.strength.CutClip
import app.lectio.domain.strength.DeviceStatus
import app.lectio.domain.strength.FetchClip
import app.lectio.domain.strength.FilePassResult
import app.lectio.domain.strength.FilePassWrite
import app.lectio.domain.strength.LfzScan
import app.lectio.domain.strength.LiveAck
import app.lectio.domain.strength.LiveChannel
import app.lectio.domain.strength.LiveState
import app.lectio.domain.strength.MonotonicClock
import app.lectio.domain.strength.ObserveSessionLog
import app.lectio.domain.strength.ObserveStrengthPanel
import app.lectio.domain.strength.PairPc
import app.lectio.domain.strength.PcEvent
import app.lectio.domain.strength.PcHello
import app.lectio.domain.strength.PcPairing
import app.lectio.domain.strength.PcPairingStore
import app.lectio.domain.strength.PcStatus
import app.lectio.domain.strength.RecordBodyWeight
import app.lectio.domain.strength.RecordListener
import app.lectio.domain.strength.RecordingFiles
import app.lectio.domain.strength.RecordingOutcome
import app.lectio.domain.strength.SessionDetail
import app.lectio.domain.strength.StartStrengthSession
import app.lectio.domain.strength.StopStrengthSession
import app.lectio.domain.strength.StrengthCamera
import app.lectio.domain.strength.StrengthHistory
import app.lectio.domain.strength.StrengthLiveStore
import app.lectio.domain.strength.StrengthPcLink
import app.lectio.domain.strength.StrengthRecorder
import app.lectio.domain.strength.StrengthSessionRepository
import app.lectio.domain.strength.StrengthSettingsRepository
import app.lectio.domain.strength.StrengthTimer
import app.lectio.domain.strength.TidyDefinitiveSessions
import app.lectio.domain.strength.UpdateDiscs
import app.lectio.domain.strength.UploadPendingRecording
import app.lectio.domain.strength.UploadResult
import app.lectio.domain.strength.VideoRequest
import app.lectio.domain.strength.lfz.Lfz1
import app.lectio.engine.strength.SessionRecords
import java.io.ByteArrayOutputStream
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withTimeout

/*
 * Una tableta de mentira para las pantallas de la fuerza: los casos de uso de `:domain` **de verdad**, cableados como
 * en la app (`StrengthModule`), sobre dobles en memoria de cada puerto. Así lo que se prueba de un ViewModel es lo que
 * hace con los casos de uso que tiene de verdad, no con un doble que diga lo que el test espera.
 *
 * Todo corre en el hilo del test (`Dispatchers.Unconfined` en el ámbito del proceso y en el disco, y el `Main` de
 * `UnconfinedTestDispatcher` que pone cada test), y el tiempo de los plazos solo pasa cuando el test lo dice
 * ([TestTimer.elapse]): sin `delay`, como en los tests de `:domain`.
 */

val T0: Instant = Instant.parse("2026-10-16T18:00:00Z")

val DEVICE = DeviceContext(
    deviceModel = "samsung SM-X620",
    appVersionCode = 3,
    displayRefreshHz = 60f,
    powerSaveActive = false,
)

/** Un PC emparejado en la red local, en el puerto de la fuerza. */
val LAN_PAIRING = PcPairing(RemoteEndpoint("http", "192.168.1.20", 11435), "token-de-prueba")

/** Una sesión cerrada a mano, `PENDING`, con su fichero por nombre; `startedAt` a [minutes] minutos de [T0]. */
fun closedSession(
    id: String,
    minutes: Long = 0,
    uploadState: StrengthUploadState = StrengthUploadState.PENDING,
    endReason: StrengthEndReason = StrengthEndReason.USER_STOPPED,
): StrengthSessionRecord = openSession(id, minutes).copy(
    endedAt = T0.plusSeconds(minutes * 60 + 2_460),
    endReason = endReason,
    recordedDurationMicros = 2_460_000_000L,
    uploadState = uploadState,
)

/** Una sesión sin cerrar: la que dejó el proceso al morir, si no es la que se graba. */
fun openSession(
    id: String,
    minutes: Long = 0,
): StrengthSessionRecord = StrengthSessionRecord(
    id = id,
    startedAt = T0.plusSeconds(minutes * 60),
    endedAt = null,
    endReason = null,
    recordedDurationMicros = null,
    linkMode = StrengthLinkMode.OFFLINE,
    liveGapCount = 0,
    registryState = StrengthRegistryState.PROVISIONAL,
    definitiveAt = null,
    analyzerId = null,
    analyzerThresholdsHash = null,
    unreliable = false,
    uploadState = StrengthUploadState.PENDING,
    uploadAttempts = 0,
    uploadLastError = null,
    uploadLastAttemptAt = null,
    videoFileName = "$id.lfz",
    videoDeletedAt = null,
    deviceModel = DEVICE.deviceModel,
    appVersionCode = DEVICE.appVersionCode,
    config = StrengthPreferences().snapshot(CaptureFormat(1080, 1920, 30, 8_000_000, StrengthPreferences.FRONT_LENS)),
)

/**
 * El primer valor de [this] que cumple [predicate], esperando como mucho un segundo **de reloj**: el estado de las
 * pantallas pasa por `combine` y `flowOn`, y el test no supone en qué vuelta del planificador llega. Si no llega, falla
 * con el plazo, que es la forma de decir que la pantalla no llegó nunca a ese estado.
 */
suspend fun <T> Flow<T>.awaitValue(predicate: (T) -> Boolean): T = withTimeout(AWAIT_MILLIS) { first(predicate) }

private const val AWAIT_MILLIS = 1_000L

/** Los plazos de la fuerza, que solo pasan cuando el test lo dice: cada espera vence al llegar a su plazo. */
class TestTimer : StrengthTimer {
    private var now = 0L
    private val waiting = mutableListOf<Pair<Long, CompletableDeferred<Unit>>>()

    /** Cuántas esperas siguen sin vencer. */
    val pending: Int
        get() = waiting.size

    override suspend fun await(millis: Long) {
        val entry = (now + millis) to CompletableDeferred<Unit>()
        waiting += entry
        try {
            entry.second.await()
        } finally {
            waiting.remove(entry)
        }
    }

    fun elapse(millis: Long) {
        now += millis
        waiting.filter { it.first <= now }.sortedBy { it.first }.forEach { it.second.complete(Unit) }
    }
}

class FakeMonotonic(
    var now: Long = 1_000_000_000L,
) : MonotonicClock {
    override fun nanoTime(): Long = now
}

class FakeDevice(
    var battery: Int? = 78,
    var charging: Boolean = false,
    var freeBytes: Long = 50_000_000_000L,
) : DeviceStatus {
    override fun batteryPercent(): Int? = battery

    override fun isCharging(): Boolean = charging

    override fun freeBytesForRecordings(): Long = freeBytes
}

class FakeSettings : StrengthSettingsRepository {
    private val state = MutableStateFlow(StrengthPreferences())
    override val preferences: Flow<StrengthPreferences> = state

    override suspend fun update(transform: (StrengthPreferences) -> StrengthPreferences) {
        state.value = transform(state.value).coherent()
    }
}

class FakeSessions : StrengthSessionRepository {
    private val rows = MutableStateFlow<Map<String, StrengthSessionRecord>>(emptyMap())

    /** Las filas, como flujo: lo que lee lo que queda de las sesiones ([FakeHistory]), que es la misma tabla. */
    val changes: StateFlow<Map<String, StrengthSessionRecord>> = rows.asStateFlow()

    fun put(vararg sessions: StrengthSessionRecord) {
        sessions.forEach { rows.value += it.id to it }
    }

    fun row(id: String): StrengthSessionRecord = rows.value.getValue(id)

    fun all(): List<StrengthSessionRecord> = rows.value.values.toList()

    override suspend fun create(session: StrengthSessionRecord) {
        rows.value += session.id to session
    }

    override suspend fun session(id: String): StrengthSessionRecord? = rows.value[id]

    override suspend fun openSessions(): List<StrengthSessionRecord> = rows.value.values.filter { it.endedAt == null }

    /** Como `StrengthDao.closedPendingUploads`: las cerradas en `PENDING`, de la más antigua a la más reciente. */
    override suspend fun closedPendingUploads(): List<StrengthSessionRecord> = rows.value.values
        .filter { it.endedAt != null && it.uploadState == StrengthUploadState.PENDING }
        .sortedWith(compareBy({ it.startedAt }, { it.id }))

    override fun observeRecent(limit: Int): Flow<List<StrengthSessionRecord>> =
        rows.map { all -> all.values.sortedByDescending { it.startedAt }.take(limit) }

    /** Como `StrengthDao.awaitingFilePass`: las cerradas, `DONE` y `PROVISIONAL`, de la más antigua a la más nueva. */
    override suspend fun awaitingFilePass(): List<StrengthSessionRecord> = rows.value.values
        .filter {
            it.endedAt != null &&
                it.uploadState == StrengthUploadState.DONE &&
                it.registryState == StrengthRegistryState.PROVISIONAL
        }
        .sortedWith(compareBy({ it.startedAt }, { it.id }))

    override suspend fun setLiveGapCount(
        id: String,
        count: Int,
    ) = change(id) { it.copy(liveGapCount = count) }

    override suspend fun finish(
        id: String,
        endedAt: Instant,
        endReason: StrengthEndReason,
        recordedDurationMicros: Long?,
        uploadState: StrengthUploadState,
    ) = change(id) {
        it.copy(
            endedAt = endedAt,
            endReason = endReason,
            recordedDurationMicros = recordedDurationMicros,
            uploadState = uploadState,
        )
    }

    override suspend fun setUpload(
        id: String,
        state: StrengthUploadState,
        attempts: Int,
        lastError: String?,
        lastAttemptAt: Instant?,
    ) = change(id) {
        it.copy(
            uploadState = state,
            uploadAttempts = attempts,
            uploadLastError = lastError,
            uploadLastAttemptAt = lastAttemptAt,
        )
    }

    /** La fila de [id], cambiada; también la usa [FakeLiveStore], que escribe en la misma sesión. */
    fun change(
        id: String,
        transform: (StrengthSessionRecord) -> StrengthSessionRecord,
    ) {
        rows.value += id to transform(rows.value.getValue(id))
    }
}

/**
 * Las series, las reps y las dudas de la sesión en vivo, en memoria y con las reglas de `StrengthDao`: el analizador
 * se pone solo si la sesión no tiene ninguno, una respuesta escribe solo lo que puede cambiar —el clip guardado se
 * queda (L1-1)—, y lo de la sesión se escribe en la misma fila que guarda [sessions].
 */
@Suppress("TooManyFunctions") // un doble del puerto entero
class FakeLiveStore(
    private val sessions: FakeSessions,
) : StrengthLiveStore {
    private val sets = MutableStateFlow<Map<String, StrengthSetRecord>>(emptyMap())
    private val reps = mutableMapOf<String, List<StrengthRepRecord>>()
    private val doubts = MutableStateFlow<Map<String, StrengthDoubtRecord>>(emptyMap())
    private val version = MutableStateFlow(0L)

    /**
     * Sube **después** de cada cambio de las series, las reps o las dudas: lo que hace volver a emitir a lo que queda
     * de las sesiones ([FakeHistory]), como Room al cambiar una tabla.
     */
    val changes: StateFlow<Long> = version.asStateFlow()

    /** Todas las dudas, para que los tests miren cómo acabaron. */
    fun allDoubts(): List<StrengthDoubtRecord> = doubts.value.values.toList()

    /** Una serie con sus reps, escrita tal cual: lo que deja una sesión ya analizada, para el registro y el panel. */
    fun seed(
        set: StrengthSetRecord,
        setReps: List<StrengthRepRecord> = emptyList(),
        setDoubts: List<StrengthDoubtRecord> = emptyList(),
    ) {
        sets.value += set.id to set
        reps[set.id] = setReps
        doubts.value += setDoubts.associateBy { it.id }
        changed()
    }

    /** Las series de [sessionId], por su orden, sin suspender: las lee el flujo de [FakeHistory]. */
    fun setsNow(sessionId: String): List<StrengthSetRecord> =
        sets.value.values.filter { it.sessionId == sessionId }.sortedBy { it.orderIndex }

    fun repsNow(setId: String): List<StrengthRepRecord> = reps[setId].orEmpty()

    fun doubtsNow(sessionId: String): List<StrengthDoubtRecord> =
        doubts.value.values.filter { it.sessionId == sessionId }.sortedBy { it.id }

    /** Una serie que ya está, cambiada por fuera de la sesión en vivo: el clip que guarda `StrengthHistory.setClip`. */
    fun patchSet(
        id: String,
        transform: (StrengthSetRecord) -> StrengthSetRecord,
    ) {
        sets.value[id]?.let { sets.value += id to transform(it) }
        changed()
    }

    override suspend fun closeSet(
        set: StrengthSetRecord,
        reps: List<StrengthRepRecord>,
        doubts: List<StrengthDoubtRecord>,
        analyzerId: String,
        analyzerThresholdsHash: String,
    ) {
        sets.value += set.id to set
        this.reps[set.id] = reps
        this.doubts.value += doubts.associateBy { it.id }
        changed()
        sessions.change(set.sessionId) { session ->
            if (session.analyzerId == null) {
                session.copy(analyzerId = analyzerId, analyzerThresholdsHash = analyzerThresholdsHash)
            } else {
                session
            }
        }
    }

    /** Como el `UPDATE` de Room: solo si no tiene ninguno, y sobre una sesión que no está, nada. */
    override suspend fun setAnalyzerIfNone(
        sessionId: String,
        analyzerId: String,
        analyzerThresholdsHash: String,
    ) {
        if (sessions.session(sessionId) == null) return
        sessions.change(sessionId) { session ->
            if (session.analyzerId == null) {
                session.copy(analyzerId = analyzerId, analyzerThresholdsHash = analyzerThresholdsHash)
            } else {
                session
            }
        }
    }

    /**
     * Como `StrengthDao.answerSet`: de [set], solo las nueve columnas que puede cambiar una respuesta, sobre la serie
     * que hay; el clip, los instantes, lo detectado de las reps y las confianzas, como estaban. Sobre una que no está,
     * nada.
     */
    override suspend fun updateSet(set: StrengthSetRecord) {
        sets.value[set.id]?.let { stored ->
            sets.value += set.id to stored.copy(
                exercise = set.exercise,
                exerciseOrigin = set.exerciseOrigin,
                repCount = set.repCount,
                repCountOrigin = set.repCountOrigin,
                loadKg = set.loadKg,
                loadOrigin = set.loadOrigin,
                detectedLoadKg = set.detectedLoadKg,
                loadConfidence = set.loadConfidence,
                discsRead = set.discsRead,
            )
        }
        changed()
    }

    override suspend fun insertDoubt(doubt: StrengthDoubtRecord) {
        doubts.value += doubt.id to doubt
        changed()
    }

    override suspend fun updateDoubt(doubt: StrengthDoubtRecord) {
        doubts.value += doubt.id to doubt
        changed()
    }

    override suspend fun setsOf(sessionId: String): List<StrengthSetRecord> = setsNow(sessionId)

    override suspend fun repsOf(setId: String): List<StrengthRepRecord> = repsNow(setId)

    override suspend fun pendingDoubts(sessionId: String): List<StrengthDoubtRecord> =
        doubtsOf(sessionId).filter { it.outcome == DoubtOutcome.PENDING }

    override suspend fun doubtsOf(sessionId: String): List<StrengthDoubtRecord> = doubtsNow(sessionId)

    override suspend fun closePendingDoubts(sessionId: String): Int {
        val pending = pendingDoubts(sessionId)
        doubts.value += pending.associate { it.id to it.copy(outcome = DoubtOutcome.UNANSWERED, answeredAt = null) }
        changed()
        return pending.size
    }

    override suspend fun sessionsWithPendingDoubts(): List<String> =
        doubts.value.values.filter { it.outcome == DoubtOutcome.PENDING }.map { it.sessionId }.distinct()

    override suspend fun setUnreliable(sessionId: String) = sessions.change(sessionId) { it.copy(unreliable = true) }

    override suspend fun markDefinitive(
        sessionId: String,
        at: Instant,
        analyzerId: String,
        analyzerThresholdsHash: String,
    ) = sessions.change(sessionId) { session ->
        val analyzed = if (session.analyzerId == null) {
            session.copy(analyzerId = analyzerId, analyzerThresholdsHash = analyzerThresholdsHash)
        } else {
            session
        }
        analyzed.copy(registryState = StrengthRegistryState.DEFINITIVE, definitiveAt = at)
    }

    /**
     * Como `StrengthDao.applyFilePass`, entera: las series y sus reps sustituidas, las pendientes que la pasada deja
     * sin sentido a `MOOT` si siguen pendientes, las dudas nuevas, el analizador —este—, «poco fiable» sin quitarlo y
     * el registro.
     */
    override suspend fun applyFilePass(pass: FilePassWrite) {
        sets.value = sets.value.filterValues { it.sessionId != pass.sessionId } + pass.sets.associateBy { it.id }
        pass.sets.forEach { set -> reps[set.id] = pass.reps.filter { it.setId == set.id }.sortedBy { it.repIndex } }
        val superseded = pass.supersededDoubtIds.mapNotNull { doubts.value[it] }
            .filter { it.outcome == DoubtOutcome.PENDING }
            .associate { it.id to it.copy(outcome = DoubtOutcome.MOOT, answeredAt = null) }
        doubts.value += superseded + pass.newDoubts.associateBy { it.id }
        changed()
        sessions.change(pass.sessionId) { session ->
            val analyzed = session.copy(
                analyzerId = pass.analyzerId,
                analyzerThresholdsHash = pass.analyzerThresholdsHash,
                unreliable = session.unreliable || pass.unreliable,
            )
            pass.definitiveAt?.let {
                analyzed.copy(registryState = StrengthRegistryState.DEFINITIVE, definitiveAt = it)
            } ?: analyzed
        }
    }

    private fun changed() {
        version.value++
    }
}

/**
 * Los pesos corporales apuntados, con los dos puertos que en la app implementa una sola clase (`RoomBodyWeights`): la
 * lectura de la sesión en vivo ([BodyWeightSource]) y la del registro, el panel y los discos, que además apunta
 * ([BodyWeightLog]). De fábrica, ninguno.
 */
class FakeBodyWeights(
    entries: List<BodyWeightRecord> = emptyList(),
) : BodyWeightSource,
    BodyWeightLog {
    private val state = MutableStateFlow(entries)

    /** Los apuntados, del más viejo al más nuevo, en el orden en que llegaron. */
    var entries: List<BodyWeightRecord>
        get() = state.value
        set(value) {
            state.value = value
        }

    override suspend fun entries(): List<BodyWeightRecord> = state.value

    override fun observe(): Flow<List<BodyWeightRecord>> = state.map { all -> all.sortedByDescending { it.recordedAt } }

    override suspend fun record(entry: BodyWeightRecord) {
        state.value += entry
    }
}

/**
 * `StrengthHistory` sobre [sessions] y [store], que en la app son las mismas tablas: lo que escribe un puerto se ve por
 * el otro, como en Room, y cada flujo vuelve a emitir cuando cambia cualquiera de los dos.
 */
class FakeHistory(
    private val sessions: FakeSessions,
    private val store: FakeLiveStore,
) : StrengthHistory {
    private val rows: Flow<Map<String, StrengthSessionRecord>> =
        combine(sessions.changes, store.changes) { all, _ -> all }

    override fun observeSince(from: Instant): Flow<List<SessionRecords>> = rows.map { all ->
        all.values.filter { it.startedAt >= from }.sortedBy { it.startedAt }.map(::recordsOf)
    }

    override fun observeSession(sessionId: String): Flow<SessionDetail?> = rows.map { all ->
        all[sessionId]?.let { SessionDetail(recordsOf(it), store.doubtsNow(sessionId)) }
    }

    override fun observeAll(): Flow<List<StrengthSessionRecord>> =
        rows.map { all -> all.values.sortedByDescending { it.startedAt } }

    override suspend fun setClip(
        setId: String,
        name: String,
        sha256: String,
    ) = store.patchSet(setId) { it.copy(clipName = name, clipSha256 = sha256) }

    override suspend fun markVideoDeleted(
        sessionId: String,
        at: Instant,
    ) = sessions.change(sessionId) { it.copy(videoDeletedAt = at) }

    override suspend fun definitiveWithVideo(): List<SessionRecords> = sessions.all()
        .filter { it.registryState == StrengthRegistryState.DEFINITIVE && it.videoDeletedAt == null }
        .map(::recordsOf)

    private fun recordsOf(session: StrengthSessionRecord): SessionRecords {
        val sets = store.setsNow(session.id)
        return SessionRecords(session, sets, sets.flatMap { store.repsNow(it.id) })
    }
}

/** «Leer el color»: lo que diga el test, o null —la cámara no dio imagen—; y cuántas veces se pidió. */
class FakeColorSampler(
    var color: Int? = null,
) : ColorSampler {
    var samples = 0
        private set

    override suspend fun sample(): Int? {
        samples++
        return color
    }
}

/** Los pitidos: los cuenta, en el orden en que sonaron. */
class FakeBeeps : BeepPlayer {
    val played = mutableListOf<Beep>()

    override fun play(beep: Beep) {
        played += beep
    }
}

/** Los ficheros de las grabaciones: lo que escribe la cámara, y lo que dice `scan` de cada uno. */
class FakeFiles : RecordingFiles {
    val contents = mutableMapOf<String, ByteArrayOutputStream>()
    val scans = mutableMapOf<String, LfzScan>()

    /** Un fichero de [size] bytes con [frames] fotogramas enteros, como lo leería `Lfz1.scan`. */
    fun put(
        fileName: String,
        size: Int,
        frames: Long = 3,
    ) {
        contents[fileName] = ByteArrayOutputStream().apply { write(ByteArray(size)) }
        scans[fileName] = LfzScan(header = null, frames = frames, lastPtsMicros = 66_667L, tailBytesIgnored = 0)
    }

    fun append(
        fileName: String,
        bytes: ByteArray,
    ) {
        contents.getOrPut(fileName) { ByteArrayOutputStream() }.write(bytes)
    }

    override fun fileNameFor(sessionId: String): String = "$sessionId.lfz"

    override fun sizeOf(fileName: String): Long? = contents[fileName]?.size()?.toLong()

    override suspend fun scan(fileName: String): LfzScan? = if (fileName in contents) scans[fileName] else null

    override suspend fun sha256(fileName: String): String? = contents[fileName]?.let { "sha-$fileName-${it.size()}" }

    override suspend fun read(
        fileName: String,
        offset: Long,
        length: Int,
    ): ByteArray = ByteArray(length)

    /** Cada `delete` que se pidió, por su nombre y en orden. */
    val deletes = mutableListOf<String>()

    /** Como `FileRecordingFiles`: solo nombres de grabación —cualquier otro, false— y lo que ya no está, borrado. */
    override suspend fun delete(fileName: String): Boolean {
        deletes += fileName
        val recording = fileName.endsWith(".lfz")
        if (recording) {
            contents.remove(fileName)
            scans.remove(fileName)
        }
        return recording
    }
}

class FakePairings(
    var pairing: PcPairing? = null,
) : PcPairingStore {
    override suspend fun read(): PcPairing? = pairing

    override suspend fun save(pairing: PcPairing) {
        this.pairing = pairing
    }

    override suspend fun clear() {
        pairing = null
    }
}

/**
 * Un directo que acepta todo lo que se le manda y no contesta el `ack` final. Lo que el PC cuenta en vivo se le da
 * con [emit], y sale por [events] en ese orden, como del de OkHttp; el flujo se acaba cuando se cancela el canal, o
 * desde el principio si nace acabado.
 */
class FakeChannel(
    initial: LiveState = LiveState.Open,
) : LiveChannel {
    override val state = MutableStateFlow(initial)
    override val acks: Flow<LiveAck> = MutableSharedFlow()
    private val pcEvents = Channel<PcEvent>(Channel.UNLIMITED)
    override val events: Flow<PcEvent> = pcEvents.receiveAsFlow()
    val sent = mutableListOf<ByteArray>()

    init {
        if (initial is LiveState.Closed || initial is LiveState.Failed) pcEvents.close()
    }

    /** Lo que diría el PC por este directo: una rep, una lectura, un progress... */
    fun emit(event: PcEvent) {
        pcEvents.trySend(event)
    }

    override fun queuedBytes(): Long = 0

    override fun send(bytes: ByteArray): Boolean = (state.value == LiveState.Open).also { if (it) sent += bytes }

    override fun sendGap(afterPtsMicros: Long) = Unit

    override suspend fun stop(
        recordedDurationMicros: Long?,
        records: Long,
        bytes: Long,
        timeoutMillis: Long,
    ): LiveAck? = null

    override fun cancel() {
        if (state.value == LiveState.Open || state.value == LiveState.Connecting) {
            state.value = LiveState.Failed("cancelado", storageFull = false)
        }
        pcEvents.close()
    }
}

/**
 * El servicio del PC: `hello` con la respuesta que se le diga, el directo con los canales que se le den (sin ninguno,
 * uno que no abre: el PC no responde) y las subidas como `pc/fuerza/protocol.md` §2.3, sin mirar los bytes.
 */
class FakeLink : StrengthPcLink {
    var helloAnswer: PcHello = PcHello.Lectio(protocol = 1, version = "0.1.0", authorized = true)
    val hellos = mutableListOf<Pair<RemoteEndpoint, String?>>()
    val channels = ArrayDeque<FakeChannel>()
    var reachable = true

    /** Lo que tiene de cada sesión, en bytes. */
    val received = mutableMapOf<String, Long>()

    /** Cada sesión a la que llegó un `PUT`, en orden. */
    val uploads = mutableListOf<String>()

    /** Si no es null, cada `PUT` espera a que se complete: una subida a medias. */
    var putGate: CompletableDeferred<Unit>? = null

    override suspend fun hello(
        endpoint: RemoteEndpoint,
        token: String?,
    ): PcHello {
        hellos += endpoint to token
        return if (reachable) helloAnswer else PcHello.Unreachable
    }

    override fun openLive(
        pairing: PcPairing,
        sessionId: String,
    ): LiveChannel = channels.removeFirstOrNull() ?: FakeChannel(LiveState.Failed("el PC no responde", false))

    override suspend fun uploadedBytes(
        pairing: PcPairing,
        sessionId: String,
    ): Long? = if (reachable) received[sessionId] ?: 0 else null

    override suspend fun upload(
        pairing: PcPairing,
        sessionId: String,
        offset: Long,
        bytes: ByteArray,
    ): UploadResult {
        if (uploads.lastOrNull() != sessionId) uploads += sessionId
        putGate?.await()
        val have = received[sessionId] ?: 0
        return when {
            !reachable -> UploadResult.Failed("sin red")
            offset != have -> UploadResult.Conflict(have)
            else -> UploadResult.Received((have + bytes.size).also { received[sessionId] = it })
        }
    }

    override suspend fun complete(
        pairing: PcPairing,
        sessionId: String,
        bytes: Long,
        sha256: String,
    ): CompleteResult = if (received[sessionId] == bytes) CompleteResult.Ok else CompleteResult.Mismatch

    /** Cada `POST …/clips`: de qué sesión, y qué pidió. */
    val clipRequests = mutableListOf<Pair<String, List<ClipRequest>>>()

    /** Cada `GET …/clips/{name}`: la sesión y el nombre. */
    val clipDownloads = mutableListOf<Pair<String, String>>()

    /** Lo que da el próximo `GET …/clips/{name}`; si no es null, espera a [downloadGate] antes de darlo. */
    var downloadAnswer: ClipDownload = ClipDownload.NotOnPc
    var downloadGate: CompletableDeferred<Unit>? = null

    /** Cada `DELETE …/recording`, por su sesión. */
    val recordingDeletes = mutableListOf<String>()

    /** Corta todo lo pedido, como un PC que tiene la grabación entera (`protocol.md` §2.4). */
    override suspend fun cutClips(
        pairing: PcPairing,
        sessionId: String,
        requests: List<ClipRequest>,
    ): ClipsResult {
        clipRequests += sessionId to requests
        return if (!reachable) {
            ClipsResult.Failed("sin red")
        } else {
            ClipsResult.Cut(
                clips = requests.map { CutClip(it.setId, "clip-${it.orderIndex + 1}.mp4", 1_000L, "sha-${it.setId}") },
                missing = emptyList(),
            )
        }
    }

    override suspend fun downloadClip(
        pairing: PcPairing,
        sessionId: String,
        name: String,
        sha256: String,
    ): ClipDownload {
        clipDownloads += sessionId to name
        downloadGate?.await()
        return if (reachable) downloadAnswer else ClipDownload.Unreachable
    }

    override suspend fun deleteRecording(
        pairing: PcPairing,
        sessionId: String,
    ): Boolean {
        recordingDeletes += sessionId
        return reachable
    }

    /** Lo que contesta `GET …/analysis` de cada sesión (capa C); sin nada, que todavía está en la cola. */
    val analyses = mutableMapOf<String, FilePassResult>()

    override suspend fun analysis(
        pairing: PcPairing,
        sessionId: String,
    ): FilePassResult = if (reachable) analyses[sessionId] ?: FilePassResult.Queued else FilePassResult.Unreachable
}

/** La cámara: escribe lo que el test le pide en el fichero de la sesión y se lo da al oyente, como pide §4.1. */
class FakeCamera(
    private val files: FakeFiles,
) : StrengthCamera {
    var prepareFailure: Throwable? = null

    /** Si no es null, `stop` lo lanza: la cámara que no se deja parar. */
    var stopFailure: Throwable? = null
    var stops = 0
        private set

    override val failures = MutableSharedFlow<CaptureFailure>(extraBufferCapacity = 8)

    private var listener: RecordListener? = null
    private var fileName: String? = null
    private var records = 0L
    private var lastFramePts: Long? = null

    override suspend fun prepare(request: VideoRequest): CaptureFormat {
        prepareFailure?.let { throw it }
        return CaptureFormat(
            widthPx = 1080,
            heightPx = 1920,
            fps = request.fps,
            bitrateBps = request.bitrateBps,
            lens = StrengthPreferences.FRONT_LENS,
        )
    }

    override suspend fun begin(
        sessionId: String,
        fileName: String,
        startedAt: Instant,
        rig: BarRig,
        listener: RecordListener,
    ): ByteArray {
        val header = "LFZ1-$sessionId".toByteArray()
        files.append(fileName, header)
        this.listener = listener
        this.fileName = fileName
        return header
    }

    /** El registro de configuración y un fotograma clave en [ptsMicros]: lo primero que saca el códec. */
    fun firstFrame(ptsMicros: Long = 0) {
        val config = Lfz1.encodeRecord(Lfz1.KIND_CONFIG, 0, 0, byteArrayOf(0, 0, 0, 1, 0x67))
        write(config, key = false, ptsMicros = 0)
        val frame = Lfz1.encodeRecord(Lfz1.KIND_FRAME, Lfz1.FLAG_KEY_FRAME, ptsMicros, byteArrayOf(0, 0, 0, 1, 0x65))
        write(frame, key = true, ptsMicros = ptsMicros)
    }

    override fun requestKeyFrame() = Unit

    override suspend fun stop(): RecordingOutcome {
        stops++
        stopFailure?.let { throw it }
        val size = fileName?.let { files.sizeOf(it) } ?: 0
        return RecordingOutcome(lastFramePts, records, size, "sha-del-fichero")
    }

    override suspend fun release() = Unit

    override suspend fun abandonPrepared() = Unit

    private fun write(
        bytes: ByteArray,
        key: Boolean,
        ptsMicros: Long,
    ) {
        files.append(checkNotNull(fileName) { "un registro antes de begin" }, bytes)
        records++
        if (Lfz1.kindOf(bytes) == Lfz1.KIND_FRAME) lastFramePts = ptsMicros
        checkNotNull(listener).onRecord(bytes, key, ptsMicros)
    }
}

/** El encuadre: cuenta lo que se le pide, y el test dice si está abierto o si falló. */
class FakeViewfinder : StrengthViewfinder {
    override val request = MutableStateFlow<SurfaceRequest?>(null)
    override val failed = MutableStateFlow(false)
    val wishes = mutableListOf<Boolean>()

    val opens: Int
        get() = wishes.count { it }

    val closes: Int
        get() = wishes.count { !it }

    override fun open() {
        wishes += true
    }

    override fun close() {
        wishes += false
    }
}

/**
 * La tableta entera, cableada como en la app. De fábrica el PC está emparejado en la red local y responde; los canales
 * del directo se le dan con [liveChannel].
 */
class StrengthWorld(
    pairing: PcPairing? = LAN_PAIRING,
) {
    val sessions = FakeSessions()
    val files = FakeFiles()
    val pairings = FakePairings(pairing)
    val link = FakeLink()
    val camera = FakeCamera(files)
    val device = FakeDevice()
    val monotonic = FakeMonotonic()
    val timer = TestTimer()
    val viewfinder = FakeViewfinder()
    val clock: Clock = Clock.fixed(T0.plusSeconds(86_400), ZoneOffset.UTC)
    private var ids = 0
    private var liveIds = 0
    val liveStore = FakeLiveStore(sessions)
    val history = FakeHistory(sessions, liveStore)
    val bodyWeights = FakeBodyWeights()
    val settings = FakeSettings()
    val colorSampler = FakeColorSampler()
    val recorder = StrengthRecorder(
        camera = camera,
        sessions = sessions,
        pairings = pairings,
        link = link,
        monotonic = monotonic,
        timer = timer,
        liveStore = liveStore,
        bodyWeights = bodyWeights,
        clock = clock,
        ids = IdSource { "vivo-${++liveIds}" },
    )
    val stop = StopStrengthSession(recorder, clock)
    val answers = AnswerStrengthDoubt(recorder)
    val beeps = FakeBeeps()
    val uploads = UploadPendingRecording(sessions, files, pairings, link, clock)
    val pcStatus = PcStatus(pairings, link)
    val pairPc = PairPc(pairings, link)
    val tidy = TidyDefinitiveSessions(history, files, pairings, recorder, clock)
    val filePass = ApplyFilePass(history, pairings, recorder)
    val processScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val host = StrengthRecordingHost(
        recorder = recorder,
        startSession = StartStrengthSession(settings, files, recorder, clock, IdSource { "nueva-${++ids}" }),
        stopSession = stop,
        battery = BatteryGuard(device, stop, timer),
        closeInterruptedSessions = CloseInterruptedStrengthSessions(recorder, files, clock),
        beeps = beeps,
        tidy = tidy,
        scope = processScope,
    )
    val recordings = StrengthRecordings(sessions, history, files, uploads, liveStore, Dispatchers.Unconfined)

    /** El canal que dará el próximo `openLive`. */
    fun liveChannel(): FakeChannel = FakeChannel(LiveState.Open).also { link.channels += it }

    fun strengthViewModel(): StrengthViewModel =
        StrengthViewModel(host, recordings, pcStatus, device, tidy, viewfinder, filePass)

    fun recordingViewModel(): RecordingViewModel = RecordingViewModel(host, timer, answers)

    fun stoppedViewModel(): StoppedViewModel = StoppedViewModel(host, recordings, pcStatus, answers)

    fun pairingViewModel(): PairingViewModel = PairingViewModel(pairPc)

    fun sessionsViewModel(): SessionsViewModel = SessionsViewModel(host, recordings)

    fun sessionLogViewModel(): SessionLogViewModel = SessionLogViewModel(
        observe = ObserveSessionLog(history, bodyWeights),
        fetchClip = FetchClip(history, pairings, link),
        answers = answers,
        io = Dispatchers.Unconfined,
    )

    fun panelViewModel(): StrengthPanelViewModel =
        StrengthPanelViewModel(ObserveStrengthPanel(history, bodyWeights, clock, ZoneOffset.UTC))

    fun discsViewModel(): DiscsViewModel = DiscsViewModel(
        settings = settings,
        updateDiscs = UpdateDiscs(settings),
        bodyWeights = bodyWeights,
        recordBodyWeight = RecordBodyWeight(bodyWeights, clock, IdSource { "peso-${++ids}" }),
        sampler = colorSampler,
        clock = clock,
        viewfinder = viewfinder,
    )
}
