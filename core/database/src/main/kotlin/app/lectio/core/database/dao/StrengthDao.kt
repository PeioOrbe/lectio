package app.lectio.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import app.lectio.core.database.entity.BodyWeightEntity
import app.lectio.core.database.entity.StrengthDoubtEntity
import app.lectio.core.database.entity.StrengthRepEntity
import app.lectio.core.database.entity.StrengthSessionDetail
import app.lectio.core.database.entity.StrengthSessionEntity
import app.lectio.core.database.entity.StrengthSessionWithSets
import app.lectio.core.database.entity.StrengthSetEntity
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthUploadState
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * Las cinco tablas de la fuerza, en `strength.db` ([app.lectio.core.database.StrengthDatabase], docs/03 §7). Quien
 * las usa es `:data:strength`, el único dueño de la base (G775); el volcado y la restauración llegan a ellas por su
 * puerto, `StrengthBackup`.
 *
 * **Nada de aquí quita un registro.** Lo único que borra es [deleteSetsOf], y solo dentro de [replaceSets], que
 * sustituye las series de una sesión en la misma transacción. Quitar una sesión no está especificado —el encargo
 * borra el vídeo, no la fila— y sería la única operación capaz de destruir un entrenamiento que no se puede repetir
 * (CLAUDE.md, regla 3).
 */
@Dao
// Una base, un DAO, como `TimingDao`: las cinco tablas se escriben juntas —la sustitución de las series, la
// restauración— y partirlo dejaría las consultas de una misma escritura en varios sitios donde buscarlas.
@Suppress("TooManyFunctions")
interface StrengthDao {
    // --- escritura ---

    /** **ABORT**, como toda inserción que no viene de una copia: una sesión con este `id` ya escrita se queda. */
    @Insert
    suspend fun insertSession(session: StrengthSessionEntity)

    /** Cuántas filas cambió: 1, o 0 si la sesión no existe. */
    @Update
    suspend fun updateSession(session: StrengthSessionEntity): Int

    @Insert
    suspend fun insertDoubt(doubt: StrengthDoubtEntity)

    /** Cuántas filas cambió: 1, o 0 si la duda no existe. */
    @Update
    suspend fun updateDoubt(doubt: StrengthDoubtEntity): Int

    @Insert
    suspend fun insertBodyWeight(entry: BodyWeightEntity)

    /**
     * Las series de una sesión, con sus reps, **sustituidas enteras o nada** (G771): borra las que había —sus reps
     * caen en cascada— y escribe [sets] y [reps]. Es lo que hará la pasada del fichero (capa C): sus series no se
     * casan una a una con las del directo, las sustituyen. **El directo no la usa**: escribe serie a serie, cada una
     * al cerrarse, con [closeSet].
     *
     * **Quien observa la sesión ve las de antes o las de después, nunca unas series con las reps de otras** (capa E,
     * G826): todo va en esta transacción, y cada emisión de [observeSessionsSince] y [observeSessionDetail] sale de
     * una sola lectura, en la suya. Leer las series y las reps con dos flujos separados podría juntar las nuevas con
     * las viejas, y el motor las rechaza (`SessionRecords`).
     *
     * **Las dudas no se tocan.** No cuelgan de la serie, así que lo que el usuario contestó sigue ahí aunque la
     * serie por la que se le preguntó ya no exista (`StrengthDoubtEntity`). Tampoco el analizador de la sesión: el de
     * las series nuevas lo escribe quien las trae (G779). Ni los clips: las series nuevas traen los suyos, o ninguno,
     * y los del PC siguen allí con su nombre.
     *
     * Las series tienen que ser de [sessionId] y las reps, de esas series: lo contrario se rechaza antes de
     * escribir. Una serie cuyo `id` ya está en otra sesión, o dos en el mismo puesto, hacen fallar la inserción y
     * con ella la transacción: lo que había se queda.
     */
    @Transaction
    suspend fun replaceSets(
        sessionId: String,
        sets: List<StrengthSetEntity>,
        reps: List<StrengthRepEntity>,
    ) {
        require(sets.all { it.sessionId == sessionId }) { "las series nuevas de $sessionId tienen que ser suyas" }
        val setIds = sets.map { it.id }.toSet()
        require(reps.all { it.setId in setIds }) { "las reps nuevas de $sessionId tienen que ser de sus series" }
        deleteSetsOf(sessionId)
        insertSets(sets)
        insertReps(reps)
    }

    /** Solo para [replaceSets]: sin escribir las nuevas en la misma transacción, la sesión se quedaría sin series. */
    @Query("DELETE FROM strength_set WHERE sessionId = :sessionId")
    suspend fun deleteSetsOf(sessionId: String): Int

    /** **ABORT**, para que [replaceSets] falle entera si una serie choca. */
    @Insert
    suspend fun insertSets(sets: List<StrengthSetEntity>)

    /** **ABORT**, como [insertSets]. */
    @Insert
    suspend fun insertReps(reps: List<StrengthRepEntity>)

    // --- la sesión que se graba y se sube (fase 12, capa B; contrato de la capa B, §4.6) ---
    // Escrituras puntuales, cada una de sus columnas y nada más: la grabación y la subida corren a la vez sobre la
    // misma fila, y escribirla entera desde una ([updateSession]) pisaría lo que acaba de escribir la otra. Las tres
    // escrituras devuelven las filas cambiadas: 1, o 0 si la sesión no existe. Nada de esto cambia el esquema ni el
    // `1.json`: son consultas, no columnas.

    /**
     * Las sesiones sin cerrar (`endedAt` nulo), de la más antigua a la más reciente: la que se graba ahora y las que
     * dejó abiertas un proceso que murió, que `CloseInterruptedStrengthSessions` cierra en este orden.
     */
    @Query("SELECT * FROM strength_session WHERE endedAt IS NULL ORDER BY startedAt, id")
    suspend fun openSessions(): List<StrengthSessionEntity>

    /**
     * Las [limit] más recientes por `startedAt`, de la más nueva a la más vieja, al día: las últimas de la sección.
     * Con el mismo orden que [observeSessions], para que las dos listas no se contradigan. **Un [limit] negativo,
     * en SQLite, no limita nada**: quien llama no lo pasa (`RoomStrengthSessions` lo rechaza antes).
     */
    @Query("SELECT * FROM strength_session ORDER BY startedAt DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<StrengthSessionEntity>>

    /** Los cortes del directo, que la grabación guarda según los cuenta (G808). */
    @Query("UPDATE strength_session SET liveGapCount = :count WHERE id = :id")
    suspend fun setLiveGapCount(
        id: String,
        count: Int,
    ): Int

    /**
     * El cierre: cuándo y por qué, la duración del vídeo y si hace falta subirlo (§4.3). Escribe aunque la sesión ya
     * estuviera cerrada, a propósito: quien para en orden sabe más que el cierre de una interrumpida.
     */
    @Query(
        """
        UPDATE strength_session
        SET endedAt = :endedAt, endReason = :endReason, recordedDurationMicros = :recordedDurationMicros,
            uploadState = :uploadState
        WHERE id = :id
        """,
    )
    suspend fun finish(
        id: String,
        endedAt: Instant,
        endReason: StrengthEndReason,
        recordedDurationMicros: Long?,
        uploadState: StrengthUploadState,
    ): Int

    /** Cómo va la subida de la grabación al PC (§4.4): su estado, los intentos y el último fallo con su hora. */
    @Query(
        """
        UPDATE strength_session
        SET uploadState = :state, uploadAttempts = :attempts, uploadLastError = :lastError,
            uploadLastAttemptAt = :lastAttemptAt
        WHERE id = :id
        """,
    )
    suspend fun setUpload(
        id: String,
        state: StrengthUploadState,
        attempts: Int,
        lastError: String?,
        lastAttemptAt: Instant?,
    ): Int

    /**
     * Las sesiones **cerradas** con la subida `PENDING`, de la más antigua a la más reciente, todas y sin tope: las que
     * `CloseInterruptedStrengthSessions` mira por si su grabación ya no está en la tableta —restaurada en otra, por
     * ejemplo—, que entonces se da por perdida sin esperar al PC (L5-3). Una abierta no sale: su fichero es de la
     * grabación.
     */
    @Query(
        """
        SELECT * FROM strength_session WHERE endedAt IS NOT NULL AND uploadState = 'PENDING'
        ORDER BY startedAt, id
        """,
    )
    suspend fun closedPendingUploads(): List<StrengthSessionEntity>

    // --- la sesión en vivo (fase 12, capa D, G816) ---
    // Lo que escribe la sesión en vivo mientras se graba, al parar y al contestar después: el analizador en cuanto
    // llega; cada serie al cerrarse, con sus reps y sus dudas; las respuestas, solo lo que cambian; y el final. De la
    // sesión, como en la capa B, solo sus columnas —el analizador, `unreliable`, el registro—, porque la subida escribe
    // la misma fila a la vez. Y de una serie, tampoco la fila entera: sus clips los escribe a la vez la pasada de las
    // definitivas ([setClip]). En el SQL los enums van por su nombre, que es como los guarda Room (G433). Nada de esto
    // cambia el esquema ni el `1.json`.

    /**
     * Una serie cerrada, sus reps y sus dudas, **enteras o nada**; y, si la sesión todavía no tiene analizador, el de
     * esta serie, que es el que dio todas las que tiene (G779). Normalmente ya lo tiene —la sesión en vivo lo apunta en
     * cuanto llega ([setAnalyzerIfNone])—, y esto queda por si aquella escritura no se pudo hacer. Con uno ya puesto no
     * lo cambia aunque [analyzerId] sea otro: qué hacer con una conexión de otro analizador lo decide `:domain`, que no
     * escribe sus series.
     *
     * Las reps tienen que ser de la serie, y las dudas, de la serie y de su sesión, con el inicio de la serie con que
     * se vuelven a casar (`setStartMicros`, G771): lo contrario se rechaza antes de escribir. **ABORT** en las tres
     * inserciones: una serie cuyo id o cuyo puesto ya están, una rep repetida o una duda con un id que ya está hacen
     * fallar la transacción entera, y de esta serie no queda nada.
     */
    @Transaction
    suspend fun closeSet(
        set: StrengthSetEntity,
        reps: List<StrengthRepEntity>,
        doubts: List<StrengthDoubtEntity>,
        analyzerId: String,
        analyzerThresholdsHash: String,
    ) {
        require(reps.all { it.setId == set.id }) { "las reps de la serie ${set.id} tienen que ser suyas" }
        require(
            doubts.all { it.sessionId == set.sessionId && it.setId == set.id && it.setStartMicros == set.startMicros },
        ) { "las dudas de la serie ${set.id} tienen que ser suyas: su sesión, su id y su inicio" }
        insertSets(listOf(set))
        insertReps(reps)
        doubts.forEach { insertDoubt(it) }
        setAnalyzerIfNone(set.sessionId, analyzerId, analyzerThresholdsHash)
    }

    /**
     * El analizador de una sesión que todavía no tiene ninguno (G779); con uno puesto, nada. Las dos columnas van
     * juntas. Devuelve las filas cambiadas: 1, o 0 si la sesión no está o ya tenía analizador.
     *
     * **Lo escribe la sesión en vivo en cuanto llega el primero** (L2-9), aunque todavía no haya ninguna serie: así una
     * sesión analizada sin series no se toma por una sin analizar, y una del modo de prueba sin series se sabe que lo
     * es. Antes solo se escribía con la primera serie o al hacer definitivo el registro (G779, «nulo solo mientras no
     * hay ninguna»), y una sesión sin series se quedaba sin decir qué análisis dijo que no había ninguna. [closeSet] y
     * [markDefinitive] lo siguen poniendo si falta —si aquella escritura falló—, y por eso «solo si no hay ninguno»
     * está escrito aquí, una vez: el primero que se escribe se queda, y uno en conflicto (G819) no cambia nada.
     */
    @Query(
        """
        UPDATE strength_session SET analyzerId = :analyzerId, analyzerThresholdsHash = :analyzerThresholdsHash
        WHERE id = :id AND analyzerId IS NULL
        """,
    )
    suspend fun setAnalyzerIfNone(
        id: String,
        analyzerId: String,
        analyzerThresholdsHash: String,
    ): Int

    /**
     * Una respuesta, en la serie [id]: **solo lo que una respuesta puede cambiar** (`AnswerRules`) —el ejercicio, las
     * reps y la carga con sus orígenes, y lo leído de la carga, que cambia al pasar de dominadas a una barra o al
     * revés—, y nada más (L1-1). Ni sus clips (`clipName`, `clipSha256`), que los escribe a la vez la pasada de las
     * definitivas ([setClip]), ni sus instantes, ni lo que detectó el PC de las reps, ni sus confianzas.
     *
     * Antes era la fila entera (`@Update`), escrita desde la copia en memoria de la sesión en vivo, que nació sin clip:
     * una respuesta que llegaba después de guardar el clip lo borraba, y con la grabación ya borrada en el PC y en la
     * tableta no había de dónde volver a cortarlo. Cuántas filas cambió: 1, o 0 si la serie no existe.
     */
    @Query(
        """
        UPDATE strength_set
        SET exercise = :exercise, exerciseOrigin = :exerciseOrigin, repCount = :repCount,
            repCountOrigin = :repCountOrigin, loadKg = :loadKg, loadOrigin = :loadOrigin,
            detectedLoadKg = :detectedLoadKg, loadConfidence = :loadConfidence, discsRead = :discsRead
        WHERE id = :id
        """,
    )
    @Suppress("LongParameterList") // las nueve columnas que cambia una respuesta, cada una con su nombre
    suspend fun answerSet(
        id: String,
        exercise: StrengthExercise?,
        exerciseOrigin: FieldOrigin,
        repCount: Int,
        repCountOrigin: FieldOrigin,
        loadKg: Double?,
        loadOrigin: LoadOrigin,
        detectedLoadKg: Double?,
        loadConfidence: Double?,
        discsRead: String?,
    ): Int

    /**
     * Una respuesta aplicada a una serie y a su tramo arrastrado (capa C2a): [answerSet] de cada una, **en una
     * transacción**, para que la carga de una serie y la de las que llevan sus mismos discos no se separen si algo
     * falla a mitad. De cada fila, solo sus nueve columnas: ni el clip, ni los instantes, ni lo detectado de las reps.
     * Una que no está no cambia nada. Devuelve cuántas filas cambió.
     */
    @Transaction
    suspend fun answerSets(sets: List<StrengthSetEntity>): Int = sets.sumOf { set ->
        answerSet(
            id = set.id,
            exercise = set.exercise,
            exerciseOrigin = set.exerciseOrigin,
            repCount = set.repCount,
            repCountOrigin = set.repCountOrigin,
            loadKg = set.loadKg,
            loadOrigin = set.loadOrigin,
            detectedLoadKg = set.detectedLoadKg,
            loadConfidence = set.loadConfidence,
            discsRead = set.discsRead,
        )
    }

    /**
     * Las dudas de una sesión que todavía se pueden contestar (`PENDING`), por el inicio de su serie y luego por su
     * id. Es un orden estable y nada más: en qué orden se preguntan lo decide `:domain`.
     */
    @Query(
        """
        SELECT * FROM strength_doubt WHERE sessionId = :sessionId AND outcome = 'PENDING'
        ORDER BY setStartMicros, id
        """,
    )
    suspend fun pendingDoubtsOf(sessionId: String): List<StrengthDoubtEntity>

    /**
     * Las pendientes de una sesión, cerradas como `UNANSWERED` —ya no se pueden contestar, y lo que preguntaban queda
     * «sin confirmar» (G816)— y sin hora de respuesta. Las demás no se tocan. Devuelve cuántas cerró.
     */
    @Query(
        """
        UPDATE strength_doubt SET outcome = 'UNANSWERED', answeredAt = NULL
        WHERE sessionId = :sessionId AND outcome = 'PENDING'
        """,
    )
    suspend fun closePendingDoubts(sessionId: String): Int

    /**
     * Las sesiones que tienen alguna duda `PENDING`, cada una una vez, de la más antigua a la más reciente, como
     * [openSessions]. Una duda cuelga siempre de su sesión, así que todas están.
     */
    @Query(
        """
        SELECT id FROM strength_session
        WHERE id IN (SELECT sessionId FROM strength_doubt WHERE outcome = 'PENDING')
        ORDER BY startedAt, id
        """,
    )
    suspend fun sessionsWithPendingDoubts(): List<String>

    /** «Poco fiable» (docs/04 §9.2): las dudas del detector pasaron del tope. 1, o 0 si la sesión no existe. */
    @Query("UPDATE strength_session SET unreliable = 1 WHERE id = :id")
    suspend fun setUnreliable(id: String): Int

    /**
     * El registro, definitivo desde [at], y el analizador si la sesión no tenía ninguno —una sesión definitiva sin
     * series también dice qué análisis dijo que no había ninguna; normalmente ya lo tiene desde que llegó
     * ([setAnalyzerIfNone]), y esto queda por si aquella escritura falló—, en una transacción. El que ya había no se
     * pisa: es el de las series que hay (G779). Devuelve las filas cambiadas: 1, o 0 si la sesión no existe.
     */
    @Transaction
    suspend fun markDefinitive(
        id: String,
        at: Instant,
        analyzerId: String,
        analyzerThresholdsHash: String,
    ): Int {
        setAnalyzerIfNone(id, analyzerId, analyzerThresholdsHash)
        return setDefinitive(id, at)
    }

    /** Solo para [markDefinitive], que pone el analizador en la misma transacción. */
    @Query("UPDATE strength_session SET registryState = 'DEFINITIVE', definitiveAt = :at WHERE id = :id")
    suspend fun setDefinitive(
        id: String,
        at: Instant,
    ): Int

    // --- la pasada del fichero (fase 12, capa C; contrato de la capa C1 §3.3) ---
    // Lo que escribe `ApplyFilePass` cuando el PC ha analizado la grabación subida entera: las sesiones que la
    // esperan, y la pasada entera en una transacción. Nada de esto cambia el esquema ni el `1.json`: son consultas.

    /**
     * Las sesiones **cerradas**, con la subida `DONE` y el registro `PROVISIONAL`, de la más antigua a la más reciente:
     * las que esperan la pasada del fichero. Qué hacer con las del modo de prueba lo decide `:domain`.
     */
    @Query(
        """
        SELECT * FROM strength_session
        WHERE endedAt IS NOT NULL AND uploadState = 'DONE' AND registryState = 'PROVISIONAL'
        ORDER BY startedAt, id
        """,
    )
    suspend fun awaitingFilePass(): List<StrengthSessionEntity>

    /**
     * La pasada del fichero de [sessionId], **entera o nada**: sus series y sus reps sustituidas ([replaceSets]); las
     * dudas [supersededDoubtIds] que **siguen pendientes**, a `MOOT` —una que alguien contestó mientras tanto no se
     * toca—; las dudas nuevas, [newDoubts]; el analizador de las series nuevas, **este aunque hubiera otro**
     * ([setAnalyzer]): es el que dio las series que quedan (G779); «poco fiable» si [unreliable], sin quitarlo nunca; y
     * el registro definitivo desde [definitiveAt], si no es null.
     *
     * Las dudas nuevas tienen que ser de la sesión y de sus series nuevas, con el inicio de su serie: lo contrario se
     * rechaza antes de escribir. **ABORT** en las inserciones, como en [closeSet]: si algo choca, de la pasada no queda
     * nada y lo que había se queda.
     */
    @Transaction
    @Suppress("LongParameterList") // lo que escribe una pasada, cada cosa con su nombre, en una sola transacción
    suspend fun applyFilePass(
        sessionId: String,
        sets: List<StrengthSetEntity>,
        reps: List<StrengthRepEntity>,
        supersededDoubtIds: List<String>,
        newDoubts: List<StrengthDoubtEntity>,
        analyzerId: String,
        analyzerThresholdsHash: String,
        unreliable: Boolean,
        definitiveAt: Instant?,
    ) {
        val starts = sets.associate { it.id to it.startMicros }
        require(newDoubts.all { it.sessionId == sessionId && it.setId?.let(starts::get) == it.setStartMicros }) {
            "las dudas nuevas de $sessionId tienen que ser de sus series nuevas, con su inicio"
        }
        replaceSets(sessionId, sets, reps)
        if (supersededDoubtIds.isNotEmpty()) supersedePendingDoubts(sessionId, supersededDoubtIds)
        newDoubts.forEach { insertDoubt(it) }
        setAnalyzer(sessionId, analyzerId, analyzerThresholdsHash)
        if (unreliable) setUnreliable(sessionId)
        if (definitiveAt != null) setDefinitive(sessionId, definitiveAt)
    }

    /**
     * Solo para [applyFilePass]: de [ids], las de [sessionId] que siguen `PENDING`, a `MOOT` y sin hora de respuesta.
     * Devuelve cuántas cambió.
     */
    @Query(
        """
        UPDATE strength_doubt SET outcome = 'MOOT', answeredAt = NULL
        WHERE sessionId = :sessionId AND id IN (:ids) AND outcome = 'PENDING'
        """,
    )
    suspend fun supersedePendingDoubts(
        sessionId: String,
        ids: List<String>,
    ): Int

    /**
     * Solo para [applyFilePass]: el analizador de la sesión, **aunque tuviera otro**. Las dos columnas van juntas.
     * Devuelve las filas cambiadas: 1, o 0 si la sesión no está.
     */
    @Query(
        """
        UPDATE strength_session SET analyzerId = :analyzerId, analyzerThresholdsHash = :analyzerThresholdsHash
        WHERE id = :id
        """,
    )
    suspend fun setAnalyzer(
        id: String,
        analyzerId: String,
        analyzerThresholdsHash: String,
    ): Int

    // --- lo que queda de una sesión (fase 12, capa E, G826) ---
    // Lo que leen el registro y el panel, y lo que escriben los clips y el borrado del vídeo. **Cada lectura de una
    // sesión con lo suyo es una sola consulta en una transacción** (`@Transaction` con `@Relation`,
    // `StrengthRelations.kt`): la sesión, sus series y las reps de esas series se leen juntas, y un flujo vuelve a
    // emitir, entero, cuando cambia cualquiera de las tres tablas que lee. Las filas de una `@Relation` llegan sin
    // orden: lo pone quien las traduce. Las dos escrituras son puntuales, como las de la capa B: su columna y nada más.
    // Nada de esto cambia el esquema ni el `1.json`.

    /**
     * Las sesiones que empezaron en [from] o después, de la más antigua a la más reciente —y, a igual inicio, por su
     * id—, cada una con sus series y sus reps, al día: lo que lee el panel de las últimas semanas.
     */
    @Transaction
    @Query("SELECT * FROM strength_session WHERE startedAt >= :from ORDER BY startedAt, id")
    fun observeSessionsSince(from: Instant): Flow<List<StrengthSessionWithSets>>

    /** Una sesión con sus series, sus reps y sus dudas, al día: su registro. Null mientras no esté. */
    @Transaction
    @Query("SELECT * FROM strength_session WHERE id = :id")
    fun observeSessionDetail(id: String): Flow<StrengthSessionDetail?>

    /**
     * Las sesiones con el registro definitivo y la grabación de la tableta sin borrar (`videoDeletedAt` nulo), de la
     * más antigua a la más reciente, con sus series y sus reps: las que quedan por ordenar —sus clips y el borrado del
     * vídeo—. Una sin `videoFileName` también sale: qué hacer con ella lo decide `:domain`.
     */
    @Transaction
    @Query(
        """
        SELECT * FROM strength_session WHERE registryState = 'DEFINITIVE' AND videoDeletedAt IS NULL
        ORDER BY startedAt, id
        """,
    )
    suspend fun definitiveWithVideo(): List<StrengthSessionWithSets>

    /**
     * El clip de una serie en el PC: su nombre y su SHA-256, los que dio el corte. Devuelve las filas cambiadas: 1, o 0
     * si la serie ya no está —la pasada del fichero la sustituyó mientras se cortaba—, y entonces no se escribe nada.
     * Una respuesta que llegue después no lo toca ([answerSet]).
     */
    @Query("UPDATE strength_set SET clipName = :name, clipSha256 = :sha256 WHERE id = :setId")
    suspend fun setClip(
        setId: String,
        name: String,
        sha256: String,
    ): Int

    /**
     * La grabación de la tableta ya no está, desde [at]; `videoFileName` se queda, como el nombre de lo que hubo.
     * **Solo la primera vez**: con `videoDeletedAt` ya puesto no se cambia, porque cuándo se borró es lo que pasó la
     * primera. Devuelve las filas cambiadas: 1, o 0 si la sesión no está o ya estaba marcada.
     */
    @Query("UPDATE strength_session SET videoDeletedAt = :at WHERE id = :id AND videoDeletedAt IS NULL")
    suspend fun markVideoDeleted(
        id: String,
        at: Instant,
    ): Int

    // --- lectura ---

    @Query("SELECT * FROM strength_session WHERE id = :id")
    suspend fun session(id: String): StrengthSessionEntity?

    /**
     * Las sesiones, de la más reciente a la más antigua, al día: la lista entera, de la que se llega al registro de
     * cualquiera (capa E). Con el orden de [observeRecent], que son sus primeras.
     */
    @Query("SELECT * FROM strength_session ORDER BY startedAt DESC, id DESC")
    fun observeSessions(): Flow<List<StrengthSessionEntity>>

    /** Las series de una sesión, en su orden. */
    @Query("SELECT * FROM strength_set WHERE sessionId = :sessionId ORDER BY orderIndex")
    suspend fun setsOf(sessionId: String): List<StrengthSetEntity>

    /** Las reps de una serie, en su orden. */
    @Query("SELECT * FROM strength_rep WHERE setId = :setId ORDER BY repIndex")
    suspend fun repsOf(setId: String): List<StrengthRepEntity>

    /**
     * Las dudas de una sesión, en el orden en que se enseñaron. Las que todavía no se han enseñado (`askedAt`
     * nulo) van **delante**: SQLite ordena el nulo antes que cualquier valor.
     */
    @Query("SELECT * FROM strength_doubt WHERE sessionId = :sessionId ORDER BY askedAt, id")
    suspend fun doubtsOf(sessionId: String): List<StrengthDoubtEntity>

    /** Los pesos apuntados, del más reciente al más antiguo, al día. */
    @Query("SELECT * FROM body_weight ORDER BY recordedAt DESC, id DESC")
    fun observeBodyWeights(): Flow<List<BodyWeightEntity>>

    /**
     * El instante del último dato que la fuerza escribió, o null si no hay ninguno: la parte de la fuerza de «hubo
     * actividad» (docs/10 §24c), para que un día solo de gimnasio también se copie (G769).
     *
     * **Qué cuenta es una decisión**, y son cinco fechas de pared: empezar y cerrar una sesión (`startedAt`,
     * `endedAt`); que su registro se haga definitivo (`definitiveAt`, que puede llegar días después, con la pasada
     * del fichero); contestar una duda (`answeredAt`, también al terminar o más tarde); y apuntar un peso
     * (`recordedAt`). Las series y las reps no tienen hora de pared —sus instantes son del vídeo (G776)— y se
     * escriben en el directo o en la pasada definitiva, que ya se miran.
     *
     * **Fuera, a propósito:** los intentos de subida y el borrado del vídeo (`uploadLastAttemptAt`,
     * `videoDeletedAt`), que son la cola de la tableta y no hechos del entrenamiento; y `askedAt`, porque enseñar
     * una pregunta sin contestarla no cambia nada de lo medido. **Lo que no se ve desde aquí:** `recordedAt` es la
     * única fecha de un peso, así que, si algún día se puede apuntar uno con otra fecha que la de hoy, ese día no
     * contará como actividad. Y una pasada que sustituyera las series sin hacer definitivo el registro, tampoco.
     *
     * Una sola consulta, sin leer las tablas en memoria: `MAX` se salta los nulos, y sobre nada da nulo.
     */
    @Query(
        """
        SELECT MAX(stamp) FROM (
            SELECT startedAt AS stamp FROM strength_session
            UNION ALL SELECT endedAt FROM strength_session
            UNION ALL SELECT definitiveAt FROM strength_session
            UNION ALL SELECT answeredAt FROM strength_doubt
            UNION ALL SELECT recordedAt FROM body_weight
        ) AS activity
        """,
    )
    suspend fun latestActivityAt(): Instant?

    // --- exportación (docs/03 §5) ---
    // Todas las filas, sin filtrar nada: un paquete de investigación que se dejara filas fuera describiría otro
    // entrenamiento. En un orden estable —por fecha o por su padre, y luego por id o por puesto—, para que el
    // orden de las filas no dependa de cómo las guardó SQLite.

    @Query("SELECT * FROM strength_session ORDER BY startedAt, id")
    suspend fun allSessionsForExport(): List<StrengthSessionEntity>

    @Query("SELECT * FROM strength_set ORDER BY sessionId, orderIndex")
    suspend fun allSetsForExport(): List<StrengthSetEntity>

    @Query("SELECT * FROM strength_rep ORDER BY setId, repIndex")
    suspend fun allRepsForExport(): List<StrengthRepEntity>

    @Query("SELECT * FROM strength_doubt ORDER BY sessionId, id")
    suspend fun allDoubtsForExport(): List<StrengthDoubtEntity>

    @Query("SELECT * FROM body_weight ORDER BY recordedAt, id")
    suspend fun allBodyWeightsForExport(): List<BodyWeightEntity>

    // --- restauración (docs/03 §5) ---

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que vuelve de una
     * copia no es más reciente que la que hay, es más vieja, y los datos del usuario son meses de entrenamiento
     * irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda, **aunque la copia traiga la sesión definitiva
     * y aquí sea provisional** (G781): el informe de la restauración lo cuenta.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde sale el recuento
     * de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreSessions(sessions: List<StrengthSessionEntity>): List<Long>

    /**
     * Como [restoreSessions]. Una serie cuyo puesto (`sessionId`, `orderIndex`) ya está ocupado también da -1: el
     * índice único choca como la clave. Y una cuya sesión no está **no** se salta: `IGNORE` no se aplica a una
     * clave ajena, que hace fallar la inserción entera. Las huérfanas las deja fuera el plan de la restauración.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreSets(sets: List<StrengthSetEntity>): List<Long>

    /** Como [restoreSessions]; una rep sin su serie hace fallar la inserción, como en [restoreSets]. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreReps(reps: List<StrengthRepEntity>): List<Long>

    /** Como [restoreSessions]; una duda sin su sesión hace fallar la inserción, como en [restoreSets]. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreDoubts(doubts: List<StrengthDoubtEntity>): List<Long>

    /** Como [restoreSessions]. Un peso no cuelga de nada: entran todos los que no estén. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreBodyWeights(entries: List<BodyWeightEntity>): List<Long>

    /**
     * Las sesiones que ya están, para la restauración: lo de una sesión entra con ella y solo con ella, así que de
     * estas no se escriben las series, las reps ni las dudas de la copia.
     */
    @Query("SELECT id FROM strength_session")
    suspend fun sessionIds(): List<String>
}
