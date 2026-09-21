package app.lectio.engine.adaptive

import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.engine.metrics.corrected
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Lo que la sesión recién terminada aporta al bucket.
 *
 * @property snapshot la configuración congelada de esa sesión: de ella se leen los umbrales de
 *   §6.3, la *k* de la corrección por azar, `wpmStep`, `maxWpm`, y las palancas para el consejo
 *   de meseta.
 * @property observations los bloques con preguntas de la sesión, **en orden**, o vacía si la
 *   comprensión no se midió. Una sesión completa deja hasta dos en el mismo bucket —los bloques 4
 *   y 5 de docs/07 §7.1, RSVP sin y con ORP— y las dos entran en la curva en un solo [update],
 *   que cuenta **una sesión** para las rachas, el sondeo y la fatiga y **n observaciones** para el
 *   recuento. Son todas de sondeo o ninguna: un sondeo es una sesión (§6.5), no un bloque suelto.
 * @property comprehensionRaw la comprensión **bruta** de la sesión entera —sus bloques con
 *   preguntas juntos, como los puntúa `Comprehension.of`—, que es la que se compara con los
 *   umbrales (docs/10 §175a) y la que se guarda en `lastComprehension`. `null` si no se midió.
 * @property fatigue la muestra de fatiga de esta sesión, si se registró. Tiene que ser la última
 *   de [BucketHistory.fatigue]: entra por las dos puertas y [update] comprueba que sea la misma.
 */
data class SessionReport(
    val snapshot: SessionConfigSnapshot,
    val observations: List<Observation>,
    val comprehensionRaw: Double?,
    val fatigue: FatigueSample?,
) {
    init {
        require(observations.isEmpty() == (comprehensionRaw == null)) {
            "las observaciones y la comprensión bruta van juntas: o se midió o no se midió"
        }
        require(comprehensionRaw == null || comprehensionRaw in 0.0..1.0) {
            "la comprensión bruta está en 0..1: $comprehensionRaw"
        }
        require(observations.all { it.probe } || observations.none { it.probe }) {
            "una sesión es de sondeo entera o no lo es"
        }
    }

    /** Si la sesión fue de sondeo (§6.5): entra en la curva y no toca las rachas. */
    val probe: Boolean get() = observations.firstOrNull()?.probe == true
}

/**
 * Lo que el bucket recuerda de sus sesiones anteriores, que el estado no guarda.
 *
 * @property observations las últimas *K* observaciones del bucket, **las nuevas incluidas y al
 *   final**: la curva se reajusta desde el prior sobre ellas (docs/04 §6.2).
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
 *   gobierna ([curveActive]) **y el objetivo se alcanza**; antes, la estimación la sostiene el
 *   prior y no se enseña como medida, y con [AdjustmentReason.TARGET_UNREACHABLE] no hay
 *   velocidad que enseñar: un 0 no es una velocidad, es la ausencia de una.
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
 * 1. **Sin medida** ([SessionReport.observations] vacía): [AdjustmentReason.NOT_MEASURED]. Solo se
 *    actualizan la fatiga (racha y consejo) y el tope que impone; el objetivo no se mueve, porque
 *    no hay base para moverlo (§6.3).
 * 2. **Reajuste**: la curva se ajusta desde el prior sobre las últimas *K* observaciones, y la
 *    sesión entra en `lastComprehension` y en las rachas de §6.3, salvo que sea un sondeo, que
 *    entra en la curva y **no toca las rachas**.
 * 3. **Propuesta**: tras un sondeo, la velocidad sostenible ([AdjustmentReason.PROBE_RESULT]); con
 *    `minObservationsForCurve` observaciones o más en la ventana, la velocidad sostenible de la
 *    curva ([AdjustmentReason.CURVE]); si no, las reglas de §6.3. Una subida por regla **consume
 *    la racha alta**: «tres sesiones seguidas por encima» (docs/07 §7.4) son tres, no todas las
 *    que vengan después. Y si la curva dice que el objetivo no se alcanza a ninguna velocidad
 *    —la asíntota ajustada queda por debajo del objetivo corregido—, leer más despacio tampoco
 *    lo alcanza: gobiernan las reglas de §6.3 con la comprensión bruta de la sesión, y el motivo
 *    lo dice ([AdjustmentReason.TARGET_UNREACHABLE]).
 * 4. **Tope entre sesiones** (docs/10 §88b): la propuesta no se aleja más de `maxStepFraction` del
 *    objetivo anterior, en las dos direcciones. Si recorta a la curva, [AdjustmentReason.CURVE_CAPPED].
 * 5. **Fatiga** (§6.4): no subir o frenar, contra la velocidad actual. Si limita de verdad,
 *    [AdjustmentReason.FATIGUE_HOLD] o [AdjustmentReason.FATIGUE_BRAKE].
 * 6. **Límites**: `[minTargetWpm, maxWpm]`, dentro de los topes anteriores. El objetivo **no se
 *    redondea a `wpmStep`**: el paso es de los botones del lector (docs/07 §2.7), no del
 *    objetivo, y §6.3 es literal.
 * 7. **Meseta** (§6.5): con la serie de velocidades sostenibles más la nueva, y solo cuando las
 *    ocho de la ventana salieron de una curva activa (🟦): antes las sostiene el prior, y una serie
 *    plana sería la ausencia de datos, no una meseta. Con el objetivo inalcanzable tampoco: una
 *    serie de ceros no es una meseta a 0 WPM.
 * 8. **Sondeo y consejos**: el contador de sondeos, el consejo de fatiga y, con meseta, los de §6.5.
 */
class AdaptiveController(private val config: AdaptiveConfig = AdaptiveConfig()) {

    fun update(
        state: AdaptiveState,
        session: SessionReport,
        history: BucketHistory,
    ): AdaptiveOutcome {
        requireConsistent(session, history)
        val fatigueStreak = FatigueCap.nextStreak(state.fatigueStreak, session.fatigue, config)
        val fatigueAdvice = FatigueCap.advice(fatigueStreak, config)
        val observations = session.observations
        if (observations.isEmpty()) return notMeasured(state, session.snapshot, history, fatigueStreak, fatigueAdvice)
        val snapshot = session.snapshot
        val probe = session.probe

        // 2. reajuste
        val fit = PsychometricFit.fit(history.observations, state.prior, config)
        val targetCorrected = corrected(snapshot.comprehensionTarget, snapshot.optionCount)
        val sustainable = fit.sustainableWpm(targetCorrected).roundToInt()
        val sustainableError = fit.sustainableWpmError(targetCorrected).roundToInt()
        // Recuento bruto también con vida media: §87b fija «8 observaciones» como recuento, no como
        // número efectivo (PsychometricFit.observationCount).
        val curveActive = fit.observationCount >= config.minObservationsForCurve
        val unreachable = sustainable <= 0
        val measured = state.withMeasurement(probe, session.comprehensionRaw!!, snapshot)
        val current = state.currentTargetWpm

        // 3, 4, 5 y 6: propuesta, tope entre sesiones, fatiga y límites
        val proposal = propose(measured, snapshot, sustainable, probe, curveActive)
        val consumed = if (proposal.consumesStreak) measured.copy(consecutiveHighComprehension = 0) else measured
        val capped = capBetweenSessions(current, proposal.decision)
        val fatigue = FatigueCap.apply(history.fatigue, current, capped.targetWpm, config)
        val reason = reasonAfterFatigue(capped, fatigue)
        val targetAfter = bound(fatigue.wpm, current, fatigue.cap, snapshot)

        // 7 y 8: meseta, sondeo y consejos. 🟦 Hacen falta ocho sostenibles salidas de una curva activa.
        val plateauEligible = fit.observationCount >= config.minObservationsForCurve + config.plateauWindow - 1
        val plateau = if (plateauEligible && !unreachable) {
            PlateauDetector.detect(history.sustainableWpms + sustainable, config)
        } else {
            PlateauResult.NONE
        }
        val newState = consumed.copy(
            w50 = fit.w50,
            slope = fit.slope,
            asymptote = fit.asymptote,
            fitConfidence = fit.fitConfidence,
            observationCount = state.observationCount + observations.size,
            currentTargetWpm = targetAfter,
            sustainableWpm = sustainable,
            sustainableWpmError = sustainableError,
            plateauDetected = plateau.detected,
            plateauWpm = plateau.plateauWpm,
            sessionsSinceProbe = if (probe) 0 else state.sessionsSinceProbe + 1,
            fatigueCap = fatigue.cap,
            fatigueStreak = fatigueStreak,
        )
        val probeNext = newState.probeDue(config)
        val adjustment = Adjustment(
            reason = reason,
            targetBefore = current,
            targetAfter = targetAfter,
            sustainable = if (curveActive && !unreachable) Estimate(sustainable, sustainableError) else null,
            probeNext = probeNext,
            probeWpm = if (probeNext) probeWpm(sustainable, snapshot) else null,
            fatigueAdvice = fatigueAdvice,
            plateauAdvice = plateauAdvice(plateau, probeNext, snapshot, history),
            curveActive = curveActive,
        )
        return AdaptiveOutcome(newState, adjustment)
    }

    /**
     * Lo que la sesión aporta entra por dos puertas y tiene que ser lo mismo en las dos: las
     * observaciones, por [SessionReport.observations] y al final de [BucketHistory.observations];
     * la fatiga, por [SessionReport.fatigue] para la racha y al final de [BucketHistory.fatigue]
     * para la modulación. Si el dominio olvida añadir la muestra nueva al historial, la racha
     * avanza y el tope no muerde, en silencio; por eso se comprueba, y no solo la observación.
     */
    private fun requireConsistent(
        session: SessionReport,
        history: BucketHistory,
    ) {
        require(history.observations.takeLast(session.observations.size) == session.observations) {
            "el historial tiene que terminar con las observaciones nuevas, en su orden"
        }
        require(session.fatigue == null || history.fatigue.lastOrNull() == session.fatigue) {
            "la muestra de fatiga de la sesión tiene que ser la última del historial"
        }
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
        val shown = curveActive && state.sustainableWpm > 0
        val newState = state.copy(fatigueCap = fatigue.cap, fatigueStreak = fatigueStreak)
        val probeNext = newState.probeDue(config)
        return AdaptiveOutcome(
            newState,
            Adjustment(
                reason = AdjustmentReason.NOT_MEASURED,
                targetBefore = current,
                targetAfter = current,
                sustainable = if (shown) Estimate(state.sustainableWpm, state.sustainableWpmError) else null,
                probeNext = probeNext,
                probeWpm = if (probeNext) probeWpm(state.sustainableWpm, snapshot) else null,
                fatigueAdvice = fatigueAdvice,
                plateauAdvice = emptyList(),
                curveActive = curveActive,
            ),
        )
    }

    /** Lo que propone el paso 3, y si fue una subida por regla, que consume la racha alta. */
    private class Proposal(
        val decision: RuleDecision,
        val consumesStreak: Boolean,
    )

    /**
     * Paso 3: la velocidad sostenible tras un sondeo o con la curva activa; las reglas de §6.3
     * si no, y también cuando la curva dice que el objetivo no se alcanza a ninguna velocidad
     * ([sustainable] = 0): entonces el motivo es [AdjustmentReason.TARGET_UNREACHABLE], y tras un
     * sondeo, sin sostenible a la que volver, el objetivo se mantiene.
     */
    private fun propose(
        measured: AdaptiveState,
        snapshot: SessionConfigSnapshot,
        sustainable: Int,
        probe: Boolean,
        curveActive: Boolean,
    ): Proposal {
        val unreachable = sustainable <= 0
        if (!probe && (!curveActive || unreachable)) {
            val rules = FallbackRules.adjust(measured, snapshot)
            val decision = if (unreachable) rules.copy(reason = AdjustmentReason.TARGET_UNREACHABLE) else rules
            return Proposal(decision, consumesStreak = rules.reason == AdjustmentReason.RULE_INCREASE)
        }
        val decision = when {
            unreachable -> RuleDecision(measured.currentTargetWpm, AdjustmentReason.TARGET_UNREACHABLE)
            probe -> RuleDecision(sustainable, AdjustmentReason.PROBE_RESULT)
            else -> RuleDecision(sustainable, AdjustmentReason.CURVE)
        }
        return Proposal(decision, consumesStreak = false)
    }

    /** Paso 2: la sesión entra en `lastComprehension` y en las rachas, salvo que sea un sondeo. */
    private fun AdaptiveState.withMeasurement(
        probe: Boolean,
        comprehensionRaw: Double,
        snapshot: SessionConfigSnapshot,
    ): AdaptiveState {
        if (probe) return this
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
     * Paso 6: [wpm] dentro de todos los topes —el ±15 % sobre [current], el de fatiga y
     * `[minTargetWpm, maxWpm]`—, **sin redondear al paso**. Ningún documento manda llevar el
     * objetivo a un múltiplo de `wpmStep` (docs/07 §2.7 lo aplica a los botones del lector, y el
     * ejemplo de §7.4 va de 420 a 440), y hacerlo anulaba las reglas de §6.3 por debajo de unos
     * 250 WPM: el 5 % de 200 son 10, menos de medio paso de 25, así que la regla proponía 210, el
     * redondeo devolvía 200 y el motivo decía RULE_INCREASE. Si los topes se contradicen —un
     * objetivo anterior por encima del `maxWpm` de hoy—, mandan los límites del lector, que son
     * los únicos que la sesión no puede saltarse.
     */
    private fun bound(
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
        return wpm.coerceIn(low, high)
    }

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
