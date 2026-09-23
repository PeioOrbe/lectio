package app.lectio.domain

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.LevelProgressRecord
import app.lectio.core.model.UserProfileRecord
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/*
 * Puertos del adaptativo, los niveles y el perfil (docs/03 §2.6–§2.8 y §6, fase 5): los implementa
 * `:data:sessions` sobre Room, como los de Ports.kt. Lo que el controlador hace con ellos está en
 * docs/04 §6 y lo cablea la capa siguiente; aquí solo se guarda y se lee.
 */

/** La fatiga declarada al cerrar cada sesión (docs/03 §2.6, docs/07 §7.3). Una por sesión. */
interface FatigueRepository {
    /** Guardar otra vez la de la misma sesión la sustituye; `secondsSinceSessionEnd` dice cuándo se rellenó. */
    suspend fun save(report: FatigueReportRecord)

    suspend fun get(sessionId: String): FatigueReportRecord?

    /**
     * Las [limit] más recientes rellenadas hasta [upTo] inclusive, la más reciente primero, por
     * `recordedAt`. Es lo que lee la modulación por fatiga (docs/04 §6.4) al cerrar una sesión, con
     * [upTo] en su corte (`fatigueCutoff`): una sesión aplicada tarde no puede ver los informes de
     * las sesiones de después, que cuando ella se cerró no existían.
     */
    suspend fun latest(
        limit: Int,
        upTo: Instant,
    ): List<FatigueReportRecord>

    /** Todas, la más reciente primero. */
    fun observeAll(): Flow<List<FatigueReportRecord>>
}

/**
 * El estado del controlador por bucket y el registro de cada ajuste (docs/03 §2.7 y §6). Un bucket
 * es perfil × familia de modo × familia de género (docs/10 §92b, [AdaptiveBucket]).
 */
interface AdaptiveRepository {
    /** null mientras el bucket no haya tenido ninguna sesión: el controlador parte entonces de cero. */
    suspend fun get(bucket: AdaptiveBucket): AdaptiveStateRecord?

    /**
     * Sustituye el estado del bucket entero: es una instantánea. El histórico es [recordUpdate].
     * Cerrar una sesión no pasa por aquí sino por [commit], que escribe las dos filas juntas.
     */
    suspend fun upsert(state: AdaptiveStateRecord)

    /** Todos los buckets con estado. */
    fun observeStates(): Flow<List<AdaptiveStateRecord>>

    /**
     * Un ajuste se escribe una vez y no se toca: es el registro que hace reconstruible cada
     * decisión. Cerrar una sesión no pasa por aquí sino por [commit].
     */
    suspend fun recordUpdate(update: AdaptiveUpdateRecord)

    /**
     * El cierre de una sesión en su bucket: el ajuste y el estado que deja, **juntos o ninguno**.
     * Si el ajuste no entra —la sesión ya dejó el suyo en ese bucket—, el estado no se toca. Sin
     * esa atomicidad, una muerte del proceso entre las dos escrituras dejaba el estado avanzado sin
     * ajuste, y el siguiente cierre de la misma sesión la aplicaba dos veces sobre él.
     */
    suspend fun commit(
        state: AdaptiveStateRecord,
        update: AdaptiveUpdateRecord,
    )

    /**
     * El ajuste que dejó una sesión en un bucket, o null si no lo dejó. Hay uno como mucho: es lo
     * que hace idempotente a `ApplySessionOutcome`, que devuelve el guardado en vez de recalcular.
     */
    suspend fun updateOf(
        sessionId: String,
        bucket: AdaptiveBucket,
    ): AdaptiveUpdateRecord?

    /** Los [limit] últimos ajustes de un bucket, el más reciente primero, medidos o no. */
    suspend fun updatesOf(
        bucket: AdaptiveBucket,
        limit: Int,
    ): List<AdaptiveUpdateRecord>

    /**
     * Los [limit] últimos ajustes de un bucket **con observación** (`observedWpm` no nulo), el más
     * reciente primero: las sesiones que el controlador vio, que son su historial (docs/04 §6.2).
     * Una sesión medida antes de que existiera el bucket no dejó ajuste y no está.
     */
    suspend fun observedUpdatesOf(
        bucket: AdaptiveBucket,
        limit: Int,
    ): List<AdaptiveUpdateRecord>

    /**
     * Los [limit] últimos ajustes de un bucket que dejaron un punto en la serie de la velocidad
     * sostenible —con observación, con la curva activa y con `sustainableWpm`—, el más reciente
     * primero: las ocho de la meseta (docs/04 §6.5). Una sesión sin medir no ocupa sitio en ellas.
     */
    suspend fun sustainableUpdatesOf(
        bucket: AdaptiveBucket,
        limit: Int,
    ): List<AdaptiveUpdateRecord>

    /** Todos los ajustes de un bucket, el más reciente primero: la serie de la velocidad sostenible (docs/03 §6). */
    fun observeUpdates(bucket: AdaptiveBucket): Flow<List<AdaptiveUpdateRecord>>
}

/**
 * Los nueve niveles (docs/03 §2.8, docs/07 §6). Sus filas existen desde que existe la tabla —la
 * migración a la v6 o la creación de la base las escriben—, así que no hay `create`: solo se leen y
 * se actualizan.
 */
interface LevelRepository {
    /** Los nueve, por número de nivel. */
    fun observeAll(): Flow<List<LevelProgressRecord>>

    suspend fun get(levelId: Int): LevelProgressRecord?

    suspend fun update(record: LevelProgressRecord)
}

/** El perfil (docs/03 §2.8). Como los niveles, la fila `"local"` existe desde la tabla y solo se actualiza. */
interface ProfileRepository {
    fun observe(id: String): Flow<UserProfileRecord?>

    suspend fun get(id: String): UserProfileRecord?

    suspend fun update(record: UserProfileRecord)
}
