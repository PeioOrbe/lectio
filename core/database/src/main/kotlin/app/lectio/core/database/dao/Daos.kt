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
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.TextGenre
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * El texto y sus segmentos, que son un solo agregado: un segmento no existe sin su texto (CASCADE)
 * y se guardan juntos, en una transacción, como la sesión y sus bloques en [SessionDao].
 *
 * Borrado (docs/03 §2.1, fase 2): un texto con sesiones se quita de la biblioteca con
 * [markRemoved] y la fila se queda; uno sin sesiones se borra con [delete], y el fichero lo borra
 * quien llama. Los curados no salen nunca (`isCurated`): las dos consultas los dejan como están.
 * Por lo mismo, los segmentos de un texto no se cambian una vez que una sesión leyó uno
 * ([replaceSegments], [deleteSegmentsOf]).
 */
@Suppress("TooManyFunctions") // un DAO por agregado: el texto y sus segmentos, en una transacción
@Dao
interface TextDao {
    /** Un texto con el mismo `contentHash` ya existe: no se duplica (docs/05 §6). */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(text: TextEntity)

    /**
     * También entre los quitados de la biblioteca, para que reimportar un texto quitado no cree un
     * duplicado. Esta consulta no lo devuelve a la biblioteca: quien importa, si lo que encuentra
     * tiene `removedAt`, tiene que llamar a [restore], y vuelve con sus sesiones y sus segmentos.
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

    /** Un texto al día, también si está quitado (la ficha de una sesión antigua); null si no existe. */
    @Query("SELECT * FROM text WHERE id = :id")
    fun observe(id: String): Flow<TextEntity?>

    /**
     * Un género puesto o corregido a mano (docs/05 §6): cambia el género y quién lo asignó, que
     * importa al agrupar resultados. Vale también para los curados: la etiqueta es "siempre
     * corregible por el usuario". Devuelve las filas cambiadas: 0 si el texto no existe.
     */
    @Query("UPDATE text SET genre = :genre, genreAssignedBy = :assignedBy WHERE id = :id")
    suspend fun setGenre(
        id: String,
        genre: TextGenre,
        assignedBy: AssignedBy,
    ): Int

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

    /**
     * Todos los segmentos de un texto: primero los capítulos y después los trozos, cada tipo en
     * orden. El orden entre tipos se dice en la consulta y no sale del nombre guardado: `ORDER BY
     * kind` los ordenaría por orden alfabético, que hoy coincide por casualidad y dejaría de
     * coincidir con un tipo nuevo o un nombre cambiado. Un tipo que la consulta no nombra va al final.
     */
    @Query(
        "SELECT * FROM text_segment WHERE textId = :textId " +
            "ORDER BY CASE kind WHEN 'CHAPTER' THEN 0 WHEN 'CHUNK' THEN 1 ELSE 2 END, kind, orderIndex",
    )
    fun observeSegmentsOf(textId: String): Flow<List<TextSegmentEntity>>

    /**
     * Cuántos segmentos de [kind] tiene cada texto, en una sola consulta: la biblioteca pinta el
     * progreso de todos sus textos y no pregunta texto a texto. Un texto sin ninguno no sale.
     * Salen también los quitados de la biblioteca: quien la pinta cruza con sus textos.
     */
    @Query("SELECT textId, COUNT(*) AS count FROM text_segment WHERE kind = :kind GROUP BY textId")
    fun observeSegmentCounts(kind: SegmentKind): Flow<List<SegmentCountRow>>

    /**
     * Si alguna sesión, acabada o no, leyó un segmento de este texto. Entonces sus segmentos ya no
     * se cambian: `session.segmentId` no es clave ajena, y borrarlos dejaría a esas sesiones
     * apuntando a nada, sin los offsets de lo que leyeron, sin sus palabras ni su dificultad, y con
     * el progreso del libro (docs/10 §70d) a cero sin avisar. Las sesiones sin trozo (fase 1, el
     * texto entero) no cuentan: no apuntan a ningún segmento.
     */
    @Query(
        "SELECT EXISTS (SELECT 1 FROM session WHERE session.segmentId IN " +
            "(SELECT id FROM text_segment WHERE textId = :textId))",
    )
    suspend fun hasReadSegments(textId: String): Boolean

    /**
     * Borra los segmentos de un texto, para volver a trocearlo, y devuelve cuántos borró. Como
     * [delete], la consulta misma se niega si alguna sesión leyó uno de ellos ([hasReadSegments]),
     * aunque quien llama no lo haya mirado: entonces devuelve 0 y no toca nada. Un 0 también es
     * un texto sin segmentos; para distinguirlos está [hasReadSegments].
     */
    @Query(
        "DELETE FROM text_segment WHERE textId = :textId AND NOT EXISTS " +
            "(SELECT 1 FROM session WHERE session.segmentId IN (SELECT id FROM text_segment WHERE textId = :textId))",
    )
    suspend fun deleteSegmentsOf(textId: String): Int

    /**
     * Cambia los segmentos de un texto por otros, en una transacción: o quedan los nuevos o los de
     * antes. Se niega, y devuelve false sin tocar nada, si alguna sesión leyó uno de los de antes
     * ([hasReadSegments]): un texto con trozos leídos conserva los suyos, y un tamaño de trozo
     * nuevo en Ajustes (docs/10 §68d) solo vale para él mientras no se haya leído ninguno. Dentro de
     * la transacción ninguna sesión puede empezar entre la comprobación y el borrado.
     */
    @Transaction
    suspend fun replaceSegments(
        textId: String,
        segments: List<TextSegmentEntity>,
    ): Boolean {
        if (hasReadSegments(textId)) return false
        deleteSegmentsOf(textId)
        insertSegments(segments)
        return true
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

    /** Suma una sesión cerrada a los totales de su perfil (docs/03 §2.8), en la base; 0 si el perfil no existe. */
    @Query(
        "UPDATE user_profile SET totalSessions = totalSessions + 1, " +
            "totalActiveMillis = totalActiveMillis + :activeMillis, " +
            "totalWordsProcessed = totalWordsProcessed + :words WHERE id = :profileId",
    )
    suspend fun addToProfileTotals(
        profileId: String,
        activeMillis: Long,
        words: Long,
    ): Int

    /**
     * Guarda [session], ya cerrada, y si la fila seguía abierta la suma a los totales de su perfil,
     * **entero o nada**: sin fila del perfil falla y la sesión se queda como estaba. Devuelve si la
     * sumó. Lo que decide es la fila guardada, no [session], que puede venir de antes de que otro la
     * cerrara. Eran dos escrituras sueltas desde el dominio, y una muerte del proceso entre las dos
     * dejaba la sesión cerrada sin sumar para siempre (revisión de cierre de la fase 5).
     */
    @Transaction
    suspend fun close(session: SessionEntity): Boolean {
        val wasOpen = get(session.id)?.let { it.endedAt == null } == true
        update(session)
        if (!wasOpen) return false
        check(addToProfileTotals(session.profileId, session.activeMillis, session.wordsPresented.toLong()) == 1) {
            "el perfil ${session.profileId} no tiene fila: la base no se sembró (docs/03 §2.8)"
        }
        return true
    }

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

    // --- para el adaptativo y los niveles (fase 5) ---

    /**
     * Las sesiones que son una observación: cerradas, con comprensión medida y dentro del análisis,
     * de la más antigua a la más reciente. Es lo que el controlador reparte por bucket (docs/04 §6),
     * y el reparto se hace en Kotlin: la familia de modo y de género no están en la fila.
     */
    @Query(
        "SELECT * FROM session WHERE endedAt IS NOT NULL AND comprehension IS NOT NULL " +
            "AND excludedFromAnalysis = 0 ORDER BY startedAt",
    )
    suspend fun measuredForAnalysis(): List<SessionEntity>

    /**
     * Las sesiones que el programa de un nivel planificó (docs/07 §6), de la más antigua a la más
     * reciente. Las libres del mismo nivel no cuentan para desbloquear, así que no salen.
     */
    @Query("SELECT * FROM session WHERE plannedBy = :origin AND levelId = :levelId ORDER BY startedAt")
    suspend fun ofLevel(
        levelId: Int,
        origin: SessionOrigin = SessionOrigin.LEVEL_PROGRAM,
    ): List<SessionEntity>

    /**
     * Las sesiones cerradas que ningún ajuste del adaptativo ha leído todavía —sin fila en
     * `adaptive_update`—, de la más antigua a la más reciente. Es lo que el barrido de pendientes
     * (`ApplyPendingOutcomes`) aplica en orden al pasar el inicio o «Entrenar» a primer plano, al
     * abrir una lectura y antes del ajuste de una sesión recién cerrada; nunca al arrancar la app
     * (docs/09 G124).
     * Salen también las que no tienen familia de modo, porque la familia no está en la fila: quien
     * llama las deja fuera con `ModeFamily.of`. `NOT EXISTS` y no un `LEFT JOIN`: una sesión deja
     * como mucho un ajuste por bucket y solo tiene un bucket, pero la consulta no depende de ello.
     */
    @Query(
        "SELECT * FROM session WHERE endedAt IS NOT NULL " +
            "AND NOT EXISTS (SELECT 1 FROM adaptive_update WHERE adaptive_update.sessionId = session.id) " +
            "ORDER BY startedAt",
    )
    suspend fun closedWithoutOutcome(): List<SessionEntity>

    // --- por texto: biblioteca y progreso (docs/10 §70d) ---

    /** Las sesiones de un texto, la más reciente primero. */
    @Query("SELECT * FROM session WHERE textId = :textId ORDER BY startedAt DESC")
    fun observeOfText(textId: String): Flow<List<SessionEntity>>

    /**
     * La última sesión de un texto, acabada o no: la "última lectura" de la biblioteca.
     *
     * Es también, con [latestCompletedOfText], de lo que sale proponer seguir o repetir (docs/10
     * §70d). La regla no se escribe aquí: está entera y en un solo sitio en `ReadingSuggestion`
     * (`:domain`, `Library.kt`), y este KDoc decía una versión suya que ya no es la que corre («el
     * siguiente al último completado» en lugar de «el siguiente sin leer»). Una sesión sin trozo
     * (`segmentId` nulo: las de la fase 1, sobre el texto entero) no tiene siguiente.
     */
    @Query("SELECT * FROM session WHERE textId = :textId ORDER BY startedAt DESC LIMIT 1")
    suspend fun latestOfText(textId: String): SessionEntity?

    /**
     * La última sesión completada de un texto que leyó un trozo: el que se propone repetir, y desde
     * el que se busca el siguiente sin leer (docs/10 §70d; la regla, en `ReadingSuggestion`).
     */
    @Query(
        "SELECT * FROM session WHERE textId = :textId AND completed = 1 AND segmentId IS NOT NULL " +
            "ORDER BY startedAt DESC LIMIT 1",
    )
    suspend fun latestCompletedOfText(textId: String): SessionEntity?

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

    /**
     * Para la biblioteca, en una sola consulta: por cada texto con alguna sesión, cuándo empezó la
     * última, acabada o no, cuántos trozos distintos se leyeron enteros ([completedSegmentIds]:
     * sesiones completadas con `segmentId`) y si alguna sesión completada leyó el texto entero sin
     * trozo (las de la fase 1). Un texto sin sesiones no sale; las sesiones sin texto (los drills
     * puros) tampoco.
     */
    @Query(
        "SELECT textId, MAX(startedAt) AS lastReadAt, " +
            "COUNT(DISTINCT CASE WHEN completed = 1 THEN segmentId END) AS completedSegments, " +
            "MAX(CASE WHEN completed = 1 AND segmentId IS NULL THEN 1 ELSE 0 END) AS readWholeBeforeChunks " +
            "FROM session WHERE textId IS NOT NULL GROUP BY textId",
    )
    fun observeReadingSummaries(): Flow<List<TextReadingRow>>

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
