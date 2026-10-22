package app.lectio.domain.strength

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.CaptureFormat
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.Lfz1Disc
import app.lectio.core.model.Lfz1Header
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
import app.lectio.domain.CountingIds
import app.lectio.domain.DeviceContext
import app.lectio.domain.MutableClock
import app.lectio.domain.strength.lfz.Lfz1
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/*
 * Dobles en memoria de cada puerto de las capas B, D y E de la fuerza, con la semántica que piden sus KDoc: la cámara
 * escribe de verdad un `LFZ1` en los ficheros de mentira, el canal guarda lo que se le manda y entrega lo que manda el
 * PC como el de OkHttp, el PC de las subidas se comporta como el de `pc/fuerza/protocol.md` §2.3 (añade en su offset,
 * contesta 409 si no lo es y trunca a 0 si `complete` no cuadra) y lo que escribe la sesión en vivo lo guarda un
 * almacén con las reglas de `StrengthDao`. Así una prueba de «el PC tiene una copia exacta» compara bytes de verdad y
 * no lo que dice un doble.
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

/** El `hello` del PC de verdad, con el token bueno: el de fábrica de [FakePcLink]. */
val REAL_PC_HELLO = PcHello.Lectio(protocol = 1, version = "0.1.0", authorized = true)

/** El del modo de prueba (`serve --replay`, L4-2), con el token bueno, como `hello-replay.json`. */
val REPLAY_PC_HELLO = PcHello.Lectio(protocol = 1, version = "0.1.0", authorized = true, replay = true)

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

/** La cabecera de una grabación de [sessionId]; con [rig], con la barra y los discos, como desde la capa C. */
fun headerFor(
    sessionId: String,
    startedAt: Instant = T0,
    rig: BarRig? = null,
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
    barWeightKg = rig?.barWeightKg,
    discs = rig?.discs?.map { Lfz1Disc.of(it) },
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

    /** Las filas, como flujo: lo que lee el registro de las sesiones ([FakeStrengthHistory]), que es la misma tabla. */
    val changes: StateFlow<Map<String, StrengthSessionRecord>> = rows.asStateFlow()

    /** Cada `setLiveGapCount`, en orden. */
    val gapWrites = mutableListOf<Pair<String, Int>>()

    /** Cada `finish`, en orden. */
    val finishes = mutableListOf<String>()

    var createFailure: Throwable? = null

    fun put(session: StrengthSessionRecord) {
        rows.value += session.id to session
    }

    fun row(id: String): StrengthSessionRecord = rows.value.getValue(id)

    fun rowOrNull(id: String): StrengthSessionRecord? = rows.value[id]

    fun all(): List<StrengthSessionRecord> = rows.value.values.toList()

    override suspend fun create(session: StrengthSessionRecord) {
        createFailure?.let { throw it }
        check(session.id !in rows.value) { "la sesión ${session.id} ya estaba" }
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

    /**
     * Una escritura puntual en la fila de [id], como las del directo (`StrengthLiveStore`): sobre una fila que no está
     * no hace nada, como el `UPDATE` que la hace en Room.
     */
    fun update(
        id: String,
        transform: (StrengthSessionRecord) -> StrengthSessionRecord,
    ) {
        rows.value[id]?.let { rows.value += id to transform(it) }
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

    /** Cada `delete` que se pidió, por su nombre y en orden. */
    val deletes = mutableListOf<String>()

    /** Los ficheros que el sistema no deja borrar: su `delete` da false y no toca nada. */
    var undeletable: Set<String> = emptySet()

    /**
     * Como `FileRecordingFiles`: solo nombres de grabación, `<id>.lfz` —cualquier otro, false sin tocar nada—, y un
     * fichero que ya no estaba cuenta como borrado.
     */
    override suspend fun delete(fileName: String): Boolean {
        deletes += fileName
        val deleted = RECORDING_NAME.matches(fileName) && fileName !in undeletable
        if (deleted) contents.remove(fileName)
        return deleted
    }

    private companion object {
        val RECORDING_NAME = Regex("""[A-Za-z0-9_-]+\.lfz""")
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
 *
 * **Lo que manda el PC** ([events]) se porta como en `OkHttpLiveChannel`: lo que el test le hace mandar ([pcSends]) se
 * guarda aunque nadie lo lea todavía; el `ack` final de [stop] entra también ahí, detrás de lo anterior y antes de
 * volver; y el flujo se acaba cuando el canal acaba —se cierre, falle o se cancele—, con lo que tuviera dentro ya
 * entregado.
 */
class FakeLiveChannel(
    initial: LiveState = LiveState.Open,
) : LiveChannel {
    override val state = MutableStateFlow(initial)

    override val acks: Flow<LiveAck> = MutableSharedFlow()

    private val inbox = Channel<PcEvent>(Channel.UNLIMITED)

    override val events: Flow<PcEvent> = flow {
        coroutineScope {
            val closer = launch {
                state.first { it is LiveState.Closed || it is LiveState.Failed }
                if (eventsEndWithConnection) inbox.close()
            }
            try {
                for (event in inbox) emit(event)
            } finally {
                closer.cancel()
            }
        }
    }

    /**
     * Lo que el PC manda al recibir `stop`, antes del `ack` final (contrato de la capa D, §1): lo que tenía a medio
     * analizar y su `progress` final.
     */
    var beforeFinalAck: (FakeLiveChannel) -> Unit = {}

    /** false: un canal roto, que devuelve el `ack` final en [stop] y lo pierde en [events]. */
    var finalAckInEvents = true

    /**
     * false: una conexión que tarda en vaciarse, cuyo flujo no se acaba cuando ella acaba —ni al cancelarla—, sino
     * cuando lo diga [endEvents]; mientras, lo que el test le hace mandar sigue entrando.
     */
    var eventsEndWithConnection = true

    /** El flujo de [events] se acaba, con lo que tenga dentro ya entregado. */
    fun endEvents() {
        inbox.close()
    }

    /** Lo que el PC manda por esta conexión, en este orden y detrás de lo anterior. */
    fun pcSends(vararg sent: PcEvent) {
        sent.forEach { event -> check(inbox.trySend(event).isSuccess) { "la conexión ya se acabó: $event" } }
    }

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
        beforeFinalAck(this)
        val ack = finalAck(this)
        // Como en OkHttp: el ack final entra en events detrás de todo lo anterior, y si la conexión ya se acabó no hay.
        val lost = ack?.final == true && finalAckInEvents && inbox.trySend(PcEvent.FinalAck(ack)).isFailure
        return ack.takeUnless { lost }
    }

    override fun cancel() {
        cancelled = true
        if (state.value == LiveState.Open || state.value == LiveState.Connecting) {
            state.value = LiveState.Failed("cancelado", storageFull = false)
        }
        if (eventsEndWithConnection) inbox.close()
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
    var helloAnswer: PcHello = REAL_PC_HELLO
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

    /** Cada `POST …/clips`: de qué sesión, y qué pidió. */
    val clipRequests = mutableListOf<Pair<String, List<ClipRequest>>>()

    /**
     * Lo que contestan los próximos `POST …/clips`, en orden; vacía, corta todo lo pedido ([cutAll]), como un PC que
     * tiene la grabación entera.
     */
    val clipsScript = ArrayDeque<ClipsResult>()

    /** Lo que pasa mientras el PC corta, antes de contestar: para ver qué hace la tableta si entretanto se graba. */
    var whileCutting: suspend () -> Unit = {}

    /** Cada `DELETE …/recording`, por su sesión. */
    val recordingDeletes = mutableListOf<String>()

    /** Lo que contesta `DELETE …/recording`: true, el PC confirma que ya no la tiene. */
    var deletesRecording = true

    /** Cada `GET …/clips/{name}`: la sesión, el nombre y el SHA-256 con que se comprueba. */
    val clipDownloads = mutableListOf<Triple<String, String, String>>()

    /** Lo que da el próximo `GET …/clips/{name}`. */
    var downloadAnswer: ClipDownload = ClipDownload.NotOnPc

    override suspend fun cutClips(
        pairing: PcPairing,
        sessionId: String,
        requests: List<ClipRequest>,
    ): ClipsResult {
        clipRequests += sessionId to requests
        whileCutting()
        return clipsScript.removeFirstOrNull() ?: cutAll(requests)
    }

    override suspend fun downloadClip(
        pairing: PcPairing,
        sessionId: String,
        name: String,
        sha256: String,
    ): ClipDownload {
        clipDownloads += Triple(sessionId, name, sha256)
        return downloadAnswer
    }

    override suspend fun deleteRecording(
        pairing: PcPairing,
        sessionId: String,
    ): Boolean {
        recordingDeletes += sessionId
        return deletesRecording
    }

    /** Lo que contesta `GET …/analysis` de cada sesión (capa C); sin nada, un PC que no la tiene subida. */
    val analyses = mutableMapOf<String, FilePassResult>()

    /** Cada `GET …/analysis`, por su sesión. */
    val analysisRequests = mutableListOf<String>()

    override suspend fun analysis(
        pairing: PcPairing,
        sessionId: String,
    ): FilePassResult {
        analysisRequests += sessionId
        return analyses[sessionId] ?: FilePassResult.NoRecording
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
    val rig: BarRig,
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
        rig: BarRig,
        listener: RecordListener,
    ): ByteArray {
        begins += BeginCall(sessionId, fileName, startedAt, rig, listener)
        beginGate?.await()
        beginFailure?.let { throw it }
        val header = Lfz1.encodeHeader(headerFor(sessionId, startedAt, rig))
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
 * `strength.db` vista por la sesión en vivo, en memoria, con lo que hace la de Room (`RoomStrengthLiveStore` sobre
 * `StrengthDao`): [closeSet] entera o nada —la sesión tiene que existir, el id y el puesto de la serie no pueden estar
 * ya, y sus reps y sus dudas tienen que ser suyas—; una duda con un id que ya está hace fallar la inserción; el
 * analizador, solo si la sesión no tiene ninguno; una respuesta ([updateSet]) escribe solo lo que puede cambiar, y el
 * clip, los instantes y lo demás se quedan como estaban (L1-1); y lo de la sesión —el analizador, «poco fiable» y el
 * registro—, escrito en su fila de [sessions], que en la app es la misma tabla.
 */
@Suppress("TooManyFunctions") // implementa StrengthLiveStore entero, y lo que el test mira de él
class FakeStrengthLiveStore(
    private val sessions: FakeStrengthSessions,
) : StrengthLiveStore {
    private val sets = LinkedHashMap<String, StrengthSetRecord>()
    private val reps = HashMap<String, List<StrengthRepRecord>>()
    private val doubts = LinkedHashMap<String, StrengthDoubtRecord>()
    private val version = MutableStateFlow(0L)

    /**
     * Sube **después** de cada cambio de las series, las reps o las dudas: lo que hace volver a emitir al registro de
     * las sesiones ([FakeStrengthHistory]), como Room al cambiar una tabla.
     */
    val changes: StateFlow<Long> = version.asStateFlow()

    /** Cada escritura, por el nombre de su método y en orden: para ver qué se escribió y cuántas veces. */
    val writes = mutableListOf<String>()

    /** Las escrituras que fallan, por el nombre de su método, con un `IOException` y sin escribir nada. */
    var failing: Set<String> = emptySet()

    fun set(id: String): StrengthSetRecord = sets.getValue(id)

    fun setsOfSession(sessionId: String): List<StrengthSetRecord> =
        sets.values.filter { it.sessionId == sessionId }.sortedBy { it.orderIndex }

    fun repsOfSet(setId: String): List<StrengthRepRecord> = reps[setId].orEmpty()

    fun doubt(id: String): StrengthDoubtRecord = doubts.getValue(id)

    /** Las dudas de [sessionId], en el orden en que se escribieron. */
    fun doubtsOfSession(sessionId: String): List<StrengthDoubtRecord> =
        doubts.values.filter { it.sessionId == sessionId }

    /** Lo que dejó escrito un proceso que ya no está: una serie con sus reps, sin pasar por [closeSet]. */
    fun seedSet(
        set: StrengthSetRecord,
        setReps: List<StrengthRepRecord> = emptyList(),
    ) {
        sets[set.id] = set
        reps[set.id] = setReps
        changed()
    }

    fun seedDoubt(doubt: StrengthDoubtRecord) {
        doubts[doubt.id] = doubt
        changed()
    }

    /**
     * Las series de [sessionId], con sus reps, sustituidas por [replacement]: lo que hace la pasada del fichero
     * (`StrengthDao.replaceSets`). Las dudas no se tocan: cuelgan de la sesión (G771).
     */
    fun replaceSetsOf(
        sessionId: String,
        replacement: List<StrengthSetRecord>,
    ) {
        val gone = sets.values.filter { it.sessionId == sessionId }.map { it.id }
        gone.forEach { id ->
            sets.remove(id)
            reps.remove(id)
        }
        replacement.forEach { sets[it.id] = it }
        changed()
    }

    /** Una serie que ya está, cambiada por fuera de la sesión en vivo: el clip que guarda `StrengthHistory.setClip`. */
    fun patchSet(
        id: String,
        transform: (StrengthSetRecord) -> StrengthSetRecord,
    ) {
        sets[id]?.let { sets[id] = transform(it) }
        changed()
    }

    override suspend fun closeSet(
        set: StrengthSetRecord,
        reps: List<StrengthRepRecord>,
        doubts: List<StrengthDoubtRecord>,
        analyzerId: String,
        analyzerThresholdsHash: String,
    ) {
        write("closeSet")
        checkNotNull(sessions.session(set.sessionId)) { "la serie ${set.id} es de una sesión que no está" }
        check(set.id !in sets) { "la serie ${set.id} ya estaba" }
        check(sets.values.none { it.sessionId == set.sessionId && it.orderIndex == set.orderIndex }) {
            "el puesto ${set.orderIndex} de ${set.sessionId} ya estaba"
        }
        require(reps.all { it.setId == set.id }) { "las reps de ${set.id} tienen que ser suyas" }
        require(
            doubts.all { it.sessionId == set.sessionId && it.setId == set.id && it.setStartMicros == set.startMicros },
        ) { "las dudas de ${set.id} tienen que ser suyas" }
        check(doubts.none { it.id in this.doubts }) { "una duda de ${set.id} ya estaba" }
        sets[set.id] = set
        this.reps[set.id] = reps
        doubts.forEach { this.doubts[it.id] = it }
        changed()
        sessions.update(set.sessionId) { session ->
            if (session.analyzerId == null) {
                session.copy(analyzerId = analyzerId, analyzerThresholdsHash = analyzerThresholdsHash)
            } else {
                session
            }
        }
    }

    override suspend fun setAnalyzerIfNone(
        sessionId: String,
        analyzerId: String,
        analyzerThresholdsHash: String,
    ) {
        write("setAnalyzerIfNone")
        sessions.update(sessionId) { session ->
            if (session.analyzerId == null) {
                session.copy(analyzerId = analyzerId, analyzerThresholdsHash = analyzerThresholdsHash)
            } else {
                session
            }
        }
    }

    /**
     * Como `StrengthDao.answerSet`: de [set], solo las nueve columnas que puede cambiar una respuesta, sobre la serie
     * que hay; el clip, los instantes, lo detectado de las reps y las confianzas, como estaban.
     */
    override suspend fun updateSet(set: StrengthSetRecord) {
        write("updateSet")
        sets[set.id]?.let { stored -> sets[set.id] = stored.answeredAs(set) }
        changed()
    }

    /** Como `StrengthDao.answerSets`: [updateSet] de cada una, **una sola escritura** (capa C2a). */
    override suspend fun updateSets(sets: List<StrengthSetRecord>) {
        write("updateSets")
        sets.forEach { set -> this.sets[set.id]?.let { stored -> this.sets[set.id] = stored.answeredAs(set) } }
        changed()
    }

    override suspend fun insertDoubt(doubt: StrengthDoubtRecord) {
        write("insertDoubt")
        check(doubt.id !in doubts) { "la duda ${doubt.id} ya estaba" }
        doubts[doubt.id] = doubt
        changed()
    }

    override suspend fun updateDoubt(doubt: StrengthDoubtRecord) {
        write("updateDoubt")
        if (doubt.id in doubts) doubts[doubt.id] = doubt
        changed()
    }

    override suspend fun setsOf(sessionId: String): List<StrengthSetRecord> = setsOfSession(sessionId)

    override suspend fun repsOf(setId: String): List<StrengthRepRecord> = repsOfSet(setId)

    override suspend fun pendingDoubts(sessionId: String): List<StrengthDoubtRecord> = doubtsOfSession(sessionId)
        .filter { it.outcome == DoubtOutcome.PENDING }
        .sortedWith(compareBy({ it.setStartMicros }, { it.id }))

    override suspend fun doubtsOf(sessionId: String): List<StrengthDoubtRecord> = doubtsOfSession(sessionId)

    override suspend fun closePendingDoubts(sessionId: String): Int {
        write("closePendingDoubts")
        val pending = doubtsOfSession(sessionId).filter { it.outcome == DoubtOutcome.PENDING }
        pending.forEach { doubts[it.id] = it.copy(outcome = DoubtOutcome.UNANSWERED, answeredAt = null) }
        changed()
        return pending.size
    }

    override suspend fun sessionsWithPendingDoubts(): List<String> = doubts.values
        .filter { it.outcome == DoubtOutcome.PENDING }
        .map { it.sessionId }
        .distinct()
        .sortedWith(compareBy({ sessions.rowOrNull(it)?.startedAt }, { it }))

    override suspend fun setUnreliable(sessionId: String) {
        write("setUnreliable")
        sessions.update(sessionId) { it.copy(unreliable = true) }
    }

    override suspend fun markDefinitive(
        sessionId: String,
        at: Instant,
        analyzerId: String,
        analyzerThresholdsHash: String,
    ) {
        write("markDefinitive")
        sessions.update(sessionId) { session ->
            session.copy(
                registryState = StrengthRegistryState.DEFINITIVE,
                definitiveAt = at,
                analyzerId = session.analyzerId ?: analyzerId,
                analyzerThresholdsHash = session.analyzerThresholdsHash ?: analyzerThresholdsHash,
            )
        }
    }

    /**
     * Como `StrengthDao.applyFilePass`, entera o nada: las dudas nuevas tienen que ser de las series nuevas, con su
     * inicio; las series y sus reps se sustituyen; las pendientes de [FilePassWrite.supersededDoubtIds] que siguen
     * pendientes, a `MOOT`; el analizador, este aunque hubiera otro; «poco fiable» sin quitarlo; y el registro.
     */
    override suspend fun applyFilePass(pass: FilePassWrite) {
        write("applyFilePass")
        val starts = pass.sets.associate { it.id to it.startMicros }
        require(
            pass.newDoubts.all { it.sessionId == pass.sessionId && it.setId?.let(starts::get) == it.setStartMicros },
        )
        require(pass.reps.all { it.setId in starts })
        check(pass.newDoubts.none { it.id in doubts }) { "una duda nueva ya estaba" }
        sets.values.filter { it.sessionId == pass.sessionId }.map { it.id }.forEach { id ->
            sets.remove(id)
            reps.remove(id)
        }
        pass.sets.forEach { set ->
            sets[set.id] = set
            reps[set.id] = pass.reps.filter { it.setId == set.id }.sortedBy { it.repIndex }
        }
        pass.supersededDoubtIds.mapNotNull { doubts[it] }
            .filter { it.sessionId == pass.sessionId && it.outcome == DoubtOutcome.PENDING }
            .forEach { doubts[it.id] = it.copy(outcome = DoubtOutcome.MOOT, answeredAt = null) }
        pass.newDoubts.forEach { doubts[it.id] = it }
        changed()
        sessions.update(pass.sessionId) { session ->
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

    private fun write(name: String) {
        if (name in failing) throw IOException("la base no se deja: $name")
        writes += name
    }

    private fun changed() {
        version.value++
    }
}

/**
 * Esta serie con las nueve columnas que una respuesta puede cambiar tomadas de [answer] (`StrengthDao.answerSet`,
 * L1-1): el ejercicio, las reps y la carga con sus orígenes, y lo leído de la carga. Lo demás —el clip, los instantes,
 * lo detectado de las reps y las confianzas—, el de esta.
 */
private fun StrengthSetRecord.answeredAs(answer: StrengthSetRecord): StrengthSetRecord = copy(
    exercise = answer.exercise,
    exerciseOrigin = answer.exerciseOrigin,
    repCount = answer.repCount,
    repCountOrigin = answer.repCountOrigin,
    loadKg = answer.loadKg,
    loadOrigin = answer.loadOrigin,
    detectedLoadKg = answer.detectedLoadKg,
    loadConfidence = answer.loadConfidence,
    discsRead = answer.discsRead,
)

/**
 * Los pesos corporales apuntados, con los dos puertos que en la app implementa una sola clase (`RoomBodyWeights`): la
 * lectura de la sesión en vivo ([BodyWeightSource]) y la del registro y el panel, que además apunta ([BodyWeightLog]).
 * [failure], si no es null, es lo que lanza leerlos con [entries]; [recordFailure], lo que lanza apuntar uno.
 */
class FakeBodyWeights(
    weights: List<BodyWeightRecord> = emptyList(),
) : BodyWeightSource,
    BodyWeightLog {
    private val state = MutableStateFlow(weights)

    /** Los apuntados, en el orden en que se apuntaron. */
    var weights: List<BodyWeightRecord>
        get() = state.value
        set(value) {
            state.value = value
        }

    var failure: Throwable? = null
    var recordFailure: Throwable? = null
    var reads = 0
        private set

    override suspend fun entries(): List<BodyWeightRecord> {
        reads++
        failure?.let { throw it }
        return weights
    }

    override fun observe(): Flow<List<BodyWeightRecord>> = state.map { all -> all.sortedByDescending { it.recordedAt } }

    /** Una fila nueva, como el `INSERT` de Room: un id que ya está hace fallar la inserción. */
    override suspend fun record(entry: BodyWeightRecord) {
        recordFailure?.let { throw it }
        check(state.value.none { it.id == entry.id }) { "el peso ${entry.id} ya estaba" }
        state.value += entry
    }
}

/**
 * Una tableta de mentira para los casos de uso de la grabación, con todo cableado como en la app. El PC, de fábrica,
 * está emparejado en la red local; los canales del directo se le dan con [liveChannel]. Las series y las dudas sacan
 * sus ids de una cuenta aparte de la de las sesiones (`id1`, `id2`…), para que las sesiones sigan siendo `s1`, `s2`…
 */
class StrengthWorld(
    pairing: PcPairing? = LAN_PAIRING,
    /** Los ajustes con los que empiezan sus sesiones; de fábrica, los de ahora (`C1_PREFERENCES`, los de antes). */
    preferences: StrengthPreferences = StrengthPreferences(),
) {
    val sessions = FakeStrengthSessions()
    val files = FakeFiles()
    val pairings = FakePairings(pairing)
    val link = FakePcLink()
    val camera = FakeCamera(files)
    val monotonic = FakeMonotonic()
    val timer = TestTimer()
    val clock = MutableClock(T0)
    val settings = FakeStrengthSettings(preferences)
    val liveStore = FakeStrengthLiveStore(sessions)
    val bodyWeights = FakeBodyWeights()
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
        ids = CountingIds("id"),
    )
    val start = StartStrengthSession(settings, files, recorder, clock, CountingIds("s"))
    val stop = StopStrengthSession(recorder, clock)
    val answer = AnswerStrengthDoubt(recorder)
    val closeInterrupted = CloseInterruptedStrengthSessions(recorder, files, clock)

    /** Lo que queda de las sesiones (capa E), sobre las mismas filas que escriben la grabación y la sesión en vivo. */
    val history = FakeStrengthHistory(sessions, liveStore)
    val tidy = TidyDefinitiveSessions(history, files, pairings, recorder, clock)
    val filePass = ApplyFilePass(history, pairings, recorder)

    /** El canal que dará el próximo `openLive`. */
    fun liveChannel(state: LiveState = LiveState.Open): FakeLiveChannel = FakeLiveChannel(state).also {
        link.liveChannels += it
    }
}
