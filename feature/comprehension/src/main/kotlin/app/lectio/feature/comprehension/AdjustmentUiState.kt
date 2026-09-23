package app.lectio.feature.comprehension

import androidx.annotation.StringRes
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.TextGenre
import app.lectio.domain.LevelOutcome
import app.lectio.domain.PendingOutcomeException
import app.lectio.domain.SessionOutcome
import app.lectio.engine.adaptive.AdaptiveConfig
import app.lectio.engine.adaptive.Adjustment
import app.lectio.engine.adaptive.AdjustmentReason
import app.lectio.engine.adaptive.Estimate
import app.lectio.engine.adaptive.FatigueAdvice
import app.lectio.engine.adaptive.LevelTable
import app.lectio.engine.adaptive.PlateauAdvice

/**
 * El resumen de la sesión con «Qué cambia» (docs/07 §7.4): cargando, listo, o el ajuste no se pudo
 * calcular. Todo son valores de presentación: la pantalla no toca el motor ni los repositorios.
 */
sealed interface AdjustmentUiState {

    data object Loading : AdjustmentUiState

    /**
     * El ajuste no se pudo calcular. Se dice, en vez de enseñar un resumen sin él: el barrido de
     * pendientes lo vuelve a intentar más tarde (`ApplyPendingOutcomes` dice cuándo).
     *
     * @property blockedByEarlier lo que falló fue una sesión anterior, y esta espera su turno: los
     *   ajustes van en el orden de las sesiones. Se dice así porque un «se volverá a intentar» a
     *   secas, sobre esta sesión, promete un reintento que fallará igual mientras la otra falle.
     */
    data class Failed(val blockedByEarlier: Boolean) : AdjustmentUiState

    /**
     * @property levelId el nivel del programa que planificó la sesión; `null` en una sesión libre.
     * @property backtracks `null` donde el modo no los registra ([backtracksOf]).
     * @property fatigue lo que se declaró en la pantalla de fatiga; `null` si no hay informe, y se
     *   dice «sin declarar».
     * @property change `null` cuando el modo no tiene familia (docs/10 §92b): entonces no hay
     *   adaptativo que explicar, y se dice.
     * @property level `null` cuando la sesión no la planificó el programa de niveles.
     */
    data class Ready(
        val title: String,
        val mode: ReadingMode,
        val genre: TextGenre,
        val levelId: Int?,
        val figures: ResultFigures,
        val backtracks: Backtracks?,
        val fatigue: DeclaredFatigue?,
        val change: TargetChange?,
        val level: LevelStatus?,
    ) : AdjustmentUiState
}

/**
 * Qué [AdjustmentUiState.Failed] toca: si la excepción es de una sesión anterior que detuvo el
 * barrido (`PendingOutcomeException`), esta no llegó a aplicarse y espera; si no, falló esta.
 */
fun failedStateOf(
    sessionId: String,
    failure: Throwable,
): AdjustmentUiState.Failed =
    AdjustmentUiState.Failed(blockedByEarlier = failure is PendingOutcomeException && failure.sessionId != sessionId)

/**
 * Una cadena con sus argumentos, sin resolver: lo que las funciones de `AdjustmentTexts.kt`
 * devuelven y la pantalla pasa por `stringResource`. Así lo que se dice se prueba en la JVM.
 */
data class UiLine(
    @StringRes val res: Int,
    val args: List<Any> = emptyList(),
)

/** Lo que la pantalla puede hacer: responder a la propuesta de bajar de nivel (docs/10 §91b). */
sealed interface AdjustmentIntent {
    data object AcceptDemotion : AdjustmentIntent

    data object DeclineDemotion : AdjustmentIntent
}

/**
 * Los umbrales con los que se explica el ajuste, leídos del snapshot de la sesión —los mismos que
 * usó el controlador (docs/04 §6.3), y no los ajustes de hoy— y de la configuración del motor.
 */
data class Thresholds(
    /** Objetivo de comprensión **bruto** (docs/10 §175a): el «≥ 85 %» de la velocidad sostenible. */
    val comprehensionTarget: Double,
    val increaseThreshold: Double,
    val decreaseThreshold: Double,
    val sessionsBeforeIncrease: Int,
    val maxStepFraction: Double,
    val probeFactor: Double,
    val minObservationsForCurve: Int,
    val fatigueBrakeFactor: Double,
    val fatigueStreakAbove: Int,
    val fatigueShortenStreak: Int,
    val fatigueRestStreak: Int,
    val plateauWindow: Int,
)

fun thresholdsOf(
    snapshot: SessionConfigSnapshot,
    config: AdaptiveConfig = AdaptiveConfig(),
): Thresholds = Thresholds(
    comprehensionTarget = snapshot.comprehensionTarget,
    increaseThreshold = snapshot.comprehensionIncreaseThreshold,
    decreaseThreshold = snapshot.comprehensionDecreaseThreshold,
    sessionsBeforeIncrease = snapshot.sessionsBeforeIncrease,
    maxStepFraction = config.maxStepFraction,
    probeFactor = config.probeFactor,
    minObservationsForCurve = config.minObservationsForCurve,
    fatigueBrakeFactor = config.fatigueBrakeFactor,
    fatigueStreakAbove = config.fatigueStreakAbove,
    fatigueShortenStreak = config.fatigueShortenStreak,
    fatigueRestStreak = config.fatigueRestStreak,
    plateauWindow = config.plateauWindow,
)

/**
 * «Qué cambia» (docs/07 §7.4): el ajuste del controlador con lo que hace falta para explicarlo.
 *
 * @property sustainable con su incertidumbre, siempre (docs/10 §125b); `null` cuando la curva no
 *   gobierna todavía o cuando el objetivo no se alcanza a ninguna velocidad.
 * @property observationCount las observaciones del bucket **con esta sesión**: el «llevas n» de
 *   antes de que la curva se active.
 * @property probeWpm el WPM del sondeo que viene, si viene.
 */
data class TargetChange(
    val reason: AdjustmentReason,
    val targetBefore: Int,
    val targetAfter: Int,
    val sustainable: Estimate?,
    val curveActive: Boolean,
    val observationCount: Int,
    val probeWpm: Int?,
    val fatigueAdvice: FatigueAdvice,
    val plateauAdvice: List<PlateauAdvice>,
    val thresholds: Thresholds,
)

fun targetChangeOf(
    adjustment: Adjustment,
    snapshot: SessionConfigSnapshot,
    observationCount: Int,
    config: AdaptiveConfig = AdaptiveConfig(),
): TargetChange = TargetChange(
    reason = adjustment.reason,
    targetBefore = adjustment.targetBefore,
    targetAfter = adjustment.targetAfter,
    sustainable = adjustment.sustainable,
    curveActive = adjustment.curveActive,
    observationCount = observationCount,
    probeWpm = adjustment.probeWpm.takeIf { adjustment.probeNext },
    fatigueAdvice = adjustment.fatigueAdvice,
    plateauAdvice = adjustment.plateauAdvice,
    thresholds = thresholdsOf(snapshot, config),
)

/**
 * Dónde queda el nivel (docs/07 §6): «x de n sesiones ≥ Y %», los géneros y la prueba de
 * transferencia si el nivel los pide, el siguiente si esta sesión lo abrió y la propuesta de bajar.
 *
 * @property minComprehensionRaw el umbral del criterio; `null` en el nivel sin final, que se
 *   mantiene y se mide.
 * @property demotion la propuesta de bajar (docs/10 §91b), o `null` si no toca: tampoco en el
 *   nivel 1, que no tiene anterior al que volver.
 */
data class LevelStatus(
    val levelId: Int,
    val qualifying: Int,
    val needed: Int,
    val minComprehensionRaw: Double?,
    val distinctGenres: Int,
    val genresNeeded: Int,
    val transferMissing: Boolean,
    val unlockedLevelId: Int?,
    val demotion: DemotionProposal?,
)

/**
 * Propone; no obliga (docs/07 §6): bajar lo decide el lector, y aquí queda lo que decidió.
 *
 * @property failed el último intento de bajar falló: la propuesta sigue pendiente, con sus dos
 *   botones, y se dice (docs/07 §8).
 */
data class DemotionProposal(
    val toLevelId: Int,
    val thresholdRaw: Double,
    val streak: Int,
    val choice: DemotionChoice = DemotionChoice.PENDING,
    val failed: Boolean = false,
)

enum class DemotionChoice {
    PENDING,
    DEMOTED,
    STAYED,
}

fun levelStatusOf(
    outcome: LevelOutcome,
    table: LevelTable = LevelTable(),
): LevelStatus {
    val verdict = outcome.verdict
    val previous = outcome.levelId - 1
    return LevelStatus(
        levelId = outcome.levelId,
        qualifying = verdict.qualifying,
        needed = verdict.needed,
        minComprehensionRaw = table[outcome.levelId].criterion?.minComprehensionRaw,
        distinctGenres = verdict.distinctGenres,
        genresNeeded = verdict.genresNeeded,
        transferMissing = verdict.transferMissing,
        unlockedLevelId = outcome.unlockedLevelId,
        demotion = if (verdict.proposeDemotion && previous >= 1) {
            DemotionProposal(previous, table.demotion.thresholdRaw, table.demotion.streak)
        } else {
            null
        },
    )
}

/**
 * El estado listo desde lo que dejó cerrar la sesión. Está fuera del ViewModel para probarlo en la
 * JVM: es donde se decide qué se enseña y qué se calla, y eso no puede depender de Android.
 *
 * «Qué cambia» enseña el ajuste del **primer** bucket de la sesión ([SessionOutcome.adjustments]), que
 * en una sesión de un texto es el único. El resumen por pasos de una sesión con plan, con un ajuste
 * por bucket, es de la oleada 3 (docs/fase-6-diseno.md §9, G1).
 */
fun readyStateOf(
    session: SessionRecord,
    title: String,
    outcome: SessionOutcome,
    observationCount: Int,
    fatigue: FatigueReportRecord?,
): AdjustmentUiState.Ready = AdjustmentUiState.Ready(
    title = title,
    mode = session.mode,
    genre = session.textGenre,
    levelId = session.levelId,
    figures = ResultFigures(session.achievedWpm, session.comprehension, session.effectiveWpm),
    backtracks = backtracksOf(session),
    fatigue = fatigue?.let { declaredFatigueOf(it) },
    change = outcome.adjustments.firstOrNull()?.let { targetChangeOf(it.adjustment, session.config, observationCount) },
    level = outcome.level?.let { levelStatusOf(it) },
)
