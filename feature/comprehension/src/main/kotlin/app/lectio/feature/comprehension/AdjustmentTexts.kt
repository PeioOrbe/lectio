package app.lectio.feature.comprehension

import androidx.annotation.StringRes
import app.lectio.engine.adaptive.AdjustmentReason
import app.lectio.engine.adaptive.FatigueAdvice
import app.lectio.engine.adaptive.Lever
import app.lectio.engine.adaptive.PlateauAdvice
import kotlin.math.roundToInt

/*
 * Las palabras de «Qué cambia» (docs/07 §7.4), como datos: qué cadena y con qué argumentos. Son
 * funciones puras sobre los valores de presentación para que lo que se dice de cada motivo, cada
 * consejo y cada nivel se pruebe en la JVM sin pintar nada. La pantalla solo resuelve cada
 * `UiLine` con `stringResource`.
 *
 * Ninguna promete nada: cada línea describe lo que hizo el controlador y por qué (P2, docs/00 §4).
 */

private fun line(
    @StringRes res: Int,
    vararg args: Any,
) = UiLine(res, args.toList())

/** 0,85 → 85. Lo que la interfaz enseña son porcentajes enteros. */
private fun pct(fraction: Double): Int = (fraction * PERCENT).roundToInt()

/** «420 → 440 WPM», o «sin cambio» cuando el objetivo se queda donde estaba. */
fun targetLine(change: TargetChange): UiLine = if (change.targetBefore == change.targetAfter) {
    line(R.string.adjustment_target_same, change.targetAfter)
} else {
    line(R.string.adjustment_target_changed, change.targetBefore, change.targetAfter)
}

/**
 * El motivo en una frase (docs/07 §7.4: «440 WPM porque llevas tres sesiones por encima del 85 %»
 * enseña el criterio; «440» a secas es un oráculo). Los umbrales son los del snapshot de la
 * sesión. Un motivo que esta versión no conoce —una fila guardada por otra— cae en la frase
 * neutra, con su `targetBefore → targetAfter`, que sí se entiende.
 *
 * Bajar por comprensión no baja del mínimo de los ajustes: el controlador recorta al suelo y
 * conserva el motivo. Con el objetivo ya en él, decir «el objetivo baja» junto a «sin cambio»
 * sería falso, y se dice que no baja porque está en el mínimo.
 */
@Suppress("CyclomaticComplexMethod") // un caso por motivo del controlador, sin lógica anidada
fun reasonLine(change: TargetChange): UiLine {
    val t = change.thresholds
    return when (change.reason) {
        // Sin observación hay dos historias distintas: que no se midiera nada, o que la sesión no
        // alimente la curva a propósito. La lectura en columnas sí se corrige, y decirle «sin
        // comprensión medida» describía otra sesión (revisión de honestidad de la fase 6).
        AdjustmentReason.NOT_MEASURED -> when (change.notInCurve) {
            NotInCurve.COLUMNS -> line(R.string.adjustment_reason_columns)
            NotInCurve.NOT_TRAINING -> line(R.string.adjustment_reason_not_in_curve)
            null -> line(R.string.adjustment_reason_not_measured)
        }
        AdjustmentReason.RULE_INCREASE ->
            line(R.string.adjustment_reason_rule_increase, t.sessionsBeforeIncrease, pct(t.increaseThreshold))
        AdjustmentReason.RULE_HOLD -> line(
            R.string.adjustment_reason_rule_hold,
            pct(t.decreaseThreshold),
            t.sessionsBeforeIncrease,
            pct(t.increaseThreshold),
        )
        AdjustmentReason.RULE_DECREASE -> if (change.targetAfter < change.targetBefore) {
            line(R.string.adjustment_reason_rule_decrease, pct(t.decreaseThreshold))
        } else {
            line(R.string.adjustment_reason_rule_decrease_floor, pct(t.decreaseThreshold))
        }
        AdjustmentReason.CURVE -> line(R.string.adjustment_reason_curve, pct(t.comprehensionTarget))
        AdjustmentReason.CURVE_CAPPED -> line(R.string.adjustment_reason_curve_capped, pct(t.maxStepFraction))
        AdjustmentReason.CURVE_EXPLORE ->
            line(R.string.adjustment_reason_curve_explore, t.sessionsBeforeIncrease, pct(t.increaseThreshold))
        AdjustmentReason.FATIGUE_HOLD -> line(R.string.adjustment_reason_fatigue_hold)
        AdjustmentReason.FATIGUE_BRAKE -> line(R.string.adjustment_reason_fatigue_brake, pct(t.fatigueBrakeFactor))
        AdjustmentReason.PROBE_RESULT -> line(R.string.adjustment_reason_probe_result)
        AdjustmentReason.TARGET_UNREACHABLE ->
            line(R.string.adjustment_reason_target_unreachable, pct(t.comprehensionTarget))
        // UNKNOWN y cualquier motivo que una fase posterior añada: neutro, y nunca una frase inventada.
        else -> line(R.string.adjustment_reason_unknown)
    }
}

/**
 * La velocidad sostenible **con su incertidumbre** (docs/10 §125b) cuando la hay; si no, por qué
 * no: con la curva activa, el objetivo no se alcanza a ninguna velocidad; sin ella, todavía no hay
 * observaciones bastantes, y se dice cuántas hacen falta y cuántas hay.
 */
fun sustainableLine(change: TargetChange): UiLine {
    val estimate = change.sustainable
    return when {
        estimate != null ->
            line(
                R.string.adjustment_sustainable_value,
                estimate.wpm,
                estimate.error,
                pct(change.thresholds.comprehensionTarget),
            )
        change.curveActive -> line(R.string.adjustment_sustainable_unreachable)
        else -> line(
            R.string.adjustment_sustainable_pending,
            change.thresholds.minObservationsForCurve,
            change.observationCount,
        )
    }
}

/** El sondeo que viene (docs/04 §6.5), si viene. */
fun probeLine(change: TargetChange): UiLine? = change.probeWpm?.let {
    line(R.string.adjustment_probe, it, pct(change.thresholds.probeFactor - 1))
}

/**
 * El consejo de fatiga (docs/10 §137, docs/04 §6.4): acortar la sesión antes que bajar la
 * velocidad, y si sigue, descansar. El dato de Benedetto et al. (2015) lo añade la pantalla con
 * su etiqueta de evidencia junto al primero.
 */
fun fatigueLine(change: TargetChange): UiLine? {
    val t = change.thresholds
    return when (change.fatigueAdvice) {
        FatigueAdvice.NONE -> null
        FatigueAdvice.SHORTEN_SESSION -> line(
            R.string.adjustment_fatigue_shorten,
            t.fatigueShortenStreak,
            t.fatigueStreakAbove,
        )
        FatigueAdvice.REST_TWO_DAYS -> line(
            R.string.adjustment_fatigue_rest,
            t.fatigueRestStreak,
            t.fatigueStreakAbove,
        )
    }
}

/** Los consejos de meseta en su orden (docs/04 §6.5), con la palanca concreta; vacío sin meseta. */
fun plateauLines(change: TargetChange): List<UiLine> {
    if (change.plateauAdvice.isEmpty()) return emptyList()
    val t = change.thresholds
    return listOf(line(R.string.adjustment_plateau_header, t.plateauWindow)) + change.plateauAdvice.map { advice ->
        when (advice) {
            PlateauAdvice.Probe -> line(R.string.adjustment_plateau_probe, pct(t.probeFactor - 1))
            is PlateauAdvice.ChangeLever -> when (advice.lever) {
                Lever.WORDS_PER_FIXATION -> line(R.string.adjustment_plateau_words, advice.from, advice.to)
                Lever.GUIDE_LEVEL -> line(R.string.adjustment_plateau_guide, advice.from, advice.to)
            }
            PlateauAdvice.ChangeGenre -> line(R.string.adjustment_plateau_genre)
            PlateauAdvice.Rest -> line(R.string.adjustment_plateau_rest)
        }
    }
}

/**
 * El nivel (docs/07 §6): «Nivel N: x de n sesiones ≥ Y %», los géneros si el criterio pide más de
 * uno, la prueba de transferencia que falta y el nivel que esta sesión abrió. Sin la propuesta de
 * bajar, que va aparte porque lleva botones ([demotionLine]).
 */
fun levelLines(level: LevelStatus): List<UiLine> = buildList {
    val threshold = level.minComprehensionRaw
    if (threshold == null) {
        add(line(R.string.adjustment_level_final, level.levelId))
    } else {
        add(line(R.string.adjustment_level_progress, level.levelId, level.qualifying, level.needed, pct(threshold)))
    }
    if (level.genresNeeded > 1) add(line(R.string.adjustment_level_genres, level.distinctGenres, level.genresNeeded))
    if (level.transferMissing) add(line(R.string.adjustment_level_transfer))
    level.unlockedLevelId?.let { add(line(R.string.adjustment_level_unlocked, it)) }
}

/** La propuesta de bajar y lo que se respondió (docs/10 §91b); `null` si no se propuso. */
fun demotionLine(level: LevelStatus): UiLine? {
    val proposal = level.demotion ?: return null
    return when (proposal.choice) {
        DemotionChoice.PENDING -> line(
            R.string.adjustment_demotion_proposal,
            pct(proposal.thresholdRaw),
            proposal.streak,
            proposal.toLevelId,
        )
        DemotionChoice.DEMOTED -> line(R.string.adjustment_demotion_accepted, proposal.toLevelId)
        DemotionChoice.STAYED -> line(R.string.adjustment_demotion_declined, level.levelId)
    }
}

private const val PERCENT = 100
