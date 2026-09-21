package app.lectio.feature.profile

import app.lectio.core.model.LevelProgressRecord
import app.lectio.core.model.UserProfileRecord
import app.lectio.domain.LevelOverview
import app.lectio.domain.LevelStatus
import app.lectio.engine.adaptive.LevelTable
import app.lectio.engine.adaptive.LevelVerdict
import java.time.Instant

/** Perfiles y niveles para los tests del perfil, con lo justo cambiado en cada caso. */
internal object Samples {
    val table = LevelTable()

    @Suppress("LongParameterList") // cada hecho del perfil con su nombre; el test pone solo los suyos
    fun profile(
        currentLevel: Int = 1,
        sessions: Int = 0,
        activeMillis: Long = 0,
        words: Long = 0,
        bestComprehension: Double? = null,
        baselineWpm: Int? = null,
        baselineComprehension: Double? = null,
        baselineAt: Instant? = null,
    ) = UserProfileRecord(
        id = "local", createdAt = Instant.EPOCH, displayName = null, baselineWpm = baselineWpm,
        baselineComprehension = baselineComprehension, baselineMeasuredAt = baselineAt, currentLevel = currentLevel,
        maxWpmEverRecorded = 0, bestComprehension = bestComprehension, totalSessions = sessions,
        totalActiveMillis = activeMillis, totalWordsProcessed = words,
        preferredWordsPerFixation = UserProfileRecord.WORDS_PER_FIXATION_NOT_ASKED, fatigueStreak = 0,
    )

    /** El nivel [id] tal como lo devuelve el dominio, con su veredicto construido de los números. */
    @Suppress("LongParameterList") // cada hecho del nivel con su nombre; el test pone solo los suyos
    fun status(
        id: Int,
        current: Boolean = false,
        unlocked: Boolean = current,
        completed: Boolean = false,
        qualifying: Int = 0,
        distinctGenres: Int = if (qualifying > 0) 1 else 0,
        transferMissing: Boolean = table[id].criterion?.requiresTransferTest == true,
        proposeDemotion: Boolean = false,
    ): LevelStatus {
        val definition = table[id]
        val criterion = definition.criterion
        return LevelStatus(
            definition = definition,
            progress = LevelProgressRecord(
                levelId = id,
                unlockedAt = Instant.ofEpochMilli(1).takeIf { unlocked },
                completedAt = Instant.ofEpochMilli(2).takeIf { completed },
                sessionsCompleted = qualifying,
                bestComprehension = null,
                bestSustainableWpm = null,
            ),
            verdict = LevelVerdict(
                qualifying = qualifying,
                needed = criterion?.sessions ?: 0,
                distinctGenres = distinctGenres,
                genresNeeded = criterion?.minDistinctGenres ?: 0,
                transferMissing = transferMissing,
                unlockNext = false,
                proposeDemotion = proposeDemotion,
            ),
            current = current,
        )
    }

    /** Recién instalada: el 1 vigente y abierto, los demás cerrados. */
    fun fresh(): LevelOverview = LevelOverview(
        profile = profile(),
        levels = (1..LEVELS).map { status(it, current = it == 1) },
    )

    /** En el nivel 3 con una sesión que cuenta; el 1 y el 2 superados. */
    fun atLevel3(): LevelOverview = LevelOverview(
        profile = profile(
            currentLevel = 3,
            sessions = 7,
            activeMillis = 1_380_000,
            words = 3_900,
            bestComprehension = 0.917,
        ),
        levels = (1..LEVELS).map {
            when (it) {
                1, 2 -> status(it, unlocked = true, completed = true, qualifying = 3)
                3 -> status(it, current = true, qualifying = 1)
                else -> status(it)
            }
        },
    )

    private const val LEVELS = 9
}
