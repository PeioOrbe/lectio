package app.lectio.engine.adaptive

import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.engine.metrics.corrected
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Lo que la sesión recién terminada aporta al bucket.
 *
 * @property snapshot la configuración congelada de esa sesión: de ella se leen los umbrales de
 *   §6.3, `wpmStep`, `maxWpm`, y las palancas para el consejo de meseta.
 * @property observation el bloque con preguntas, o `null` si la comprensión no se midió. Entonces
 *   [comprehensionRaw] también es `null` y el objetivo no se mueve.
 * @property comprehensionRaw la comprensión **bruta** de la sesión: es la que se compara con los
 *   umbrales (docs/10 §175a) y la que se guarda en `lastComprehension`.
 * @property fatigue la muestra de fatiga de esta sesión, si se registró.
 */
data class SessionReport(
    val snapshot: SessionConfigSnapshot,
    val observation: Observation?,
    val comprehensionRaw: Double?,
    val fatigue: FatigueSample?,
) {
    init {
        require((observation == null) == (comprehensionRaw == null)) {
            "la observación y la comprensión bruta van juntas: o se midió o no se midió"
        }
        require(comprehensionRaw == null || comprehensionRaw in 0.0..1.0) {
            "la comprensión bruta está en 0..1: $comprehensionRaw"
        }
    }
}

/**
 * Lo que el bucket recuerda de sus sesiones anteriores, que el estado no guarda.
 *
 * @property observations las últimas *K* observaciones del bucket, **la nueva incluida**: la
 *   curva se reajusta desde el prior sobre ellas (docs/04 §6.2).
 * @property sustainableWpms la velocidad sostenible que dejó cada sesión medida anterior, en
 *   orden; la de esta sesión la añade el controlador antes de buscar la meseta (§6.5).
 * @property fatigue las muestras de fatiga recientes, la de esta sesión incluida si la hay, la más
 *   nueva al final: las tres últimas modulan (§6.4) y seis dicen si la fatiga sube (§6.5).
 */
data class BucketHistory(
    val observations: List<Observation>,
    val sustainableWpms: List<Int>,
    val fatigue: List<FatigueSample>,
)

/** Una estimación con su incertidumbre: «435 ±38» (docs/07 §7.4, docs/10 §125b). */
data class Estimate(
    val wpm: Int,
    val error: Int,
)

/**
 * Lo que cambia para la próxima sesión y por qué. Es lo que el resumen explica (docs/07 §7.4):
 * «440 WPM porque llevas tres sesiones por encima del 85 %» enseña el criterio; «440» a secas es
 * un oráculo.
 *
 * @property sustainable la velocidad sostenible estimada con su error, solo cuando la curva
 *   gobierna ([curveActive]); antes, la estimación la sostiene el prior y no se enseña como medida.
 *   Un `wpm` de 0 con la curva activa es «el objetivo no se alcanza a ninguna velocidad».
 * @property probeNext si la próxima sesión del bucket es de sondeo, a [probeWpm].
 * @property plateauAdvice vacía sin meseta; con ella, los consejos en el orden de §6.5.
 */
data class Adjustment(
    val reason: AdjustmentReason,
    val targetBefore: Int,
    val targetAfter: Int,
    val sustainable: Estimate?,
    val probeNext: Boolean,
    val probeWpm: Int?,
    val fatigueAdvice: FatigueAdvice,
    val plateauAdvice: List<PlateauAdvice>,
    val curveActive: Boolean,
)

data class AdaptiveOutcome(
    val state: AdaptiveState,
    val adjustment: Adjustment,
)

/**
 * El controlador de tres capas de docs/04 §6, al terminar cada sesión: recibe el estado del bucket
 * y lo que la sesión dejó, devuelve el estado nuevo y el ajuste explicado. Es una función pura y
 * determinista: el mismo estado y las mismas entradas dan el mismo resultado, y el estado de un
 * bucket se reconstruye rehaciendo su historial.
 *
 * El orden de [update], que es el que la interfaz explica:
 * 1. **Sin medida** ([SessionReport.observation] nulo): [AdjustmentReason.NOT_MEASURED]. Solo se
 *    actualizan la fatiga (racha y consejo) y el tope que impone; el objetivo no se mueve, porque
 *    no hay base para moverlo (§6.3).
 * 2. **Reajuste**: la curva se ajusta desde el prior sobre las últimas *K* observaciones, y la
 *    sesión entra en `lastComprehension` y en las rachas de §6.3, salvo que sea un sondeo, que
 *    entra en la curva y **no toca las rachas**.
 * 3. **Propuesta**: tras un sondeo, la velocidad sostenible ([AdjustmentReason.PROBE_RESULT]); con
 *    `minObservationsForCurve` observaciones o más en la ventana, la velocidad sostenible de la
 *    curva ([AdjustmentReason.CURVE]); si no, las reglas de §6.3.
 * 4. **Tope entre sesiones** (docs/10 §88b): la propuesta no se aleja más de `maxStepFraction` del
 *    objetivo anterior, en las dos direcciones. Si recorta a la curva, [AdjustmentReason.CURVE_CAPPED].
 * 5. **Fatiga** (§6.4): no subir o frenar, contra la velocidad actual. Si limita de verdad,
 *    [AdjustmentReason.FATIGUE_HOLD] o [AdjustmentReason.FATIGUE_BRAKE].
 * 6. **Redondeo** al `wpmStep` del snapshot **dentro** de los topes anteriores y de
 *    `[minTargetWpm, maxWpm]`: el paso nunca deshace un tope.
 * 7. **Meseta** (§6.5): con la serie de velocidades sostenibles más la nueva, y solo cuando las
 *    ocho de la ventana salieron de una curva activa (🟦): antes las sostiene el prior, y una serie
 *    plana sería la ausencia de datos, no una meseta.
 * 8. **Sondeo y consejos**: el contador de sondeos, el consejo de fatiga y, con meseta, los de §6.5.
 */
class AdaptiveController(private val config: AdaptiveConfig = AdaptiveConfig()) {

    fun update(
        state: AdaptiveState,
        session: SessionReport,
        history: BucketHistory,
    ): AdaptiveOutcome {
        val fatigueStreak = FatigueCap.nextStreak(state.fatigueStreak, session.fatigue, config)
        val fatigueAdvice = FatigueCap.advice(fatigueStreak, config)
        val observation =
            session.observation ?: return notMeasured(state, session.snapshot, history, fatigueStreak, fatigueAdvice)
        require(observation in history.observations) { "el historial tiene que incluir la observación nueva" }

        // 2. reajuste
        val snapshot = session.snapshot
        val fit = PsychometricFit.fit(history.observations, state.prior, config)
        val targetCorrected = corrected(snapshot.comprehensionTarget, config.optionCount)
        val sustainable = fit.sustainableWpm(targetCorrected).roundToInt()
        val sustainableError = fit.sustainableWpmError(targetCorrected).roundToInt()
        val curveActive = fit.observationCount >= config.minObservationsForCurve
        val measured = state.withMeasurement(observation, session.comprehensionRaw!!, snapshot)

        // 3. propuesta
        val proposal = when {
            observation.probe -> RuleDecision(sustainable, AdjustmentReason.PROBE_RESULT)
            curveActive -> RuleDecision(sustainable, AdjustmentReason.CURVE)
            else -> FallbackRules.adjust(measured, snapshot)
        }
        // 4, 5 y 6: tope entre sesiones, fatiga y redondeo dentro de los topes
        val current = state.currentTargetWpm
        val capped = capBetweenSessions(current, proposal)
        val fatigue = FatigueCap.apply(history.fatigue, current, capped.targetWpm, config)
        val reason = reasonAfterFatigue(capped, fatigue)
        val targetAfter = snapToStep(fatigue.wpm, current, fatigue.cap, snapshot)

        // 7 y 8: meseta, sondeo y consejos
        val plateau = if (fit.observationCount >= plateauEligibleAt()) {
            PlateauDetector.detect(history.sustainableWpms + sustainable, config)
        } else {
            PlateauResult.NONE
        }
        val newState = measured.copy(
            w50 = fit.w50,
            slope = fit.slope,
            asymptote = fit.asymptote,
            fitConfidence = fit.fitConfidence,
            observationCount = state.observationCount + 1,
            currentTargetWpm = targetAfter,
            sustainableWpm = sustainable,
            sustainableWpmError = sustainableError,
            plateauDetected = plateau.detected,
            plateauWpm = plateau.plateauWpm,
            sessionsSinceProbe = if (observation.probe) 0 else state.sessionsSinceProbe + 1,
            fatigueCap = fatigue.cap,
            fatigueStreak = fatigueStreak,
        )
        val probeNext = newState.probeDue(config)
        val adjustment = Adjustment(
            reason = reason,
            targetBefore = current,
            targetAfter = targetAfter,
            sustainable = if (curveActive) Estimate(sustainable, sustainableError) else null,
            probeNext = probeNext,
            probeWpm = if (probeNext) probeWpm(sustainable, snapshot) else null,
            fatigueAdvice = fatigueAdvice,
            plateauAdvice = plateauAdvice(plateau, probeNext, snapshot, history),
            curveActive = curveActive,
        )
        return AdaptiveOutcome(newState, adjustment)
    }

    /** Paso 8: los consejos de §6.5, solo con meseta. */
    private fun plateauAdvice(
        plateau: PlateauResult,
        probeNext: Boolean,
        snapshot: SessionConfigSnapshot,
        history: BucketHistory,
    ): List<PlateauAdvice> =
        if (plateau.detected) PlateauAdvice.of(probeNext, snapshot, FatigueCap.rising(history.fatigue)) else emptyList()

    /** Paso 1: sin comprensión medida, solo la fatiga. Lo demás se queda como estaba, sondeo pendiente incluido. */
    private fun notMeasured(
        state: AdaptiveState,
        snapshot: SessionConfigSnapshot,
        history: BucketHistory,
        fatigueStreak: Int,
        fatigueAdvice: FatigueAdvice,
    ): AdaptiveOutcome {
        val current = state.currentTargetWpm
        val fatigue = FatigueCap.apply(history.fatigue, current, current, config)
        val curveActive = state.observationCount >= config.minObservationsForCurve
        val newState = state.copy(fatigueCap = fatigue.cap, fatigueStreak = fatigueStreak)
        val probeNext = newState.probeDue(config)
        return AdaptiveOutcome(
            newState,
            Adjustment(
                reason = AdjustmentReason.NOT_MEASURED,
                targetBefore = current,
                targetAfter = current,
                sustainable = if (curveActive) Estimate(state.sustainableWpm, state.sustainableWpmError) else null,
                probeNext = probeNext,
                probeWpm = if (probeNext) probeWpm(state.sustainableWpm, snapshot) else null,
                fatigueAdvice = fatigueAdvice,
                plateauAdvice = emptyList(),
                curveActive = curveActive,
            ),
        )
    }

    /** Paso 2: la sesión entra en `lastComprehension` y en las rachas, salvo que sea un sondeo. */
    private fun AdaptiveState.withMeasurement(
        observation: Observation,
        comprehensionRaw: Double,
        snapshot: SessionConfigSnapshot,
    ): AdaptiveState {
        if (observation.probe) return this
        val high = comprehensionRaw >= snapshot.comprehensionIncreaseThreshold
        val low = comprehensionRaw < snapshot.comprehensionDecreaseThreshold
        return copy(
            lastComprehension = comprehensionRaw,
            consecutiveHighComprehension = if (high) consecutiveHighComprehension + 1 else 0,
            consecutiveLowComprehension = if (low) consecutiveLowComprehension + 1 else 0,
        )
    }

    /** Paso 5: la fatiga solo cambia el motivo si recortó de verdad la propuesta, no si el tope estaba y no mordió. */
    private fun reasonAfterFatigue(
        capped: RuleDecision,
        fatigue: FatigueDecision,
    ): AdjustmentReason = when {
        fatigue.wpm >= capped.targetWpm -> capped.reason
        fatigue.limit == FatigueLimit.BRAKE -> AdjustmentReason.FATIGUE_BRAKE
        else -> AdjustmentReason.FATIGUE_HOLD
    }

    /** Paso 4: nadie mejora un 30 % de un día para otro; si el modelo lo dice, el modelo se ha equivocado. */
    private fun capBetweenSessions(
        current: Int,
        proposal: RuleDecision,
    ): RuleDecision {
        val low = ceil(current * (1 - config.maxStepFraction)).toInt()
        val high = floor(current * (1 + config.maxStepFraction)).toInt()
        val capped = proposal.targetWpm.coerceIn(low, high)
        val reason = if (capped != proposal.targetWpm && proposal.reason == AdjustmentReason.CURVE) {
            AdjustmentReason.CURVE_CAPPED
        } else {
            proposal.reason
        }
        return RuleDecision(capped, reason)
    }

    /**
     * Paso 6: el múltiplo de `wpmStep` más cercano a [wpm] que respeta todos los topes —el ±15 %
     * sobre [current], el de fatiga y `[minTargetWpm, maxWpm]`—. Si ningún múltiplo cabe en ese
     * intervalo, se queda el propio [wpm] recortado: un tope vale más que un paso redondo. Y si
     * los topes se contradicen —un objetivo anterior por encima del `maxWpm` de hoy—, mandan los
     * límites del lector, que son los únicos que la sesión no puede saltarse.
     */
    private fun snapToStep(
        wpm: Int,
        current: Int,
        fatigueCap: Int?,
        snapshot: SessionConfigSnapshot,
    ): Int {
        val low = maxOf(ceil(current * (1 - config.maxStepFraction)).toInt(), config.minTargetWpm)
        val high = minOf(
            floor(current * (1 + config.maxStepFraction)).toInt(),
            snapshot.maxWpm,
            fatigueCap ?: Int.MAX_VALUE,
        )
        if (high < low) return wpm.coerceIn(config.minTargetWpm, maxOf(config.minTargetWpm, snapshot.maxWpm))
        val bounded = wpm.coerceIn(low, high)
        val step = snapshot.wpmStep.coerceAtLeast(1)
        val nearest = (bounded.toDouble() / step).roundToInt() * step
        val candidates = listOf(nearest, nearest - step, nearest + step).filter { it in low..high }
        return candidates.minByOrNull { abs(it - bounded) } ?: bounded
    }

    /** 🟦 Paso 7: hacen falta ocho velocidades sostenibles salidas de una curva activa. */
    private fun plateauEligibleAt(): Int = config.minObservationsForCurve + config.plateauWindow - 1

    /** El WPM del sondeo: el 115 % de la sostenible, al paso y sin pasar de `maxWpm`. */
    private fun probeWpm(
        sustainable: Int,
        snapshot: SessionConfigSnapshot,
    ): Int {
        val step = snapshot.wpmStep.coerceAtLeast(1)
        val raw = (sustainable * config.probeFactor / step).roundToInt() * step
        return raw.coerceIn(config.minTargetWpm, snapshot.maxWpm)
    }
}
