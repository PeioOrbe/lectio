package app.lectio.engine.adaptive

import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.engine.metrics.corrected
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.roundToInt

/**
 * Lo que la sesión recién terminada aporta al bucket.
 *
 * @property snapshot la configuración congelada con que se leyó en el bucket —desde la fase 6, la del
 *   primer paso de la sesión que observa en él (docs/04 §6.6)—: de ella se leen los umbrales de
 *   §6.3, la *k* de la corrección por azar, `wpmStep`, `maxWpm`, y las palancas para el consejo
 *   de meseta.
 * @property observations las lecturas con preguntas de la sesión en el bucket, **en orden**, o vacía
 *   si la comprensión no se midió. Todas entran en la curva en un solo [update] (G113), que cuenta
 *   **una sesión** para las rachas, el sondeo y la fatiga y **n observaciones** para el recuento. El
 *   par de los bloques 4 y 5 de docs/07 §7.1 —RSVP sin y con ORP, al mismo WPM— llega ya junto, como
 *   **una** observación con sus respuestas y su peso sumados: lo junta el dominio (docs/04 §6.6), y
 *   aquí no hay que separarlo. Son todas de sondeo o ninguna: el sondeo es de la sesión en el bucket
 *   (§6.5), no de una lectura suelta.
 * @property comprehensionRaw la comprensión **bruta** de la sesión en el bucket —sus lecturas con
 *   preguntas en él juntas, como las puntúa `Comprehension.of`—, que es la que se compara con los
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
 * @property probeNext si la próxima sesión del bucket es de sondeo, a [probeWpm]: por meseta y
 *   contador (docs/10 §89b) o por racha alta (`AdaptiveConfig.probeOnHighStreak`). El de racha vive
 *   solo aquí, no en el estado: es para la sesión siguiente, y si esa no se mide, se pierde y la
 *   racha vuelve a contar desde cero.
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
 *    entra en la curva y **no toca las rachas**. Con `AdaptiveConfig.changeDetection` (🟦), si lo
 *    reciente se aparta de la curva más de lo que el ruido explica, se reajusta solo con lo
 *    posterior al cambio ([ChangeDetector]).
 * 3. **Propuesta**: tras un sondeo, la velocidad sostenible ([AdjustmentReason.PROBE_RESULT]); con
 *    `minObservationsForCurve` observaciones o más en la ventana, la velocidad sostenible de la
 *    curva ([AdjustmentReason.CURVE]); si no, las reglas de §6.3. Una subida por regla **consume
 *    la racha alta**: «tres sesiones seguidas por encima» (docs/07 §7.4) son tres, no todas las
 *    que vengan después. Y si la curva dice que el objetivo no se alcanza a ninguna velocidad
 *    —la asíntota ajustada queda por debajo del objetivo corregido—, leer más despacio tampoco
 *    lo alcanza: gobiernan las reglas de §6.3 con la comprensión bruta de la sesión, y el motivo
 *    lo dice ([AdjustmentReason.TARGET_UNREACHABLE]).
 *    **3b. Exploración por racha** (`AdaptiveConfig.exploreOnHighStreak`, 🟦): con la curva activa
 *    y el objetivo alcanzable, si la racha alta llega a `sessionsBeforeIncrease` la propuesta es el
 *    máximo de la curva y de `objetivo · (1 + increasePercent)`; si gana el suelo, el motivo es
 *    [AdjustmentReason.CURVE_EXPLORE]. La racha se consume gane quien gane: el disparador es el
 *    mismo de §6.3 y dispara una vez por racha, o desde la cuarta sesión alta el suelo empujaría un
 *    `increasePercent` por sesión encima de la curva, que es lo que [FallbackRules] evita. No sale
 *    de docs/04 —§6.3 deja las reglas, con la curva activa, como comprobación de cordura—: es un
 *    añadido de la app, apagado por defecto.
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
 *    Con `AdaptiveConfig.probeOnHighStreak` (🟦), el disparador de 3b programa además un sondeo
 *    para la sesión siguiente aunque no haya meseta, y consume la racha; el contador se pone a cero
 *    cuando ese sondeo entra, como con el de meseta. Con `AdaptiveConfig.probesAllowed` apagado —la
 *    página libre, donde nadie impone ritmo— no se programa ninguno, ni por meseta ni por racha.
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
        val refit = refit(history, state.prior, snapshot)
        val measured = state.withMeasurement(probe, session.comprehensionRaw!!, snapshot)
        val current = state.currentTargetWpm

        // 3 y 3b: propuesta y exploración por racha, que comparte disparador con el sondeo por racha
        val proposed = propose(measured, snapshot, refit, probe)
        val streakProbe = proposed.streakProbe
        val consumed = if (proposed.consumesStreak) measured.copy(consecutiveHighComprehension = 0) else measured

        // 4, 5 y 6: tope entre sesiones, fatiga y límites
        val bounded = bounds.apply(proposed.decision, current, history, snapshot)

        // 7 y 8: meseta, sondeo y consejos
        val plateau = plateauOf(refit, history)
        val newState = consumed.copy(
            w50 = refit.fit.w50,
            slope = refit.fit.slope,
            asymptote = refit.fit.asymptote,
            fitConfidence = refit.fit.fitConfidence,
            observationCount = state.observationCount + observations.size,
            currentTargetWpm = bounded.targetAfter,
            sustainableWpm = refit.sustainable,
            sustainableWpmError = refit.sustainableError,
            plateauDetected = plateau.detected,
            plateauWpm = plateau.plateauWpm,
            sessionsSinceProbe = if (probe) 0 else state.sessionsSinceProbe + 1,
            fatigueCap = bounded.fatigueCap,
            fatigueStreak = fatigueStreak,
        )
        val probeNext = config.probesAllowed && (newState.probeDue(config) || streakProbe)
        val adjustment = Adjustment(
            reason = bounded.reason,
            targetBefore = current,
            targetAfter = bounded.targetAfter,
            sustainable = if (refit.shown) Estimate(refit.sustainable, refit.sustainableError) else null,
            probeNext = probeNext,
            probeWpm = if (probeNext) probeWpm(refit.sustainable, snapshot, config) else null,
            fatigueAdvice = fatigueAdvice,
            plateauAdvice = plateauAdvice(plateau, probeNext, snapshot, history),
            curveActive = refit.curveActive,
        )
        return AdaptiveOutcome(newState, adjustment)
    }

    private val bounds = TargetBounds(config)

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

    /** Lo que deja el reajuste del paso 2: la curva, la sostenible con su error y si la curva gobierna. */
    private class Refit(
        val fit: PsychometricFit,
        val sustainable: Int,
        val sustainableError: Int,
        config: AdaptiveConfig,
    ) {
        // Recuento bruto también con vida media: §87b fija «8 observaciones» como recuento, no como
        // número efectivo (PsychometricFit.observationCount).
        val curveActive: Boolean = fit.observationCount >= config.minObservationsForCurve
        val unreachable: Boolean = sustainable <= 0

        /** Si la estimación se enseña como medida: curva activa y objetivo alcanzable. */
        val shown: Boolean get() = curveActive && !unreachable
    }

    /**
     * Paso 2: la curva desde el prior sobre la ventana, y la sostenible con la *k* que congeló la
     * sesión. Con [AdaptiveConfig.changeDetection], si lo reciente ya no casa con la curva, el
     * reajuste de [ChangeDetector] sobre las observaciones posteriores al cambio; sin él, el ajuste
     * de siempre.
     */
    private fun refit(
        history: BucketHistory,
        prior: CurveParams,
        snapshot: SessionConfigSnapshot,
    ): Refit {
        val fit = ChangeDetector.refit(history.observations, prior, snapshot.optionCount, config).fit
        val targetCorrected = corrected(snapshot.comprehensionTarget, snapshot.optionCount)
        return Refit(
            fit = fit,
            sustainable = fit.sustainableWpm(targetCorrected).roundToInt(),
            sustainableError = fit.sustainableWpmError(targetCorrected).roundToInt(),
            config = config,
        )
    }

    /** Paso 7: la meseta, solo con ocho sostenibles salidas de una curva activa (🟦) y el objetivo alcanzable. */
    private fun plateauOf(
        refit: Refit,
        history: BucketHistory,
    ): PlateauResult {
        val eligible = refit.fit.observationCount >= config.minObservationsForCurve + config.plateauWindow - 1
        return if (eligible && !refit.unreachable) {
            PlateauDetector.detect(history.sustainableWpms + refit.sustainable, config)
        } else {
            PlateauResult.NONE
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
        val probeNext = config.probesAllowed && newState.probeDue(config)
        return AdaptiveOutcome(
            newState,
            Adjustment(
                reason = AdjustmentReason.NOT_MEASURED,
                targetBefore = current,
                targetAfter = current,
                sustainable = if (shown) Estimate(state.sustainableWpm, state.sustainableWpmError) else null,
                probeNext = probeNext,
                probeWpm = if (probeNext) probeWpm(state.sustainableWpm, snapshot, config) else null,
                fatigueAdvice = fatigueAdvice,
                plateauAdvice = emptyList(),
                curveActive = curveActive,
            ),
        )
    }

    /**
     * Lo que propone el paso 3, si consume la racha alta —una subida por regla, una exploración o
     * un sondeo por racha— y si programa ese sondeo.
     */
    private class Proposal(
        val decision: RuleDecision,
        val consumesStreak: Boolean,
        val streakProbe: Boolean = false,
    )

    /**
     * Paso 3: la velocidad sostenible tras un sondeo o con la curva activa; las reglas de §6.3
     * si no, y también cuando la curva dice que el objetivo no se alcanza a ninguna velocidad
     * (`sustainable` = 0): entonces el motivo es [AdjustmentReason.TARGET_UNREACHABLE], y tras un
     * sondeo, sin sostenible a la que volver, el objetivo se mantiene. Con la curva activa y el
     * objetivo alcanzable, [withCurve] aplica encima el disparador de la racha.
     */
    private fun propose(
        measured: AdaptiveState,
        snapshot: SessionConfigSnapshot,
        refit: Refit,
        probe: Boolean,
    ): Proposal = when {
        !probe && (!refit.curveActive || refit.unreachable) -> {
            val rules = FallbackRules.adjust(measured, snapshot)
            val decision = if (refit.unreachable) rules.copy(reason = AdjustmentReason.TARGET_UNREACHABLE) else rules
            Proposal(decision, consumesStreak = rules.reason == AdjustmentReason.RULE_INCREASE)
        }
        probe && refit.unreachable -> {
            val hold = RuleDecision(measured.currentTargetWpm, AdjustmentReason.TARGET_UNREACHABLE)
            Proposal(hold, consumesStreak = false)
        }
        probe -> Proposal(RuleDecision(refit.sustainable, AdjustmentReason.PROBE_RESULT), consumesStreak = false)
        else -> withCurve(measured, snapshot, refit)
    }

    /**
     * La propuesta con la curva activa, el objetivo alcanzable y sin sondeo: [AdjustmentReason.CURVE],
     * y si la racha alta ha llegado a `sessionsBeforeIncrease` ([FallbackRules.highStreakReached]),
     * encima el paso 3b y el sondeo por racha, cada uno si su interruptor está encendido. La racha
     * se consume si alguno de los dos actúa; con los dos apagados no se toca, como siempre.
     */
    private fun withCurve(
        measured: AdaptiveState,
        snapshot: SessionConfigSnapshot,
        refit: Refit,
    ): Proposal {
        val curve = RuleDecision(refit.sustainable, AdjustmentReason.CURVE)
        if (!FallbackRules.highStreakReached(measured, snapshot)) return Proposal(curve, consumesStreak = false)
        val decision = if (config.exploreOnHighStreak) explored(curve, measured.currentTargetWpm, snapshot) else curve
        // sin sondeos en el bucket (probesAllowed), el de racha no existe y no gasta la racha
        val streakProbe = config.probeOnHighStreak && config.probesAllowed
        return Proposal(
            decision,
            consumesStreak = config.exploreOnHighStreak || streakProbe,
            streakProbe = streakProbe,
        )
    }

    /**
     * Paso 3b: el suelo de exploración sobre lo que la curva propone, `actual · (1 + increasePercent)`
     * con la misma fórmula que la subida de §6.3 ([FallbackRules.increased]). Solo llega aquí una
     * propuesta [AdjustmentReason.CURVE]: el disparador excluye el sondeo, la curva inactiva y el
     * objetivo inalcanzable. Si el suelo supera a la curva, el motivo es
     * [AdjustmentReason.CURVE_EXPLORE]; si no, la curva ya sube más y el motivo sigue siendo el
     * suyo. La racha se consume en los dos casos: el disparador es «la racha llegó a N», y dispara
     * una vez por racha.
     */
    private fun explored(
        curve: RuleDecision,
        current: Int,
        snapshot: SessionConfigSnapshot,
    ): RuleDecision {
        val floor = FallbackRules.increased(current, snapshot)
        return if (floor > curve.targetWpm) RuleDecision(floor, AdjustmentReason.CURVE_EXPLORE) else curve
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
}

/** Lo que dejan los pasos 4, 5 y 6 sobre una propuesta: el objetivo, su motivo y el tope de fatiga que había. */
private class Bounded(
    val targetAfter: Int,
    val reason: AdjustmentReason,
    val fatigueCap: Int?,
)

/** Los pasos 4, 5 y 6 de [AdaptiveController]: el tope entre sesiones, la fatiga contra la actual y los límites. */
private class TargetBounds(private val config: AdaptiveConfig) {

    private val stepUp: BigDecimal = BigDecimal.ONE + BigDecimal.valueOf(config.maxStepFraction)
    private val stepDown: BigDecimal = BigDecimal.ONE - BigDecimal.valueOf(config.maxStepFraction)

    /**
     * Los extremos del tope entre sesiones (docs/10 §88b) alrededor de [current]:
     * `⌈actual · (1 − maxStepFraction)⌉` y `⌊actual · (1 + maxStepFraction)⌋`, **en decimal
     * exacto**. En coma flotante 1,15 no se representa —el doble más cercano es 1,1499999…—,
     * 400 × 1,15 daba 459,99999999999994 y el redondeo hacia abajo se comía un WPM: 400 → 459,
     * 440 → 505, 380 → 436, y así 22 objetivos entre 1 y 1.200, todos múltiplos de 20 (el extremo
     * de abajo no fallaba con ninguno). `BigDecimal.valueOf` lee la fracción por su representación
     * decimal más corta, «0.15», que es la que se escribió, y el producto de un entero por ella es
     * exacto.
     *
     * Descartados: los enteros (`actual · 115 / 100`), que obligarían a `maxStepFraction` a ser un
     * porcentaje entero, una restricción que la configuración no tiene y que `:feature:comprehension`
     * no espera al leerla como fracción; y un épsilon (`⌊x + 1e-9⌋`), que acierta con estos
     * números pero deja una cifra mágica cuyo margen alguien tendría que volver a justificar.
     */
    private fun stepLow(current: Int): Int =
        (current.toBigDecimal() * stepDown).setScale(0, RoundingMode.CEILING).intValueExact()

    /** El extremo de arriba del tope; por qué en decimal, en [stepLow]. */
    private fun stepHigh(current: Int): Int =
        (current.toBigDecimal() * stepUp).setScale(0, RoundingMode.FLOOR).intValueExact()

    /** Los tres pasos en ese orden sobre [proposal], desde el objetivo [current]. */
    fun apply(
        proposal: RuleDecision,
        current: Int,
        history: BucketHistory,
        snapshot: SessionConfigSnapshot,
    ): Bounded {
        val capped = capBetweenSessions(current, proposal)
        val fatigue = FatigueCap.apply(history.fatigue, current, capped.targetWpm, config)
        return Bounded(
            targetAfter = bound(fatigue.wpm, current, fatigue.cap, snapshot),
            reason = reasonAfterFatigue(capped, fatigue),
            fatigueCap = fatigue.cap,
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

    /**
     * Paso 4: nadie mejora un 30 % de un día para otro; si el modelo lo dice, el modelo se ha
     * equivocado. El motivo solo cambia para la curva ([AdjustmentReason.CURVE_CAPPED]): una
     * subida por regla o por exploración que pase del tope —un `increasePercent` mayor que
     * `maxStepFraction`— se recorta y conserva su motivo, como hoy [AdjustmentReason.RULE_INCREASE].
     */
    private fun capBetweenSessions(
        current: Int,
        proposal: RuleDecision,
    ): RuleDecision {
        val capped = proposal.targetWpm.coerceIn(stepLow(current), stepHigh(current))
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
        val low = maxOf(stepLow(current), config.minTargetWpm)
        val high = minOf(stepHigh(current), snapshot.maxWpm, fatigueCap ?: Int.MAX_VALUE)
        if (high < low) return wpm.coerceIn(config.minTargetWpm, maxOf(config.minTargetWpm, snapshot.maxWpm))
        return wpm.coerceIn(low, high)
    }
}

/**
 * El WPM del sondeo: el 115 % de la sostenible, al paso y dentro de `[minTargetWpm, maxWpm]`. Si los
 * dos límites se contradicen —el `maxWpm` que congeló la sesión por debajo del `minWpm` de hoy, que
 * llega en vivo (G22): se sube el mínimo en Ajustes a media lectura y la sesión se cierra con su
 * snapshot de antes—, manda el suelo, con la misma regla que el paso 6 de [TargetBounds]. Sin la
 * guarda, `coerceIn` lanzaba con el rango vacío, y el barrido de pendientes se quedaba parado en esa
 * sesión en cada intento.
 */
private fun probeWpm(
    sustainable: Int,
    snapshot: SessionConfigSnapshot,
    config: AdaptiveConfig,
): Int {
    val step = snapshot.wpmStep.coerceAtLeast(1)
    val raw = (sustainable * config.probeFactor / step).roundToInt() * step
    return raw.coerceIn(config.minTargetWpm, maxOf(config.minTargetWpm, snapshot.maxWpm))
}
