package app.lectio.domain.strength

import app.lectio.core.model.CaptureFormat
import app.lectio.core.model.DiscSpec
import app.lectio.core.model.Lfz1Header
import app.lectio.core.model.RemoteEndpoint
import app.lectio.core.model.StrengthConfigSnapshot
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthUploadState
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/*
 * Los puertos de la capa B de la fuerza (fase 12, G808; contrato de la capa B, §8.1): grabar con la cámara frontal,
 * guardar la grabación en `LFZ1`, emparejar con el PC, transmitirle la sesión en directo y subírsela entera. Los
 * implementan `:data:strength` (la cámara, los ficheros, el emparejamiento, la base y el estado del dispositivo) y
 * `:data:strength-remote` (el enlace con el PC). **Las decisiones son de `:domain`**: qué es un hueco del directo,
 * cuándo hace falta subir y cuándo se para una sesión; los adaptadores hacen lo que se les pide y dicen qué pasó.
 *
 * En la capa B el PC **solo recibía y guardaba**. Lo que cuenta en vivo desde la capa D —las reps, las lecturas de los
 * discos y hasta dónde ha analizado— está en `LivePorts.kt`.
 */

/**
 * El reloj monótono, en nanosegundos; en la app, `System.nanoTime` (regla 4: nunca la hora de pared). Con él se
 * cuenta el tiempo grabado que enseña la pantalla, desde el primer fotograma (G776).
 */
fun interface MonotonicClock {
    fun nanoTime(): Long
}

/**
 * Esperar un plazo que no es de la presentación —reintentar el directo cada 10 s, darle un tope a su apertura, mirar
 * la batería—, en tiempo de corrutina (G808). Es un puerto para que `:domain` no escriba ningún `delay` (regla 4, por
 * analogía) y los tests corran los plazos en el tiempo virtual de `kotlinx.coroutines.test`; en la app es `delay`.
 * Tiene que ser cancelable: cancelar a quien espera corta la espera.
 */
fun interface StrengthTimer {
    suspend fun await(millis: Long)
}

/** El estado del dispositivo que decide si se graba y cuándo se para (§4.1). */
interface DeviceStatus {
    /** De 0 a 100; null si el sistema no lo dice. */
    fun batteryPercent(): Int?

    fun isCharging(): Boolean

    /** El espacio libre donde van las grabaciones (`noBackupFilesDir/strength/`, G782), en bytes. */
    fun freeBytesForRecordings(): Long
}

/**
 * `strength.db` vista por la capa B (docs/03 §7). **Escrituras puntuales y nunca la fila entera** desde dos sitios
 * (§4.6): la grabación y la subida corren a la vez sobre la misma sesión, y escribir la fila entera desde una pisaría
 * lo que acaba de escribir la otra.
 */
interface StrengthSessionRepository {
    suspend fun create(session: StrengthSessionRecord)

    suspend fun session(id: String): StrengthSessionRecord?

    /** Las sesiones sin cerrar (`endedAt` nulo): la que se graba ahora y las que interrumpió la muerte del proceso. */
    suspend fun openSessions(): List<StrengthSessionRecord>

    /**
     * Las sesiones **cerradas** con la subida `PENDING`, de la más antigua a la más reciente, todas: las que
     * [CloseInterruptedStrengthSessions] mira por si su grabación ya no está en la tableta (L5-3).
     */
    suspend fun closedPendingUploads(): List<StrengthSessionRecord>

    /**
     * Las sesiones **cerradas**, con la subida `DONE` y el registro `PROVISIONAL`, de la más antigua a la más reciente:
     * las que esperan la pasada del fichero (capa C, `ApplyFilePass`). Las del modo de prueba también salen: quitarlas
     * es de `:domain`, que es quien sabe qué analizador es el de prueba.
     */
    suspend fun awaitingFilePass(): List<StrengthSessionRecord>

    /** Las [limit] más recientes por `startedAt`, de la más nueva a la más vieja. */
    fun observeRecent(limit: Int): Flow<List<StrengthSessionRecord>>

    suspend fun setLiveGapCount(
        id: String,
        count: Int,
    )

    suspend fun finish(
        id: String,
        endedAt: Instant,
        endReason: StrengthEndReason,
        recordedDurationMicros: Long?,
        uploadState: StrengthUploadState,
    )

    suspend fun setUpload(
        id: String,
        state: StrengthUploadState,
        attempts: Int,
        lastError: String?,
        lastAttemptAt: Instant?,
    )
}

/**
 * Lo que se le **pide** al vídeo, de los ajustes (`StrengthPreferences`): sus dos lados, sin orientación, sus
 * fotogramas por segundo y su tasa. Lo que la cámara da de verdad vuelve en un `CaptureFormat` (G778).
 */
data class VideoRequest(
    val longSidePx: Int,
    val shortSidePx: Int,
    val fps: Int,
    val bitrateBps: Int,
)

/**
 * Lo que el códec saca, ya en `LFZ1`: los bytes exactos del registro, para el fichero y para el WebSocket (G798).
 * La cámara lo llama desde su hilo de vaciado **después** de escribir el registro en el fichero, nunca antes, y
 * **no puede bloquear**: quien lo implementa no espera a la red ([LiveRecording]).
 */
fun interface RecordListener {
    fun onRecord(
        bytes: ByteArray,
        isKeyFrame: Boolean,
        ptsMicros: Long,
    )
}

/**
 * Cómo acabó de escribirse una grabación (§4.1): [recordedDurationMicros] es el `ptsMicros` del último fotograma
 * escrito —null sin ninguno—; [records], los registros escritos (configuración y fotogramas, sin la cabecera); [bytes],
 * todo lo escrito, cabecera incluida; y [sha256], el de todo el fichero, en 64 dígitos hexadecimales. Son las mismas
 * cuentas que el `ack` del PC, para que el final de las dos se pueda comparar (G803).
 */
data class RecordingOutcome(
    val recordedDurationMicros: Long?,
    val records: Long,
    val bytes: Long,
    val sha256: String,
)

/**
 * Lo que hace que una grabación no pueda seguir (§4.1): un error **fatal** de la cámara ([Camera]) o un fallo al
 * escribir el fichero ([Storage]). Uno recuperable de la cámara no llega aquí: se apunta y la grabación sigue.
 */
sealed interface CaptureFailure {
    data object Camera : CaptureFailure

    data object Storage : CaptureFailure
}

/** El motivo de cierre que corresponde a cada fallo de la captura (§4.1). */
val CaptureFailure.endReason: StrengthEndReason
    get() = when (this) {
        CaptureFailure.Camera -> StrengthEndReason.INTERRUPTED_CAMERA
        CaptureFailure.Storage -> StrengthEndReason.INTERRUPTED_STORAGE
    }

/** No hay cámara frontal que enlazar, o la cámara no dio su formato (§4.1). */
class CameraUnavailableException(
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

/**
 * La cámara frontal y su códec (§4.1). Vive en el proceso, no en una pantalla (`StrengthCameraController`), y graba
 * **primero al fichero**: lo que pasa con la red no la retrasa nunca.
 */
interface StrengthCamera {
    /**
     * Enlaza, espera el formato real y configura el códec; no escribe nada. Lanza [CameraUnavailableException].
     * Se puede volver a llamar si [begin] no llegó a empezar.
     */
    suspend fun prepare(request: VideoRequest): CaptureFormat

    /**
     * La cabecera `LFZ1` ya escrita (sus bytes) y empieza a escribir desde el próximo fotograma clave. [startedAt] va
     * a la cabecera tal cual (`Lfz1Header.startedAt`), y [rig], la barra y los discos congelados de la sesión, también
     * (capa C, contrato de la capa C1 §1). [listener] recibe cada registro, empezando por el de configuración; puede
     * recibir alguno **antes** de que esto vuelva, y quien escucha lo tiene que aguantar. Lanza `java.io.IOException`
     * si no puede escribir el fichero y [CameraUnavailableException] si la cámara falla.
     */
    suspend fun begin(
        sessionId: String,
        fileName: String,
        startedAt: Instant,
        rig: BarRig,
        listener: RecordListener,
    ): ByteArray

    /** Pide un fotograma clave cuanto antes: tras reconectar el directo, que solo puede seguir desde uno (§3.1). */
    fun requestKeyFrame()

    /**
     * Los fallos que paran la grabación, en cuanto ocurren. Caliente: quien llegue tarde no ve los de antes, así que
     * [LiveRecording] se suscribe antes de [begin].
     */
    val failures: Flow<CaptureFailure>

    /** Para en orden, vacía el códec hasta el final y cierra el fichero (§4.1). */
    suspend fun stop(): RecordingOutcome

    /** Suelta la cámara sin grabar (salir de la sección con el encuadre abierto). */
    suspend fun release()

    /**
     * Desiste de una captura preparada con [prepare] que no llegó a [begin] —la fila de la sesión no se pudo
     * escribir—: suelta el códec y vuelve al encuadre si la pantalla lo quiere. Sin una captura preparada y sin
     * empezar, no hace nada. Nunca lanza: corre en el camino de un fallo.
     */
    suspend fun abandonPrepared()
}

/**
 * La barra y los discos que congeló una sesión, tal como van a la cabecera de su grabación (capa C, contrato de la capa
 * C1 §1): con ellos el PC sabe qué discos puede haber en la barra. Salen del congelado ([of]) y no de los ajustes de
 * ahora, que pueden haber cambiado.
 */
data class BarRig(
    val barWeightKg: Double,
    val discs: List<DiscSpec>,
) {
    companion object {
        fun of(config: StrengthConfigSnapshot): BarRig = BarRig(config.barWeightKg, config.discs)
    }
}

/**
 * Lo que dice un fichero `LFZ1` sin cargar sus fotogramas (`Lfz1.scan`): su cabecera —null si no es válida—, cuántos
 * fotogramas tiene enteros, el `ptsMicros` del último y cuántos bytes del final no se pudieron leer (G798).
 */
data class LfzScan(
    val header: Lfz1Header?,
    val frames: Long,
    val lastPtsMicros: Long?,
    val tailBytesIgnored: Long,
)

/** Las grabaciones de la tableta, en `noBackupFilesDir/strength/` (G782). */
interface RecordingFiles {
    /** `"<id>.lfz"`. */
    fun fileNameFor(sessionId: String): String

    /** null si no está. */
    fun sizeOf(fileName: String): Long?

    /**
     * null si no está. Un fichero dañado no lanza: se lee hasta el primer registro malo, y una cabecera inválida da
     * un [LfzScan] con `header` nulo (`Lfz1.scan`).
     */
    suspend fun scan(fileName: String): LfzScan?

    /** El SHA-256 del fichero entero, leyéndolo fuera del hilo principal; null si no está. */
    suspend fun sha256(fileName: String): String?

    /** Lee [length] bytes desde [offset]; para subir. */
    suspend fun read(
        fileName: String,
        offset: Long,
        length: Int,
    ): ByteArray

    /**
     * Borra la grabación [fileName] de la tableta (capa E, G824): solo la de una sesión definitiva cuyas series tienen
     * ya todos sus clips en el PC (`TidyDefinitiveSessions`). true si ya no está —también si no estaba: una sesión
     * restaurada en otra tableta no la tiene—; false si no se pudo. **Solo nombres de grabación** (los de
     * [fileNameFor], `<id>.lfz`): cualquier otro se rechaza con false sin tocar nada, porque en la misma carpeta vive
     * el emparejamiento.
     */
    suspend fun delete(fileName: String): Boolean
}

/** El PC emparejado: su dirección y su token (§4.5). */
data class PcPairing(
    val endpoint: RemoteEndpoint,
    val token: String,
) {
    /** El token es una credencial: no sale en ningún registro ni en ningún mensaje de fallo. */
    override fun toString(): String = "PcPairing(endpoint=${endpoint.baseUrl}, token=…)"
}

/**
 * Dónde se guarda el emparejamiento: `noBackupFilesDir/strength/pc.bin`, con el token cifrado (§4.5, G805). Un
 * fichero que no se descifra —tras restaurar en otra tableta, por ejemplo— es «sin emparejar»: [read] da null.
 */
interface PcPairingStore {
    suspend fun read(): PcPairing?

    suspend fun save(pairing: PcPairing)

    suspend fun clear()
}

/** Lo que contesta `GET /v1/hello` (`pc/fuerza/protocol.md` §2.2). */
sealed interface PcHello {
    /**
     * El servicio de Lectio: su versión del protocolo, la suya, y si el token que se mandó vale.
     *
     * @property replay es el modo de prueba (`serve --replay`, G814): lo que cuenta sale de un guion y no mide nada.
     *   El de verdad no lo dice, o dice `false` (L4-2); un campo nuevo no cambia `protocol` (`protocol.md` §2.2). Con
     *   él se graba con directo, que es para lo que existe, pero no se le sube ni se le ordena nada.
     */
    data class Lectio(
        val protocol: Int,
        val version: String,
        val authorized: Boolean,
        val replay: Boolean = false,
    ) : PcHello

    /** Contesta, pero no es el servicio de Lectio: Ollama en el 11434, por ejemplo. */
    data object NotLectio : PcHello

    data object Unreachable : PcHello

    /** La dirección no es `http` de la red local ([RemoteEndpoint.isLanHttp]): no se ha abierto nada. */
    data object NotLocal : PcHello

    /**
     * Es el servicio de Lectio y no admite la red de la tableta: `403 {"error": "forbidden"}` (`protocol.md` §2.1). Se
     * arregla en el PC, añadiéndola con `LECTIO_FUERZA_ALLOW`. No es [NotLocal], que lo decide la tableta mirando la
     * dirección de destino sin abrir nada (L4-3).
     */
    data object NetworkRejected : PcHello
}

/**
 * El estado de un canal del directo. Uno que nace en [Connecting] **siempre acaba saliendo de él** —a [Open], o a
 * [Closed] o [Failed] por los plazos del transporte—, y [Closed] y [Failed] son finales.
 */
sealed interface LiveState {
    data object Connecting : LiveState

    data object Open : LiveState

    data class Closed(
        val code: Int,
        val reason: String,
    ) : LiveState

    /** [storageFull]: el PC dijo `storage` (`protocol.md` §3.4), y entonces no se reintenta (§3.1). */
    data class Failed(
        val cause: String,
        val storageFull: Boolean,
    ) : LiveState
}

/** Un `ack` del PC (`protocol.md` §3.4). El periódico no trae [sha256] ni [final]: null y false. */
data class LiveAck(
    val records: Long,
    val bytes: Long,
    val lastPtsMicros: Long?,
    val sha256: String?,
    val final: Boolean,
)

/**
 * Una conexión del directo de una sesión (§3.1, §4.2). **No decide nada**: manda lo que le dan si OkHttp lo acepta,
 * dice cuánto tiene sin enviar y su estado. Quién decide los huecos es [LiveRecording].
 */
interface LiveChannel {
    val state: StateFlow<LiveState>

    val acks: Flow<LiveAck>

    /**
     * Lo que el PC manda por esta conexión (capa D, G816), **en orden y sin perder nada** aunque nadie lo lea todavía:
     * se guarda desde que se abre, y el `ack` final va también aquí, como [PcEvent.FinalAck], detrás de todo lo
     * anterior. **Un solo lector**, que es la sesión que adopta la conexión. Se acaba cuando se acaba la conexión, con
     * lo que quedara dentro ya entregado.
     */
    val events: Flow<PcEvent>

    /** Lo que tiene en cola sin enviar, en bytes. */
    fun queuedBytes(): Long

    /** Un mensaje binario; false si no se aceptó (cerrado, o OkHttp lo rechazó). */
    fun send(bytes: ByteArray): Boolean

    /** `{"type": "gap", "afterPtsMicros": P}`; no hace nada si el canal ya no está abierto. */
    fun sendGap(afterPtsMicros: Long)

    /** Manda `stop` y espera el `ack` final hasta [timeoutMillis]; null si no llegó. */
    suspend fun stop(
        recordedDurationMicros: Long?,
        records: Long,
        bytes: Long,
        timeoutMillis: Long,
    ): LiveAck?

    /** Cierra en el acto, sin esperar a lo que quede en cola. */
    fun cancel()
}

/** Lo que contesta un `PUT …/upload?offset=N` (`protocol.md` §2.3). */
sealed interface UploadResult {
    /** 200: el PC tiene ahora [bytes]. */
    data class Received(val bytes: Long) : UploadResult

    /** 409: el `offset` no era lo que tiene el PC, que tiene [received]. */
    data class Conflict(val received: Long) : UploadResult

    /** Cualquier otra cosa: la red, un 5xx. [reason] es para el registro, nunca para la pantalla ni la base. */
    data class Failed(val reason: String) : UploadResult
}

/** Lo que contesta `POST …/upload/complete` (`protocol.md` §2.3). */
sealed interface CompleteResult {
    /** 200: el tamaño y el SHA-256 cuadran. */
    data object Ok : CompleteResult

    /** 422: no cuadran, y el PC ya truncó lo suyo a 0. */
    data object Mismatch : CompleteResult

    data class Failed(val reason: String) : CompleteResult
}

/**
 * El servicio de la fuerza del PC (`pc/fuerza/protocol.md`). Antes de **cada** petición y de cada conexión comprueba
 * que la dirección es `http` de la red local ([RemoteEndpoint.isLanHttp]); los casos de uso ya lo miran antes, y lo
 * vuelve a mirar aquí porque es la regla 7 y no puede depender de quién llama.
 */
interface StrengthPcLink {
    /** `GET /v1/hello`, con el token si lo hay; nunca lanza. */
    suspend fun hello(
        endpoint: RemoteEndpoint,
        token: String?,
    ): PcHello

    /**
     * Abre el WebSocket del directo de [sessionId] y devuelve su canal en [LiveState.Connecting]. No lanza: una
     * dirección que no es `http` de la red local, o un PC que no contesta, dan un canal que acaba en
     * [LiveState.Failed].
     */
    fun openLive(
        pairing: PcPairing,
        sessionId: String,
    ): LiveChannel

    /** `GET …/upload`: cuántos bytes de la grabación tiene el PC; null si no contesta. */
    suspend fun uploadedBytes(
        pairing: PcPairing,
        sessionId: String,
    ): Long?

    suspend fun upload(
        pairing: PcPairing,
        sessionId: String,
        offset: Long,
        bytes: ByteArray,
    ): UploadResult

    suspend fun complete(
        pairing: PcPairing,
        sessionId: String,
        bytes: Long,
        sha256: String,
    ): CompleteResult

    /**
     * `POST …/clips` (capa E, G822): que el PC corte de su copia de la grabación un clip por cada [requests] y diga su
     * nombre y su SHA-256. Puede tardar —lee gigas y escribe MP4—, así que va con su propio plazo largo y sin
     * reintentos.
     */
    suspend fun cutClips(
        pairing: PcPairing,
        sessionId: String,
        requests: List<ClipRequest>,
    ): ClipsResult

    /**
     * `GET …/clips/{name}`: el clip, descargado entero **en flujo a un fichero** de la caché de la tableta y comprobado
     * contra [sha256], el que se guardó al cortarlo. El fichero es de quien lo pide, que lo borra al acabar: los clips
     * no viven en la tableta.
     */
    suspend fun downloadClip(
        pairing: PcPairing,
        sessionId: String,
        name: String,
        sha256: String,
    ): ClipDownload

    /**
     * `DELETE …/recording`: el PC borra su grabación entera de la sesión y deja los clips. true si confirma que ya no
     * la tiene (también si no la tenía); false si no contestó o no pudo.
     */
    suspend fun deleteRecording(
        pairing: PcPairing,
        sessionId: String,
    ): Boolean

    /**
     * `GET …/analysis` (capa C, contrato de la capa C1 §2; `pc/fuerza/protocol.md` §2.5): cómo va la pasada del fichero
     * que el PC hace de la grabación subida de [sessionId] y, si acabó, lo que vio, con **el mismo traductor que el
     * directo** —un evento que no se entiende es [PcEvent.Malformed], como allí—. Nunca lanza por la red. Una dirección
     * que no es `http` de la red local no abre nada y es [FilePassResult.Unreachable].
     */
    suspend fun analysis(
        pairing: PcPairing,
        sessionId: String,
    ): FilePassResult
}

/**
 * Lo que contesta `GET …/analysis` (`pc/fuerza/protocol.md` §2.5): la pasada del fichero de una sesión en el PC. El PC
 * analiza `upload.lfz` con **la misma tubería que el directo**, en segundo plano y de una en una, en cuanto un
 * `complete` cuadra; la tableta solo pregunta cómo va y, acabada, recoge lo que vio (`ApplyFilePass`).
 */
sealed interface FilePassResult {
    /**
     * Acabada: el analizador, y lo que vio **en el orden en que lo mandaría por el directo**, en los tipos de [PcEvent]
     * —`rep`, `load` y `progress`, con el `progress` final el último—, sin el analizador, que va aparte.
     */
    data class Done(
        val analyzer: PcEvent.Analyzer,
        val events: List<PcEvent>,
    ) : FilePassResult

    /** Está en la cola del PC, detrás de otras: la gráfica es una. */
    data object Queued : FilePassResult

    /** Analizándose: lleva hasta [analyzedUpToMicros] del vídeo. */
    data class Running(val analyzedUpToMicros: Long) : FilePassResult

    /** Este PC no analiza: le faltan los modelos o la gráfica. Graba, guarda y corta clips, pero no detecta nada. */
    data object Unavailable : FilePassResult

    /** La pasada no pudo: un fichero que no se decodifica. [reason] es del PC, para el registro y no la pantalla. */
    data class Failed(val reason: String) : FilePassResult

    /** `404 {"error": "no_recording"}`: el PC no tiene la grabación subida entera de esa sesión (sin `upload.ok`). */
    data object NoRecording : FilePassResult

    /** El PC no acepta el token. */
    data object Unauthorized : FilePassResult

    /** El PC no responde, o la dirección no es `http` de la red local. */
    data object Unreachable : FilePassResult

    /** Contestó algo que no es del protocolo: otro estado, un cuerpo que no se entiende o que pasa del tope. */
    data object Malformed : FilePassResult
}

/** Un clip que se le pide al PC: el de la serie [setId], del puesto [orderIndex], con sus instantes del vídeo. */
data class ClipRequest(
    val setId: String,
    val orderIndex: Int,
    val startMicros: Long,
    val endMicros: Long,
)

/** Un clip cortado: su nombre en el PC, su tamaño y su SHA-256, que la tableta guarda en la serie. */
data class CutClip(
    val setId: String,
    val name: String,
    val bytes: Long,
    val sha256: String,
)

/** Lo que contesta `POST …/clips` (`pc/fuerza/protocol.md` §2.4). */
sealed interface ClipsResult {
    /**
     * Cortados los de [clips]; los de [missing] (sus `setId`) no se pudieron cortar enteros de ninguna copia —caen en
     * un hueco, o no hay nada—: la grabación de la tableta es entonces la única de la que podrían salir.
     */
    data class Cut(
        val clips: List<CutClip>,
        val missing: List<String>,
    ) : ClipsResult

    /** `404 {"error": "no_recording"}`, con ese cuerpo exacto: el PC no tiene ninguna grabación de esa sesión. */
    data object NoRecording : ClipsResult

    /** Cualquier otra cosa: la red, un 5xx, un 404 sin ese cuerpo. [reason] es para el registro, nunca para la base. */
    data class Failed(val reason: String) : ClipsResult
}

/** Lo que da [StrengthPcLink.downloadClip]. */
sealed interface ClipDownload {
    /** Descargado y comprobado, en [file]. */
    data class Saved(val file: java.io.File) : ClipDownload

    /** El PC responde y no tiene ese clip. */
    data object NotOnPc : ClipDownload

    /** El PC no acepta el token. */
    data object Unauthorized : ClipDownload

    /** El PC no responde. */
    data object Unreachable : ClipDownload

    /** Llegó, y su SHA-256 no es el guardado (o pasó del tope): no se enseña, y el fichero ya está borrado. */
    data object Corrupt : ClipDownload
}
