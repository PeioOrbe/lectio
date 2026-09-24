package app.lectio.feature.comprehension

import androidx.annotation.StringRes
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.TextGenre
import app.lectio.domain.LevelOutcome
import app.lectio.domain.PendingOutcomeException
import app.lectio.domain.SessionOutcome
import app.lectio.domain.feedsCurve
import app.lectio.domain.readsInColumns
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

    /**
     * El resumen de una sesión con plan —completa, corta, línea base— ([planReadyStateOf]): la cabecera
     * con su clase y su nivel, la lectura del nivel con sus tres números, los pasos, el par con y sin
     * ORP, la retención, la fatiga, «Qué cambia» con **un apartado por bucket** y el nivel.
     *
     * @property completed ningún paso quedó abandonado (`FinishTrainingSession`): si no, se dice.
     * @property principal el texto del nivel con los tres números de docs/10 §123; null si no se midió.
     * @property pair el par de la completa; null en los planes que no lo tienen.
     * @property retention la retención a los diez minutos; null en los planes que no la tienen.
     * @property changes un ajuste por bucket que tocó la sesión, en su orden; vacía si ninguno.
     * @property level `null` cuando la sesión no la planificó el programa de niveles.
     */
    data class PlanReady(
        val kind: SessionPlanKind,
        val completed: Boolean,
        val levelId: Int?,
        val principal: PrincipalReading?,
        val steps: List<StepSummary>,
        val pair: PairSummary?,
        val retention: RetentionSummary?,
        val fatigue: DeclaredFatigue?,
        val changes: List<BucketChange>,
        val level: LevelStatus?,
    ) : AdjustmentUiState
}

/** El nivel que enseña un resumen listo, sea de una lectura de un texto o de una sesión con plan. */
val AdjustmentUiState.levelStatus: LevelStatus?
    get() = when (this) {
        is AdjustmentUiState.Ready -> level
        is AdjustmentUiState.PlanReady -> level
        AdjustmentUiState.Loading, is AdjustmentUiState.Failed -> null
    }

/** El mismo resumen con [level] al día: lo que cambia al responder a la propuesta de bajar (docs/10 §91b). */
fun AdjustmentUiState.withLevel(level: LevelStatus): AdjustmentUiState = when (this) {
    is AdjustmentUiState.Ready -> copy(level = level)
    is AdjustmentUiState.PlanReady -> copy(level = level)
    AdjustmentUiState.Loading, is AdjustmentUiState.Failed -> this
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
 * devuelven y la pantalla pasa por `stringResource`. Así lo que se dice se prueba en la JVM. Un
 * argumento que es a su vez un [UiLine] se resuelve antes —el nombre de un modo dentro de una frase—.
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
/**
 * Por qué la sesión llegó al controlador **sin observación** (`AdjustmentReason.NOT_MEASURED`), cuando no
 * fue porque no se midiera nada: `feedsCurve` la deja fuera de la curva a propósito (docs/09 G98), y
 * entonces «sin comprensión medida no hay base para mover nada» describe otra cosa —la lectura en
 * columnas sí se corrige, y su comprensión se guarda—.
 */
enum class NotInCurve {
    /**
     * El texto continuo en dos columnas (docs/10 §119c): con renglones de unos 18 caracteres su
     * velocidad no es la de la página libre con la que comparte bucket, así que no mueve su objetivo.
     */
    COLUMNS,

    /** Una línea base, un experimento o una transferencia: miden una condición que el adaptativo no gobierna. */
    NOT_TRAINING,
}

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
    /**
     * Con [reason] `NOT_MEASURED`, por qué la sesión no aporta observación aunque midiera: null cuando de
     * verdad no se midió nada.
     */
    val notInCurve: NotInCurve? = null,
)

fun targetChangeOf(
    adjustment: Adjustment,
    snapshot: SessionConfigSnapshot,
    observationCount: Int,
    config: AdaptiveConfig = AdaptiveConfig(),
    notInCurve: NotInCurve? = null,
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
    notInCurve = notInCurve,
)

/**
 * Por qué [session] no alimenta la curva (`feedsCurve`, docs/09 G98), o null si la alimenta. Lo mira el
 * resumen para no decir «no se midió nada» de una lectura que sí se corrigió.
 */
fun notInCurveOf(session: SessionRecord): NotInCurve? = when {
    session.feedsCurve -> null
    session.readsInColumns -> NotInCurve.COLUMNS
    else -> NotInCurve.NOT_TRAINING
}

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
 * en una sesión de un texto es el único. Una sesión con plan, con un ajuste por bucket, tiene su propio
 * estado ([planReadyStateOf]).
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
    change = outcome.adjustments.firstOrNull()?.let {
        targetChangeOf(it.adjustment, session.config, observationCount, notInCurve = notInCurveOf(session))
    },
    level = outcome.level?.let { levelStatusOf(it) },
)
