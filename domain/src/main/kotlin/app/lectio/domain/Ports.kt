package app.lectio.domain

import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.TextRecord
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/*
 * Puertos del dominio (docs/02 §2): los implementa data/, que depende de aquí y no al revés.
 */

/** La biblioteca (docs/03 §2.1). Los metadatos en Room; el contenido, en un fichero. */
interface TextRepository {
    /** Guarda metadatos y contenido. Falla si ya hay un texto con el mismo `contentHash`. */
    suspend fun save(
        record: TextRecord,
        content: String,
    )

    suspend fun findByHash(hash: String): TextRecord?

    suspend fun get(id: String): TextRecord?

    /** El texto limpio entero. */
    suspend fun content(id: String): String

    suspend fun markOpened(
        id: String,
        at: Instant,
    )

    fun observeAll(): Flow<List<TextRecord>>
}

/** Las sesiones y todo lo que cuelga de ellas (docs/03 §2.3 y §2.4). */
interface SessionRepository {
    suspend fun create(session: SessionRecord)

    suspend fun update(session: SessionRecord)

    suspend fun get(id: String): SessionRecord?

    /**
     * Un bloque se guarda entero: sus segmentos y eventos y la sesión al día, en una transacción. Las
     * muestras de timing pueden ir aparte y después (docs/03 §5.1): un bloque guardado puede quedarse
     * sin ellas, pero no hay muestras de un bloque que no se guardó.
     */
    suspend fun saveBlock(
        session: SessionRecord,
        block: BlockRecord,
        segments: List<BlockSegmentRecord>,
        samples: List<PresentationSampleRecord>,
        events: List<InteractionRecord>,
    )

    suspend fun segmentsOf(blockId: String): List<BlockSegmentRecord>

    suspend fun blocksOf(sessionId: String): List<BlockRecord>

    /** La última sesión abierta empezada desde [since], si la hay. */
    suspend fun latestOpenSince(since: Instant): SessionRecord?

    /** Las sesiones abiertas empezadas antes de [before]. */
    suspend fun openBefore(before: Instant): List<SessionRecord>

    fun observeAll(): Flow<List<SessionRecord>>
}

/** Identificadores nuevos. Inyectable para que los tests sean deterministas. */
fun interface IdSource {
    fun newId(): String
}

object UuidIdSource : IdSource {
    override fun newId(): String = UUID.randomUUID().toString()
}

/**
 * Semillas para lo que sortea (CLAUDE.md: nada de aleatoriedad sin semilla). La semilla se guarda
 * en la sesión, así que da igual de dónde salga mientras quede registrada.
 */
fun interface SeedSource {
    fun nextSeed(): Long
}

object NanoTimeSeedSource : SeedSource {
    override fun nextSeed(): Long = System.nanoTime()
}

/** Lo que la sesión registra del dispositivo (docs/03 §2.3); lo rellena la interfaz. */
data class DeviceContext(
    val deviceModel: String,
    val appVersionCode: Int,
    val displayRefreshHz: Float,
    /** Con el ahorro de batería activo el refresco baja y la sesión no vale para análisis (docs/10 §106d). */
    val powerSaveActive: Boolean,
)
