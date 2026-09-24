package app.lectio.engine.adaptive

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe

/** El estado de partida de un bucket (docs/03 §2.7), con y sin línea base. */
class AdaptiveStateTest : StringSpec({

    val config = AdaptiveConfig()

    "sin línea base: la curva es el prior y el objetivo lo pone quien llama" {
        val s = AdaptiveState.initial(startTargetWpm = 250, comprehensionTarget = 0.85, config = config)

        s.prior shouldBe config.prior
        s.w50 shouldBe config.prior.w50
        s.slope shouldBe config.prior.slope
        s.asymptote shouldBe config.prior.asymptote
        s.currentTargetWpm shouldBe 250
        s.observationCount shouldBe 0
        s.fitConfidence shouldBe 0.0
        s.lastComprehension shouldBe null
        s.plateauDetected shouldBe false
        s.sessionsSinceProbe shouldBe 0
    }

    "con línea base: el objetivo de partida es la velocidad medida y el codo del prior queda 2·s por encima" {
        val s = AdaptiveState.fromBaseline(baselineWpm = 280, comprehensionTarget = 0.85, config = config)

        s.currentTargetWpm shouldBe 280
        s.prior.w50 shouldBe (280 + 2 * config.prior.slope plusOrMinus 1e-9)
        s.prior.asymptote shouldBe config.prior.asymptote
        s.prior.slope shouldBe config.prior.slope
    }

    "la velocidad sostenible de partida sale del prior, con su error, y no es un cero" {
        val s = AdaptiveState.fromBaseline(baselineWpm = 280, comprehensionTarget = 0.85, config = config)

        // 0,85 bruto son 0,80 corregidos: w50 + s·ln(0,92/0,80 − 1) = 460 + 90·ln(0,15) ≈ 289
        s.sustainableWpm shouldBe 289
        s.sustainableWpmError shouldBeGreaterThan 0
    }

    "desde un prior y un objetivo ya decididos: lo mismo que initial y fromBaseline construyen" {
        AdaptiveState.from(config.prior, 250, 0.85, config) shouldBe AdaptiveState.initial(250, 0.85, config)
        val baseline = AdaptiveState.fromBaseline(280, 0.85, config)
        AdaptiveState.from(baseline.prior, 280, 0.85, config) shouldBe baseline
        shouldThrow<IllegalArgumentException> { AdaptiveState.from(config.prior, 50, 0.85, config) }
    }

    "un objetivo de partida por debajo del suelo o una línea base sin velocidad se rechazan" {
        shouldThrow<IllegalArgumentException> { AdaptiveState.initial(50, 0.85, config) }
        shouldThrow<IllegalArgumentException> { AdaptiveState.fromBaseline(0, 0.85, config) }
    }

    "la curva guardada se lee como curva y sin banda: la covarianza no se guarda con la terna" {
        val s = AdaptiveState.initial(startTargetWpm = 250, comprehensionTarget = 0.85, config = config)
        val curva = s.fittedCurve()

        curva.params shouldBe CurveParams(asymptote = s.asymptote, w50 = s.w50, slope = s.slope)
        curva.observationCount shouldBe s.observationCount
        curva.fitConfidence shouldBe s.fitConfidence
        curva.predict(s.w50) shouldBe (s.asymptote / 2 plusOrMinus 1e-9)
        curva.hasErrorBand shouldBe false
    }

    "el sondeo toca con meseta y una de cada cinco sesiones" {
        val s = AdaptiveState.initial(250, 0.85, config)

        s.copy(plateauDetected = true, sessionsSinceProbe = 4).probeDue(config) shouldBe true
        s.copy(plateauDetected = true, sessionsSinceProbe = 3).probeDue(config) shouldBe false
        s.copy(plateauDetected = false, sessionsSinceProbe = 9).probeDue(config) shouldBe false
    }
})
