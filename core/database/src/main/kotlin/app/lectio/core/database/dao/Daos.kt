package app.lectio.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import app.lectio.core.database.entity.BlockSegmentEntity
import app.lectio.core.database.entity.InteractionEventEntity
import app.lectio.core.database.entity.SessionBlockEntity
import app.lectio.core.database.entity.SessionEntity
import app.lectio.core.database.entity.TextEntity
import java.time.Instant
import kotlinx.coroutines.flow.Flow

@Dao
interface TextDao {
    /** Un texto con el mismo `contentHash` ya existe: no se duplica (docs/05 §6). */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(text: TextEntity)

    @Query("SELECT * FROM text WHERE contentHash = :hash")
    suspend fun findByHash(hash: String): TextEntity?

    @Query("SELECT * FROM text WHERE id = :id")
    suspend fun get(id: String): TextEntity?

    @Query("UPDATE text SET lastOpenedAt = :at WHERE id = :id")
    suspend fun markOpened(
        id: String,
        at: Instant,
    )

    @Query("SELECT * FROM text ORDER BY COALESCE(lastOpenedAt, importedAt) DESC")
    fun observeAll(): Flow<List<TextEntity>>
}

@Suppress("TooManyFunctions") // un DAO por agregado: la sesión y todo lo que cuelga de ella, en una transacción
@Dao
interface SessionDao {
    @Insert
    suspend fun insert(session: SessionEntity)

    @Update
    suspend fun update(session: SessionEntity)

    @Query("SELECT * FROM session WHERE id = :id")
    suspend fun get(id: String): SessionEntity?

    @Query("SELECT * FROM session ORDER BY startedAt DESC")
    fun observeAll(): Flow<List<SessionEntity>>

    /** La última sesión sin terminar empezada después de [since]: la que se ofrece retomar (docs/10 §103). */
    @Query(
        "SELECT * FROM session WHERE completed = 0 AND endedAt IS NULL AND startedAt >= :since " +
            "ORDER BY startedAt DESC LIMIT 1",
    )
    suspend fun latestOpenSince(since: Instant): SessionEntity?

    /** Sesiones sin cerrar empezadas antes de [before]: pasaron los 30 minutos y se cierran como incompletas. */
    @Query("SELECT * FROM session WHERE endedAt IS NULL AND startedAt < :before")
    suspend fun openBefore(before: Instant): List<SessionEntity>

    @Insert
    suspend fun insertBlock(block: SessionBlockEntity)

    @Insert
    suspend fun insertSegments(segments: List<BlockSegmentEntity>)

    @Insert
    suspend fun insertEvents(events: List<InteractionEventEntity>)

    /**
     * Un bloque se guarda entero o no se guarda: con sus segmentos y eventos, y la sesión al día.
     * Sus muestras de timing van a otra base, `timing.db` ([TimingDao.insertSamples]).
     */
    @Transaction
    suspend fun saveBlock(
        session: SessionEntity,
        block: SessionBlockEntity,
        segments: List<BlockSegmentEntity>,
        events: List<InteractionEventEntity>,
    ) {
        update(session)
        insertBlock(block)
        insertSegments(segments)
        insertEvents(events)
    }
}

/**
 * Lecturas de bloques, segmentos y eventos. Se escriben con [SessionDao.saveBlock]; las muestras
 * de timing y su poda están en [TimingDao], sobre `timing.db`.
 */
@Dao
interface BlockDao {
    @Query("SELECT * FROM session_block WHERE sessionId = :sessionId ORDER BY orderIndex")
    suspend fun blocksOf(sessionId: String): List<SessionBlockEntity>

    @Query("SELECT * FROM block_segment WHERE blockId = :blockId ORDER BY segmentIndex")
    suspend fun segmentsOf(blockId: String): List<BlockSegmentEntity>

    @Query("SELECT * FROM interaction_event WHERE blockId = :blockId ORDER BY segmentIndex, atOffsetNanos")
    suspend fun eventsOf(blockId: String): List<InteractionEventEntity>
}
