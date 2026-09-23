package app.lectio.data.sessions

import app.lectio.core.database.dao.LevelDao
import app.lectio.core.database.entity.LevelProgressEntity
import app.lectio.core.model.LevelProgressRecord
import app.lectio.domain.LevelRepository
import app.lectio.domain.LevelUnlock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * [LevelRepository] sobre Room (docs/03 §2.8). Las nueve filas las escribe la base al nacer o al
 * migrar a la v6 (`LectioDatabase.seed`, `migration5To6`); si una escritura no encuentra la suya, es
 * que eso no pasó, y se dice en vez de callar.
 */
class RoomLevelRepository(private val levels: LevelDao) : LevelRepository {
    override fun observeAll(): Flow<List<LevelProgressRecord>> = levels.observeAll().map { list ->
        list.map { it.toRecord() }
    }

    override suspend fun get(levelId: Int): LevelProgressRecord? = levels.get(levelId)?.toRecord()

    /** Sin [unlock], una escritura; con él, la transacción de [LevelDao.commitProgress]. */
    override suspend fun commitProgress(
        progress: LevelProgressRecord,
        unlock: LevelUnlock?,
    ): Boolean {
        if (unlock == null) {
            check(levels.update(progress.toEntity()) == 1) { "el nivel ${progress.levelId} no tiene fila" }
            return false
        }
        return levels.commitProgress(progress.toEntity(), unlock.levelId, unlock.at, unlock.profileId)
    }
}

internal fun LevelProgressRecord.toEntity() = LevelProgressEntity(
    levelId = levelId,
    unlockedAt = unlockedAt,
    completedAt = completedAt,
    sessionsCompleted = sessionsCompleted,
    bestComprehension = bestComprehension,
    bestSustainableWpm = bestSustainableWpm,
)

internal fun LevelProgressEntity.toRecord() = LevelProgressRecord(
    levelId = levelId,
    unlockedAt = unlockedAt,
    completedAt = completedAt,
    sessionsCompleted = sessionsCompleted,
    bestComprehension = bestComprehension,
    bestSustainableWpm = bestSustainableWpm,
)
