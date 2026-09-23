package app.lectio.data.sessions

import app.lectio.core.database.dao.FatigueDao
import app.lectio.core.database.entity.FatigueReportEntity
import app.lectio.core.model.FatigueReportRecord
import app.lectio.domain.FatigueRepository
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** [FatigueRepository] sobre Room (docs/03 §2.6): una traducción, sin criterio propio. */
class RoomFatigueRepository(private val fatigue: FatigueDao) : FatigueRepository {
    override suspend fun save(report: FatigueReportRecord) = fatigue.save(report.toEntity())

    override suspend fun get(sessionId: String): FatigueReportRecord? = fatigue.get(sessionId)?.toRecord()

    override suspend fun latest(
        limit: Int,
        upTo: Instant,
    ): List<FatigueReportRecord> = fatigue.latest(upTo, limit).map { it.toRecord() }

    override fun observeAll(): Flow<List<FatigueReportRecord>> = fatigue.observeAll().map { list ->
        list.map { it.toRecord() }
    }
}

internal fun FatigueReportRecord.toEntity() = FatigueReportEntity(
    sessionId = sessionId, visualFatigue = visualFatigue, mentalFatigue = mentalFatigue,
    perceivedDifficulty = perceivedDifficulty, concentration = concentration, subvocalization = subvocalization,
    note = note, recordedAt = recordedAt, secondsSinceSessionEnd = secondsSinceSessionEnd,
)

internal fun FatigueReportEntity.toRecord() = FatigueReportRecord(
    sessionId = sessionId, visualFatigue = visualFatigue, mentalFatigue = mentalFatigue,
    perceivedDifficulty = perceivedDifficulty, concentration = concentration, subvocalization = subvocalization,
    note = note, recordedAt = recordedAt, secondsSinceSessionEnd = secondsSinceSessionEnd,
)
