package app.lectio.domain.strength

import app.lectio.core.model.CaptureFormat
import app.lectio.core.model.Lfz1Header
import app.lectio.core.model.RemoteEndpoint
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthPreferences
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.CountingIds
import app.lectio.domain.DeviceContext
import app.lectio.domain.MutableClock
import app.lectio.domain.strength.lfz.Lfz1
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/*
 * Dobles en memoria de cada puerto de la capa B de la fuerza, con la semántica que piden sus KDoc: la cámara escribe
 * de verdad un `LFZ1` en los ficheros de mentira, el canal guarda lo que se le manda y el PC de las subidas se comporta
 * como el de `pc/fuerza/protocol.md` §2.3 (añade en su offset, contesta 409 si no lo es y trunca a 0 si `complete` no
 * cuadra). Así una prueba de «el PC tiene una copia exacta» compara bytes de verdad y no lo que dice un doble.
 */

/**
 * El tiempo de los plazos de la fuerza, que solo pasa cuando el test lo dice ([elapse]): cada espera vence cuando el
 * tiempo acumulado llega a su plazo. Las corrutinas que despierta corren en el planificador de `runTest`, con
 * `runCurrent()`. Es un reloj virtual propio y no el `delay` del planificador porque la guarda de `.claude/hooks`
 * no deja escribir `delay` en ningún fichero de `domain/` (regla 4), tampoco en los tests.
 */
class TestTimer : StrengthTimer {
    /** Los milisegundos que han pasado desde que se creó. */
    var now = 0L
        private set

    /** Cada espera que se pidió, en orden: para ver que el reintento es de 10 s y no de otra cosa. */
    val requested = mutableListOf<Long>()

    private val waiting = mutableListOf<Pair<Long, CompletableDeferred<Unit>>>()

    /** Cuántas esperas siguen sin vencer. */
    val pending: Int
        get() = waiting.size

    override suspend fun await(millis: Long) {
        requested += millis
        val wake = CompletableDeferred<Unit>()
        val entry = (now + millis) to wake
        waiting += entry
        try {
            wake.await()
        } finally {
            waiting.remove(entry)
        }
    }

    /** Pasan [millis]: vencen, en orden, las esperas cuyo plazo ya llegó. */
    fun elapse(millis: Long) {
        now += millis
        waiting.filter { it.first <= now }.sortedBy { it.first }.forEach { it.second.complete(Unit) }
    }
}

val T0: Instant = Instant.parse("2026-10-16T18:00:00Z")

val DEVICE = DeviceContext(
    deviceModel = "samsung SM-X620",
    appVersionCode = 3,
    displayRefreshHz = 60f,
    powerSaveActive = false,
)

/** Un PC emparejado en la red local, en el puerto de la fuerza. */
val LAN_PAIRING = PcPairing(RemoteEndpoint("http", "192.168.1.20", 11435), "token-de-prueba")

fun sha256Hex(bytes: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

/** Un payload con forma de H.264 en Annex B: el código de inicio, el tipo de NAL y relleno. */
fun payload(
    nalType: Int,
    size: Int,
    fill: Int,
): ByteArray = byteArrayOf(0, 0, 0, 1, nalType.toByte()) + ByteArray(size) { fill.toByte() }

fun configRecord(): ByteArray = Lfz1.encodeRecord(
    Lfz1.KIND_CONFIG,
    0,
    0,
    byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0xC0.toByte(), 0x1F, 0, 0, 0, 1, 0x68, 0xCE.toByte(), 0x3C, 0x80.toByte()),
)

fun frameRecord(
    ptsMicros: Long,
    key: Boolean,
    size: Int = 16,
): ByteArray = Lfz1.encodeRecord(
    Lfz1.KIND_FRAME,
    if (key) Lfz1.FLAG_KEY_FRAME else 0,
    ptsMicros,
    payload(if (key) 0x65 else 0x41, size, (ptsMicros % 251).toInt()),
)

fun headerFor(
    sessionId: String,
    startedAt: Instant = T0,
): Lfz1Header = Lfz1Header(
    sessionId = sessionId,
    codec = Lfz1Header.CODEC_H264,
    widthPx = 1920,
    heightPx = 1080,
    rotationDegrees = 270,
    mirrored = true,
    fps = 30,
    bitrateBps = 8_000_000,
    lens = StrengthPreferences.FRONT_LENS,
    startedAt = startedAt.toString(),
)

/** Una grabación entera en `LFZ1`: la cabecera, la configuración y un fotograma por instante, clave el primero. */
fun lfzRecording(
    sessionId: String,
    framePts: List<Long>,
): ByteArray {
    val out = ByteArrayOutputStream()
    out.write(Lfz1.encodeHeader(headerFor(sessionId)))
    out.write(configRecord())
    framePts.forEachIndexed { index, pts -> out.write(frameRecord(pts, key = index == 0)) }
    return out.toByteArray()
}

/** Una fila de `strength_session` abierta, `PENDING`, con su fichero por nombre. */
fun baseSession(id: String): StrengthSessionRecord = StrengthSessionRecord(
    id = id,
    startedAt = T0,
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

/** Una ya cerrada, parada a mano. */
fun closedSession(id: String): StrengthSessionRecord = baseSession(id).copy(
    endedAt = T0.plusSeconds(3_600),
    endReason = StrengthEndReason.USER_STOPPED,
)

class FakeMonotonic(
    var now: Long = 0,
) : MonotonicClock {
    override fun nanoTime(): Long = now
}

class FakeDevice(
    var battery: Int? = 80,
    var charging: Boolean = false,
    var freeBytes: Long = 10_000_000_000L,
) : DeviceStatus {
    override fun batteryPercent(): Int? = battery

    override fun isCharging(): Boolean = charging

    override fun freeBytesForRecordings(): Long = freeBytes
}

class FakeStrengthSettings(
    initial: StrengthPreferences = StrengthPreferences(),
) : StrengthSettingsRepository {
    /** Sin pasar por `coherent()`, a propósito: quien lee tiene que acotarlos igual. */
    val state = MutableStateFlow(initial)

    override val preferences: Flow<StrengthPreferences> = state

    override suspend fun update(transform: (StrengthPreferences) -> StrengthPreferences) {
        state.value = transform(state.value).coherent()
    }
}

class FakeStrengthSessions : StrengthSessionRepository {
    private val rows = MutableStateFlow<Map<String, StrengthSessionRecord>>(emptyMap())

    /** Cada `setLiveGapCount`, en orden. */
    val gapWrites = mutableListOf<Pair<String, Int>>()

    /** Cada `finish`, en orden. */
    val finishes = mutableListOf<String>()

    var createFailure: Throwable? = null

    fun put(session: StrengthSessionRecord) {
        rows.value += session.id to session
    }

    fun row(id: String): StrengthSessionRecord = rows.value.getValue(id)

    fun all(): List<StrengthSessionRecord> = rows.value.values.toList()

    override suspend fun create(session: StrengthSessionRecord) {
        createFailure?.let { throw it }
        check(session.id !in rows.value) { "la sesión ${session.id} ya estaba" }
        rows.value += session.id to session
    }

    override suspend fun session(id: String): StrengthSessionRecord? = rows.value[id]

    override suspend fun openSessions(): List<StrengthSessionRecord> = rows.value.values.filter { it.endedAt == null }

    override fun observeRecent(limit: Int): Flow<List<StrengthSessionRecord>> =
        rows.map { all -> all.values.sortedByDescending { it.startedAt }.take(limit) }

    override suspend fun setLiveGapCount(
        id: String,
        count: Int,
    ) {
        gapWrites += id to count
        change(id) { it.copy(liveGapCount = count) }
    }

    override suspend fun finish(
        id: String,
        endedAt: Instant,
        endReason: StrengthEndReason,
        recordedDurationMicros: Long?,
        uploadState: StrengthUploadState,
    ) {
        finishes += id
        change(id) {
            it.copy(
                endedAt = endedAt,
                endReason = endReason,
                recordedDurationMicros = recordedDurationMicros,
                uploadState = uploadState,
            )
        }
    }

    override suspend fun setUpload(
        id: String,
        state: StrengthUploadState,
        attempts: Int,
        lastError: String?,
        lastAttemptAt: Instant?,
    ) {
        change(id) {
            it.copy(
                uploadState = state,
                uploadAttempts = attempts,
                uploadLastError = lastError,
                uploadLastAttemptAt = lastAttemptAt,
            )
        }
    }

    private fun change(
        id: String,
        transform: (StrengthSessionRecord) -> StrengthSessionRecord,
    ) {
        rows.value += id to transform(rows.value.getValue(id))
    }
}

class FakeFiles : RecordingFiles {
    private val contents = mutableMapOf<String, ByteArrayOutputStream>()

    /** Cada `read`: desde dónde y cuánto. */
    val reads = mutableListOf<Pair<Long, Int>>()

    fun put(
        fileName: String,
        bytes: ByteArray,
    ) {
        contents[fileName] = ByteArrayOutputStream().apply { write(bytes) }
    }

    fun append(
        fileName: String,
        bytes: ByteArray,
    ) {
        contents.getOrPut(fileName) { ByteArrayOutputStream() }.write(bytes)
    }

    fun bytesOf(fileName: String): ByteArray? = contents[fileName]?.toByteArray()

    override fun fileNameFor(sessionId: String): String = "$sessionId.lfz"

    override fun sizeOf(fileName: String): Long? = contents[fileName]?.size()?.toLong()

    override suspend fun scan(fileName: String): LfzScan? =
        bytesOf(fileName)?.let { Lfz1.scan(ByteArrayInputStream(it)) }

    override suspend fun sha256(fileName: String): String? = bytesOf(fileName)?.let(::sha256Hex)

    override suspend fun read(
        fileName: String,
        offset: Long,
        length: Int,
    ): ByteArray {
        reads += offset to length
        val all = checkNotNull(bytesOf(fileName)) { "no está $fileName" }
        return all.copyOfRange(offset.toInt(), offset.toInt() + length)
    }
}

class FakePairings(
    var pairing: PcPairing? = null,
) : PcPairingStore {
    var saves = 0
        private set

    override suspend fun read(): PcPairing? = pairing

    override suspend fun save(pairing: PcPairing) {
        this.pairing = pairing
        saves++
    }

    override suspend fun clear() {
        pairing = null
    }
}

/** Lo que se le pidió a `LiveChannel.stop`. */
data class StopCall(
    val recordedDurationMicros: Long?,
    val records: Long,
    val bytes: Long,
    val timeoutMillis: Long,
)

/**
 * Un canal del directo que guarda lo que acepta. Su `ack` final, por defecto, es el que daría el PC con lo recibido
 * ([echoAck]): sus recuentos y el SHA-256 de esos bytes, que son los que el PC escribe en su fichero.
 */
class FakeLiveChannel(
    initial: LiveState = LiveState.Open,
) : LiveChannel {
    override val state = MutableStateFlow(initial)

    override val acks: Flow<LiveAck> = MutableSharedFlow()

    /** Lo que dice tener en cola. */
    var queued = 0L

    /** Si `send` acepta, aparte de estar abierto. */
    var accepts = true

    val sent = mutableListOf<ByteArray>()

    /** Cada `sendGap` que se le pidió, abierto o no: quien decide si se manda es [LiveRecording], no el canal. */
    val gapCalls = mutableListOf<Long>()

    /** Los `gap` que salieron de verdad: los pedidos con el canal abierto. */
    val gapMessages = mutableListOf<Long>()
    val stops = mutableListOf<StopCall>()
    var cancelled = false
        private set

    var finalAck: (FakeLiveChannel) -> LiveAck? = { it.echoAck() }

    override fun queuedBytes(): Long = queued

    override fun send(bytes: ByteArray): Boolean = (accepts && state.value == LiveState.Open).also { accepted ->
        if (accepted) sent += bytes
    }

    override fun sendGap(afterPtsMicros: Long) {
        gapCalls += afterPtsMicros
        if (state.value == LiveState.Open) gapMessages += afterPtsMicros
    }

    override suspend fun stop(
        recordedDurationMicros: Long?,
        records: Long,
        bytes: Long,
        timeoutMillis: Long,
    ): LiveAck? {
        stops += StopCall(recordedDurationMicros, records, bytes, timeoutMillis)
        return finalAck(this)
    }

    override fun cancel() {
        cancelled = true
        if (state.value == LiveState.Open || state.value == LiveState.Connecting) {
            state.value = LiveState.Failed("cancelado", storageFull = false)
        }
    }

    /** Todo lo que recibió, en orden y sin separar: el `live-<k>.lfz` del PC. */
    fun received(): ByteArray = ByteArrayOutputStream().apply { sent.forEach { write(it) } }.toByteArray()

    fun echoAck(): LiveAck {
        val all = received()
        return LiveAck(
            records = (sent.size - 1).coerceAtLeast(0).toLong(),
            bytes = all.size.toLong(),
            lastPtsMicros = null,
            sha256 = sha256Hex(all),
            final = true,
        )
    }
}

/** Un `PUT` que llegó al PC: en qué offset y cuántos bytes. */
data class Put(
    val offset: Long,
    val size: Int,
)

/**
 * El servicio del PC: `hello` con la respuesta que se le diga, los canales del directo en el orden en que se le den
 * (sin ninguno, uno que falla: el PC no responde) y las subidas como las hace `pc/fuerza/protocol.md` §2.3.
 */
class FakePcLink : StrengthPcLink {
    var helloAnswer: PcHello = PcHello.Lectio(protocol = 1, version = "0.1.0", authorized = true)
    val hellos = mutableListOf<Pair<RemoteEndpoint, String?>>()

    val liveChannels = ArrayDeque<FakeLiveChannel>()
    val opened = mutableListOf<FakeLiveChannel>()
    val openedFor = mutableListOf<Pair<PcPairing, String>>()

    /** Lo que tiene de cada sesión. */
    val stored = mutableMapOf<String, ByteArrayOutputStream>()

    /** Sin red: `GET` da null y los `PUT` fallan. */
    var unreachable = false

    /** Lo que contesta el próximo `GET`, si no es null, en vez de lo que tiene: una respuesta que se quedó vieja. */
    var staleAnswer: Long? = null
    val puts = mutableListOf<Put>()

    /** Respuestas forzadas para los próximos `PUT`, sin escribir nada; vacía, se comporta como el PC. */
    val putScript = ArrayDeque<UploadResult>()

    /** Si no es null, cada `PUT` espera a que se complete: para ver dos subidas a la vez y el progreso a medias. */
    var putGate: CompletableDeferred<Unit>? = null
    val completes = mutableListOf<Pair<Long, String>>()
    var completeFails = false

    fun storedBytes(sessionId: String): ByteArray = stored[sessionId]?.toByteArray() ?: ByteArray(0)

    override suspend fun hello(
        endpoint: RemoteEndpoint,
        token: String?,
    ): PcHello {
        hellos += endpoint to token
        return helloAnswer
    }

    override fun openLive(
        pairing: PcPairing,
        sessionId: String,
    ): LiveChannel {
        openedFor += pairing to sessionId
        val channel = liveChannels.removeFirstOrNull()
            ?: FakeLiveChannel(LiveState.Failed("el PC no responde", storageFull = false))
        opened += channel
        return channel
    }

    override suspend fun uploadedBytes(
        pairing: PcPairing,
        sessionId: String,
    ): Long? {
        val stale = staleAnswer.also { staleAnswer = null }
        return if (unreachable) null else stale ?: storedBytes(sessionId).size.toLong()
    }

    override suspend fun upload(
        pairing: PcPairing,
        sessionId: String,
        offset: Long,
        bytes: ByteArray,
    ): UploadResult {
        puts += Put(offset, bytes.size)
        putGate?.await()
        return putScript.removeFirstOrNull() ?: storeAt(sessionId, offset, bytes)
    }

    override suspend fun complete(
        pairing: PcPairing,
        sessionId: String,
        bytes: Long,
        sha256: String,
    ): CompleteResult {
        completes += bytes to sha256
        val have = storedBytes(sessionId)
        val matches = have.size.toLong() == bytes && sha256Hex(have).equals(sha256, ignoreCase = true)
        if (!completeFails && !matches) stored[sessionId] = ByteArrayOutputStream()
        return when {
            completeFails -> CompleteResult.Failed("sin red")
            matches -> CompleteResult.Ok
            else -> CompleteResult.Mismatch
        }
    }

    private fun storeAt(
        sessionId: String,
        offset: Long,
        bytes: ByteArray,
    ): UploadResult {
        val have = stored.getOrPut(sessionId) { ByteArrayOutputStream() }
        return when {
            unreachable -> UploadResult.Failed("sin red")
            offset != have.size().toLong() -> UploadResult.Conflict(have.size().toLong())
            else -> {
                have.write(bytes)
                UploadResult.Received(have.size().toLong())
            }
        }
    }
}

/** Lo que se le pidió a `StrengthCamera.begin`. */
class BeginCall(
    val sessionId: String,
    val fileName: String,
    val startedAt: Instant,
    val listener: RecordListener,
)

/**
 * La cámara: escribe de verdad el `LFZ1` en [files] —primero al fichero y después al oyente, como pide §4.1— y su
 * `stop` da las cuentas del fichero escrito. Los registros los pide el test con [config] y [frame].
 */
class FakeCamera(
    private val files: FakeFiles,
) : StrengthCamera {
    var capture = CaptureFormat(widthPx = 1080, heightPx = 1920, fps = 30, bitrateBps = 8_000_000, lens = "FRONT")
    val requests = mutableListOf<VideoRequest>()
    var prepareFailure: Throwable? = null
    var beginFailure: Throwable? = null

    /** Si no es null, `begin` espera a que se complete antes de escribir nada. */
    var beginGate: CompletableDeferred<Unit>? = null

    /** Lo que el códec saca antes de que `begin` vuelva, que el contrato permite (§8.1). */
    var duringBegin: (FakeCamera) -> Unit = {}
    val begins = mutableListOf<BeginCall>()
    var keyFrameRequests = 0
        private set
    var stops = 0
        private set
    var releases = 0
        private set
    var stopFailure: Throwable? = null

    override val failures = MutableSharedFlow<CaptureFailure>(extraBufferCapacity = 8)

    private var listener: RecordListener? = null
    private var fileName: String? = null
    private var records = 0L
    private var lastFramePts: Long? = null

    override suspend fun prepare(request: VideoRequest): CaptureFormat {
        requests += request
        prepareFailure?.let { throw it }
        return capture
    }

    override suspend fun begin(
        sessionId: String,
        fileName: String,
        startedAt: Instant,
        listener: RecordListener,
    ): ByteArray {
        begins += BeginCall(sessionId, fileName, startedAt, listener)
        beginGate?.await()
        beginFailure?.let { throw it }
        val header = Lfz1.encodeHeader(headerFor(sessionId, startedAt))
        files.append(fileName, header)
        this.listener = listener
        this.fileName = fileName
        duringBegin(this)
        return header
    }

    /** El registro de configuración. */
    fun config(): ByteArray = write(configRecord(), key = false, ptsMicros = 0)

    fun frame(
        ptsMicros: Long,
        key: Boolean = false,
        size: Int = 16,
    ): ByteArray = write(frameRecord(ptsMicros, key, size), key, ptsMicros)

    override fun requestKeyFrame() {
        keyFrameRequests++
    }

    override suspend fun stop(): RecordingOutcome {
        stops++
        stopFailure?.let { throw it }
        val bytes = checkNotNull(fileName?.let(files::bytesOf)) { "parar sin haber empezado" }
        return RecordingOutcome(lastFramePts, records, bytes.size.toLong(), sha256Hex(bytes))
    }

    override suspend fun release() {
        releases++
    }

    var abandons = 0
        private set

    override suspend fun abandonPrepared() {
        abandons++
    }

    private fun write(
        bytes: ByteArray,
        key: Boolean,
        ptsMicros: Long,
    ): ByteArray {
        files.append(checkNotNull(fileName) { "un registro antes de begin" }, bytes)
        records++
        if (Lfz1.kindOf(bytes) == Lfz1.KIND_FRAME) lastFramePts = ptsMicros
        checkNotNull(listener).onRecord(bytes, key, ptsMicros)
        return bytes
    }
}

/**
 * Una tableta de mentira para los casos de uso de la grabación, con todo cableado como en la app. El PC, de fábrica,
 * está emparejado en la red local; los canales del directo se le dan con [liveChannel].
 */
class StrengthWorld(
    pairing: PcPairing? = LAN_PAIRING,
) {
    val sessions = FakeStrengthSessions()
    val files = FakeFiles()
    val pairings = FakePairings(pairing)
    val link = FakePcLink()
    val camera = FakeCamera(files)
    val monotonic = FakeMonotonic()
    val timer = TestTimer()
    val clock = MutableClock(T0)
    val settings = FakeStrengthSettings()
    val recorder = StrengthRecorder(camera, sessions, pairings, link, monotonic, timer)
    val start = StartStrengthSession(settings, files, recorder, clock, CountingIds("s"))
    val stop = StopStrengthSession(recorder, clock)

    /** El canal que dará el próximo `openLive`. */
    fun liveChannel(state: LiveState = LiveState.Open): FakeLiveChannel = FakeLiveChannel(state).also {
        link.liveChannels += it
    }
}
