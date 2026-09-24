package app.lectio.feature.profile

import app.lectio.core.model.UserProfileRecord
import app.lectio.domain.BaselineProgress
import app.lectio.domain.LevelOverview
import app.lectio.domain.LevelStatus
import app.lectio.domain.TrainingPlan
import app.lectio.engine.adaptive.DemotionRule
import app.lectio.engine.adaptive.LevelLever
import kotlin.math.roundToInt

/**
 * De los nueve niveles del dominio a lo que pinta el perfil (docs/07 §6). Es una función pura:
 * toda la lógica de la pantalla vive aquí y se prueba sin dominio ni Compose.
 */
internal object ProfileMapping {
    /**
     * [progress] es lo que el dominio sabe de la línea base (`PlanBaselineSession.progress()`); null
     * mientras no se ha leído, y entonces la tarjeta dice lo que es y nada más: qué falta y cuándo se
     * podrá no se inventan.
     */
    fun state(
        overview: LevelOverview,
        progress: BaselineProgress? = null,
    ): ProfileUiState = ProfileUiState(
        loading = false,
        levels = overview.levels.map { row(it, overview.demotion) },
        baseline = baseline(overview.profile, progress),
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

    /**
     * La tarjeta de la línea base (docs/07 §6). Lo medido y la ronda salen de **la misma fuente**, las
     * rondas medidas del dominio (`BaselineProgress.measured`): el perfil lo escribe después
     * `ApplySessionOutcome`, y entre el cierre de la sesión y el barrido la tarjeta decía «Sin hacer» y a
     * la vez «queda la segunda ronda, dentro de siete días». El perfil es el respaldo: lo que sale de él
     * cuando el dominio todavía no ha contestado, o cuando ya no queda la sesión que lo midió.
     *
     * Medida solo si tiene WPM y fecha; la comprensión puede faltar en una fila antigua del perfil y
     * entonces se dice «sin medir» (regla 2). Una ronda medida siempre la lleva.
     */
    fun baseline(
        profile: UserProfileRecord,
        progress: BaselineProgress? = null,
    ): BaselineCard {
        val wpm = profile.baselineWpm
        val at = profile.baselineMeasuredAt
        val fromProfile = if (wpm == null || at == null) {
            null
        } else {
            BaselineMeasured(wpm, profile.baselineComprehension?.let(::percent), at)
        }
        val measured = progress?.measured?.firstOrNull()
            ?.let { BaselineMeasured(it.wpm, percent(it.comprehension), it.measuredAt) }
            ?: fromProfile
        return BaselineCard(
            round = progress?.round,
            measured = measured,
            canStart = progress?.canStart == true,
            availableAt = progress?.availableAt,
            missing = (progress?.plan as? TrainingPlan.Missing)?.baseline?.let {
                BaselineTexts(available = it.available, needed = it.texts)
            },
            // solo importa antes de empezar: sin ronda o sin textos, lo que falta es otra cosa y se dice
            unsigned = progress
                ?.takeIf { it.round != null && it.plan is TrainingPlan.Ready && !it.measurable }
                ?.let { BaselineSpend(spends = it.spendsTexts, left = it.reservedUnread) },
            contaminated = progress?.contaminated == true,
        )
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
