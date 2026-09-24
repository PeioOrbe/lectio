package app.lectio.data.sessions

import android.database.sqlite.SQLiteConstraintException
import app.lectio.core.database.dao.RetentionDao
import app.lectio.core.database.entity.RetentionProbeEntity
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.domain.RetentionRepository
import java.time.Instant

/**
 * [RetentionRepository] sobre Room (docs/03 §2.5): una traducción, sin criterio propio salvo uno.
 *
 * **El uno**: [save] se traga el choque del índice único. `(originSessionId, delayBucket)` admite una
 * sola sonda, y quien programa mira antes e inserta después —dos pasos que **no son atómicos**—. Si
 * dos cierres de la misma sesión se cruzan, el segundo `INSERT` falla aquí con
 * `SQLiteConstraintException`, y eso **no es un error**: significa «ya estaba», que es exactamente lo
 * que se quería. Dejarlo subir convertiría la garantía del índice en un fallo de la app.
 *
 * Lo que **no** se traga es ningún otro fallo de SQLite: solo el de restricción, y solo en [save].
 */
class RoomRetentionRepository(private val probes: RetentionDao) : RetentionRepository {

    override suspend fun save(probe: RetentionProbeRecord) {
        try {
            probes.insert(probe.toEntity())
        } catch (_: SQLiteConstraintException) {
            // Ya había una sonda de esta sesión y esta ventana: el índice acaba de hacer su trabajo.
            // No se reescribe la que hay: podría estar respondida, y pisarla perdería un punto medido.
        }
    }

    override suspend fun get(id: String): RetentionProbeRecord? = probes.get(id)?.toRecord()

    override suspend fun probesOf(sessionId: String): List<RetentionProbeRecord> =
        probes.probesOf(sessionId).map { it.toRecord() }

    override suspend fun due(now: Instant): List<RetentionProbeRecord> = probes.due(now).map { it.toRecord() }

    override suspend fun pending(): List<RetentionProbeRecord> = probes.pending().map { it.toRecord() }

    /**
     * Las filas cambiadas se descartan a propósito: que [RetentionDao.markNotified] devuelva 0 quiere
     * decir que ya se había avisado, y avisar dos veces de la misma sonda no es algo que el dominio
     * tenga que tratar. La consulta no pisa el `notifiedAt` que hubiera, que es lo que importa.
     */
    override suspend fun markNotified(
        id: String,
        at: Instant,
    ) {
        probes.markNotified(id, at)
    }

    /**
     * Igual que [markNotified]: 0 filas es «alguien se adelantó y ya la respondió». La consulta no
     * pisa la respuesta anterior, porque una segunda no mediría retención sino la prueba de antes.
     */
    override suspend fun markCompleted(
        id: String,
        at: Instant,
        score: Double?,
    ) {
        probes.markCompleted(id, at, score)
    }
}

internal fun RetentionProbeRecord.toEntity() = RetentionProbeEntity(
    id = id,
    originSessionId = originSessionId,
    originBlockId = originBlockId,
    scheduledFor = scheduledFor,
    completedAt = completedAt,
    delayBucket = delayBucket,
    score = score,
    questionSetId = questionSetId,
    notifiedAt = notifiedAt,
)

internal fun RetentionProbeEntity.toRecord() = RetentionProbeRecord(
    id = id,
    originSessionId = originSessionId,
    originBlockId = originBlockId,
    scheduledFor = scheduledFor,
    completedAt = completedAt,
    delayBucket = delayBucket,
    score = score,
    questionSetId = questionSetId,
    notifiedAt = notifiedAt,
)
