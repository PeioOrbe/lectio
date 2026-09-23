package app.lectio.domain

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.UserProfileRecord
import app.lectio.core.model.coherent
import app.lectio.engine.adaptive.AdaptiveConfig
import app.lectio.engine.adaptive.AdaptiveController
import app.lectio.engine.adaptive.AdaptiveState
import app.lectio.engine.adaptive.BucketHistory
import app.lectio.engine.adaptive.CurveParams
import app.lectio.engine.adaptive.Observation
import app.lectio.engine.adaptive.SessionReport
import kotlin.coroutines.cancellation.CancellationException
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
 * el objetivo del bucket si lo tiene, y el de sondeo cuando toca sondear (docs/04 §6.5); si el
 * bucket no tiene estado o el modo no tiene familia, el WPM por defecto de los ajustes. Lo piden
 * el lector al empezar una lectura, el marcapasos del modo 1 al empezar la suya (el modo 1 sin
 * marcapasos no: G137) y «Entrenar» para pintar el plan de la próxima sesión.
 *
 * **Antes, las sesiones pendientes** ([ApplyPendingOutcomes]), y por eso **solo se puede llamar
 * donde ningún cierre esté en curso**: si la sesión anterior está entre su cuestionario y su
 * resumen, el barrido la aplicaría sin comprensión o sin fatiga, y la que se midiera después no
 * entraría nunca en la curva (docs/09 G124). El lector y el marcapasos lo cumplen porque piden la
 * sugerencia al abrir una lectura nueva, cuando el cierre de la anterior ya terminó o se abandonó.
 * «Entrenar» no empieza ninguna lectura: lo cumple porque pide el plan al pasar a primer plano
 * (`ON_RESUME`), como el inicio, y nunca en la vista previa del atrás predictivo, que solo la lleva
 * a `STARTED` mientras el cuestionario, la fatiga o el resumen siguen delante. **Un llamador nuevo
 * tiene que cumplir la misma condición**, o barrer con él es el fallo que G124 quitó del arranque.
 *
 * Lo que quede sin ajuste —el resumen que no se llegó a ver, el proceso que murió antes— se aplica
 * aquí, en orden, y el WPM de partida ya cuenta la sesión anterior. Si el barrido falla, se sugiere
 * igual con el estado como está: la sesión fallida y las que van detrás esperan al próximo barrido,
 * que vuelve a intentarlo en orden, y quedarse sin sugerencia por ella dejaría al lector con el WPM
 * de los ajustes, que cuenta todavía menos.
 *
 * **El sondeo lo decide el último ajuste del bucket.** Si anunció uno (`probeNext` con su
 * `probeWpm`), toca, venga de la meseta o de la racha: el ajuste es posterior a la última sesión del
 * bucket y ya decidió con el estado de entonces, que es el de ahora. Volver a exigir aquí
 * `probeDue` al estado repetiría la decisión con otra regla y perdería el sondeo por racha.
 *
 * **Dentro del rango de los ajustes.** El WPM sale acotado a `[minWpm, maxWpm]` de las preferencias
 * coherentes, que es como lo acotan el lector y el marcapasos al empezar: así «Entrenar» dice el
 * mismo número con el que después arranca la lectura.
 *
 * **Sin sondeo, cuando no puede serlo** (fase 6). Una sesión con plan pide la sugerencia una vez por
 * bucket, y en un bucket que pide sondeo solo lo lleva un paso que tenga preguntas: los demás van al
 * objetivo del bucket (docs/fase-6-diseno.md §3.1). Con `allowProbe = false` se devuelve ese objetivo
 * con papel `STANDARD`, aunque el último ajuste anuncie un sondeo; el anuncio sigue en pie para el
 * siguiente paso o la siguiente sesión que sí lo lleve.
 */
class SuggestedStart(
    private val adaptive: AdaptiveRepository,
    private val settings: SettingsRepository,
    private val pending: ApplyPendingOutcomes,
) {
    suspend operator fun invoke(
        genre: TextGenre,
        mode: ReadingMode,
        allowProbe: Boolean = true,
    ): StartSuggestion {
        applyPending()
        val prefs = settings.preferences.first().coherent()
        val bucket = ModeFamily.of(mode)
            ?.let { AdaptiveBucket(SessionLifecycle.LOCAL_PROFILE, it, GenreFamily.of(genre)) }
        val state = bucket?.let { adaptive.get(it) }
        val suggestion = if (bucket == null || state == null) {
            StartSuggestion(prefs.defaultWpm, SessionRole.STANDARD, fromAdaptive = false)
        } else {
            fromState(bucket, state, allowProbe)
        }
        return suggestion.copy(wpm = suggestion.wpm.coerceIn(prefs.minWpm, prefs.maxWpm))
    }

    /** El barrido de las pendientes; un fallo no impide sugerir, la cancelación sigue su camino. */
    private suspend fun applyPending() {
        runCatching { pending() }
            .onFailure { if (it !is Exception || it is CancellationException) throw it }
    }

    private suspend fun fromState(
        bucket: AdaptiveBucket,
        state: AdaptiveStateRecord,
        allowProbe: Boolean,
    ): StartSuggestion {
        val probeWpm = if (allowProbe) {
            adaptive.updatesOf(bucket, limit = 1).firstOrNull()?.takeIf { it.probeNext }?.probeWpm
        } else {
            null
        }
        return if (probeWpm != null) {
            StartSuggestion(probeWpm, SessionRole.PROBE, fromAdaptive = true)
        } else {
            StartSuggestion(state.currentTargetWpm, SessionRole.STANDARD, fromAdaptive = true)
        }
    }
}

/**
 * Rehace el estado de un bucket desde el de partida, repitiendo `update` sobre las sesiones que
 * dejaron ajuste en él, en el orden en que lo dejaron y con la fatiga que había en cada momento: es
 * la prueba de que el controlador es una función del historial (docs/04 §6) y lo que permite
 * auditar un estado guardado.
 *
 * Parte de donde partió el bucket: del prior guardado en su estado (docs/04 §6.2) y del
 * `targetBefore` de su primer ajuste, no del perfil de hoy. El orden real es «bucket primero, línea
 * base después» mientras el entrenamiento no espere a A5 (CLAUDE.md «Estado», docs/10 §83b), y una
 * línea base medida después de abrir el bucket cambiaría el prior de partida sin que nada estuviera
 * mal. El perfil solo decide cuando el bucket no tiene estado, que es el de partida sin sesiones.
 *
 * Las sesiones que se repiten son las que tienen fila en `adaptive_update`, medidas o no: las mismas
 * que `ApplySessionOutcome` vio, y por eso una medida antes de que existiera el adaptativo no cuenta
 * ni aquí ni allí, y una sin medir intercalada mueve aquí el tope de fatiga como lo movió allí. Lo que
 * cada una aporta al bucket sale de sus pasos, como en el cierre ([SessionObservations]): todas sus
 * observaciones en él, el par como una, con la configuración y la comprensión bruta del bucket.
 * Limitaciones admitidas: `minWpm` se toma de las preferencias de **hoy**, no de las del día de
 * cada sesión, así que un suelo cambiado después mueve la reconstrucción; y la racha de fatiga
 * —que cuenta también las sesiones de otros buckets— no es la del perfil. La fatiga «que había» es
 * la registrada hasta el informe de la sesión, o hasta su cierre si no lo tuvo ([recentFatigueAt],
 * la misma regla con la que la lee el cierre).
 */
class ReconstructAdaptiveState(
    private val sessions: SessionRepository,
    questions: QuestionRepository,
    private val adaptive: AdaptiveRepository,
    private val fatigue: FatigueRepository,
    private val profiles: ProfileRepository,
    private val settings: SettingsRepository,
) {
    private val observations = SessionObservations(questions)

    suspend operator fun invoke(bucket: AdaptiveBucket): AdaptiveState {
        val prefs = settings.preferences.first()
        val config = adaptiveConfigOf(prefs, bucket.modeFamily)
        val updates = adaptive.observeUpdates(bucket).first().asReversed()
        val closed = updates.map { update ->
            val session = sessions.get(update.sessionId)
                ?: error("la sesión ${update.sessionId} dejó ajuste en $bucket y no tiene fila")
            session to observations.of(session, sessions.stepsFor(session), bucket)
        }
        val reports = fatigue.observeAll().first().asReversed()
        val target = closed.firstOrNull()?.second?.snapshot?.comprehensionTarget ?: prefs.comprehensionTarget
        val controller = AdaptiveController(config)
        val replay = Replay(config.window, config.plateauWindow)
        var state = startingState(bucket, updates.firstOrNull(), target, prefs, config)
        for ((session, observed) in closed) {
            val own = reports.firstOrNull { it.sessionId == session.id }
            val report = SessionReport(
                snapshot = observed.snapshot,
                observations = observed.observations,
                comprehensionRaw = observed.comprehensionRaw,
                fatigue = own?.toSample(),
            )
            val history = replay.history(observed.observations, recentFatigueAt(reports, session, own), own)
            val outcome = controller.update(state, report, history)
            replay.record(observed.observations, outcome.adjustment.curveActive, outcome.adjustment.sustainable?.wpm)
            state = outcome.state
        }
        return state
    }

    /**
     * De dónde partió el bucket: si tiene estado, de su prior guardado y del objetivo con el que
     * empezó —el `targetBefore` de su primer ajuste, [first], que el estado no conserva—, subido al
     * suelo de hoy como lo sube [initialAdaptiveState]; sin estado no hay sesiones, y el de partida
     * es el del perfil, línea base incluida si la hay.
     */
    private suspend fun startingState(
        bucket: AdaptiveBucket,
        first: AdaptiveUpdateRecord?,
        comprehensionTarget: Double,
        prefs: UserPreferences,
        config: AdaptiveConfig,
    ): AdaptiveState {
        val stored = adaptive.get(bucket)
        if (stored == null || first == null) {
            val profile = profiles.get(bucket.profileId)
                ?: error("el perfil ${bucket.profileId} no tiene fila: la base no se sembró (docs/03 §2.8)")
            return initialAdaptiveState(profile, prefs, comprehensionTarget, config)
        }
        val prior = CurveParams(asymptote = stored.priorAsymptote, w50 = stored.priorW50, slope = stored.priorSlope)
        val startTarget = first.targetBefore.coerceAtLeast(config.minTargetWpm)
        return AdaptiveState.from(prior, startTarget, comprehensionTarget, config)
    }

    /**
     * Lo que `ApplySessionOutcome.history` lee de la base en cada cierre, acumulado aquí sesión a
     * sesión: las observaciones vistas y la serie de sostenibles, que solo cuenta los ajustes con
     * observación, curva activa y sostenible, como `sustainableUpdatesOf`. Una sesión sin nada de
     * eso no ocupa sitio en la ventana de la meseta ni aquí ni allí.
     */
    private class Replay(
        private val window: Int,
        private val plateauWindow: Int,
    ) {
        private val observations = mutableListOf<Observation>()
        private val sustainables = mutableListOf<Int>()

        fun history(
            current: List<Observation>,
            recent: List<FatigueReportRecord>,
            own: FatigueReportRecord?,
        ): BucketHistory = BucketHistory(
            observations = (observations + current).takeLast(window),
            sustainableWpms = sustainables.takeLast(plateauWindow),
            fatigue = fatigueSamples(recent, own),
        )

        fun record(
            current: List<Observation>,
            curveActive: Boolean,
            sustainableWpm: Int?,
        ) {
            observations += current
            if (current.isNotEmpty() && curveActive && sustainableWpm != null) sustainables += sustainableWpm
        }
    }
}

/**
 * Cambiar el nivel vigente a mano (docs/07 §6): es lo que hace el lector cuando acepta la propuesta
 * de bajar (docs/10 §91b), o cuando quiere volver a uno ya superado. Solo admite un nivel
 * desbloqueado: no se salta (docs/10 §90b).
 *
 * Escribe solo el nivel vigente ([ProfileRepository.setCurrentLevel]): corre fuera del cerrojo del
 * barrido del adaptativo, y con el perfil entero pisaba lo que el cierre de una sesión escribiera
 * entretanto, o el cierre lo pisaba a él.
 */
class ChangeCurrentLevel(
    private val levels: LevelRepository,
    private val profiles: ProfileRepository,
) {
    suspend operator fun invoke(levelId: Int): UserProfileRecord {
        val level = requireNotNull(levels.get(levelId)) { "no hay nivel $levelId" }
        require(level.unlockedAt != null) { "el nivel $levelId no está desbloqueado: no se salta (docs/10 §90b)" }
        profiles.setCurrentLevel(SessionLifecycle.LOCAL_PROFILE, levelId)
        return profiles.get(SessionLifecycle.LOCAL_PROFILE)
            ?: error("el perfil ${SessionLifecycle.LOCAL_PROFILE} no tiene fila: la base no se sembró (docs/03 §2.8)")
    }
}
