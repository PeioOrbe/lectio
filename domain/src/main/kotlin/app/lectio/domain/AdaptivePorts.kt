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
 * se cuentan las sesiones en ellas ([commitProgress]).
 */
interface LevelRepository {
    /** Los nueve, por número de nivel. */
    fun observeAll(): Flow<List<LevelProgressRecord>>

    suspend fun get(levelId: Int): LevelProgressRecord?

    /**
     * Cuenta una sesión en su nivel (docs/07 §6), **todo en una transacción**: guarda [progress] y,
     * con [unlock], abre el nivel siguiente si seguía cerrado y, si lo abre esta llamada, sube a él
     * el nivel vigente del perfil si seguía en el de [progress]. Devuelve si esta llamada lo abrió.
     *
     * Eran tres escrituras sueltas —abrir el siguiente, la fila del nivel y el perfil entero—, y una
     * muerte del proceso entre la primera y la última dejaba el siguiente abierto con el vigente sin
     * subir para siempre: al repetir el cierre, el siguiente ya estaba abierto y nadie lo subía. Que
     * suba solo si seguía en este nivel se comprueba en la misma escritura, no con lo que se leyó
     * antes: un cambio de nivel a mano ([ChangeCurrentLevel]) no se pisa. Falla sin tocar nada si
     * el nivel de [progress] no tiene fila.
     */
    suspend fun commitProgress(
        progress: LevelProgressRecord,
        unlock: LevelUnlock?,
    ): Boolean
}

/**
 * Abrir el nivel [levelId] en [at] y, si esta escritura lo abre, subir a él el vigente del perfil
 * [profileId] si estaba en el anterior (docs/07 §6; nunca baja solo, docs/10 §91b).
 */
data class LevelUnlock(
    val levelId: Int,
    val at: Instant,
    val profileId: String,
)

/**
 * El perfil (docs/03 §2.8). Como los niveles, la fila `"local"` existe desde la tabla y solo se
 * actualiza, y **por columnas**: cada escritura toca solo lo suyo y lo calcula en la base. Con la
 * fila entera, quien la leía al empezar y la escribía al acabar —el cierre de una sesión en el
 * adaptativo, que en la primera pasada de la v6 aplica meses de sesiones— borraba lo que otro
 * hubiera escrito entretanto: un cambio de nivel a mano, o los totales de una sesión que se cerraba
 * fuera de su cerrojo. Los totales los suma el cierre de la sesión (`SessionRepository.close`), en
 * su misma transacción. Todas fallan si el perfil no tiene fila, en vez de callar.
 */
interface ProfileRepository {
    fun observe(id: String): Flow<UserProfileRecord?>

    suspend fun get(id: String): UserProfileRecord?

    /**
     * El nivel vigente (docs/07 §6), que el lector cambia a mano; subirlo al desbloquear va en
     * [LevelRepository.commitProgress].
     */
    suspend fun setCurrentLevel(
        id: String,
        levelId: Int,
    )

    /** La racha de fatiga (docs/10 §137, G111) que dejó el ajuste de una sesión. */
    suspend fun setFatigueStreak(
        id: String,
        streak: Int,
    )

    /**
     * Una sesión medida y dentro del análisis en los máximos (docs/03 §2.8): el mayor WPM real y la
     * mejor comprensión suben si esta los supera y no bajan nunca, con el máximo tomado en la base.
     */
    suspend fun recordResult(
        id: String,
        achievedWpm: Int,
        comprehension: Double,
    )
}
