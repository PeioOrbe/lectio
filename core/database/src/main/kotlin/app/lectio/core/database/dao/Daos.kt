package app.lectio.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import app.lectio.core.database.entity.AnswerEntity
import app.lectio.core.database.entity.BlockSegmentEntity
import app.lectio.core.database.entity.InteractionEventEntity
import app.lectio.core.database.entity.SessionBlockEntity
import app.lectio.core.database.entity.SessionEntity
import app.lectio.core.database.entity.SessionStepEntity
import app.lectio.core.database.entity.TextEntity
import app.lectio.core.database.entity.TextSegmentEntity
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/** El único paso de una sesión `READING`: el espejo de la sesión (`SessionStepRecord.MIRROR_STEP`). */
private const val MIRROR_STEP = 0

/**
 * La última actividad **guardada** de una sesión (docs/10 §103, precisado el 23-09-2026): el mayor de
 * su `startedAt`, el `endedAt` de sus fragmentos y el `completedAt` de sus pasos. Reloj de pared, en
 * los milisegundos con que se guardan los instantes. Es el `max` escalar de SQLite, que da nulo si
 * algún argumento lo es: de ahí los `COALESCE` a `startedAt` cuando no hay fragmentos o ningún paso
 * terminó. Las dos subconsultas van por los índices `session_block(sessionId)` y la clave de `session_step`.
 */
private const val LAST_ACTIVITY =
    "MAX(session.startedAt, " +
        "COALESCE((SELECT MAX(b.endedAt) FROM session_block AS b WHERE b.sessionId = session.id), " +
        "session.startedAt), " +
        "COALESCE((SELECT MAX(st.completedAt) FROM session_step AS st WHERE st.sessionId = session.id), " +
        "session.startedAt))"

/**
 * Cuándo un paso protege el texto y el trozo que nombra (docs/03 §2.4, revisión de la tarea
 * B): si empezó —tiene `startedAt` o algún fragmento suyo— o si su sesión sigue abierta y puede
 * retomarlo. Un paso que nunca empezó de una sesión ya cerrada no se leerá nunca: contarlo dejaría el
 * texto sin poder borrarse ni volver a trocearse para siempre, sin haber leído de él una palabra, y un
 * plan se escribe entero al crear la sesión. Va sobre el alias `st` de `session_step`; las subconsultas,
 * por los índices `session_block(sessionId, stepIndex)` y la clave de `session`.
 */
private const val STEP_READ_OR_RESUMABLE =
    "(st.startedAt IS NOT NULL " +
        "OR EXISTS (SELECT 1 FROM session_block AS b " +
        "WHERE b.sessionId = st.sessionId AND b.stepIndex = st.stepIndex) " +
        "OR EXISTS (SELECT 1 FROM session AS s WHERE s.id = st.sessionId AND s.endedAt IS NULL))"

/**
 * Un paso que dejó **leído** su trozo (v11, fase 9): lo vio entero de una vez (`completed`) o lo terminó
 * una continuación (`continuedToEnd`), que es como queda leído un trozo retomado otro día. Es la regla de
 * `SessionStepRecord.finishedChunk` escrita en SQL, sobre las columnas de `session_step` sin alias. Las
 * dos son excluyentes, así que el `OR` no cuenta nada dos veces. Lo que se puede **medir** sigue siendo
 * solo `completed`: esto es el progreso del libro, no la comprensión.
 */
private const val FINISHED_CHUNK = "(completed = 1 OR continuedToEnd = 1)"

/**
 * Lo común de `SessionDao.close` y `closeMirrored`, que lo llaman dentro de su transacción: mira si la
 * fila guardada seguía abierta, escribe la sesión con [write] y, si lo estaba y [addToTotals] lo pide, la
 * suma a los totales de su perfil. Devuelve si la fila seguía abierta, que es si esta llamada la cerró.
 * Fuera de la interfaz para que Room no lo tome por un método del DAO.
 *
 * [addToTotals] lo decide quien cierra y no esta consulta (G578): leer en páginas no es entrenar, y la
 * sesión del lector cómodo se cierra sin sumar su tiempo ni sus palabras a lo entrenado. Si fuera el DAO
 * el que mirara el modo, la regla viviría en SQL lejos de la que excluye esas sesiones del análisis
 * (`SessionLifecycle`, en `:domain`), y el día que una cambiara la otra no se enteraría.
 */
private suspend fun SessionDao.closeWith(
    session: SessionEntity,
    addToTotals: Boolean,
    write: suspend () -> Unit,
): Boolean {
    val wasOpen = get(session.id)?.let { it.endedAt == null } == true
    write()
    if (!wasOpen) return false
    if (addToTotals) {
        check(addToProfileTotals(session.profileId, session.activeMillis, session.wordsPresented.toLong()) == 1) {
            "el perfil ${session.profileId} no tiene fila: la base no se sembró (docs/03 §2.8)"
        }
    }
    return true
}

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
     *
     * Desde la v7 cuenta también un **paso** que lo nombre (`session_step.textId`) si empezó o si su
     * sesión sigue abierta ([STEP_READ_OR_RESUMABLE]): una sesión con plan lee varios textos, y borrar
     * el de un paso pendiente rompería el retomar; el de un paso que no empezó de una sesión cerrada,
     * no.
     */
    @Query(
        "DELETE FROM text WHERE id = :id AND isCurated = 0 " +
            "AND NOT EXISTS (SELECT 1 FROM session WHERE session.textId = :id) " +
            "AND NOT EXISTS (SELECT 1 FROM session_step AS st WHERE st.textId = :id AND " +
            STEP_READ_OR_RESUMABLE + ")",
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
     *
     * Desde la v7 cuenta también un **paso** que nombre uno (`session_step.segmentId`) si empezó o
     * si su sesión sigue abierta ([STEP_READ_OR_RESUMABLE]): el trozo de un paso pendiente es el que se
     * leerá al retomar, pero el de uno que no empezó de una sesión cerrada no se leerá nunca.
     */
    @Query(
        "SELECT EXISTS (SELECT 1 FROM session WHERE session.segmentId IN " +
            "(SELECT id FROM text_segment WHERE textId = :textId)) " +
            "OR EXISTS (SELECT 1 FROM session_step AS st WHERE st.segmentId IN " +
            "(SELECT id FROM text_segment WHERE textId = :textId) AND " + STEP_READ_OR_RESUMABLE + ")",
    )
    suspend fun hasReadSegments(textId: String): Boolean

    /**
     * Borra los segmentos de un texto, para volver a trocearlo, y devuelve cuántos borró. Como
     * [delete], la consulta misma se niega si alguna sesión o algún paso leyó o va a leer uno de
     * ellos ([hasReadSegments]), aunque quien llama no lo haya mirado: entonces devuelve 0 y no toca
     * nada. Un 0 también es un texto sin segmentos; para distinguirlos está [hasReadSegments].
     */
    @Query(
        "DELETE FROM text_segment WHERE textId = :textId AND NOT EXISTS " +
            "(SELECT 1 FROM session WHERE session.segmentId IN (SELECT id FROM text_segment WHERE textId = :textId)) " +
            "AND NOT EXISTS (SELECT 1 FROM session_step AS st WHERE st.segmentId IN " +
            "(SELECT id FROM text_segment WHERE textId = :textId) AND " + STEP_READ_OR_RESUMABLE + ")",
    )
    suspend fun deleteSegmentsOf(textId: String): Int

    /**
     * Cambia los segmentos de un texto por otros, en una transacción: o quedan los nuevos o los de
     * antes. Se niega, y devuelve false sin tocar nada, si alguna sesión leyó uno de los de antes
     * ([hasReadSegments]): un texto con trozos leídos conserva los suyos, y un tamaño de trozo
     * nuevo en Ajustes (docs/10 §68d) solo vale para él mientras no se haya leído ninguno. Dentro de
     * la transacción ninguna sesión puede empezar entre la comprobación y el borrado. Desde la v7, un
     * trozo que nombra un paso de un plan cuenta como leído si el paso empezó o su sesión sigue abierta.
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

    /**
     * Todas las filas para el volcado de copia de seguridad (docs/03 §5). **Incluye las retiradas**
     * (`removedAt` no nulo), al contrario que [observeAll]: si no fueran, restaurar resucitaría un
     * texto que se había quitado.
     */
    @Query("SELECT * FROM text ORDER BY importedAt")
    suspend fun allForExport(): List<TextEntity>

    /**
     * Todas las filas para el volcado de copia de seguridad (docs/03 §5). **Incluye las retiradas**
     * (`removedAt` no nulo), al contrario que [observeAll]: si no fueran, restaurar resucitaría un
     * texto que se había quitado.
     */
    @Query("SELECT * FROM text_segment ORDER BY textId, orderIndex")
    suspend fun allSegmentsForExport(): List<TextSegmentEntity>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que
     * vuelve de una copia no es más reciente que la que hay, es más vieja, y los datos del usuario
     * son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreTexts(texts: List<TextEntity>): List<Long>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que
     * vuelve de una copia no es más reciente que la que hay, es más vieja, y los datos del usuario
     * son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreTextSegments(segments: List<TextSegmentEntity>): List<Long>
}

@Suppress("TooManyFunctions") // un DAO por agregado: la sesión y todo lo que cuelga de ella, en una transacción
@Dao
interface SessionDao {
    @Insert
    suspend fun insert(session: SessionEntity)

    /** Devuelve las filas cambiadas: 0 si la sesión no existe. */
    @Update
    suspend fun update(session: SessionEntity): Int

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
     * Guarda [session], ya cerrada, y si la fila seguía abierta y [addToTotals] lo pide la suma a los
     * totales de su perfil, **entero o nada**: sin fila del perfil falla y la sesión se queda como
     * estaba. Devuelve si la fila seguía abierta, que es si esta llamada la cerró; con [addToTotals],
     * también si la sumó. Lo que decide es la fila guardada, no [session], que puede venir de antes de que
     * otro la cerrara. Eran dos escrituras sueltas desde el dominio, y una muerte del proceso entre las dos
     * dejaba la sesión cerrada sin sumar para siempre (revisión de cierre de la fase 5).
     *
     * [addToTotals] es false en una sesión que no entrena —la del lector cómodo (G578)— y lo decide quien
     * cierra, no el modo de la fila: el porqué, en el KDoc de [closeWith]. Sin valor por defecto, para que
     * ningún cierre se quede sin decidirlo.
     *
     * Es el cierre de una sesión **con plan**, que no toca sus pasos; el de una `READING` es
     * [closeMirrored].
     */
    @Transaction
    suspend fun close(
        session: SessionEntity,
        addToTotals: Boolean,
    ): Boolean = closeWith(session, addToTotals) { update(session) }

    /**
     * [close] de una sesión `READING`: además, su paso 0 al día ([updateMirrored]) —`DONE`, su
     * `completedAt` y sus resultados—, en la misma transacción. Sin fila del perfil, si [addToTotals]
     * pide sumarla, falla y no queda escrito ni la sesión ni el paso.
     */
    @Transaction
    suspend fun closeMirrored(
        session: SessionEntity,
        addToTotals: Boolean,
        mirror: (SessionStepEntity?) -> SessionStepEntity,
    ): Boolean = closeWith(session, addToTotals) { updateMirrored(session, mirror) }

    @Query("SELECT * FROM session ORDER BY startedAt DESC")
    fun observeAll(): Flow<List<SessionEntity>>

    /**
     * La sesión sin terminar con actividad más reciente, si esa actividad es de [since] o después: la
     * que se ofrece retomar (docs/10 §103). La actividad es la última **guardada** ([LAST_ACTIVITY]):
     * el comienzo, el cierre de un fragmento o el final de un paso, y no solo `startedAt` (precisado
     * al abrir la fase 6: con la sesión completa de 27 minutos, contar desde el comienzo dejaba cinco
     * minutos para retomar una interrumpida en el minuto 25).
     */
    @Query(
        "SELECT * FROM session WHERE completed = 0 AND endedAt IS NULL AND " + LAST_ACTIVITY + " >= :since " +
            "ORDER BY " + LAST_ACTIVITY + " DESC LIMIT 1",
    )
    suspend fun latestOpenSince(since: Instant): SessionEntity?

    /**
     * Sesiones sin cerrar cuya última actividad guardada ([LAST_ACTIVITY]) es anterior a [before]:
     * pasaron los 30 minutos y se cierran como incompletas.
     */
    @Query("SELECT * FROM session WHERE endedAt IS NULL AND " + LAST_ACTIVITY + " < :before")
    suspend fun openBefore(before: Instant): List<SessionEntity>

    /**
     * Sesiones sin cerrar abiertas con otra versión de la app que [appVersionCode], la instalada: ya no se
     * retoman y se cierran como incompletas, con la actividad que tengan (docs/02 §7.2).
     */
    @Query("SELECT * FROM session WHERE endedAt IS NULL AND appVersionCode != :appVersionCode")
    suspend fun openWithOtherVersion(appVersionCode: Int): List<SessionEntity>

    // --- para el adaptativo y los niveles (fase 5) ---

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
     *
     * **Menos las del lector cómodo** (`COMFORT`, v12, G578), que se quitan aquí y no las filtra quien
     * llama: no pasan nunca por el adaptativo, así que nunca dejan ajuste, y sin esto el barrido las vería
     * para siempre —una por trozo leído en páginas, cada vez que el inicio vuelve a primer plano— y las
     * recorrería todas cada vez para descartarlas.
     */
    @Query(
        "SELECT * FROM session WHERE endedAt IS NOT NULL AND mode <> 'COMFORT' " +
            "AND NOT EXISTS (SELECT 1 FROM adaptive_update WHERE adaptive_update.sessionId = session.id) " +
            "ORDER BY startedAt",
    )
    suspend fun closedWithoutOutcome(): List<SessionEntity>

    // --- por texto: biblioteca y progreso (docs/10 §70d) ---
    //
    // Desde la v7, lo que se leyó de un texto lo dicen los **pasos** (`session_step`): una sesión con
    // plan lee varios textos y varios trozos, y el `textId` de su fila no los nombra. En una sesión de
    // un texto el paso 0 es espejo de la sesión (docs/03 §2.4), así que para ellas —las
    // de antes de la v7, migradas, y las de hoy— estas consultas dan lo mismo que cuando leían `session`.

    /** Las sesiones de un texto, la más reciente primero. */
    @Query("SELECT * FROM session WHERE textId = :textId ORDER BY startedAt DESC")
    fun observeOfText(textId: String): Flow<List<SessionEntity>>

    /**
     * El último **paso** que dejó leído un trozo de un texto ([FINISHED_CHUNK]: completado, o una
     * continuación que llegó al final): el que se propone repetir, y desde el que se busca el siguiente
     * sin leer (docs/10 §70d; la regla, en `ReadingSuggestion`). Es un paso y no una sesión desde la v7:
     * el trozo de una sesión con plan es el de cada paso, no el de su fila. El más reciente por su
     * comienzo y, dentro de una sesión, el de índice mayor.
     */
    @Query(
        "SELECT * FROM session_step WHERE textId = :textId AND " + FINISHED_CHUNK + " AND segmentId IS NOT NULL " +
            "ORDER BY startedAt DESC, stepIndex DESC LIMIT 1",
    )
    suspend fun latestCompletedOfText(textId: String): SessionStepEntity?

    /**
     * Los trozos leídos de un texto, sin repetir y sin orden: el progreso dentro del libro. Los de los
     * pasos que los dejaron leídos ([FINISHED_CHUNK]: completados o continuaciones terminadas), sean de
     * la sesión que sean.
     */
    @Query(
        "SELECT DISTINCT segmentId FROM session_step " +
            "WHERE textId = :textId AND " + FINISHED_CHUNK + " AND segmentId IS NOT NULL",
    )
    suspend fun completedSegmentIds(textId: String): List<String>

    /** [completedSegmentIds], al día. */
    @Query(
        "SELECT DISTINCT segmentId FROM session_step " +
            "WHERE textId = :textId AND " + FINISHED_CHUNK + " AND segmentId IS NOT NULL",
    )
    fun observeCompletedSegmentIds(textId: String): Flow<List<String>>

    /**
     * Las lecturas de un texto, al día: los pasos que lo nombran y empezaron (`startedAt`), de
     * cualquier sesión, el más reciente primero —por su comienzo y, dentro de una sesión, por su
     * índice, como [latestCompletedOfText]—. De ellas sale proponer seguir o repetir (la regla, en
     * `ReadingSuggestion`): la última lectura, acabada o no, y el último trozo leído entero, también
     * los de los pasos de una sesión con plan, cuya fila no los nombra. Va por el índice `textId`.
     */
    @Query(
        "SELECT * FROM session_step WHERE textId = :textId AND startedAt IS NOT NULL " +
            "ORDER BY startedAt DESC, stepIndex DESC",
    )
    fun observeStartedStepsOfText(textId: String): Flow<List<SessionStepEntity>>

    /**
     * Si el texto tiene alguna sesión, acabada o no, o algún paso que lo nombre y que empezó o puede
     * retomarse ([STEP_READ_OR_RESUMABLE]): decide entre quitarlo de la biblioteca o borrarlo, y es lo
     * mismo que mira `TextDao.delete`.
     */
    @Query(
        "SELECT EXISTS (SELECT 1 FROM session_step AS st WHERE st.textId = :textId AND " +
            STEP_READ_OR_RESUMABLE + ") " +
            "OR EXISTS (SELECT 1 FROM session WHERE textId = :textId)",
    )
    suspend fun hasSessions(textId: String): Boolean

    /**
     * Para la biblioteca, en una sola consulta: por cada texto que algún paso empezó a leer, cuándo
     * empezó la última lectura, acabada o no, cuántos trozos distintos quedaron leídos
     * ([completedSegmentIds]: pasos con `segmentId` completados o continuaciones terminadas,
     * [FINISHED_CHUNK]) y si algún paso completado leyó el texto entero sin trozo (las sesiones de la
     * fase 1). Esa última sigue mirando solo `completed`: describe las lecturas de la fase 1, y no hubo
     * continuaciones terminadas hasta la v11. Un texto sin pasos no sale; los pasos que no leen (sin
     * `textId`) tampoco, ni los que todavía no han empezado (sin `startedAt`): un texto que solo está en
     * el plan de una sesión no se ha leído.
     */
    @Query(
        "SELECT textId, MAX(startedAt) AS lastReadAt, " +
            "COUNT(DISTINCT CASE WHEN " + FINISHED_CHUNK + " THEN segmentId END) AS completedSegments, " +
            "MAX(CASE WHEN completed = 1 AND segmentId IS NULL THEN 1 ELSE 0 END) AS readWholeBeforeChunks " +
            "FROM session_step WHERE textId IS NOT NULL AND startedAt IS NOT NULL GROUP BY textId",
    )
    fun observeReadingSummaries(): Flow<List<TextReadingRow>>

    // --- el lector cómodo (v12, fase 11) ---
    //
    // Como las demás de este apartado, leen los **pasos** y no `session`: una sesión del lector cómodo es
    // una `READING` cuyo paso 0 es su espejo (G580), así que hoy las dos tablas dan lo mismo, y leyendo los
    // pasos estas consultas siguen diciendo la verdad el día que un plan lleve un paso en páginas. Van por
    // el índice `session_step(textId)`.

    /**
     * El tiempo activo leído en páginas de un texto (G578, la ficha), en milisegundos y al día: la suma de
     * `activeMillis` de sus pasos `COMFORT` **ya cerrados** (`DONE`, que en un espejo es «su sesión se
     * cerró»). 0 si no hay ninguno: ninguna lectura en páginas **cerrada**; la que sigue abierta no cuenta
     * hasta cerrarse.
     *
     * Solo los cerrados, para que el número no cambie a cada fragmento guardado; el tiempo de una sesión
     * que se queda abierta llega igual al cerrarla el barrido de los 30 minutos. Es tiempo y nunca un WPM
     * (CLAUDE.md, regla 2): leer en páginas no se mide.
     */
    @Query(
        "SELECT COALESCE(SUM(activeMillis), 0) FROM session_step " +
            "WHERE textId = :textId AND mode = 'COMFORT' AND status = 'DONE'",
    )
    fun comfortActiveMillisOf(textId: String): Flow<Long>

    /**
     * Los [limit] fragmentos `COMFORT` más recientes de un texto, el último primero, con sus palabras y su
     * tiempo activo: de ahí sale el ritmo de **este libro en páginas** con que se estima «aprox. N min de
     * capítulo» (G608). Son fragmentos y no sesiones porque esa estimación descarta los que van fuera de 50
     * a 1.000 palabras por minuto —una página dejada abierta, un salto que se coló— y suma los demás hasta
     * tener bastantes palabras; los umbrales son de `:domain`, no de esta consulta.
     *
     * De cualquier sesión, **cerrada o no**: la estimación cuenta también lo leído en la que está abierta.
     * El texto es el del paso del fragmento (`session_step`), porque `session_block` no lo guarda; el
     * fragmento se reconoce por su propio modo. Va por `session_step(textId)` y, de ahí, por
     * `session_block(sessionId, stepIndex)`.
     */
    @Query(
        "SELECT b.sessionId AS sessionId, b.wordsPresented AS wordsPresented, b.activeMillis AS activeMillis, " +
            "b.endedAt AS endedAt FROM session_block AS b " +
            "JOIN session_step AS st ON st.sessionId = b.sessionId AND st.stepIndex = b.stepIndex " +
            "WHERE st.textId = :textId AND b.mode = 'COMFORT' " +
            "ORDER BY b.endedAt DESC, b.sessionId DESC, b.orderIndex DESC LIMIT :limit",
    )
    suspend fun recentComfortReadingOf(
        textId: String,
        limit: Int,
    ): List<ComfortFragmentRow>

    // --- pasos (v7, docs/03 §2.4) ---

    @Insert
    suspend fun insertSteps(steps: List<SessionStepEntity>)

    /** El paso 0 del espejo: lo crea si no está (una fila escrita a mano en una prueba) y si no, lo sustituye. */
    @Upsert
    suspend fun upsertStep(step: SessionStepEntity)

    /** Devuelve las filas cambiadas: 0 si el paso no existe. */
    @Update
    suspend fun updateStep(step: SessionStepEntity): Int

    @Query("SELECT * FROM session_step WHERE sessionId = :sessionId ORDER BY stepIndex")
    suspend fun stepsOf(sessionId: String): List<SessionStepEntity>

    @Query("SELECT * FROM session_step WHERE sessionId = :sessionId AND stepIndex = :stepIndex")
    suspend fun step(
        sessionId: String,
        stepIndex: Int,
    ): SessionStepEntity?

    @Query("SELECT * FROM session_step WHERE sessionId = :sessionId ORDER BY stepIndex")
    fun observeSteps(sessionId: String): Flow<List<SessionStepEntity>>

    /**
     * Los pasos cuya comprensión cuenta para el nivel (`forLevel`, docs/04 §6.6), de todas
     * las sesiones, al día: lo que la pantalla de niveles cruza con las sesiones. Sin índice propio: la
     * tabla tiene un paso por sesión de un texto y once por sesión completa.
     */
    @Query("SELECT * FROM session_step WHERE forLevel = 1 ORDER BY sessionId, stepIndex")
    fun observeForLevelSteps(): Flow<List<SessionStepEntity>>

    /** Una sesión con todos sus pasos, o nada. */
    @Transaction
    suspend fun insertWithSteps(
        session: SessionEntity,
        steps: List<SessionStepEntity>,
    ) {
        insert(session)
        insertSteps(steps)
    }

    /**
     * La sesión al día y su paso 0 con ella, o nada: el espejo de una sesión `READING`
     * (docs/03 §2.4). [mirror] recibe el paso 0 que hay —null si no hay ninguno— y
     * devuelve el que tiene que quedar; se lee dentro de la transacción, así que ninguna otra
     * escritura se cuela entre la lectura y la escritura. Si la sesión no existe no escribe nada,
     * como `update`.
     */
    @Transaction
    suspend fun updateMirrored(
        session: SessionEntity,
        mirror: (SessionStepEntity?) -> SessionStepEntity,
    ) {
        if (update(session) == 0) return
        val step = mirror(step(session.id, MIRROR_STEP))
        check(step.sessionId == session.id && step.stepIndex == MIRROR_STEP) { "el espejo es el paso 0 de su sesión" }
        upsertStep(step)
    }

    @Insert
    suspend fun insertBlock(block: SessionBlockEntity)

    @Insert
    suspend fun insertSegments(segments: List<BlockSegmentEntity>)

    @Insert
    suspend fun insertEvents(events: List<InteractionEventEntity>)

    /**
     * Un bloque se guarda entero o no se guarda: con sus segmentos y eventos, y la sesión al día.
     * Sus muestras de timing van a otra base, `timing.db` ([TimingDao.insertSamples]). Es la escritura
     * de una sesión **con plan** que no toca sus pasos; la de una `READING` es [saveBlockMirrored].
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

    /** [saveBlock] de una sesión `READING`: además, su paso 0 al día ([updateMirrored]), en la misma transacción. */
    @Transaction
    suspend fun saveBlockMirrored(
        session: SessionEntity,
        mirror: (SessionStepEntity?) -> SessionStepEntity,
        block: SessionBlockEntity,
        segments: List<BlockSegmentEntity>,
        events: List<InteractionEventEntity>,
    ) {
        updateMirrored(session, mirror)
        insertBlock(block)
        insertSegments(segments)
        insertEvents(events)
    }

    /**
     * Un fragmento de un paso, con sus segmentos y eventos, y el paso al día, o nada. Falla si el paso
     * no existe —un fragmento de un paso que no está en el plan no tendría de qué colgar— o si ya no
     * está pendiente: quien guarda lee el paso fuera de la transacción y escribe la fila entera, así que
     * un fragmento que llega después de cerrarlo lo devolvería a `PENDING`. Por eso se relee aquí dentro.
     */
    @Transaction
    suspend fun saveStepBlock(
        step: SessionStepEntity,
        block: SessionBlockEntity,
        segments: List<BlockSegmentEntity>,
        events: List<InteractionEventEntity>,
    ) {
        val stored = step(step.sessionId, step.stepIndex)
            ?: error("el paso ${step.stepIndex} de ${step.sessionId} no existe")
        check(stored.status == StepStatus.PENDING) {
            "el paso ${step.stepIndex} de ${step.sessionId} ya está ${stored.status}: no admite más fragmentos"
        }
        updateStep(step)
        insertBlock(block)
        insertSegments(segments)
        insertEvents(events)
    }

    /**
     * [saveStepBlock] y la sesión al día, o nada: un fragmento de un paso de una sesión con plan suma
     * a la vez a los agregados de su paso y a los de su sesión (`RecordStepBlock`, fase 6). Falla si
     * la sesión o el paso no existen, si el paso ya no está pendiente o si la sesión ya se cerró: la
     * fila de la sesión se leyó fuera de la transacción, y escribirla abierta después de que «Salir» o
     * el barrido la cerraran la reabriría, y el siguiente cierre la sumaría otra vez al perfil.
     */
    @Transaction
    suspend fun saveStepBlockAndSession(
        session: SessionEntity,
        step: SessionStepEntity,
        block: SessionBlockEntity,
        segments: List<BlockSegmentEntity>,
        events: List<InteractionEventEntity>,
    ) {
        val stored = get(session.id) ?: error("la sesión ${session.id} no existe")
        check(stored.endedAt == null) { "la sesión ${session.id} ya se cerró: no admite más fragmentos" }
        update(session)
        saveStepBlock(step, block, segments, events)
    }

    /** Varios pasos al día, todos o ninguno. Falla si alguno no existe. */
    @Transaction
    suspend fun updateSteps(steps: List<SessionStepEntity>) {
        steps.forEach { check(updateStep(it) == 1) { "el paso ${it.stepIndex} de ${it.sessionId} no existe" } }
    }

    @Insert
    suspend fun insertAnswers(answers: List<AnswerEntity>)

    /**
     * Las respuestas de un paso de preguntas, el paso y los que cambian con él ([others]: la lectura
     * con su comprensión, la retención con sus preguntas), todo o nada. Devuelve false sin escribir
     * nada si el paso ya no está pendiente: completarlo dos veces —la app murió después de guardar y
     * antes de seguir— puntuaría dos veces las mismas preguntas.
     */
    @Transaction
    suspend fun completeQuestionStep(
        step: SessionStepEntity,
        answers: List<AnswerEntity>,
        others: List<SessionStepEntity>,
    ): Boolean {
        val stored = step(step.sessionId, step.stepIndex)
            ?: error("el paso ${step.stepIndex} de ${step.sessionId} no existe")
        if (stored.status != StepStatus.PENDING) return false
        insertAnswers(answers)
        updateSteps(listOf(step) + others)
        return true
    }

    /**
     * Todas las filas, para la exportación (docs/03 §5). Es la única consulta que no filtra por nada:
     * un paquete de investigación que se dejara filas fuera describiría otro entrenamiento.
     */
    @Query("SELECT * FROM session ORDER BY startedAt")
    suspend fun allForExport(): List<SessionEntity>

    /**
     * Todas las filas, para la exportación (docs/03 §5). Es la única consulta que no filtra por nada:
     * un paquete de investigación que se dejara filas fuera describiría otro entrenamiento.
     */
    @Query("SELECT * FROM session_step ORDER BY sessionId, stepIndex")
    suspend fun allStepsForExport(): List<SessionStepEntity>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que
     * vuelve de una copia no es más reciente que la que hay, es más vieja, y los datos del usuario
     * son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreSessions(sessions: List<SessionEntity>): List<Long>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que
     * vuelve de una copia no es más reciente que la que hay, es más vieja, y los datos del usuario
     * son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreSteps(steps: List<SessionStepEntity>): List<Long>
}

/**
 * Lecturas de bloques, segmentos y eventos. Se escriben con [SessionDao.saveBlock]; las muestras
 * de timing y su poda están en [TimingDao], sobre `timing.db`.
 */
@Suppress("TooManyFunctions") // un DAO por agregado: los fragmentos y lo que cuelga de ellos
@Dao
interface BlockDao {
    @Query("SELECT * FROM session_block WHERE sessionId = :sessionId ORDER BY orderIndex")
    suspend fun blocksOf(sessionId: String): List<SessionBlockEntity>

    /**
     * La última palabra a la que llegó el fragmento **más reciente** que leyó [segmentId], de cualquier
     * paso de cualquier sesión (v11, fase 9): de aquí sale el marcador de «Seguir leyendo», que no es una
     * columna sino lo que ya se guarda (docs/10 §70d). El más reciente por su cierre (`endedAt`, reloj de
     * pared) y, con el mismo instante, el de orden mayor dentro de su sesión. Los fragmentos sin palabra
     * (`endWordIndex` = -1, `RecordBlock.NO_WORD`) no cuentan: no dicen dónde se quedó nadie. null si no
     * hay ninguno.
     *
     * El trozo es el del **paso** y no el de la sesión: así también lo encuentra en el paso de una sesión
     * con plan, cuya fila no nombra ningún trozo. Va por el índice `session_step(segmentId)` y, de ahí,
     * por `session_block(sessionId, stepIndex)`.
     */
    @Query(
        "SELECT b.endWordIndex FROM session_block AS b " +
            "JOIN session_step AS st ON st.sessionId = b.sessionId AND st.stepIndex = b.stepIndex " +
            "WHERE st.segmentId = :segmentId AND b.endWordIndex >= 0 " +
            "ORDER BY b.endedAt DESC, b.orderIndex DESC LIMIT 1",
    )
    suspend fun lastEndWordOfSegment(segmentId: String): Int?

    @Query("SELECT * FROM block_segment WHERE blockId = :blockId ORDER BY segmentIndex")
    suspend fun segmentsOf(blockId: String): List<BlockSegmentEntity>

    @Query("SELECT * FROM interaction_event WHERE blockId = :blockId ORDER BY segmentIndex, atOffsetNanos")
    suspend fun eventsOf(blockId: String): List<InteractionEventEntity>

    /**
     * Todas las filas, para la exportación (docs/03 §5). Es la única consulta que no filtra por nada:
     * un paquete de investigación que se dejara filas fuera describiría otro entrenamiento.
     */
    @Query("SELECT * FROM session_block ORDER BY sessionId, orderIndex")
    suspend fun allForExport(): List<SessionBlockEntity>

    /**
     * Todas las filas, para la exportación (docs/03 §5). Es la única consulta que no filtra por nada:
     * un paquete de investigación que se dejara filas fuera describiría otro entrenamiento.
     */
    @Query("SELECT * FROM block_segment ORDER BY blockId, segmentIndex")
    suspend fun allSegmentsForExport(): List<BlockSegmentEntity>

    /**
     * Todas las filas, para la exportación (docs/03 §5). Es la única consulta que no filtra por nada:
     * un paquete de investigación que se dejara filas fuera describiría otro entrenamiento.
     */
    @Query("SELECT * FROM interaction_event ORDER BY blockId, atOffsetNanos")
    suspend fun allEventsForExport(): List<InteractionEventEntity>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que
     * vuelve de una copia no es más reciente que la que hay, es más vieja, y los datos del usuario
     * son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreBlocks(blocks: List<SessionBlockEntity>): List<Long>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que
     * vuelve de una copia no es más reciente que la que hay, es más vieja, y los datos del usuario
     * son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreBlockSegments(segments: List<BlockSegmentEntity>): List<Long>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que
     * vuelve de una copia no es más reciente que la que hay, es más vieja, y los datos del usuario
     * son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreEvents(events: List<InteractionEventEntity>): List<Long>

    /**
     * Los fragmentos que **ya tienen eventos**, para restaurar sin duplicar: `interaction_event`
     * tiene clave primaria autogenerada y un `IGNORE` no la distingue.
     */
    @Query("SELECT DISTINCT blockId FROM interaction_event")
    suspend fun blockIdsWithEvents(): List<String>
}
