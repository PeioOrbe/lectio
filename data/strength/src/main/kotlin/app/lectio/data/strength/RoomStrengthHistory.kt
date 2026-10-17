package app.lectio.data.strength

import app.lectio.core.database.dao.StrengthDao
import app.lectio.core.database.entity.StrengthDoubtEntity
import app.lectio.core.database.entity.StrengthSessionDetail
import app.lectio.core.database.entity.StrengthSessionEntity
import app.lectio.core.database.entity.StrengthSessionWithSets
import app.lectio.core.database.entity.StrengthSetWithReps
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.domain.strength.SessionDetail
import app.lectio.domain.strength.StrengthHistory
import app.lectio.engine.strength.SessionRecords
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Lo que queda de las sesiones de fuerza sobre `strength.db` (fase 12, capa E, G769; docs/03 §7), sin cambio de
 * esquema: lo leen el registro y el panel, y lo escriben, puntualmente, los clips y el borrado del vídeo
 * (`TidyDefinitiveSessions`). Con los traductores de `StrengthMappers`, que son los únicos (G718): aquí solo se
 * componen.
 *
 * **Cada emisión sale de una sola lectura.** Una sesión con sus series y sus reps es **una** consulta de
 * `StrengthDao` en su transacción (`@Transaction` con `@Relation`): la sesión, sus series y las reps de esas series se
 * leen juntas, así que nunca llegan unas series con las reps de otras aunque `replaceSets` las sustituya a la vez, y
 * `SessionRecords`, que lo rechazaría, no lanza. Dos flujos combinados —las series por un lado y las reps por otro—
 * podrían juntarlas. Room vuelve a emitir cuando cambia cualquiera de las tablas que lee, también por una escritura
 * que no es de esta sesión; lo que no cambia no se vuelve a emitir (`distinctUntilChanged`).
 *
 * Las filas de una `@Relation` llegan sin orden, así que aquí se les pone el de las consultas sueltas: las series por
 * su puesto (`StrengthDao.setsOf`), las reps de cada una por su índice (`repsOf`), y las dudas como `doubtsOf`.
 *
 * Las escrituras, como las de la capa B: su columna y nada más, y sobre una fila que no está no cambian nada ni lanzan.
 */
class RoomStrengthHistory(private val dao: StrengthDao) : StrengthHistory {
    override fun observeSince(from: Instant): Flow<List<SessionRecords>> = dao.observeSessionsSince(from)
        .map { rows -> rows.map { it.toSessionRecords() } }
        .distinctUntilChanged()

    override fun observeSession(sessionId: String): Flow<SessionDetail?> = dao.observeSessionDetail(sessionId)
        .map { row -> row?.toSessionDetail() }
        .distinctUntilChanged()

    /** Con el orden de las últimas de la sección (`StrengthDao.observeSessions`). */
    override fun observeAll(): Flow<List<StrengthSessionRecord>> =
        dao.observeSessions().map { rows -> rows.map { it.toRecord() } }

    /** Si la serie ya no está —la pasada del fichero la sustituyó mientras se cortaba—, no se escribe nada. */
    override suspend fun setClip(
        setId: String,
        name: String,
        sha256: String,
    ) {
        dao.setClip(setId, name, sha256)
    }

    /** Solo la primera vez: una sesión ya marcada se queda con la hora en que se borró (`StrengthDao`). */
    override suspend fun markVideoDeleted(
        sessionId: String,
        at: Instant,
    ) {
        dao.markVideoDeleted(sessionId, at)
    }

    /** De la más antigua a la más reciente. */
    override suspend fun definitiveWithVideo(): List<SessionRecords> =
        dao.definitiveWithVideo().map { it.toSessionRecords() }
}

/** La sesión con sus series y sus reps, para el motor. */
private fun StrengthSessionWithSets.toSessionRecords(): SessionRecords = sessionRecordsOf(session, sets)

/** La sesión con lo suyo y con sus dudas, para su registro. */
private fun StrengthSessionDetail.toSessionDetail(): SessionDetail = SessionDetail(
    records = sessionRecordsOf(session, sets),
    doubts = doubts.sortedWith(DOUBT_ORDER).map { it.toRecord() },
)

/** Las series por su puesto, y las reps de cada una en su orden, serie tras serie. */
private fun sessionRecordsOf(
    session: StrengthSessionEntity,
    sets: List<StrengthSetWithReps>,
): SessionRecords {
    val ordered = sets.sortedBy { it.set.orderIndex }
    return SessionRecords(
        session = session.toRecord(),
        sets = ordered.map { it.set.toRecord() },
        reps = ordered.flatMap { withReps -> withReps.reps.sortedBy { it.repIndex }.map { it.toRecord() } },
    )
}

/**
 * El orden de `StrengthDao.doubtsOf`: delante las que todavía no se enseñaron (`askedAt` nulo, que SQLite ordena antes
 * que cualquier valor), después por cuándo se enseñaron, y a igual hora por su id.
 */
private val DOUBT_ORDER: Comparator<StrengthDoubtEntity> =
    compareBy<StrengthDoubtEntity, Instant?>(nullsFirst()) { it.askedAt }.thenBy { it.id }
