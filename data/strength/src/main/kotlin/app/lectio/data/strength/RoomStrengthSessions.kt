package app.lectio.data.strength

import app.lectio.core.database.dao.StrengthDao
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.strength.StrengthSessionRepository
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Las sesiones de fuerza de la capa B sobre `strength.db` (fase 12, contrato de la capa B, §4.6; docs/03 §7), con los
 * traductores de `StrengthMappers`, que son los únicos (G718).
 *
 * **Escrituras puntuales y nunca la fila entera**: la grabación —los cortes del directo, el cierre— y la subida —su
 * estado y sus intentos— corren a la vez sobre la misma sesión, y cada una escribe sus columnas con su `UPDATE`
 * (`StrengthDao.setLiveGapCount`, `finish`, `setUpload`). La fila entera solo se escribe al crearla.
 *
 * Una escritura sobre una sesión que no está no cambia nada y no lanza, como el `UPDATE` que la hace: en esta capa
 * ninguna sesión desaparece —nada la borra (regla 3)—, así que solo puede pasar con un id que nunca existió.
 */
class RoomStrengthSessions(private val dao: StrengthDao) : StrengthSessionRepository {
    /** **ABORT**: una sesión con ese id ya escrita se queda, y esto lanza. */
    override suspend fun create(session: StrengthSessionRecord) = dao.insertSession(session.toEntity())

    override suspend fun session(id: String): StrengthSessionRecord? = dao.session(id)?.toRecord()

    override suspend fun openSessions(): List<StrengthSessionRecord> = dao.openSessions().map { it.toRecord() }

    /** De la más antigua a la más reciente, todas: `StrengthDao.closedPendingUploads`. */
    override suspend fun closedPendingUploads(): List<StrengthSessionRecord> =
        dao.closedPendingUploads().map { it.toRecord() }

    /** De la más antigua a la más reciente, todas: `StrengthDao.awaitingFilePass` (capa C). */
    override suspend fun awaitingFilePass(): List<StrengthSessionRecord> = dao.awaitingFilePass().map { it.toRecord() }

    /** Un [limit] negativo, en SQLite, no limitaría nada: se rechaza aquí. */
    override fun observeRecent(limit: Int): Flow<List<StrengthSessionRecord>> {
        require(limit >= 0) { "las últimas $limit sesiones no existen" }
        return dao.observeRecent(limit).map { rows -> rows.map { it.toRecord() } }
    }

    override suspend fun setLiveGapCount(
        id: String,
        count: Int,
    ) {
        require(count >= 0) { "$count cortes del directo no existen" }
        dao.setLiveGapCount(id, count)
    }

    override suspend fun finish(
        id: String,
        endedAt: Instant,
        endReason: StrengthEndReason,
        recordedDurationMicros: Long?,
        uploadState: StrengthUploadState,
    ) {
        dao.finish(id, endedAt, endReason, recordedDurationMicros, uploadState)
    }

    override suspend fun setUpload(
        id: String,
        state: StrengthUploadState,
        attempts: Int,
        lastError: String?,
        lastAttemptAt: Instant?,
    ) {
        dao.setUpload(id, state, attempts, lastError, lastAttemptAt)
    }
}
