package app.lectio.feature.strength

import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.strength.RecordingFiles
import app.lectio.domain.strength.StrengthHistory
import app.lectio.domain.strength.StrengthLiveStore
import app.lectio.domain.strength.StrengthSessionRepository
import app.lectio.domain.strength.UploadErrors
import app.lectio.domain.strength.UploadOutcome
import app.lectio.domain.strength.UploadPendingRecording
import app.lectio.domain.strength.UploadProgress
import app.lectio.domain.strength.UploadSkip
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Las grabaciones de la sección tal como las ven sus pantallas (fase 12, G750; contrato de la capa B §4.3 y §4.4): las
 * últimas sesiones con el tamaño de su fichero, una sesión suelta, las que faltan por subir y la subida, que es una a
 * la vez para toda la app (`UploadPendingRecording`, `@Singleton`) y con el mismo [progress] en las dos pantallas que
 * la lanzan, Fuerza y «Sesión terminada»; las series escritas de una sesión ([sets], capa D), para la «Sesión
 * terminada» de una que ya no tiene sesión en vivo; y **todas** las sesiones ([all], capa E), para «Todas las
 * sesiones», de donde se llega al registro de cualquiera.
 *
 * Junta los puertos que esas pantallas piden siempre juntos, y mira el tamaño del fichero y las series **fuera del hilo
 * principal** ([io]): es un `stat` por fila pendiente y una consulta, pero es disco.
 *
 * **Lo que no hace**: no decide cuándo se sube —eso lo dicen las pantallas, solo con la sección abierta y el PC
 * respondiendo— ni escribe nada en la base: lo que escribe la subida lo escribe `UploadPendingRecording`.
 */
class StrengthRecordings internal constructor(
    private val sessions: StrengthSessionRepository,
    private val history: StrengthHistory,
    private val files: RecordingFiles,
    private val uploads: UploadPendingRecording,
    private val liveStore: StrengthLiveStore,
    private val io: CoroutineDispatcher,
) {
    @Inject
    constructor(
        sessions: StrengthSessionRepository,
        history: StrengthHistory,
        files: RecordingFiles,
        uploads: UploadPendingRecording,
        liveStore: StrengthLiveStore,
    ) : this(sessions, history, files, uploads, liveStore, Dispatchers.IO)

    /** La subida en curso, la misma para todas las pantallas; null sin ninguna. */
    val progress: StateFlow<UploadProgress?>
        get() = uploads.progress

    /** Las [limit] más recientes, de la más nueva a la más vieja, con el tamaño del fichero de las pendientes. */
    fun recent(limit: Int): Flow<List<RecordedSession>> =
        sessions.observeRecent(limit).map { rows -> rows.map(::withSize) }.flowOn(io)

    /**
     * Todas, de la más nueva a la más vieja (`StrengthHistory.observeAll`), con el tamaño del fichero de las
     * pendientes: la lista entera de «Todas las sesiones».
     */
    fun all(): Flow<List<RecordedSession>> = history.observeAll().map { rows -> rows.map(::withSize) }.flowOn(io)

    /** Una sesión con su tamaño; null si no está. */
    suspend fun session(id: String): RecordedSession? = withContext(io) { sessions.session(id)?.let(::withSize) }

    /**
     * Las series escritas de [id], por `orderIndex`: las que dejó el directo, para decir cuántas y de qué cuando ya no
     * hay sesión en vivo que lo diga —la parada falló y la sesión se cerró como interrumpida—.
     */
    suspend fun sets(id: String): List<StrengthSetRecord> = withContext(io) { liveStore.setsOf(id) }

    /**
     * Las cerradas que faltan por subir entre las [UPLOAD_SCAN_LIMIT] más recientes, **de la más vieja a la más
     * nueva**: la cola se vacía por orden de llegada. Una más vieja que esas espera a que la sección se abra con menos
     * delante.
     */
    suspend fun pendingIds(): List<String> = withContext(io) {
        sessions.observeRecent(UPLOAD_SCAN_LIMIT).first()
            .filter { it.endedAt != null && it.uploadState == StrengthUploadState.PENDING }
            .sortedBy { it.startedAt }
            .map { it.id }
    }

    /** Un intento de subir [id]; espera a la subida que haya en curso (`UploadPendingRecording`). */
    suspend fun upload(id: String): UploadOutcome = uploads(id)

    /**
     * Una pasada por lo pendiente (§4.4): de una en una, de la más vieja a la más nueva, mientras [allowed] diga que sí
     * —lo pregunta antes de cada una: no se está grabando— y hasta que un intento diga que el PC ya no responde o que
     * ya no hay PC ([endsThePass]). Un fallo inesperado acaba la pasada y no sube: quien la lanza está en un
     * `viewModelScope`, que se llevaría el proceso. Lo cortado no se pierde: la próxima pasada sigue desde lo que tenga
     * el PC.
     */
    suspend fun uploadPending(allowed: () -> Boolean) {
        for (id in quietly { pendingIds() }.orEmpty()) {
            if (!uploadNext(id, allowed)) break
        }
    }

    /** Sube [id] si [allowed]; false si la pasada tiene que acabar. */
    private suspend fun uploadNext(
        id: String,
        allowed: () -> Boolean,
    ): Boolean {
        val outcome = if (allowed()) quietly { upload(id) } else null
        return outcome != null && !outcome.endsThePass
    }

    /** El tamaño solo hace falta en las pendientes: es lo que dice «Pendiente de subir · 3,4 GB». */
    private fun withSize(record: StrengthSessionRecord): RecordedSession = RecordedSession(
        record = record,
        fileBytes = record.videoFileName
            ?.takeIf { record.uploadState == StrengthUploadState.PENDING }
            ?.let(files::sizeOf),
    )

    companion object {
        /**
         * Cuántas de las más recientes se miran al buscar qué subir 🟦 (G750): en esta capa se graban unas pocas
         * sesiones por semana, y cien pendientes serían meses sin PC. Es un tope de la consulta, no de la cola.
         */
        const val UPLOAD_SCAN_LIMIT = 100
    }
}

/** Una sesión con lo que la pantalla necesita del disco: el tamaño de su fichero, si está pendiente y lo hay. */
data class RecordedSession(
    val record: StrengthSessionRecord,
    val fileBytes: Long?,
)

/**
 * Si un intento de subida dice que la pasada tiene que acabar: el PC dejó de responder, ya no hay PC emparejado en la
 * red local, el que hay no contesta como el de verdad o es el modo de prueba (L4-2): lo que vale para una sesión vale
 * para todas, y seguir sería preguntarle lo mismo a cada una. Un conflicto, un `422` o una grabación que no está son de
 * **esa** sesión, y la pasada sigue con la siguiente. Un `when` sin `else`: un motivo nuevo no compila sin decir lo
 * suyo.
 */
internal val UploadOutcome.endsThePass: Boolean
    get() = when (this) {
        is UploadOutcome.Failed -> error == UploadErrors.NETWORK
        is UploadOutcome.NotAttempted -> when (reason) {
            UploadSkip.NOT_PAIRED, UploadSkip.PC_UNAVAILABLE, UploadSkip.REPLAY -> true
            UploadSkip.NO_SESSION, UploadSkip.STILL_OPEN, UploadSkip.NOT_PENDING -> false
        }
        UploadOutcome.Uploaded, UploadOutcome.Lost -> false
    }
