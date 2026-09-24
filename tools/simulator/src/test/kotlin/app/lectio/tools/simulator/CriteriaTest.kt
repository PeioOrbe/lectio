package app.lectio.tools.simulator

import app.lectio.engine.adaptive.AdjustmentReason
import app.lectio.engine.adaptive.ChangeDirection
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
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
        target: Int = estimate,
        change: ChangeDirection? = null,
    ) = SessionRow(
        session = session,
        wpmRead = estimate,
        probe = false,
        targetBefore = target,
        targetAfter = target,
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
        change = change,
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

    "(a) la sesión de convergencia es la primera desde la que el error queda dentro del 8 % cinco sesiones seguidas" {
        // Verdad 400; banda del 8 %: [368, 432]. Lejos hasta la 20, dentro desde la 21.
        val estimates = List(20) { 300 } + List(30) { 410 }

        Criteria.convergenceSession(run(estimates), criteria) shouldBe 21
        // Una entrada en la 21 que se sale en la 23: la racha buena empieza en la 24.
        val outAgain = List(20) { 300 } + listOf(410, 410, 300) + List(30) { 410 }
        Criteria.convergenceSession(run(outAgain), criteria) shouldBe 24
        // Dentro desde la primera sesión: la 1. Nunca cinco seguidas: nulo.
        Criteria.convergenceSession(run(List(30) { 400 }), criteria) shouldBe 1
        Criteria.convergenceSession(run(List(50) { if (it % 4 == 0) 300 else 410 }), criteria) shouldBe null
    }

    "(a) el plazo no se compra con la media: 20 % en las sesiones 25–30 y 1 % después promedia 5,4 % y no cumple" {
        // Es el caso que una media sola dejaba pasar: el error medio de la 25 a la 50 queda dentro
        // del 8 %, pero la estimación no se mantiene en la banda hasta la 31.
        val estimates = List(24) { 300 } + List(6) { 480 } + List(50) { 404 }
        val verdict = ProfileVerdict(
            profile = ReaderProfiles.NARROW,
            criteria = criteria,
            convergenceSessions = listOf(Criteria.convergenceSession(run(estimates), criteria)),
            convergenceErrors = listOf(Criteria.convergenceError(run(estimates), criteria)),
            maxJumps = listOf(0.0),
            lags = listOf(0),
            maxMeasurableLag = 100,
            steadySessions = 80,
        )

        verdict.convergenceErrors.single() shouldBe (0.054 plusOrMinus 0.001)
        verdict.convergenceSessions.single() shouldBe 31
        verdict.convergedInTime(0) shouldBe false
        verdict.convergencePassAt(0) shouldBe false
        verdict.convergencePass shouldBe false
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

    "(b) el salto del objetivo se mide sobre la serie que ve el lector, aparte de la estimada" {
        // La estimada no se mueve; el objetivo sube un 10 % en la 26 y baja un 5 % en la 27.
        val targets = List(24) { 300 } + listOf(400, 440, 418, 418)
        val rows = targets.mapIndexed { i, t -> row(i + 1, estimate = 400, truth = 400.0, target = t) }
        val run = Run(ReaderProfiles.NARROW, seed = 1, scenario = Scenarios.STEADY, rows = rows)

        Criteria.maxJump(run, criteria) shouldBe 0.0
        Criteria.maxTargetJump(run, criteria) shouldBe (0.10 plusOrMinus 1e-12)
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
            convergenceSessions = listOf(12, 20, 25, 18, 9, 30, 15, 22, null, 14),
            convergenceErrors = listOf(0.02, 0.05, 0.09, 0.03, 0.04, 0.01, 0.06, 0.07, 0.02, 0.03),
            maxJumps = listOf(0.04, 0.09, 0.02, 0.05, 0.03, 0.01, 0.06, 0.07, 0.02, 0.03),
            lags = listOf(0, 3, 5, null, 2, 4, 1, 0, 5, 12),
            maxMeasurableLag = 140,
            steadySessions = 200,
            maxTargetJumps = listOf(0.05, 0.12, 0.03, 0.04, 0.02, 0.01, 0.06, 0.07, 0.02, 0.03),
        )

        // A tiempo: ocho (la 30 y la nula, no). Error dentro: nueve (el 9 %, no). Las dos: la tercera
        // falla por el error y la sexta y la novena por el plazo: siete de diez.
        verdict.convergenceShare shouldBe (0.7 plusOrMinus 1e-12)
        verdict.convergencePass shouldBe false
        verdict.convergenceAtQuota shouldBe 0.07
        verdict.convergenceSessionAtQuota shouldBe 30
        verdict.copy(convergenceSessions = List(10) { 20 }).let {
            it.convergenceShare shouldBe (0.9 plusOrMinus 1e-12)
            it.convergencePass shouldBe true
        }
        verdict.copy(convergenceSessions = List(10) { null }).convergenceSessionAtQuota shouldBe null
        verdict.worstJump shouldBe 0.09
        verdict.oscillationPass shouldBe true
        // El salto del objetivo es informativo: un 12 % no tumba (b).
        verdict.worstTargetJump shouldBe 0.12
        // Ocho retrasos por debajo de 6: los dos que no cuentan son el nulo y el 12.
        verdict.trackingShare shouldBe (0.8 plusOrMinus 1e-12)
        verdict.trackingPass shouldBe false
        verdict.lagAtQuota shouldBe 12
        verdict.copy(lags = List(10) { null }).lagAtQuota shouldBe null
        verdict.allPass shouldBe false
    }

    "el detector: arranques de alarma por 100 sesiones desde la 25, fracción con alarma y detección tras el escalón" {
        // Cien sesiones. Alarma hacia arriba en la 24–26 (arrancó antes de la 25: no cuenta como
        // arranque), en la 30–32 (uno), hacia abajo en la 50 (otro) y hacia arriba en la 51 (otro: ha
        // cambiado de dirección). Tres arranques en las 76 sesiones de la 25 a la 100, y siete sesiones
        // con alarma: la 25, la 26, la 30, la 31, la 32, la 50 y la 51.
        val alarms = mapOf(
            24 to ChangeDirection.UP,
            25 to ChangeDirection.UP,
            26 to ChangeDirection.UP,
            30 to ChangeDirection.UP,
            31 to ChangeDirection.UP,
            32 to ChangeDirection.UP,
            50 to ChangeDirection.DOWN,
            51 to ChangeDirection.UP,
        )
        val rows = (1..100).map { s -> row(s, estimate = 400, truth = 400.0, change = alarms[s]) }
        val run = Run(ReaderProfiles.NARROW, seed = 1, scenario = Scenarios.STEADY, rows = rows)

        ChangeAlarms.falseAlarmsPer100(run, criteria) shouldBe (300.0 / 76 plusOrMinus 1e-12)
        ChangeAlarms.alarmShare(run, criteria) shouldBe (7.0 / 76 plusOrMinus 1e-12)
        // Tras un escalón en la 28, la primera alarma hacia arriba es la de la 30; la de la 50 es
        // hacia abajo y no cuenta. En la 45, la primera hacia arriba es la de la 51.
        ChangeAlarms.detectionDelay(run, stepAt = 28) shouldBe 2
        ChangeAlarms.detectionDelay(run, stepAt = 45) shouldBe 6
        ChangeAlarms.detectionDelay(run, stepAt = 60) shouldBe null
        withClue("sin detector, cero arranques y ninguna sesión con alarma") {
            val quiet = Run(ReaderProfiles.NARROW, 1, Scenarios.STEADY, (1..100).map { row(it, 400, 400.0) })
            ChangeAlarms.falseAlarmsPer100(quiet, criteria) shouldBe 0.0
            ChangeAlarms.alarmShare(quiet, criteria) shouldBe 0.0
            ChangeAlarms.falseAlarmsPer100(run(List(10) { 400 }), criteria) shouldBe 0.0
            ChangeAlarms.alarmShare(run(List(10) { 400 }), criteria) shouldBe 0.0
        }
    }

    "el detector en el veredicto: la peor tasa de falsas alarmas y la detección al 90 %" {
        val verdict = ProfileVerdict(
            profile = ReaderProfiles.NARROW,
            criteria = criteria,
            convergenceSessions = List(10) { 20 },
            convergenceErrors = List(10) { 0.04 },
            maxJumps = List(10) { 0.05 },
            lags = List(10) { 2 },
            maxMeasurableLag = 140,
            steadySessions = 200,
            falseAlarmRates = listOf(0.0, 1.2, 0.6, 0.0, 0.0, 2.4, 0.0, 0.6, 0.0, 0.0),
            alarmShares = listOf(0.0, 0.05, 0.02, 0.0, 0.0, 0.11, 0.0, 0.01, 0.0, 0.0),
            detectionDelays = listOf(3, 9, 4, 12, 5, 7, 6, 8, 10, null),
        )

        verdict.worstFalseAlarmRate shouldBe 2.4
        verdict.worstAlarmShare shouldBe 0.11
        // Ordenados: 3 4 5 6 7 8 9 10 12 nunca; el noveno, 12.
        verdict.detectionDelayAtQuota shouldBe 12
        verdict.copy(detectionDelays = listOf(3, 9, 4, null, 5, 7, 6, 8, 10, null)).detectionDelayAtQuota shouldBe null
        withClue("sin detector no se midió nada: nulos, no ceros") {
            val none = verdict.copy(
                falseAlarmRates = emptyList(),
                alarmShares = emptyList(),
                detectionDelays = emptyList(),
            )
            none.worstFalseAlarmRate shouldBe null
            none.worstAlarmShare shouldBe null
            none.detectionDelayAtQuota shouldBe null
            none.steadyUpAlarmShareAtQuota shouldBe null
        }
    }

    "la detección al 90 % se lee junto a lo que da el estable en el mismo plazo, porque cuenta las falsas" {
        val verdict = ProfileVerdict(
            profile = ReaderProfiles.NARROW,
            criteria = criteria,
            convergenceSessions = List(10) { 20 },
            convergenceErrors = List(10) { 0.04 },
            maxJumps = List(10) { 0.05 },
            lags = List(10) { 2 },
            maxMeasurableLag = 140,
            steadySessions = 200,
            detectionDelays = listOf(3, 9, 4, 12, 5, 7, 6, 8, 10, null),
            steadyUpAlarmDelays = listOf(null, 12, 13, 0, null, 30, 5, null, 11, 40),
        )

        // Detección al 90 %: 12. Sin escalón, en las sesiones 0–12 desde la del escalón saltan la
        // del 0, la del 5, la del 11 y la del 12, que está en el plazo; la del 13 ya no.
        verdict.detectionDelayAtQuota shouldBe 12
        verdict.steadyUpAlarmShareAtQuota shouldBe (0.4 plusOrMinus 1e-12)
        withClue("sin estable medido, o sin detección al 90 %, no hay con qué comparar: nulo") {
            verdict.copy(steadyUpAlarmDelays = emptyList()).steadyUpAlarmShareAtQuota shouldBe null
            verdict.copy(detectionDelays = List(10) { null }).steadyUpAlarmShareAtQuota shouldBe null
        }
    }

    "el veredicto mide la primera alarma hacia arriba también en el estable, desde la sesión del escalón" {
        fun withAlarms(
            scenario: Scenario,
            alarms: Map<Int, ChangeDirection>,
        ) = Run(
            ReaderProfiles.NARROW,
            seed = 1,
            scenario = scenario,
            rows = (1..Scenarios.SESSIONS).map { s -> row(s, estimate = 400, truth = 400.0, change = alarms[s]) },
        )
        // Con escalón, la primera hacia arriba desde la 60 es la de la 63; en el estable, la de la
        // 70, y la de la 50, anterior al escalón, no cuenta en ninguno de los dos.
        val step = withAlarms(Scenarios.STEP, mapOf(50 to ChangeDirection.UP, 63 to ChangeDirection.UP))
        val steady = withAlarms(Scenarios.STEADY, mapOf(50 to ChangeDirection.UP, 70 to ChangeDirection.UP))
        val verdict = ProfileVerdict.of(ReaderProfiles.NARROW, criteria, steady = listOf(steady), step = listOf(step))

        verdict.detectionDelays shouldBe listOf(3)
        verdict.steadyUpAlarmDelays shouldBe listOf(10)
    }

    "la holgura de (a) en la rejilla es la menor de la del error y la del plazo" {
        val base = ProfileVerdict(
            profile = ReaderProfiles.NARROW,
            criteria = criteria,
            convergenceSessions = List(10) { 20 },
            convergenceErrors = List(10) { 0.04 },
            maxJumps = List(10) { 0.05 },
            lags = List(10) { 2 },
            maxMeasurableLag = 140,
            steadySessions = 200,
        )
        val row = GridRow(GridPoint(window = 40, halfLife = null), listOf(base))

        // Error: (8 − 4) / 8 = 0,5; plazo: (25 − 20) / 25 = 0,2. La menor.
        row.convergenceSlack shouldBe (0.2 plusOrMinus 1e-12)
        // Con la convergencia en la 30, el plazo es negativo aunque el error sobre.
        GridRow(row.point, listOf(base.copy(convergenceSessions = List(10) { 30 }))).convergenceSlack shouldBe
            (-0.2 plusOrMinus 1e-12)
        // Nunca: una sesión más de las que hay, (25 − 201) / 25.
        GridRow(row.point, listOf(base.copy(convergenceSessions = List(10) { null }))).convergenceSlack shouldBe
            ((25.0 - 201.0) / 25.0 plusOrMinus 1e-12)
    }
})
