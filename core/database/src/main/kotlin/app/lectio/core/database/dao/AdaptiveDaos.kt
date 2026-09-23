package app.lectio.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import app.lectio.core.database.entity.AdaptiveStateEntity
import app.lectio.core.database.entity.AdaptiveUpdateEntity
import app.lectio.core.database.entity.FatigueReportEntity
import app.lectio.core.database.entity.LevelProgressEntity
import app.lectio.core.database.entity.UserProfileEntity
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * La fatiga declarada al cerrar cada sesión (docs/03 §2.6). El controlador lee las últimas que había
 * al cerrar cada sesión ([latest]) para modular la velocidad (docs/04 §6.4).
 */
@Dao
interface FatigueDao {
    /**
     * Una por sesión: guardar otra vez la de la misma sesión la sustituye. Es lo que pasa si la app
     * muere entre guardar y volver al inicio y el lector vuelve a rellenarla; `secondsSinceSessionEnd`
     * dice cuándo se rellenó la que quedó.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(report: FatigueReportEntity)

    @Query("SELECT * FROM fatigue_report WHERE sessionId = :sessionId")
    suspend fun get(sessionId: String): FatigueReportEntity?

    /**
     * Las [limit] más recientes rellenadas hasta [upTo] inclusive, la más reciente primero, por
     * cuándo se rellenaron. [upTo] es el corte de la sesión que se cierra: los informes de las
     * posteriores no existían entonces (`fatigueCutoff` en `:domain`).
     */
    @Query("SELECT * FROM fatigue_report WHERE recordedAt <= :upTo ORDER BY recordedAt DESC LIMIT :limit")
    suspend fun latest(
        upTo: Instant,
        limit: Int,
    ): List<FatigueReportEntity>

    /** Todas, la más reciente primero. */
    @Query("SELECT * FROM fatigue_report ORDER BY recordedAt DESC")
    fun observeAll(): Flow<List<FatigueReportEntity>>
}

/**
 * El estado del controlador por bucket y el registro de cada ajuste (docs/03 §2.7 y §6). El
 * bucket es perfil × familia de modo × familia de género (docs/10 §92b); el filtrado por modo o
 * por género concretos, si hace falta, se hace en Kotlin sobre las sesiones.
 */
@Dao
interface AdaptiveDao {
    @Query(
        "SELECT * FROM adaptive_state " +
            "WHERE profileId = :profileId AND modeFamily = :modeFamily AND genreFamily = :genreFamily",
    )
    suspend fun get(
        profileId: String,
        modeFamily: ModeFamily,
        genreFamily: GenreFamily,
    ): AdaptiveStateEntity?

    /** El estado de un bucket se sustituye entero: es una instantánea. El histórico es [insertUpdate]. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: AdaptiveStateEntity)

    /** Todos los buckets con estado, en un orden fijo para que la lista no baile. */
    @Query("SELECT * FROM adaptive_state ORDER BY profileId, modeFamily, genreFamily")
    fun observeAll(): Flow<List<AdaptiveStateEntity>>

    /** Un ajuste se escribe una vez y no se toca: es el registro. Un id repetido falla. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertUpdate(update: AdaptiveUpdateEntity)

    /**
     * El cierre de una sesión en su bucket, entero o nada: el ajuste primero —que es lo que el
     * índice único rechaza si la sesión ya cerró— y el estado después, en la misma transacción.
     * Con dos escrituras sueltas, una muerte del proceso entre las dos dejaba `adaptive_state`
     * avanzado sin la fila que lo protege, y el siguiente cierre de la misma sesión volvía a
     * aplicarla sobre el estado ya avanzado: el índice único solo garantiza «una fila por sesión y
     * bucket» si el estado se escribe con ella (revisión del dominio, fase 5).
     */
    @Transaction
    suspend fun applyOutcome(
        state: AdaptiveStateEntity,
        update: AdaptiveUpdateEntity,
    ) {
        insertUpdate(update)
        upsert(state)
    }

    /**
     * El ajuste que dejó una sesión en un bucket, si lo dejó: hay uno como mucho, por el índice
     * único. Es lo que hace idempotente cerrar una sesión: si la app muere entre guardar el ajuste
     * y volver, la pantalla vuelve a pedirlo y recibe el guardado en vez de recalcular.
     */
    @Query(
        "SELECT * FROM adaptive_update WHERE sessionId = :sessionId " +
            "AND profileId = :profileId AND modeFamily = :modeFamily AND genreFamily = :genreFamily",
    )
    suspend fun updateOf(
        sessionId: String,
        profileId: String,
        modeFamily: ModeFamily,
        genreFamily: GenreFamily,
    ): AdaptiveUpdateEntity?

    /** Los [limit] últimos ajustes de un bucket, el más reciente primero. */
    @Query(
        "SELECT * FROM adaptive_update " +
            "WHERE profileId = :profileId AND modeFamily = :modeFamily AND genreFamily = :genreFamily " +
            "ORDER BY recordedAt DESC LIMIT :limit",
    )
    suspend fun updatesOf(
        profileId: String,
        modeFamily: ModeFamily,
        genreFamily: GenreFamily,
        limit: Int,
    ): List<AdaptiveUpdateEntity>

    /**
     * Los [limit] últimos ajustes de un bucket **con observación** —`observedWpm` no nulo: la
     * sesión se midió y entró en la curva—, el más reciente primero. Son las observaciones que el
     * controlador vio (docs/04 §6.2), que es lo que cuenta como historial del bucket: una sesión
     * medida antes de la v6 no dejó fila y no entra, o `curveActive` y `observationCount` se
     * contradirían desde el primer cierre.
     */
    @Query(
        "SELECT * FROM adaptive_update " +
            "WHERE profileId = :profileId AND modeFamily = :modeFamily AND genreFamily = :genreFamily " +
            "AND observedWpm IS NOT NULL ORDER BY recordedAt DESC LIMIT :limit",
    )
    suspend fun observedUpdatesOf(
        profileId: String,
        modeFamily: ModeFamily,
        genreFamily: GenreFamily,
        limit: Int,
    ): List<AdaptiveUpdateEntity>

    /**
     * Los [limit] últimos ajustes de un bucket que dejaron un punto en la serie de la velocidad
     * sostenible —con observación, con la curva activa y con sostenible—, el más reciente primero.
     * La meseta es una regresión sobre la sostenible de las últimas ocho sesiones (docs/04 §6.5),
     * y una sesión sin medir no tiene sostenible: no ocupa sitio en esa ventana. Pedir las ocho
     * últimas filas y filtrar después dejaba siete puntos con dos sin medir entre ellas, y la
     * meseta —y con ella el sondeo y los consejos de §6.5— no se decidía.
     */
    @Query(
        "SELECT * FROM adaptive_update " +
            "WHERE profileId = :profileId AND modeFamily = :modeFamily AND genreFamily = :genreFamily " +
            "AND observedWpm IS NOT NULL AND curveActive = 1 AND sustainableWpm IS NOT NULL " +
            "ORDER BY recordedAt DESC LIMIT :limit",
    )
    suspend fun sustainableUpdatesOf(
        profileId: String,
        modeFamily: ModeFamily,
        genreFamily: GenreFamily,
        limit: Int,
    ): List<AdaptiveUpdateEntity>

    /** Todos los ajustes de un bucket, el más reciente primero: la serie de la velocidad sostenible. */
    @Query(
        "SELECT * FROM adaptive_update " +
            "WHERE profileId = :profileId AND modeFamily = :modeFamily AND genreFamily = :genreFamily " +
            "ORDER BY recordedAt DESC",
    )
    fun observeUpdates(
        profileId: String,
        modeFamily: ModeFamily,
        genreFamily: GenreFamily,
    ): Flow<List<AdaptiveUpdateEntity>>
}

/**
 * Los nueve niveles (docs/03 §2.8, docs/07 §6). Sus filas existen desde que existe la tabla, así
 * que no hay inserción: solo se leen y se actualizan.
 */
@Dao
interface LevelDao {
    @Query("SELECT * FROM level_progress ORDER BY levelId")
    fun observeAll(): Flow<List<LevelProgressEntity>>

    @Query("SELECT * FROM level_progress WHERE levelId = :levelId")
    suspend fun get(levelId: Int): LevelProgressEntity?

    /** Devuelve las filas cambiadas: 0 si el nivel no existe, que con las nueve filas no debería pasar. */
    @Update
    suspend fun update(level: LevelProgressEntity): Int
}

/** El perfil (docs/03 §2.8). Como los niveles, la fila `"local"` existe desde la tabla y solo se actualiza. */
@Dao
interface ProfileDao {
    @Query("SELECT * FROM user_profile WHERE id = :id")
    fun observe(id: String): Flow<UserProfileEntity?>

    @Query("SELECT * FROM user_profile WHERE id = :id")
    suspend fun get(id: String): UserProfileEntity?

    /** Devuelve las filas cambiadas: 0 si el perfil no existe. */
    @Update
    suspend fun update(profile: UserProfileEntity): Int
}
