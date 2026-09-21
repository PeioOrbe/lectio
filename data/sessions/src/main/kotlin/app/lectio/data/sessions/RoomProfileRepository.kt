package app.lectio.data.sessions

import app.lectio.core.database.dao.ProfileDao
import app.lectio.core.database.entity.UserProfileEntity
import app.lectio.core.model.UserProfileRecord
import app.lectio.domain.ProfileRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * [ProfileRepository] sobre Room (docs/03 §2.8). La fila `"local"` la escribe la base al nacer o al
 * migrar a la v6, como las de los niveles; [update] sobre un perfil sin fila falla en vez de callar.
 */
class RoomProfileRepository(private val profiles: ProfileDao) : ProfileRepository {
    override fun observe(id: String): Flow<UserProfileRecord?> = profiles.observe(id).map { it?.toRecord() }

    override suspend fun get(id: String): UserProfileRecord? = profiles.get(id)?.toRecord()

    override suspend fun update(record: UserProfileRecord) {
        check(profiles.update(record.toEntity()) == 1) { "el perfil ${record.id} no tiene fila" }
    }
}

internal fun UserProfileRecord.toEntity() = UserProfileEntity(
    id = id, createdAt = createdAt, displayName = displayName, baselineWpm = baselineWpm,
    baselineComprehension = baselineComprehension, baselineMeasuredAt = baselineMeasuredAt, currentLevel = currentLevel,
    maxWpmEverRecorded = maxWpmEverRecorded, bestComprehension = bestComprehension, totalSessions = totalSessions,
    totalActiveMillis = totalActiveMillis, totalWordsProcessed = totalWordsProcessed,
    preferredWordsPerFixation = preferredWordsPerFixation, fatigueStreak = fatigueStreak,
)

internal fun UserProfileEntity.toRecord() = UserProfileRecord(
    id = id, createdAt = createdAt, displayName = displayName, baselineWpm = baselineWpm,
    baselineComprehension = baselineComprehension, baselineMeasuredAt = baselineMeasuredAt, currentLevel = currentLevel,
    maxWpmEverRecorded = maxWpmEverRecorded, bestComprehension = bestComprehension, totalSessions = totalSessions,
    totalActiveMillis = totalActiveMillis, totalWordsProcessed = totalWordsProcessed,
    preferredWordsPerFixation = preferredWordsPerFixation, fatigueStreak = fatigueStreak,
)
