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

    /**
     * Todas las filas, para la exportación (docs/03 §5). Es la única consulta que no filtra por nada:
     * un paquete de investigación que se dejara filas fuera describiría otro entrenamiento.
     */
    @Query("SELECT * FROM fatigue_report ORDER BY recordedAt")
    suspend fun allForExport(): List<FatigueReportEntity>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que
     * vuelve de una copia no es más reciente que la que hay, es más vieja, y los datos del usuario
     * son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreReports(reports: List<FatigueReportEntity>): List<Long>
}

/**
 * El estado del controlador por bucket y el registro de cada ajuste (docs/03 §2.7 y §6). El
 * bucket es perfil × familia de modo × familia de género (docs/10 §92b); el filtrado por modo o
 * por género concretos, si hace falta, se hace en Kotlin sobre las sesiones.
 */
@Suppress("TooManyFunctions") // un DAO por agregado: el estado de cada bucket y sus ajustes, en una transacción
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

    /** La racha de fatiga del perfil (docs/10 §137); devuelve las filas cambiadas, 0 si el perfil no existe. */
    @Query("UPDATE user_profile SET fatigueStreak = :streak WHERE id = :profileId")
    suspend fun setFatigueStreak(
        profileId: String,
        streak: Int,
    ): Int

    /**
     * El cierre de una sesión en **todos** sus buckets, entero o nada (docs/04 §6.6): los
     * ajustes primero, en su orden —el índice único rechaza el de un bucket en el que la sesión ya
     * cerró—, los estados después y la racha de fatiga de [profileId] al final; si algo falla, o el
     * perfil no tiene fila, no queda nada. Una sesión con plan toca varios buckets, y el barrido da
     * por aplicada una sesión en cuanto tiene una fila en `adaptive_update`: con una transacción por
     * bucket, una muerte del proceso tras la primera dejaba las demás sin aplicar para siempre. La racha
     * va dentro porque avanza una vez por sesión, y suelta se perdía si el proceso moría antes.
     */
    @Transaction
    suspend fun applySessionOutcome(
        states: List<AdaptiveStateEntity>,
        updates: List<AdaptiveUpdateEntity>,
        profileId: String,
        fatigueStreak: Int,
    ) {
        updates.forEach { insertUpdate(it) }
        states.forEach { upsert(it) }
        check(setFatigueStreak(profileId, fatigueStreak) == 1) {
            "el perfil $profileId no tiene fila: la base no se sembró (docs/03 §2.8)"
        }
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

    /**
     * Los [limit] últimos ajustes de un bucket, el más reciente primero.
     *
     * **A igual `recordedAt` desempata el orden de inserción** (`rowid`), en todas las consultas de
     * esta tabla que ordenan. El barrido aplica muchas sesiones seguidas —la primera vez que corre en
     * la v6, todas las de las fases 1–4— y dos pueden caer en el mismo milisegundo; sin desempate,
     * SQLite las devuelve en cualquier orden, el historial de la curva y la serie de la sostenible
     * dejan de ser los de las sesiones y el «último ajuste» que lee `SuggestedStart` puede no serlo.
     * El orden de inserción es el de aplicación, que el barrido hace por `startedAt`.
     */
    @Query(
        "SELECT * FROM adaptive_update " +
            "WHERE profileId = :profileId AND modeFamily = :modeFamily AND genreFamily = :genreFamily " +
            "ORDER BY recordedAt DESC, rowid DESC LIMIT :limit",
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
            "AND observedWpm IS NOT NULL ORDER BY recordedAt DESC, rowid DESC LIMIT :limit",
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
            "ORDER BY recordedAt DESC, rowid DESC LIMIT :limit",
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
            "ORDER BY recordedAt DESC, rowid DESC",
    )
    fun observeUpdates(
        profileId: String,
        modeFamily: ModeFamily,
        genreFamily: GenreFamily,
    ): Flow<List<AdaptiveUpdateEntity>>

    /**
     * Todas las filas para el volcado de copia de seguridad (docs/03 §5): `lectio-full.json` es de
     * dónde se restaura, y una tabla que no viaje es una tabla que se pierde al cambiar de móvil.
     */
    @Query("SELECT * FROM adaptive_state ORDER BY profileId, modeFamily, genreFamily")
    suspend fun allStatesForExport(): List<AdaptiveStateEntity>

    /**
     * Todas las filas para el volcado de copia de seguridad (docs/03 §5): `lectio-full.json` es de
     * dónde se restaura, y una tabla que no viaje es una tabla que se pierde al cambiar de móvil.
     */
    @Query("SELECT * FROM adaptive_update ORDER BY recordedAt")
    suspend fun allUpdatesForExport(): List<AdaptiveUpdateEntity>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que
     * vuelve de una copia no es más reciente que la que hay, es más vieja, y los datos del usuario
     * son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreStates(states: List<AdaptiveStateEntity>): List<Long>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que
     * vuelve de una copia no es más reciente que la que hay, es más vieja, y los datos del usuario
     * son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreUpdates(updates: List<AdaptiveUpdateEntity>): List<Long>
}

/**
 * Los nueve niveles (docs/03 §2.8, docs/07 §6). Sus filas existen desde que existe la tabla, así
 * que no hay inserción: solo se leen y se cuentan las sesiones en ellos ([commitProgress]).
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

    /** Abre el nivel en [at] solo si seguía cerrado; devuelve las filas cambiadas, 1 si lo abrió esta escritura. */
    @Query("UPDATE level_progress SET unlockedAt = :at WHERE levelId = :levelId AND unlockedAt IS NULL")
    suspend fun unlock(
        levelId: Int,
        at: Instant,
    ): Int

    /** Sube el nivel vigente de [profileId] a [to] solo si seguía en [from]: un cambio a mano no se pisa. */
    @Query("UPDATE user_profile SET currentLevel = :to WHERE id = :profileId AND currentLevel = :from")
    suspend fun promote(
        profileId: String,
        from: Int,
        to: Int,
    ): Int

    /**
     * Cuenta una sesión en su nivel abriendo el siguiente, **entero o nada**: abre [nextLevelId] en
     * [unlockedAt] si seguía cerrado, y si lo abre esta llamada sube el vigente de [profileId] si
     * seguía en el de [progress]; después guarda [progress], y si su nivel no tiene fila falla y no
     * queda nada de lo anterior. Devuelve si esta llamada abrió el siguiente.
     *
     * Eran tres escrituras sueltas desde el dominio, y una muerte del proceso tras abrir el
     * siguiente dejaba el vigente sin subir para siempre: el cierre que se repetía lo encontraba ya
     * abierto, y abrirlo es lo único que sube el vigente (revisión de cierre de la fase 5).
     */
    @Transaction
    suspend fun commitProgress(
        progress: LevelProgressEntity,
        nextLevelId: Int,
        unlockedAt: Instant,
        profileId: String,
    ): Boolean {
        val opened = unlock(nextLevelId, unlockedAt) == 1
        if (opened) promote(profileId, from = progress.levelId, to = nextLevelId)
        check(update(progress) == 1) { "el nivel ${progress.levelId} no tiene fila" }
        return opened
    }

    /**
     * Todas las filas para el volcado de copia de seguridad (docs/03 §5): `lectio-full.json` es de
     * dónde se restaura, y una tabla que no viaje es una tabla que se pierde al cambiar de móvil.
     */
    @Query("SELECT * FROM level_progress ORDER BY levelId")
    suspend fun allForExport(): List<LevelProgressEntity>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que
     * vuelve de una copia no es más reciente que la que hay, es más vieja, y los datos del usuario
     * son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreLevels(levels: List<LevelProgressEntity>): List<Long>

    /**
     * Restaura pisando lo que haya. **Es la única inserción de la restauración que no es `IGNORE`, y
     * tiene motivo**: `LectioDatabase.seed` escribe estas filas al crear la base —los nueve niveles y
     * el perfil `"local"`—, así que sus claves existen **siempre** y un `IGNORE` descartaría las de
     * la copia en toda restauración. Se perderían la línea base, el nivel alcanzado, los totales y
     * la racha de fatiga: justo lo irreemplazable de la regla 3.
     *
     * Quien llama comprueba antes que lo que hay sea lo recién sembrado y no progreso de verdad
     * (`RoomDataImporter`): pisar un perfil con sesiones sí sería destruir datos.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replaceLevels(levels: List<LevelProgressEntity>)
}

/**
 * El perfil (docs/03 §2.8). Como los niveles, la fila `"local"` existe desde la tabla y solo se
 * actualiza, y **por columnas**, con lo nuevo calculado aquí y no en quien llama: sin `@Update` de
 * la fila entera, que reescribía con lo leído al empezar lo que otro hubiera escrito entretanto
 * (revisión de cierre de la fase 5). Los totales los suma el cierre de la sesión
 * ([SessionDao.close]). Cada una devuelve las filas cambiadas: 0 si el perfil no existe.
 */
@Dao
interface ProfileDao {
    @Query("SELECT * FROM user_profile WHERE id = :id")
    fun observe(id: String): Flow<UserProfileEntity?>

    @Query("SELECT * FROM user_profile WHERE id = :id")
    suspend fun get(id: String): UserProfileEntity?

    @Query("UPDATE user_profile SET currentLevel = :levelId WHERE id = :id")
    suspend fun setCurrentLevel(
        id: String,
        levelId: Int,
    ): Int

    @Query("UPDATE user_profile SET fatigueStreak = :streak WHERE id = :id")
    suspend fun setFatigueStreak(
        id: String,
        streak: Int,
    ): Int

    /**
     * Los máximos con una sesión medida: cada uno sube si esta lo supera y no baja nunca. El
     * `COALESCE` es porque en SQLite `MAX(NULL, x)` es NULL, y sin ninguna comprensión todavía la
     * primera tiene que quedar.
     */
    @Query(
        "UPDATE user_profile SET maxWpmEverRecorded = MAX(maxWpmEverRecorded, :achievedWpm), " +
            "bestComprehension = MAX(COALESCE(bestComprehension, :comprehension), :comprehension) WHERE id = :id",
    )
    suspend fun recordResult(
        id: String,
        achievedWpm: Int,
        comprehension: Double,
    ): Int

    /**
     * La línea base, las tres columnas a la vez (docs/03 §2.8, docs/10 §83b). `baselineMeasuredAt IS
     * NULL` está en la sentencia y no en quien llama: la primera ronda es la referencia (docs/10 §85b),
     * y así dos cierres a la vez no la sustituyen. Devuelve 0 si ya había una, o si no hay fila.
     */
    @Query(
        "UPDATE user_profile SET baselineWpm = :wpm, baselineComprehension = :comprehension, " +
            "baselineMeasuredAt = :measuredAt WHERE id = :id AND baselineMeasuredAt IS NULL",
    )
    suspend fun recordBaseline(
        id: String,
        wpm: Int,
        comprehension: Double,
        measuredAt: Instant,
    ): Int

    /**
     * Todas las filas para el volcado de copia de seguridad (docs/03 §5): `lectio-full.json` es de
     * dónde se restaura, y una tabla que no viaje es una tabla que se pierde al cambiar de móvil.
     */
    @Query("SELECT * FROM user_profile ORDER BY id")
    suspend fun allForExport(): List<UserProfileEntity>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que
     * vuelve de una copia no es más reciente que la que hay, es más vieja, y los datos del usuario
     * son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreProfiles(profiles: List<UserProfileEntity>): List<Long>

    /**
     * Restaura pisando lo que haya. **Es la única inserción de la restauración que no es `IGNORE`, y
     * tiene motivo**: `LectioDatabase.seed` escribe estas filas al crear la base —los nueve niveles y
     * el perfil `"local"`—, así que sus claves existen **siempre** y un `IGNORE` descartaría las de
     * la copia en toda restauración. Se perderían la línea base, el nivel alcanzado, los totales y
     * la racha de fatiga: justo lo irreemplazable de la regla 3.
     *
     * Quien llama comprueba antes que lo que hay sea lo recién sembrado y no progreso de verdad
     * (`RoomDataImporter`): pisar un perfil con sesiones sí sería destruir datos.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replaceProfiles(profiles: List<UserProfileEntity>)
}
