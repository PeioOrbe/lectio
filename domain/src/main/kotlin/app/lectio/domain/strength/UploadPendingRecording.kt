package app.lectio.domain.strength

import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthUploadState
import java.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Subir al PC la grabación entera de una sesión `PENDING` (fase 12, contrato de la capa B, §4.4; G804), cuando el
 * directo no le dejó una copia exacta.
 *
 * - **Reanudable**: primero se pregunta cuánto tiene el PC, y se sigue desde ahí en trozos de [CHUNK_BYTES] con su
 *   `offset`. Un `409` dice cuánto tiene de verdad y se sigue desde eso; si vuelve a decir lo mismo, el `409` es
 *   persistente y el intento acaba.
 * - **Al acabar**, `complete` con el tamaño y el SHA-256 **del fichero** (`RecordingFiles.sha256`, que lo lee fuera del
 *   hilo principal). `200` → `DONE`. `422` → el PC ya truncó lo suyo a 0, así que la próxima vez se empieza de 0 sin
 *   hacer nada más: es lo que dirá al preguntarle. Cualquier otra cosa (la red, un `409` persistente) → sigue
 *   `PENDING`. Cada intento que llega a hablar con el PC suma uno a `uploadAttempts`, con su hora y su código
 *   ([UploadErrors]), nunca un mensaje leído de la red.
 * - **Una a la vez** (un `Mutex`): la lanzan la pantalla de Fuerza y la de «Sesión terminada», que ven las dos el
 *   mismo [progress]. Una segunda llamada espera a la primera y, si era la misma sesión, la encuentra ya subida.
 *
 * Solo sube una sesión **cerrada**, en `PENDING`, con un PC emparejado en la red local; una cuyo fichero ya no está
 * pasa a `LOST` (tras restaurar en otra tableta, por ejemplo; antes, y sin PC, lo hace
 * `CloseInterruptedStrengthSessions`). **Y solo al PC de verdad** ([PcState.Responds]): antes de mandar nada se le
 * pregunta `hello`, también si quien la lanza ya lo hizo (L4-2). Al modo de prueba ([PcState.Replay]) no se le sube
 * nunca nada —la grabación se quedaría en su carpeta, la sesión `DONE`, y el PC de verdad sin ella—, ni a uno que no
 * contesta como el servicio de Lectio de esta versión con el token guardado. **Lo que no hace**: no corre sola ni en
 * segundo plano —sin WorkManager en esta capa: un fichero de gigas pide un trabajo largo con servicio en primer plano,
 * que es de la capa E— y no borra nada.
 */
class UploadPendingRecording(
    private val sessions: StrengthSessionRepository,
    private val files: RecordingFiles,
    private val pairings: PcPairingStore,
    private val link: StrengthPcLink,
    private val clock: Clock,
    /** De fábrica [CHUNK_BYTES]; los tests lo bajan para ver varios trozos con un fichero pequeño. */
    private val chunkBytes: Int = CHUNK_BYTES,
) {
    private val single = Mutex()
    private val mutableProgress = MutableStateFlow<UploadProgress?>(null)

    init {
        require(chunkBytes > 0) { "un trozo de $chunkBytes bytes no sube nada" }
    }

    /** La subida en curso, la misma para todas las pantallas; null si no hay ninguna. */
    val progress: StateFlow<UploadProgress?> = mutableProgress.asStateFlow()

    /** Un intento de subir la grabación de [sessionId]; espera a la subida que haya en curso. */
    suspend operator fun invoke(sessionId: String): UploadOutcome = single.withLock {
        try {
            upload(sessionId)
        } finally {
            mutableProgress.value = null
        }
    }

    private suspend fun upload(sessionId: String): UploadOutcome {
        val session = sessions.session(sessionId)
        val pairing = pairings.read()?.takeIf { it.endpoint.isLanHttp }
        val fileName = session?.videoFileName
        val size = fileName?.let(files::sizeOf)
        return when {
            session == null -> UploadOutcome.NotAttempted(UploadSkip.NO_SESSION)
            session.endedAt == null -> UploadOutcome.NotAttempted(UploadSkip.STILL_OPEN)
            session.uploadState != StrengthUploadState.PENDING -> UploadOutcome.NotAttempted(UploadSkip.NOT_PENDING)
            pairing == null -> UploadOutcome.NotAttempted(UploadSkip.NOT_PAIRED)
            fileName == null || size == null -> lose(session)
            else -> toRealPc(Transfer(session, pairing, fileName, size))
        }
    }

    /**
     * [transfer], solo si el PC emparejado es el de verdad y acepta el token ([PcState.Responds], L4-2): con el modo de
     * prueba o con cualquier otra respuesta de `hello` no se intenta nada ni se escribe nada, como sin PC.
     */
    private suspend fun toRealPc(transfer: Transfer): UploadOutcome =
        when (checkPc(link, transfer.pairing.endpoint, transfer.pairing.token)) {
            PcState.Responds -> attempt(transfer)
            PcState.Replay -> UploadOutcome.NotAttempted(UploadSkip.REPLAY)
            else -> UploadOutcome.NotAttempted(UploadSkip.PC_UNAVAILABLE)
        }

    /** No hay fichero que subir: `LOST`, sin contar intento, porque no se subió nada. */
    private suspend fun lose(session: StrengthSessionRecord): UploadOutcome {
        sessions.setUpload(
            id = session.id,
            state = StrengthUploadState.LOST,
            attempts = session.uploadAttempts,
            lastError = UploadErrors.NO_FILE,
            lastAttemptAt = clock.instant(),
        )
        return UploadOutcome.Lost
    }

    private suspend fun attempt(transfer: Transfer): UploadOutcome {
        val end = transfer(transfer)
        val (state, error) = when (end) {
            TransferEnd.Done -> StrengthUploadState.DONE to null
            TransferEnd.Lost -> StrengthUploadState.LOST to UploadErrors.NO_FILE
            is TransferEnd.Pending -> StrengthUploadState.PENDING to end.error
        }
        val session = transfer.session
        sessions.setUpload(session.id, state, session.uploadAttempts + 1, error, clock.instant())
        return when (end) {
            TransferEnd.Done -> UploadOutcome.Uploaded
            TransferEnd.Lost -> UploadOutcome.Lost
            is TransferEnd.Pending -> UploadOutcome.Failed(end.error)
        }
    }

    private suspend fun transfer(transfer: Transfer): TransferEnd {
        val start = link.uploadedBytes(transfer.pairing, transfer.session.id)
            ?: return TransferEnd.Pending(UploadErrors.NETWORK)
        val error = sendFrom(transfer, start)
        return if (error != null) TransferEnd.Pending(error) else complete(transfer)
    }

    /** Manda desde [start] hasta el final del fichero; el código del error que lo cortó, o null si llegó al final. */
    private suspend fun sendFrom(
        transfer: Transfer,
        start: Long,
    ): String? {
        var step = Step(offset = start, lastConflict = null, error = null)
        publish(transfer, step.offset)
        while (step.error == null && step.offset < transfer.size) {
            val length = minOf(chunkBytes.toLong(), transfer.size - step.offset).toInt()
            val bytes = files.read(transfer.fileName, step.offset, length)
            step = step.after(link.upload(transfer.pairing, transfer.session.id, step.offset, bytes))
            publish(transfer, step.offset)
        }
        return step.error
    }

    private suspend fun complete(transfer: Transfer): TransferEnd {
        val sha256 = files.sha256(transfer.fileName) ?: return TransferEnd.Lost
        return when (link.complete(transfer.pairing, transfer.session.id, transfer.size, sha256)) {
            CompleteResult.Ok -> TransferEnd.Done
            CompleteResult.Mismatch -> TransferEnd.Pending(UploadErrors.MISMATCH)
            is CompleteResult.Failed -> TransferEnd.Pending(UploadErrors.NETWORK)
        }
    }

    private fun publish(
        transfer: Transfer,
        offset: Long,
    ) {
        mutableProgress.value = UploadProgress(transfer.session.id, minOf(offset, transfer.size), transfer.size)
    }

    companion object {
        /**
         * El tamaño de un trozo 🟦: **8 MiB**, aunque el protocolo admite hasta 64 (contrato §4.4). Un corte a mitad
         * de trozo no pierde lo que llegó (el PC lo guarda según le llega, `protocol.md` §2.3), así que el trozo solo
         * acota lo que hay en memoria de una vez, y cada trozo se lee entero en un `ByteArray`: 64 MiB de una vez es
         * mucho para el montón de la app en la tableta. Con 8, una sesión de 45 minutos (unos 2,7 GB) son unas 340
         * peticiones, y lo que cuesta cada una es despreciable frente a lo que viaja.
         */
        const val CHUNK_BYTES = 8 * 1024 * 1024
    }
}

/** Los códigos de `uploadLastError`: cortos, fijos y nunca un texto de la red (`StrengthSessionRecord`). */
object UploadErrors {
    /** El PC no contestó, o contestó algo que no es del protocolo. */
    const val NETWORK = "network"

    /** Un `409` que no se resuelve: el PC no deja de decir que tiene otra cosa, o una respuesta que no avanza. */
    const val CONFLICT = "conflict"

    /** `422`: el tamaño o el SHA-256 no cuadraron, y el PC lo truncó a 0. */
    const val MISMATCH = "mismatch"

    /** La grabación no está en la tableta. */
    const val NO_FILE = "no_file"
}

/** Cuánto lleva la subida en curso; [sentBytes] es lo que el PC dice tener. */
data class UploadProgress(
    val sessionId: String,
    val sentBytes: Long,
    val totalBytes: Long,
)

/** Cómo acabó un intento de subir. */
sealed interface UploadOutcome {
    /** El PC confirmó la grabación entera: `DONE`. */
    data object Uploaded : UploadOutcome

    /** Sigue `PENDING`, con el intento contado y su código ([UploadErrors]). */
    data class Failed(val error: String) : UploadOutcome

    /** La grabación no está en la tableta: `LOST`. */
    data object Lost : UploadOutcome

    /** No se intentó, y no se escribió nada: [reason] dice por qué. */
    data class NotAttempted(val reason: UploadSkip) : UploadOutcome
}

/** Por qué no se intenta una subida. */
enum class UploadSkip {
    NO_SESSION,

    /** Se está grabando, o el proceso murió y todavía no se cerró: el fichero no está acabado. */
    STILL_OPEN,

    /** Ya está subida, no hacía falta o se perdió. */
    NOT_PENDING,

    /** Sin PC emparejado, o con una dirección que no es `http` de la red local. */
    NOT_PAIRED,

    /**
     * El PC emparejado no contesta como el servicio de Lectio de esta versión con el token guardado: no responde, es
     * otro servicio u otra versión, no acepta el token o no admite la red de la tableta (L4-2).
     */
    PC_UNAVAILABLE,

    /** El PC que responde es el modo de prueba (`serve --replay`): ahí no va ninguna grabación (L4-2). */
    REPLAY,
}

/** Una subida en marcha: la sesión tal como se leyó, a qué PC y qué fichero, de qué tamaño. */
private class Transfer(
    val session: StrengthSessionRecord,
    val pairing: PcPairing,
    val fileName: String,
    val size: Long,
)

private sealed interface TransferEnd {
    data object Done : TransferEnd

    data object Lost : TransferEnd

    data class Pending(val error: String) : TransferEnd
}

/** Por dónde va el envío de los trozos: el `offset` siguiente, el último `409` y el error que lo corta, si lo hay. */
private data class Step(
    val offset: Long,
    val lastConflict: Long?,
    val error: String?,
) {
    /**
     * Lo que dice el PC de un trozo: un `200` tiene que avanzar, y uno que no avanza es un conflicto; un `409` manda a
     * lo que tiene el PC, salvo que repita el mismo, que es persistente.
     */
    fun after(result: UploadResult): Step = when (result) {
        is UploadResult.Received -> if (result.bytes > offset) {
            Step(offset = result.bytes, lastConflict = null, error = null)
        } else {
            copy(error = UploadErrors.CONFLICT)
        }
        is UploadResult.Conflict -> if (result.received == lastConflict) {
            copy(error = UploadErrors.CONFLICT)
        } else {
            Step(offset = result.received, lastConflict = result.received, error = null)
        }
        is UploadResult.Failed -> copy(error = UploadErrors.NETWORK)
    }
}
