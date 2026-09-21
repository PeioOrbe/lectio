package app.lectio.tools.simulator

import app.lectio.engine.adaptive.AdjustmentReason
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe

/** Las medidas de los tres criterios sobre series hechas a mano, donde el valor esperado se calcula con lápiz. */
class CriteriaTest : StringSpec({

    val criteria = CriteriaConfig()

    fun row(
        session: Int,
        estimate: Int,
        truth: Double,
    ) = SessionRow(
        session = session,
        wpmRead = estimate,
        probe = false,
        targetBefore = estimate,
        targetAfter = estimate,
        estimate = estimate,
        estimateError = 10,
        truth = truth,
        comprehensionRaw = 0.85,
        comprehensionCorrected = 0.8,
        reason = AdjustmentReason.CURVE,
        curveActive = true,
        plateau = false,
        fittedAsymptote = 0.92,
        fittedW50 = 450.0,
        fittedSlope = 30.0,
    )

    fun run(
        estimates: List<Int>,
        truth: (Int) -> Double = { 400.0 },
    ): Run {
        val rows = estimates.mapIndexed { i, e -> row(i + 1, e, truth(i + 1)) }
        return Run(ReaderProfiles.NARROW, seed = 1, scenario = Scenarios.STEADY, rows = rows)
    }

    "(a) el error de convergencia es la media del error relativo en las sesiones 25 a 50" {
        // 24 sesiones lejos, luego 26 a un 4 % y el resto a un 20 %: solo cuentan las 26.
        val estimates = List(24) { 300 } + List(26) { 416 } + List(50) { 480 }

        Criteria.convergenceError(run(estimates), criteria) shouldBe (0.04 plusOrMinus 1e-12)
    }

    "(a) una realización que no llega a la sesión 25 no se puede medir" {
        shouldThrow<IllegalArgumentException> { Criteria.convergenceError(run(List(10) { 400 }), criteria) }
    }

    "(b) el salto máximo se mide desde la sesión 25 y un salto desde 0 cuenta como el 100 %" {
        val early = List(24) { if (it % 2 == 0) 300 else 600 } // saltos del 100 % antes de la 25: no cuentan
        val late = listOf(400, 420, 399, 400, 400) // 5 %, 5 %, 0,25 %, 0

        Criteria.maxJump(run(early + late), criteria) shouldBe (0.05 plusOrMinus 1e-12)
        Criteria.maxJump(run(early + listOf(400, 0, 0, 380)), criteria) shouldBe 1.0
        Criteria.jump(0, 0) shouldBe 0.0
        Criteria.jump(0, 5) shouldBe 1.0
        Criteria.jump(200, 210) shouldBe (0.05 plusOrMinus 1e-12)
    }

    "(c) el retraso cuenta desde el escalón hasta entrar en la banda y quedarse cinco sesiones" {
        // Verdad 500 desde la sesión 10; banda del 8 %: [460, 540]. 455 está fuera, 465 dentro.
        val truth = { s: Int -> if (s >= 10) 500.0 else 400.0 }
        val estimates = List(9) { 400 } + listOf(455, 465, 465, 465, 465, 465, 465)

        Criteria.lag(run(estimates, truth), stepAt = 10, criteria) shouldBe 1
    }

    "(c) entrar en la banda y salir no es seguir: el retraso es el de la primera racha que se mantiene" {
        val truth = { s: Int -> if (s >= 10) 500.0 else 400.0 }
        val estimates = List(9) { 400 } + listOf(470, 470, 440, 470, 470, 470, 470, 470, 470)

        Criteria.lag(run(estimates, truth), stepAt = 10, criteria) shouldBe 3
    }

    "(c) si nunca se mantiene, el retraso es nulo" {
        val truth = { s: Int -> if (s >= 10) 500.0 else 400.0 }
        val estimates = List(9) { 400 } + List(20) { if (it % 4 == 0) 440 else 470 }

        Criteria.lag(run(estimates, truth), stepAt = 10, criteria) shouldBe null
    }

    "(c) desde la primera sesión con la curva nueva ya dentro: retraso 0" {
        val truth = { s: Int -> if (s >= 10) 500.0 else 400.0 }
        val estimates = List(9) { 400 } + List(6) { 500 }

        Criteria.lag(run(estimates, truth), stepAt = 10, criteria) shouldBe 0
    }

    "la rampa: retraso medio en sesiones durante la segunda mitad y el retraso tras llegar arriba" {
        // Verdad: 400 hasta la 9, sube 10 por sesión de la 10 a la 19 (500 en la 19) y se queda.
        // Estimada: la verdad de tres sesiones antes, y desde la 20 la verdad misma.
        val drift = Drift.Gradual(fromSession = 10, sessions = 10)
        val truth = { s: Int -> 400.0 + 10.0 * (s - 9).coerceIn(0, 10) }
        val estimates = List(40) { i -> truth(i + 1 - 3).toInt().coerceAtLeast(400) }

        val lag = Criteria.gradualLag(run(estimates, truth), drift, criteria)
        lag.duringRamp shouldBe (3.0 plusOrMinus 1e-9)
        lag.afterRamp shouldBe 0
    }

    "el valor al 90 %: con diez, el noveno ordenado; con treinta, el vigesimoséptimo" {
        Criteria.atQuota((1..10).toList().shuffled(kotlin.random.Random(1)), 0.9) shouldBe 9
        Criteria.atQuota((1..30).toList(), 0.9) shouldBe 27
        Criteria.atQuota(listOf(5), 0.9) shouldBe 5
    }

    "la mediana, con un número par y con uno impar de valores" {
        Criteria.median(listOf(3.0, 1.0, 2.0)) shouldBe 2.0
        Criteria.median(listOf(4.0, 1.0, 3.0, 2.0)) shouldBe 2.5
    }

    "el veredicto de un lector: cuota, salto máximo y retrasos" {
        val verdict = ProfileVerdict(
            profile = ReaderProfiles.NARROW,
            criteria = criteria,
            convergenceErrors = listOf(0.02, 0.05, 0.09, 0.03, 0.04, 0.01, 0.06, 0.07, 0.02, 0.03),
            maxJumps = listOf(0.04, 0.09, 0.02, 0.05, 0.03, 0.01, 0.06, 0.07, 0.02, 0.03),
            lags = listOf(0, 3, 5, null, 2, 4, 1, 0, 5, 12),
            maxMeasurableLag = 140,
        )

        verdict.convergenceShare shouldBe (0.9 plusOrMinus 1e-12)
        verdict.convergencePass shouldBe true
        verdict.convergenceAtQuota shouldBe 0.07
        verdict.worstJump shouldBe 0.09
        verdict.oscillationPass shouldBe true
        // Ocho retrasos por debajo de 6: los dos que no cuentan son el nulo y el 12.
        verdict.trackingShare shouldBe (0.8 plusOrMinus 1e-12)
        verdict.trackingPass shouldBe false
        verdict.lagAtQuota shouldBe 12
        verdict.copy(lags = List(10) { null }).lagAtQuota shouldBe null
        verdict.allPass shouldBe false
    }
})
