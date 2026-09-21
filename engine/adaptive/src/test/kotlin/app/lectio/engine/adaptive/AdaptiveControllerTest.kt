package app.lectio.engine.adaptive

import app.lectio.engine.metrics.corrected
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import kotlin.math.abs
import kotlin.random.Random

/**
 * El controlador entero (docs/04 §6): el orden de los pasos, cada motivo de ajuste, el tope entre
 * sesiones, el sondeo que no toca las rachas y el determinismo.
 */
class AdaptiveControllerTest : StringSpec({

    val config = AdaptiveConfig()
    val controller = AdaptiveController(config)
    val snapshot = Fixtures.snapshot
    val objetivo = snapshot.comprehensionTarget

    /** Un lector sin ruido: A = 0,92, w50 = 500, s = 30 → sostenible con 0,80 corregido ≈ 443. */
    val lector = CurveParams(0.92, 500.0, 30.0)
    fun lectura(
        wpm: Double,
        probe: Boolean = false,
    ): Observation = Fixtures.observation(wpm, CurveSolver.predict(lector, wpm), probe)

    /** [n] lecturas repartidas entre 380 y 520, la última la nueva. */
    fun historial(n: Int): List<Observation> = List(n) { lectura(380.0 + 140.0 * it / (n - 1).coerceAtLeast(1)) }

    fun report(
        obs: Observation?,
        raw: Double? = obs?.let { 0.25 + 0.75 * it.comprehensionCorrected },
        fatigue: FatigueSample? = null,
        snap: app.lectio.core.model.SessionConfigSnapshot = snapshot,
    ) = SessionReport(snap, obs, raw, fatigue)

    fun bucket(
        obs: List<Observation>,
        sustainable: List<Int> = emptyList(),
        fatigue: List<FatigueSample> = emptyList(),
    ) = BucketHistory(obs, sustainable, fatigue)

    val inicial = AdaptiveState.initial(startTargetWpm = 400, comprehensionTarget = objetivo, config = config)

    "sin medida: NOT_MEASURED, el objetivo no se mueve y solo la fatiga cambia" {
        val estado = inicial.copy(fatigueStreak = 2, consecutiveHighComprehension = 2, lastComprehension = 0.9)

        val out = controller.update(
            estado,
            report(null, fatigue = Fixtures.fatigue(8)),
            bucket(emptyList(), fatigue = listOf(Fixtures.fatigue(8))),
        )
        out.adjustment.reason shouldBe AdjustmentReason.NOT_MEASURED
        out.adjustment.targetAfter shouldBe 400
        out.adjustment.sustainable.shouldBeNull()
        out.state.fatigueStreak shouldBe 3
        out.adjustment.fatigueAdvice shouldBe FatigueAdvice.SHORTEN_SESSION
        withClue("frenar contra la actual, aunque no haya propuesta: el tope queda anotado") {
            out.state.fatigueCap shouldBe
                360
        }
        withClue("lo demás se queda como estaba") {
            out.state.consecutiveHighComprehension shouldBe 2
            out.state.lastComprehension shouldBe 0.9
            out.state.observationCount shouldBe 0
        }
    }

    "con pocas observaciones gobiernan las reglas: tres sesiones ≥ 90 % suben un 5 % y se redondea al paso" {
        var estado = inicial
        val obs = mutableListOf<Observation>()
        repeat(3) {
            val o = Fixtures.observation(400.0, corrected(0.92, 4))
            obs += o
            val out = controller.update(estado, report(o, raw = 0.92), bucket(obs))
            estado = out.state
            if (it < 2) {
                withClue("sesión ${it + 1}: todavía no") { out.adjustment.reason shouldBe AdjustmentReason.RULE_HOLD }
            } else {
                out.adjustment.reason shouldBe AdjustmentReason.RULE_INCREASE
                withClue("400 × 1,05 = 420, al paso de 25: 425") { out.adjustment.targetAfter shouldBe 425 }
                out.adjustment.curveActive shouldBe false
                out.adjustment.sustainable.shouldBeNull()
            }
        }
        estado.consecutiveHighComprehension shouldBe 3
        estado.lastComprehension shouldBe 0.92
        estado.observationCount shouldBe 3
    }

    "por debajo del 80 %: −7,5 %, al paso" {
        val o = Fixtures.observation(400.0, corrected(0.70, 4))

        val out = controller.update(inicial, report(o, raw = 0.70), bucket(listOf(o)))
        out.adjustment.reason shouldBe AdjustmentReason.RULE_DECREASE
        withClue("400 × 0,925 = 370, al paso: 375") { out.adjustment.targetAfter shouldBe 375 }
        out.state.consecutiveLowComprehension shouldBe 1
    }

    "con ocho observaciones gobierna la curva: el objetivo va a la velocidad sostenible, con su error" {
        val obs = historial(8)

        val out = controller.update(inicial, report(obs.last()), bucket(obs))
        out.adjustment.curveActive shouldBe true
        out.adjustment.reason shouldBe AdjustmentReason.CURVE
        val sostenible = out.adjustment.sustainable.shouldNotBeNull()
        withClue("el codo está en 500 con s = 30 (sostenible 443); con ocho puntos el prior, s = 90, aún tira abajo") {
            sostenible.wpm shouldBeGreaterThan 390
            sostenible.wpm shouldBeLessThanOrEqual 460
        }
        sostenible.error shouldBeGreaterThan 0
        withClue("al paso de 25 y dentro del ±15 % de 400") {
            out.adjustment.targetAfter shouldBe
                ((sostenible.wpm / 25.0).let { kotlin.math.round(it) } * 25).toInt().coerceIn(340, 460)
        }
        out.state.sustainableWpm shouldBe sostenible.wpm
        out.state.fitConfidence shouldBe 0.5
    }

    "con veinte observaciones la curva ya ha soltado el prior: sostenible a menos del 5 % del real" {
        val obs = historial(20)

        val out = controller.update(inicial, report(obs.last()), bucket(obs))
        val sostenible = out.adjustment.sustainable.shouldNotBeNull()
        withClue("500 + 30·ln(0,92/0,80 − 1) = 443") {
            (abs(sostenible.wpm - 443) <= 22) shouldBe true
        }
    }

    "si la curva propone más del 15 %, se recorta y se dice: CURVE_CAPPED" {
        val obs = historial(10)
        val lento = inicial.copy(currentTargetWpm = 300)

        val out = controller.update(lento, report(obs.last()), bucket(obs))
        out.adjustment.reason shouldBe AdjustmentReason.CURVE_CAPPED
        withClue("300 + 15 % = 345, y el múltiplo de 25 que cabe es 325") { out.adjustment.targetAfter shouldBe 325 }
    }

    "el recorte del 15 % no se supera nunca, venga de donde venga la propuesta" {
        checkAll(
            PropTestConfig(iterations = 150),
            Arb.int(100..900),
            Arb.int(0..14),
            Arb.int(0..100),
            Arb.int(0..10),
            Arb.int(0..5),
            Arb.int(1..1_000),
        ) { actual, n, rawPct, fatiga, rachaAlta, seed ->
            val random = Random(seed)
            val obs = List(n + 1) { Fixtures.observation(150.0 + random.nextInt(700), random.nextDouble()) }
            val raw = rawPct / 100.0
            val estado = inicial.copy(
                currentTargetWpm = actual,
                consecutiveHighComprehension = rachaAlta,
                lastComprehension = raw,
            )
            val out = controller.update(
                estado,
                report(obs.last(), raw = raw, fatigue = Fixtures.fatigue(fatiga)),
                bucket(obs, fatigue = listOf(Fixtures.fatigue(fatiga))),
            )
            val after = out.adjustment.targetAfter
            withClue("de $actual a $after por ${out.adjustment.reason}") {
                (abs(after - actual) <= actual * config.maxStepFraction + 1e-9) shouldBe true
                (after in config.minTargetWpm..snapshot.maxWpm) shouldBe true
            }
        }
    }

    "la fatiga no deja subir (FATIGUE_HOLD) o frena (FATIGUE_BRAKE), contra la velocidad actual" {
        // La curva propone subir desde 350 (sostenible ≈ 400 o más); la fatiga lo impide.
        val obs = historial(8)
        val lento = inicial.copy(currentTargetWpm = 350)
        val moderada = List(3) { Fixtures.fatigue(5) }
        val alta = List(3) { Fixtures.fatigue(8) }

        val hold = controller.update(
            lento,
            report(obs.last(), fatigue = moderada.last()),
            bucket(obs, fatigue = moderada),
        )
        hold.adjustment.reason shouldBe AdjustmentReason.FATIGUE_HOLD
        hold.adjustment.targetAfter shouldBe 350
        hold.state.fatigueCap shouldBe 350

        val brake = controller.update(lento, report(obs.last(), fatigue = alta.last()), bucket(obs, fatigue = alta))
        brake.adjustment.reason shouldBe AdjustmentReason.FATIGUE_BRAKE
        withClue("el 90 % de 350 son 315, y el múltiplo de 25 que no lo pasa es 300") {
            brake.adjustment.targetAfter shouldBe
                300
        }
        brake.state.fatigueCap shouldBe 315
    }

    "un tope de fatiga que no muerde no cambia el motivo" {
        val o = Fixtures.observation(400.0, corrected(0.70, 4))
        val moderada = List(3) { Fixtures.fatigue(5) }

        val out = controller.update(
            inicial,
            report(o, raw = 0.70, fatigue = moderada.last()),
            bucket(listOf(o), fatigue = moderada),
        )
        withClue("la regla ya bajaba: la fatiga solo pedía no subir") {
            out.adjustment.reason shouldBe
                AdjustmentReason.RULE_DECREASE
        }
        out.state.fatigueCap shouldBe 400
    }

    "un sondeo entra en la curva, vuelve el objetivo al sostenible y no toca las rachas" {
        val previas = historial(10)
        val sondeo = lectura(560.0, probe = true)
        val obs = previas + sondeo
        val estado = inicial.copy(
            currentTargetWpm = 450,
            consecutiveHighComprehension = 2,
            consecutiveLowComprehension = 0,
            lastComprehension = 0.91,
            sessionsSinceProbe = 4,
            observationCount = 10,
        )

        val out = controller.update(estado, report(sondeo, raw = 0.40), bucket(obs))
        out.adjustment.reason shouldBe AdjustmentReason.PROBE_RESULT
        withClue("el 40 % del sondeo no cuenta como sesión mala") {
            out.state.consecutiveHighComprehension shouldBe 2
            out.state.consecutiveLowComprehension shouldBe 0
            out.state.lastComprehension shouldBe 0.91
        }
        withClue("pero sí entra en la curva y en el recuento") {
            out.state.observationCount shouldBe 11
            out.state.sustainableWpm shouldBe out.adjustment.sustainable!!.wpm
        }
        out.state.sessionsSinceProbe shouldBe 0
        out.adjustment.probeNext shouldBe false
    }

    "la meseta necesita ocho sostenibles de curva activa: con ocho observaciones y serie plana, todavía no" {
        val obs = historial(8)
        val primera = controller.update(inicial, report(obs.last()), bucket(obs))
        val plana = List(7) { primera.state.sustainableWpm }

        val out = controller.update(inicial, report(obs.last()), bucket(obs, sustainable = plana))
        out.state.plateauDetected shouldBe false
        out.adjustment.plateauAdvice.shouldBeEmpty()
    }

    "con meseta: sondeo cuando toca por contador, la palanca del snapshot, el género y el descanso si la fatiga sube" {
        val obs = historial(15)
        val primera = controller.update(inicial.copy(currentTargetWpm = 450), report(obs.last()), bucket(obs))
        val plana = List(7) { primera.state.sustainableWpm }
        val estado = inicial.copy(currentTargetWpm = 450, sessionsSinceProbe = 3)
        val fatigaSube = listOf(2, 2, 2, 5, 5, 5).map { Fixtures.fatigue(it, 1) }

        val out = controller.update(
            estado,
            report(obs.last(), fatigue = fatigaSube.last()),
            bucket(obs, plana, fatigaSube),
        )
        out.state.plateauDetected shouldBe true
        out.state.plateauWpm shouldBe primera.state.sustainableWpm
        out.adjustment.probeNext shouldBe true
        withClue("el 115 % del sostenible, al paso de 25") {
            val esperado = ((out.state.sustainableWpm * 1.15 / 25).let { kotlin.math.round(it) } * 25).toInt()
            out.adjustment.probeWpm shouldBe esperado
        }
        out.adjustment.plateauAdvice shouldBe listOf(
            PlateauAdvice.Probe,
            PlateauAdvice.ChangeLever(Lever.WORDS_PER_FIXATION, from = 1, to = 2),
            PlateauAdvice.ChangeGenre,
            PlateauAdvice.Rest,
        )

        withClue("sin que toque el sondeo, sin subir la fatiga, y con tres palabras ya: bajar la guía") {
            val tresPalabras = snapshot.copy(wordsPerFixation = 3, guideLevel = 2)
            val quieto = controller.update(
                inicial.copy(currentTargetWpm = 450, sessionsSinceProbe = 0),
                report(obs.last(), snap = tresPalabras),
                bucket(obs, plana),
            )
            quieto.adjustment.probeNext shouldBe false
            quieto.adjustment.probeWpm.shouldBeNull()
            quieto.adjustment.plateauAdvice shouldBe listOf(
                PlateauAdvice.ChangeLever(Lever.GUIDE_LEVEL, from = 2, to = 1),
                PlateauAdvice.ChangeGenre,
            )
        }
        withClue("con tres palabras y guía 0 no queda palanca") {
            val sinPalanca = snapshot.copy(wordsPerFixation = 3, guideLevel = 0)
            val out2 = controller.update(
                inicial.copy(currentTargetWpm = 450, sessionsSinceProbe = 0),
                report(obs.last(), snap = sinPalanca),
                bucket(obs, plana),
            )
            out2.adjustment.plateauAdvice shouldNotContain PlateauAdvice.Probe
            out2.adjustment.plateauAdvice shouldContain PlateauAdvice.ChangeGenre
            out2.adjustment.plateauAdvice.filterIsInstance<PlateauAdvice.ChangeLever>().shouldBeEmpty()
        }
    }

    "el objetivo respeta el paso y los límites del snapshot" {
        val obs = historial(8)
        val cerca = inicial.copy(currentTargetWpm = 875)
        val tope = snapshot.copy(maxWpm = 900, wpmStep = 25)

        val out = controller.update(cerca, report(obs.last(), snap = tope), bucket(obs))
        out.adjustment.targetAfter % 25 shouldBe 0
        (out.adjustment.targetAfter <= 900) shouldBe true
    }

    "el historial tiene que incluir la observación nueva" {
        val obs = historial(3)

        shouldThrow<IllegalArgumentException> { controller.update(inicial, report(lectura(999.0)), bucket(obs)) }
    }

    "la observación y la comprensión bruta van juntas" {
        shouldThrow<IllegalArgumentException> { SessionReport(snapshot, lectura(400.0), null, null) }
        shouldThrow<IllegalArgumentException> { SessionReport(snapshot, null, 0.8, null) }
    }

    "es determinista: dos llamadas iguales dan el mismo resultado, sin aleatoriedad en el motor" {
        checkAll(PropTestConfig(iterations = 30), Arb.int(3..20), Arb.boolean(), Arb.int(1..500)) { n, probe, seed ->
            val random = Random(seed)
            val obs = List(n) {
                Fixtures.observation(
                    200.0 + random.nextInt(500),
                    random.nextDouble(),
                    probe =
                    probe && it == n - 1,
                )
            }
            val fatiga = List(4) { Fixtures.fatigue(random.nextInt(11), random.nextInt(11)) }
            val estado = inicial.copy(
                currentTargetWpm = 300 + random.nextInt(300),
                sessionsSinceProbe = random.nextInt(6),
            )
            val entrada = report(obs.last(), fatigue = fatiga.last())
            val bucket = bucket(obs, List(random.nextInt(10)) { 400 + random.nextInt(50) }, fatiga)

            controller.update(estado, entrada, bucket) shouldBe controller.update(estado, entrada, bucket)
        }
    }
})
