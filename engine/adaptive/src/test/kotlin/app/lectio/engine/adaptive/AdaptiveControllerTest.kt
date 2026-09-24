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
    ) = SessionReport(snap, listOfNotNull(obs), raw, fatigue)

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

    "con pocas observaciones gobiernan las reglas: tres sesiones ≥ 90 % suben un 5 %, y la subida consume la racha" {
        // docs/04 §6.3: 400 × 1,05 = 420, sin redondear a ningún paso. Y docs/07 §7.4 explica la
        // subida como «tres sesiones seguidas por encima»: la cuarta sesión alta vuelve a contar
        // desde una, o el objetivo subiría un 5 % en cada sesión a partir de la tercera.
        var estado = inicial
        val obs = mutableListOf<Observation>()
        val esperado = listOf(
            AdjustmentReason.RULE_HOLD to 400,
            AdjustmentReason.RULE_HOLD to 400,
            AdjustmentReason.RULE_INCREASE to 420,
            AdjustmentReason.RULE_HOLD to 420,
            AdjustmentReason.RULE_HOLD to 420,
            AdjustmentReason.RULE_INCREASE to 441,
        )
        esperado.forEachIndexed { i, (motivo, objetivo) ->
            val o = Fixtures.observation(estado.currentTargetWpm.toDouble(), corrected(0.92, 4))
            obs += o
            val out = controller.update(estado, report(o, raw = 0.92), bucket(obs))
            estado = out.state
            withClue("sesión ${i + 1}") {
                out.adjustment.reason shouldBe motivo
                out.adjustment.targetAfter shouldBe objetivo
                out.adjustment.curveActive shouldBe false
                out.adjustment.sustainable.shouldBeNull()
            }
        }
        withClue("la segunda subida acaba de consumir la racha") { estado.consecutiveHighComprehension shouldBe 0 }
        estado.lastComprehension shouldBe 0.92
        estado.observationCount shouldBe 6
    }

    "por debajo del 80 %: −7,5 %" {
        val o = Fixtures.observation(400.0, corrected(0.70, 4))

        val out = controller.update(inicial, report(o, raw = 0.70), bucket(listOf(o)))
        out.adjustment.reason shouldBe AdjustmentReason.RULE_DECREASE
        withClue("400 × 0,925 = 370") { out.adjustment.targetAfter shouldBe 370 }
        out.state.consecutiveLowComprehension shouldBe 1
    }

    "las reglas valen igual por debajo de 250 WPM: 200 sube a 210, 289 se mantiene en 289 y 150 baja a 139" {
        // Redondeando al paso de 25, el 5 % de 200 no llegaba a medio paso y RULE_INCREASE
        // devolvía 200; RULE_HOLD movía 289 a 300, y RULE_DECREASE devolvía 150 a 150. Un lector
        // que parte de una línea base de 200 —lo normal en modo 1— no recibía ninguna regla.
        val alto = Fixtures.observation(200.0, corrected(0.92, 4))
        val sube = controller.update(
            inicial.copy(currentTargetWpm = 200, consecutiveHighComprehension = 2, lastComprehension = 0.92),
            report(alto, raw = 0.92),
            bucket(listOf(alto)),
        )
        sube.adjustment.reason shouldBe AdjustmentReason.RULE_INCREASE
        sube.adjustment.targetAfter shouldBe 210

        val medio = Fixtures.observation(289.0, corrected(0.85, 4))
        val mantiene =
            controller.update(inicial.copy(currentTargetWpm = 289), report(medio, raw = 0.85), bucket(listOf(medio)))
        mantiene.adjustment.reason shouldBe AdjustmentReason.RULE_HOLD
        mantiene.adjustment.targetAfter shouldBe 289

        val bajo = Fixtures.observation(150.0, corrected(0.70, 4))
        val baja =
            controller.update(inicial.copy(currentTargetWpm = 150), report(bajo, raw = 0.70), bucket(listOf(bajo)))
        baja.adjustment.reason shouldBe AdjustmentReason.RULE_DECREASE
        withClue("150 × 0,925 = 138,75") { baja.adjustment.targetAfter shouldBe 139 }
    }

    "la k del objetivo es la que congeló la sesión, no la de la configuración" {
        // 0,85 bruto son 0,80 corregidos con cuatro opciones y 0,8125 con cinco: mismo ajuste,
        // objetivo corregido más alto, velocidad sostenible más baja. Con la k del config los dos
        // darían lo mismo, y el ajuste no se reproduciría con la sesión que lo produjo (§6.3).
        val obs = historial(20)
        val cuatro = controller.update(inicial, report(obs.last()), bucket(obs))
        val cinco = controller.update(inicial, report(obs.last(), snap = snapshot.copy(optionCount = 5)), bucket(obs))

        (cinco.adjustment.sustainable!!.wpm < cuatro.adjustment.sustainable!!.wpm) shouldBe true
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
        withClue("la sostenible tal cual, dentro del ±15 % de 400") {
            out.adjustment.targetAfter shouldBe sostenible.wpm.coerceIn(340, 460)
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
        withClue("300 + 15 % = 345") { out.adjustment.targetAfter shouldBe 345 }
    }

    "el tope del 15 % no pierde un WPM por la coma flotante: 400 → 460, 440 → 506 y 380 → 437" {
        // docs/10 §88b: el tope es ⌊actual × 1,15⌋ hacia arriba y ⌈actual × 0,85⌉ hacia abajo. En
        // coma flotante 1,15 es 1,149999…, 400 × 1,15 daba 459,99999999999994 y el tope se quedaba
        // en 459 (y en 505 y 436). Una subida por regla del 20 % pide más que el tope en las tres
        // filas y una bajada del 20 % menos, y las dos conservan su motivo al recortarse.
        val veinte = snapshot.copy(increasePercent = 0.20, decreasePercent = 0.20)
        listOf(400 to 460, 440 to 506, 380 to 437).forEach { (actual, tope) ->
            val alta = Fixtures.observation(actual.toDouble(), corrected(0.92, 4))
            val racha =
                inicial.copy(currentTargetWpm = actual, consecutiveHighComprehension = 2, lastComprehension = 0.92)
            val out = controller.update(racha, report(alta, raw = 0.92, snap = veinte), bucket(listOf(alta)))
            withClue("$actual × 1,20 recortado a ⌊$actual × 1,15⌋") {
                out.adjustment.reason shouldBe AdjustmentReason.RULE_INCREASE
                out.adjustment.targetAfter shouldBe tope
            }
        }
        listOf(400 to 340, 440 to 374, 380 to 323).forEach { (actual, tope) ->
            val baja = Fixtures.observation(actual.toDouble(), corrected(0.50, 4))
            val estado = inicial.copy(currentTargetWpm = actual)
            val out = controller.update(estado, report(baja, raw = 0.50, snap = veinte), bucket(listOf(baja)))
            withClue("$actual × 0,80 recortado a ⌈$actual × 0,85⌉") {
                out.adjustment.reason shouldBe AdjustmentReason.RULE_DECREASE
                out.adjustment.targetAfter shouldBe tope
            }
        }
    }

    "si la asíntota queda por debajo del objetivo, la curva no manda: TARGET_UNREACHABLE y las reglas de §6.3" {
        // Un lector con A = 0,5 no llega al 0,80 corregido a ninguna velocidad: `sustainableWpm`
        // es 0 (docs/04 §6.2). Tomado como propuesta de la curva, ese 0 recortado al −15 % bajaba
        // el objetivo un 15 % por sesión hasta el suelo, con motivo CURVE. Leer a 100 WPM tampoco
        // lo alcanza: gobiernan las reglas con la bruta de la sesión, y no hay sostenible que enseñar.
        // El bucket parte de un prior con el techo ya bajo (A = 0,7): con el prior por defecto, la
        // escala de 0,1 sobre A pesa tanto que cuarenta bloques planos a 0,5 dejan la asíntota
        // ajustada en 0,90 con una transición ancha, y el objetivo sigue siendo alcanzable.
        val techoBajo = config.copy(prior = CurveParams(0.7, 500.0, 30.0))
        val controlador = AdaptiveController(techoBajo)
        val partida = AdaptiveState.initial(startTargetWpm = 400, comprehensionTarget = objetivo, config = techoBajo)
        val bajo = CurveParams(0.5, 500.0, 30.0)
        val obs = List(40) { i -> 150.0 + 10.0 * i }.map { Fixtures.observation(it, CurveSolver.predict(bajo, it)) }
        val ultima = obs.last()
        val raw = 0.25 + 0.75 * ultima.comprehensionCorrected

        val out = controlador.update(partida, report(ultima, raw = raw), bucket(obs, sustainable = List(7) { 0 }))
        withClue("la última lectura, a 540, dio un ${(raw * 100).toInt()} % bruto: por debajo del 80 %") {
            (raw < 0.80) shouldBe true
        }
        withClue("la asíntota ajustada ${out.state.asymptote} queda por debajo del 0,80 corregido") {
            (out.state.asymptote < 0.80) shouldBe true
        }
        out.adjustment.curveActive shouldBe true
        out.adjustment.reason shouldBe AdjustmentReason.TARGET_UNREACHABLE
        withClue("−7,5 % de la regla, no −15 % del tope") { out.adjustment.targetAfter shouldBe 370 }
        out.adjustment.sustainable.shouldBeNull()
        out.state.sustainableWpm shouldBe 0
        withClue("una serie de ceros no es una meseta a 0 WPM") {
            out.state.plateauDetected shouldBe false
            out.adjustment.probeNext shouldBe false
        }

        withClue("tras un sondeo, sin sostenible a la que volver, el objetivo se mantiene") {
            val sondeo = Fixtures.observation(600.0, CurveSolver.predict(bajo, 600.0), probe = true)
            val out2 = controlador.update(
                partida.copy(observationCount = 40),
                report(sondeo, raw = 0.30),
                bucket(obs + sondeo),
            )
            out2.adjustment.reason shouldBe AdjustmentReason.TARGET_UNREACHABLE
            out2.adjustment.targetAfter shouldBe 400
            out2.state.sessionsSinceProbe shouldBe 0
        }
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
                // En enteros, sin margen: |después − antes| ≤ 15 % de antes (config.maxStepFraction).
                (abs(after - actual) * 100 <= actual * 15) shouldBe true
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
        withClue("el 90 % de 350 son 315 (docs/04 §6.4), sin redondear a ningún paso") {
            brake.adjustment.targetAfter shouldBe 315
        }
        brake.state.fatigueCap shouldBe 315
    }

    "la muestra de fatiga de la sesión tiene que ser la última del historial" {
        // Entra por dos puertas —la racha por `session.fatigue`, la modulación por
        // `history.fatigue`— y si el dominio olvida añadirla al historial, la racha avanza y el
        // tope no muerde, en silencio. Como con la observación, se comprueba.
        val o = Fixtures.observation(400.0, corrected(0.85, 4))

        shouldThrow<IllegalArgumentException> {
            controller.update(inicial, report(o, fatigue = Fixtures.fatigue(8)), bucket(listOf(o)))
        }
        shouldThrow<IllegalArgumentException> {
            controller.update(
                inicial,
                report(o, fatigue = Fixtures.fatigue(8)),
                bucket(listOf(o), fatigue = listOf(Fixtures.fatigue(8), Fixtures.fatigue(2))),
            )
        }
        withClue("sin muestra en la sesión no hay nada que casar: la racha se corta y el historial sigue modulando") {
            val out = controller.update(inicial, report(o), bucket(listOf(o), fatigue = listOf(Fixtures.fatigue(8))))
            out.state.fatigueStreak shouldBe 0
            out.adjustment.reason shouldBe AdjustmentReason.FATIGUE_BRAKE
        }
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

    "sin sondeos en el bucket (la página libre), la meseta ni anuncia ni aconseja uno, y el pendiente tampoco" {
        // En el modo 1 sin marcapasos nadie impone ritmo (G137): un sondeo anunciado no llegaría
        // nunca, y como el contador no vuelve a cero, el resumen lo prometería en cada sesión.
        val sinSondeos = AdaptiveController(config.copy(probesAllowed = false))
        val obs = historial(15)
        val primera = controller.update(inicial.copy(currentTargetWpm = 450), report(obs.last()), bucket(obs))
        val plana = List(7) { primera.state.sustainableWpm }
        val estado = inicial.copy(currentTargetWpm = 450, sessionsSinceProbe = 3)
        val fatigaSube = listOf(2, 2, 2, 5, 5, 5).map { Fixtures.fatigue(it, 1) }

        val out = sinSondeos.update(
            estado,
            report(obs.last(), fatigue = fatigaSube.last()),
            bucket(obs, plana, fatigaSube),
        )
        out.state.plateauDetected shouldBe true
        out.adjustment.probeNext shouldBe false
        out.adjustment.probeWpm.shouldBeNull()
        withClue("los demás consejos de la meseta, en su orden, sin el sondeo") {
            out.adjustment.plateauAdvice shouldBe listOf(
                PlateauAdvice.ChangeLever(Lever.WORDS_PER_FIXATION, from = 1, to = 2),
                PlateauAdvice.ChangeGenre,
                PlateauAdvice.Rest,
            )
        }
        withClue("el contador sigue contando: no hubo sondeo") { out.state.sessionsSinceProbe shouldBe 4 }

        withClue("sin medir, con el contador que lo pediría, tampoco") {
            val pendiente = sinSondeos.update(out.state, report(null), bucket(emptyList()))
            pendiente.state.probeDue(config) shouldBe true
            pendiente.adjustment.probeNext shouldBe false
            pendiente.adjustment.probeWpm.shouldBeNull()
        }
    }

    "el objetivo no pasa del maxWpm del snapshot" {
        val alto = Fixtures.observation(880.0, corrected(0.92, 4))
        val cerca = inicial.copy(currentTargetWpm = 880, consecutiveHighComprehension = 2, lastComprehension = 0.92)

        val out = controller.update(cerca, report(alto, raw = 0.92), bucket(listOf(alto)))
        out.adjustment.reason shouldBe AdjustmentReason.RULE_INCREASE
        withClue("880 × 1,05 = 924, y el lector no pasa de 900") { out.adjustment.targetAfter shouldBe 900 }
    }

    "si el objetivo anterior está por encima del maxWpm de hoy, mandan los límites del lector" {
        // Con 1.100 el −15 % pide como poco 935 y el snapshot no deja pasar de 900: los dos topes
        // se contradicen, y el que gana es el del lector.
        val obs = historial(8)
        val fuera = inicial.copy(currentTargetWpm = 1_100)

        val out = controller.update(fuera, report(obs.last()), bucket(obs))
        out.adjustment.reason shouldBe AdjustmentReason.CURVE_CAPPED
        out.adjustment.targetAfter shouldBe 900
    }

    "con el maxWpm de la sesión por debajo del suelo de hoy, el sondeo va al suelo y no lanza" {
        // Un mínimo subido a 400 en Ajustes a media lectura, con el snapshot congelado a 300: el
        // controlador lo recibe en vivo (G22). Los dos límites se contradicen y manda el suelo, como
        // en el objetivo. Antes, `coerceIn(400, 300)` lanzaba y el barrido se quedaba parado ahí.
        val suelo = AdaptiveController(config.copy(minTargetWpm = 400))
        val estrecho = snapshot.copy(maxWpm = 300)

        withClue("por el camino sin medir, con el sondeo pendiente") {
            val pendiente = inicial.copy(
                currentTargetWpm = 450,
                observationCount = 10,
                sustainableWpm = 430,
                sustainableWpmError = 20,
                plateauDetected = true,
                sessionsSinceProbe = 4,
            )
            val out = suelo.update(pendiente, report(null, snap = estrecho), bucket(emptyList()))
            out.adjustment.probeNext shouldBe true
            out.adjustment.probeWpm shouldBe 400
            withClue("sin medir, el objetivo no se mueve") { out.adjustment.targetAfter shouldBe 450 }
        }
        withClue("por el camino medido, con la meseta y el contador que lo piden") {
            val obs = historial(15)
            val primera = controller.update(inicial.copy(currentTargetWpm = 450), report(obs.last()), bucket(obs))
            val plana = List(7) { primera.state.sustainableWpm }
            val estado = inicial.copy(currentTargetWpm = 450, sessionsSinceProbe = 3)

            val out = suelo.update(estado, report(obs.last(), snap = estrecho), bucket(obs, plana))
            out.state.plateauDetected shouldBe true
            out.adjustment.probeNext shouldBe true
            out.adjustment.probeWpm shouldBe 400
            withClue("el objetivo, por la misma regla") { out.adjustment.targetAfter shouldBe 400 }
        }
    }

    "el historial tiene que terminar con las observaciones nuevas, en su orden" {
        val obs = historial(3)

        shouldThrow<IllegalArgumentException> { controller.update(inicial, report(lectura(999.0)), bucket(obs)) }
        withClue("dos bloques en la sesión, y el historial los trae al revés") {
            val dos = listOf(lectura(400.0), lectura(410.0))
            shouldThrow<IllegalArgumentException> {
                controller.update(inicial, SessionReport(snapshot, dos, 0.9, null), bucket(obs + dos.reversed()))
            }
        }
    }

    "dos bloques con preguntas en la misma sesión cuentan una sesión y dos observaciones" {
        // docs/07 §7.1: los bloques 4 y 5 —RSVP sin y con ORP— son del mismo bucket. Llamar dos
        // veces contaría dos sesiones en las rachas, el sondeo y la fatiga.
        val previas = historial(5)
        val dos = listOf(0.92, 0.88).map { Fixtures.observation(400.0, corrected(it, 4)) }
        val estado = inicial.copy(observationCount = 5, sessionsSinceProbe = 2, consecutiveHighComprehension = 1)

        val out = controller.update(estado, SessionReport(snapshot, dos, 0.90, null), bucket(previas + dos))
        out.state.observationCount shouldBe 7
        out.state.sessionsSinceProbe shouldBe 3
        out.state.consecutiveHighComprehension shouldBe 2
        out.state.lastComprehension shouldBe 0.90
        out.adjustment.reason shouldBe AdjustmentReason.RULE_HOLD

        withClue("una sesión es de sondeo entera o no lo es") {
            shouldThrow<IllegalArgumentException> {
                SessionReport(snapshot, listOf(lectura(400.0), lectura(460.0, probe = true)), 0.8, null)
            }
        }
    }

    "sin medida con la curva ya activa: la estimación se repite y el sondeo pendiente sigue pendiente" {
        val estado = inicial.copy(
            observationCount = 10,
            sustainableWpm = 430,
            sustainableWpmError = 20,
            plateauDetected = true,
            sessionsSinceProbe = 4,
        )

        val out = controller.update(estado, report(null), bucket(emptyList()))
        out.adjustment.reason shouldBe AdjustmentReason.NOT_MEASURED
        out.adjustment.curveActive shouldBe true
        out.adjustment.sustainable shouldBe Estimate(430, 20)
        out.adjustment.probeNext shouldBe true
        withClue("430 × 1,15 = 494,5, al paso de 25") { out.adjustment.probeWpm shouldBe 500 }
        out.state.sessionsSinceProbe shouldBe 4
    }

    "la observación y la comprensión bruta van juntas" {
        shouldThrow<IllegalArgumentException> { SessionReport(snapshot, listOf(lectura(400.0)), null, null) }
        shouldThrow<IllegalArgumentException> { SessionReport(snapshot, emptyList(), 0.8, null) }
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
