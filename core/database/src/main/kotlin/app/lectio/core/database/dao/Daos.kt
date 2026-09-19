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
import app.lectio.core.database.entity.TextSegmentEntity
import app.lectio.core.model.SegmentKind
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * El texto y sus segmentos, que son un solo agregado: un segmento no existe sin su texto (CASCADE)
 * y se guardan juntos, en una transacción, como la sesión y sus bloques en [SessionDao].
 *
 * Borrado (docs/03 §2.1, fase 2): un texto con sesiones se quita de la biblioteca con
 * [markRemoved] y la fila se queda; uno sin sesiones se borra con [delete], y el fichero lo borra
 * quien llama. Los curados no salen nunca (`isCurated`): las dos consultas los dejan como están.
 */
@Suppress("TooManyFunctions") // un DAO por agregado: el texto y sus segmentos, en una transacción
@Dao
interface TextDao {
    /** Un texto con el mismo `contentHash` ya existe: no se duplica (docs/05 §6). */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(text: TextEntity)

    /**
     * También entre los quitados de la biblioteca: reimportar un texto quitado lo encuentra aquí, y
     * [restore] lo devuelve, con sus sesiones y sus segmentos.
     */
    @Query("SELECT * FROM text WHERE contentHash = :hash")
    suspend fun findByHash(hash: String): TextEntity?

    /** También los quitados: una sesión antigua tiene que poder decir qué texto leyó. */
    @Query("SELECT * FROM text WHERE id = :id")
    suspend fun get(id: String): TextEntity?

    @Query("UPDATE text SET lastOpenedAt = :at WHERE id = :id")
    suspend fun markOpened(
        id: String,
        at: Instant,
    )

    /** La biblioteca: sin los quitados, primero el último abierto o importado. */
    @Query("SELECT * FROM text WHERE removedAt IS NULL ORDER BY COALESCE(lastOpenedAt, importedAt) DESC")
    fun observeAll(): Flow<List<TextEntity>>

    /**
     * Quita el texto de la biblioteca sin borrar la fila (borrado lógico). Devuelve las filas
     * cambiadas: 0 si no existe o si es curado, que no sale nunca.
     */
    @Query("UPDATE text SET removedAt = :at WHERE id = :id AND isCurated = 0")
    suspend fun markRemoved(
        id: String,
        at: Instant,
    ): Int

    /** Lo devuelve a la biblioteca. Devuelve las filas cambiadas. */
    @Query("UPDATE text SET removedAt = NULL WHERE id = :id")
    suspend fun restore(id: String): Int

    /**
     * Borra la fila, y con ella sus segmentos (CASCADE). La consulta misma se niega a borrar un
     * texto curado o con alguna sesión, aunque quien llama se equivoque o una sesión empiece entre
     * su comprobación y el borrado: en los dos casos devuelve 0 y no toca nada. El fichero del
     * texto solo se borra si esto devolvió 1.
     */
    @Query(
        "DELETE FROM text WHERE id = :id AND isCurated = 0 " +
            "AND NOT EXISTS (SELECT 1 FROM session WHERE session.textId = :id)",
    )
    suspend fun delete(id: String): Int

    // --- segmentos (docs/03 §2.1): capítulos y trozos de entrenamiento ---

    /** Un segmento repetido, por id o por `(textId, kind, orderIndex)`, hace fallar la inserción entera. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSegments(segments: List<TextSegmentEntity>)

    /** El texto con sus segmentos, o nada: al importar no puede quedar un texto a medio trocear. */
    @Transaction
    suspend fun insertWithSegments(
        text: TextEntity,
        segments: List<TextSegmentEntity>,
    ) {
        insert(text)
        insertSegments(segments)
    }

    /** Los segmentos de un tipo, en orden. */
    @Query("SELECT * FROM text_segment WHERE textId = :textId AND kind = :kind ORDER BY orderIndex")
    suspend fun segmentsOf(
        textId: String,
        kind: SegmentKind,
    ): List<TextSegmentEntity>

    @Query("SELECT * FROM text_segment WHERE id = :id")
    suspend fun getSegment(id: String): TextSegmentEntity?

    /** Todos los segmentos de un texto: primero los capítulos y después los trozos, cada tipo en orden. */
    @Query("SELECT * FROM text_segment WHERE textId = :textId ORDER BY kind, orderIndex")
    fun observeSegmentsOf(textId: String): Flow<List<TextSegmentEntity>>

    /** Borra todos los segmentos de un texto, para volver a trocearlo. Devuelve cuántos borró. */
    @Query("DELETE FROM text_segment WHERE textId = :textId")
    suspend fun deleteSegmentsOf(textId: String): Int

    /**
     * Cambia los segmentos de un texto por otros, en una transacción: o quedan los nuevos o los de
     * antes. Las sesiones guardan el `segmentId` que leyeron y no es clave ajena: siguen leyéndose,
     * pero sus ids ya no están aquí.
     */
    @Transaction
    suspend fun replaceSegments(
        textId: String,
        segments: List<TextSegmentEntity>,
    ) {
        deleteSegmentsOf(textId)
        insertSegments(segments)
    }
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

    // --- por texto: biblioteca y progreso (docs/10 §70d) ---

    /** Las sesiones de un texto, la más reciente primero. */
    @Query("SELECT * FROM session WHERE textId = :textId ORDER BY startedAt DESC")
    fun observeOfText(textId: String): Flow<List<SessionEntity>>

    /**
     * La última sesión de un texto, acabada o no: la "última lectura". Su trozo es el que se
     * propone repetir, y el siguiente el que se propone para seguir (docs/10 §70d).
     */
    @Query("SELECT * FROM session WHERE textId = :textId ORDER BY startedAt DESC LIMIT 1")
    suspend fun latestOfText(textId: String): SessionEntity?

    /** Los trozos leídos enteros de un texto, sin repetir y sin orden: el progreso dentro del libro. */
    @Query(
        "SELECT DISTINCT segmentId FROM session " +
            "WHERE textId = :textId AND completed = 1 AND segmentId IS NOT NULL",
    )
    suspend fun completedSegmentIds(textId: String): List<String>

    /** [completedSegmentIds], al día. */
    @Query(
        "SELECT DISTINCT segmentId FROM session " +
            "WHERE textId = :textId AND completed = 1 AND segmentId IS NOT NULL",
    )
    fun observeCompletedSegmentIds(textId: String): Flow<List<String>>

    /** Si el texto tiene alguna sesión, acabada o no: decide entre quitarlo de la biblioteca o borrarlo. */
    @Query("SELECT EXISTS (SELECT 1 FROM session WHERE textId = :textId)")
    suspend fun hasSessions(textId: String): Boolean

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
