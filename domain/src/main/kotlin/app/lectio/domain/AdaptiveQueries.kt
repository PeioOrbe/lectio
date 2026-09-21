package app.lectio.domain

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.UserProfileRecord
import app.lectio.engine.adaptive.AdaptiveController
import app.lectio.engine.adaptive.AdaptiveState
import app.lectio.engine.adaptive.BucketHistory
import app.lectio.engine.adaptive.Observation
import app.lectio.engine.adaptive.SessionReport
import kotlinx.coroutines.flow.first

/**
 * A qué velocidad y con qué papel empieza la próxima sesión (docs/07 §2.4: el WPM de partida
 * «hasta que el adaptativo fije uno»).
 *
 * @property fromAdaptive si el WPM lo fijó el adaptativo del bucket o es el de los ajustes, que es
 *   lo que hay mientras el bucket no tenga estado.
 */
data class StartSuggestion(
    val wpm: Int,
    val role: SessionRole,
    val fromAdaptive: Boolean,
)

/**
 * El WPM de partida del lector y del marcapasos para un texto de [TextGenre] en un [ReadingMode]:
 * el objetivo del bucket si lo tiene, y el de sondeo cuando toca sondear (docs/04 §6.5) —el último
 * ajuste lo anunció con su velocidad y el estado dice que es el turno—; si el bucket no tiene
 * estado o el modo no tiene familia, el WPM por defecto de los ajustes. Cablearlo en el lector es de
 * la oleada siguiente.
 */
class SuggestedStart(
    private val adaptive: AdaptiveRepository,
    private val profiles: ProfileRepository,
    private val settings: SettingsRepository,
) {
    suspend operator fun invoke(
        genre: TextGenre,
        mode: ReadingMode,
    ): StartSuggestion {
        val prefs = settings.preferences.first()
        val bucket = ModeFamily.of(mode)
            ?.let { AdaptiveBucket(SessionLifecycle.LOCAL_PROFILE, it, GenreFamily.of(genre)) }
        val state = bucket?.let { adaptive.get(it) }
        return if (bucket == null || state == null) {
            StartSuggestion(prefs.defaultWpm, SessionRole.STANDARD, fromAdaptive = false)
        } else {
            fromState(bucket, state, prefs)
        }
    }

    private suspend fun fromState(
        bucket: AdaptiveBucket,
        state: AdaptiveStateRecord,
        prefs: UserPreferences,
    ): StartSuggestion {
        val streak = profiles.get(bucket.profileId)?.fatigueStreak ?: 0
        val last = adaptive.updatesOf(bucket, limit = 1).firstOrNull()
        val probeWpm = last?.takeIf { it.probeNext }?.probeWpm
        val probeDue = probeWpm != null && state.toEngine(streak).probeDue(adaptiveConfigOf(prefs))
        return if (probeDue) {
            StartSuggestion(probeWpm, SessionRole.PROBE, fromAdaptive = true)
        } else {
            StartSuggestion(state.currentTargetWpm, SessionRole.STANDARD, fromAdaptive = true)
        }
    }
}

/**
 * Rehace el estado de un bucket desde el de partida, repitiendo `update` sobre sus sesiones medidas
 * en orden, con la fatiga que había en cada momento: es la prueba de que el controlador es una
 * función del historial (docs/04 §6) y lo que permite auditar un estado guardado.
 *
 * Limitaciones admitidas: `minWpm` y `defaultWpm` se toman de las preferencias de **hoy**, no de las
 * del día de cada sesión, así que un suelo o un WPM por defecto cambiados después mueven la
 * reconstrucción; y solo se repiten las sesiones medidas del bucket, así que la racha de fatiga
 * —que cuenta también las sesiones sin medir y las de otros buckets— no es la del perfil, y una
 * sesión sin medir intercalada, que en `ApplySessionOutcome` ocupa una fila de la serie de
 * sostenibles, aquí no la ocupa. La fatiga «que había» es la registrada hasta el informe de la
 * sesión, o hasta su cierre si no lo tuvo.
 */
class ReconstructAdaptiveState(
    private val sessions: SessionRepository,
    questions: QuestionRepository,
    private val fatigue: FatigueRepository,
    private val profiles: ProfileRepository,
    private val settings: SettingsRepository,
) {
    private val observations = SessionObservations(questions)

    suspend operator fun invoke(bucket: AdaptiveBucket): AdaptiveState {
        val prefs = settings.preferences.first()
        val config = adaptiveConfigOf(prefs)
        val profile = profiles.get(bucket.profileId)
            ?: error("el perfil ${bucket.profileId} no tiene fila: la base no se sembró (docs/03 §2.8)")
        val measured = sessions.measuredForAnalysis().filter { it.adaptiveBucket() == bucket }
        val reports = fatigue.observeAll().first().asReversed()
        val target = measured.firstOrNull()?.config?.comprehensionTarget ?: prefs.comprehensionTarget
        val controller = AdaptiveController(config)
        val replay = Replay(config.window, config.plateauWindow)
        var state = initialAdaptiveState(profile, prefs, target, config)
        for (session in measured) {
            val observation = observations.of(session, bucket.modeFamily)
            val own = reports.firstOrNull { it.sessionId == session.id }
            val report = SessionReport(
                snapshot = session.config,
                observations = listOfNotNull(observation),
                comprehensionRaw = observation?.let { session.comprehension },
                fatigue = own?.toSample(),
            )
            val history = replay.history(observation, recentFatigue(reports, session, own), own)
            val outcome = controller.update(state, report, history)
            replay.record(observation, outcome.adjustment.curveActive, outcome.adjustment.sustainable?.wpm)
            state = outcome.state
        }
        return state
    }

    /** Los informes que había al cerrar la sesión: hasta el suyo, o hasta su cierre si no lo tuvo. */
    private fun recentFatigue(
        reports: List<FatigueReportRecord>,
        session: SessionRecord,
        own: FatigueReportRecord?,
    ): List<FatigueReportRecord> {
        val cutoff = own?.recordedAt ?: session.endedAt ?: return emptyList()
        return reports.filter { !it.recordedAt.isAfter(cutoff) }.takeLast(FATIGUE_HISTORY)
    }

    /** Lo que `ApplySessionOutcome` lee de la base en cada cierre, acumulado aquí sesión a sesión. */
    private class Replay(
        private val window: Int,
        private val plateauWindow: Int,
    ) {
        private val observations = mutableListOf<Observation>()

        /** Por ajuste: si tuvo observación y curva activa, su sostenible; si no, nada, como el filtro de la serie. */
        private val sustainables = mutableListOf<Int?>()

        fun history(
            observation: Observation?,
            recent: List<FatigueReportRecord>,
            own: FatigueReportRecord?,
        ): BucketHistory = BucketHistory(
            observations = (observations + listOfNotNull(observation)).takeLast(window),
            sustainableWpms = sustainables.takeLast(plateauWindow).filterNotNull(),
            fatigue = fatigueSamples(recent, own),
        )

        fun record(
            observation: Observation?,
            curveActive: Boolean,
            sustainableWpm: Int?,
        ) {
            observation?.let { observations += it }
            sustainables += sustainableWpm?.takeIf { observation != null && curveActive }
        }
    }
}

/**
 * Cambiar el nivel vigente a mano (docs/07 §6): es lo que hace el lector cuando acepta la propuesta
 * de bajar (docs/10 §91b), o cuando quiere volver a uno ya superado. Solo admite un nivel
 * desbloqueado: no se salta (docs/10 §90b).
 */
class ChangeCurrentLevel(
    private val levels: LevelRepository,
    private val profiles: ProfileRepository,
) {
    suspend operator fun invoke(levelId: Int): UserProfileRecord {
        val level = requireNotNull(levels.get(levelId)) { "no hay nivel $levelId" }
        require(level.unlockedAt != null) { "el nivel $levelId no está desbloqueado: no se salta (docs/10 §90b)" }
        val profile = profiles.get(SessionLifecycle.LOCAL_PROFILE)
            ?: error("el perfil ${SessionLifecycle.LOCAL_PROFILE} no tiene fila: la base no se sembró (docs/03 §2.8)")
        val updated = profile.copy(currentLevel = levelId)
        if (updated != profile) profiles.update(updated)
        return updated
    }
}
