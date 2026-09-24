package app.lectio.feature.profile

import app.lectio.core.model.UserProfileRecord
import app.lectio.domain.LevelOverview
import app.lectio.domain.LevelStatus
import app.lectio.engine.adaptive.DemotionRule
import app.lectio.engine.adaptive.LevelLever
import kotlin.math.roundToInt

/**
 * De los nueve niveles del dominio a lo que pinta el perfil (docs/07 §6). Es una función pura:
 * toda la lógica de la pantalla vive aquí y se prueba sin dominio ni Compose.
 */
internal object ProfileMapping {
    fun state(overview: LevelOverview): ProfileUiState = ProfileUiState(
        loading = false,
        levels = overview.levels.map { row(it, overview.demotion) },
        baseline = baseline(overview.profile),
        totals = totals(overview.profile),
    )

    fun row(
        level: LevelStatus,
        demotion: DemotionRule,
    ): LevelRow = LevelRow(
        definition = level.definition,
        state = stateOf(level),
        criterion = criterion(level),
        selectable = level.unlocked && !level.current,
        // bajar es volver al anterior: en el nivel 1 no hay a dónde
        demotion = DemotionProposal(
            toLevel = level.definition.id - 1,
            streak = demotion.streak,
            thresholdPercent = percent(demotion.thresholdRaw),
        ).takeIf { level.current && level.verdict.proposeDemotion && level.definition.id > 1 },
        groupsNote = level.definition.lever == LevelLever.WORDS_PER_FIXATION,
    )

    /** El vigente manda: quien bajó a un nivel ya superado lo ve como vigente, no como superado. */
    fun stateOf(level: LevelStatus): LevelState = when {
        level.current -> LevelState.CURRENT
        level.completed -> LevelState.COMPLETED
        level.unlocked -> LevelState.UNLOCKED
        else -> LevelState.LOCKED
    }

    fun criterion(level: LevelStatus): Criterion? {
        val criterion = level.definition.criterion ?: return null
        val verdict = level.verdict
        return Criterion(
            nextLevel = level.definition.id + 1,
            sessionsNeeded = criterion.sessions,
            thresholdPercent = percent(criterion.minComprehensionRaw),
            qualifying = verdict.qualifying,
            genresNeeded = criterion.minDistinctGenres,
            distinctGenres = verdict.distinctGenres,
            transferMissing = verdict.transferMissing,
        )
    }

    /** Medida solo si tiene WPM y fecha; la comprensión puede faltar y entonces se dice. */
    fun baseline(profile: UserProfileRecord): BaselineStatus {
        val wpm = profile.baselineWpm
        val at = profile.baselineMeasuredAt
        return if (wpm == null || at == null) {
            BaselineStatus.NotDone
        } else {
            BaselineStatus.Measured(wpm, profile.baselineComprehension?.let(::percent), at)
        }
    }

    fun totals(profile: UserProfileRecord): ProfileTotals = ProfileTotals(
        sessions = profile.totalSessions,
        minutes = profile.totalActiveMillis / MILLIS_PER_MINUTE,
        words = profile.totalWordsProcessed,
        bestComprehensionPercent = profile.bestComprehension?.let(::percent),
    )

    private fun percent(fraction: Double): Int = (fraction * PERCENT).roundToInt()

    private const val PERCENT = 100
    private const val MILLIS_PER_MINUTE = 60_000L
}
