package app.lectio.data.sessions

import app.lectio.core.database.dao.LevelDao
import app.lectio.core.database.entity.LevelProgressEntity
import app.lectio.core.model.LevelProgressRecord
import app.lectio.domain.LevelRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * [LevelRepository] sobre Room (docs/03 §2.8). Las nueve filas las escribe la base al nacer o al
 * migrar a la v6 (`LectioDatabase.seed`, `MIGRATION_5_6`); si [update] no encuentra la suya, es
 * que eso no pasó, y se dice en vez de callar.
 */
class RoomLevelRepository(private val levels: LevelDao) : LevelRepository {
    override fun observeAll(): Flow<List<LevelProgressRecord>> = levels.observeAll().map { list ->
        list.map { it.toRecord() }
    }

    override suspend fun get(levelId: Int): LevelProgressRecord? = levels.get(levelId)?.toRecord()

    override suspend fun update(record: LevelProgressRecord) {
        check(levels.update(record.toEntity()) == 1) { "el nivel ${record.levelId} no tiene fila" }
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
