package app.lectio.data.sessions

import app.lectio.core.database.dao.ProfileDao
import app.lectio.core.database.entity.UserProfileEntity
import app.lectio.core.model.UserProfileRecord
import app.lectio.domain.ProfileRepository
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * [ProfileRepository] sobre Room (docs/03 §2.8). La fila `"local"` la escribe la base al nacer o al
 * migrar a la v6, como las de los niveles; se escribe por columnas ([ProfileDao]), y una escritura
 * sobre un perfil sin fila falla en vez de callar.
 */
class RoomProfileRepository(private val profiles: ProfileDao) : ProfileRepository {
    override fun observe(id: String): Flow<UserProfileRecord?> = profiles.observe(id).map { it?.toRecord() }

    override suspend fun get(id: String): UserProfileRecord? = profiles.get(id)?.toRecord()

    override suspend fun setCurrentLevel(
        id: String,
        levelId: Int,
    ) = requireRow(id, profiles.setCurrentLevel(id, levelId))

    override suspend fun setFatigueStreak(
        id: String,
        streak: Int,
    ) = requireRow(id, profiles.setFatigueStreak(id, streak))

    override suspend fun recordResult(
        id: String,
        achievedWpm: Int,
        comprehension: Double,
    ) = requireRow(id, profiles.recordResult(id, achievedWpm, comprehension))

    /**
     * La sentencia solo escribe si no había línea base (docs/10 §85b), así que 0 filas puede ser «ya
     * había una» o «no hay perfil»: lo segundo sigue fallando, como en las demás escrituras, y lo
     * primero devuelve false.
     */
    override suspend fun recordBaseline(
        id: String,
        wpm: Int,
        comprehension: Double,
        measuredAt: Instant,
    ): Boolean {
        val changed = profiles.recordBaseline(id, wpm, comprehension, measuredAt)
        if (changed == 0) check(profiles.get(id) != null) { "el perfil $id no tiene fila" }
        return changed == 1
    }

    private fun requireRow(
        id: String,
        changed: Int,
    ) = check(changed == 1) { "el perfil $id no tiene fila" }
}

internal fun UserProfileEntity.toRecord() = UserProfileRecord(
    id = id, createdAt = createdAt, displayName = displayName, baselineWpm = baselineWpm,
    baselineComprehension = baselineComprehension, baselineMeasuredAt = baselineMeasuredAt, currentLevel = currentLevel,
    maxWpmEverRecorded = maxWpmEverRecorded, bestComprehension = bestComprehension, totalSessions = totalSessions,
    totalActiveMillis = totalActiveMillis, totalWordsProcessed = totalWordsProcessed,
    preferredWordsPerFixation = preferredWordsPerFixation, fatigueStreak = fatigueStreak,
)
