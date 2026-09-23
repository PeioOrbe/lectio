package app.lectio.engine.adaptive

import app.lectio.engine.metrics.corrected
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe

/**
 * Los dos mecanismos de exploración por racha (`AdaptiveConfig.exploreOnHighStreak` y
 * `probeOnHighStreak`), fila a fila: quién gana, qué consume la racha, qué los apaga (curva
 * inactiva, objetivo inalcanzable, sondeo) y qué los limita (el tope del 15 %, la fatiga). Que con
 * los dos apagados el motor sea el de siempre lo comprueba `ClosedLoopTest` contra una huella
 * grabada antes de que existieran.
 */
class ExplorationTest : StringSpec({

    val base = AdaptiveConfig(exploreOnHighStreak = false, probeOnHighStreak = false)
    val explorer = AdaptiveController(base.copy(exploreOnHighStreak = true))
    val prober = AdaptiveController(base.copy(probeOnHighStreak = true))
    val both = AdaptiveController(base.copy(exploreOnHighStreak = true, probeOnHighStreak = true))
    val plain = AdaptiveController(base)
    val snapshot = Fixtures.snapshot
    val objetivo = snapshot.comprehensionTarget

    /** El lector de `AdaptiveControllerTest`: A = 0,92, w50 = 500, s = 30 → sostenible ≈ 443 con 0,80 corregido. */
    val lector = CurveParams(0.92, 500.0, 30.0)
    fun lectura(
        wpm: Double,
        probe: Boolean = false,
    ): Observation = Fixtures.observation(wpm, CurveSolver.predict(lector, wpm), probe)
    fun historial(n: Int): List<Observation> = List(n) { lectura(380.0 + 140.0 * it / (n - 1).coerceAtLeast(1)) }

    fun report(
        obs: Observation,
        raw: Double,
        fatigue: FatigueSample? = null,
        snap: app.lectio.core.model.SessionConfigSnapshot = snapshot,
    ) = SessionReport(snap, listOf(obs), raw, fatigue)

    fun bucket(
        obs: List<Observation>,
        fatigue: List<FatigueSample> = emptyList(),
    ) = BucketHistory(obs, emptyList(), fatigue)

    val inicial = AdaptiveState.initial(startTargetWpm = 400, comprehensionTarget = objetivo, config = base)

    /**
     * Veinte lecturas del lector entre 380 y 520, ya en la ventana, y una sesión más a [current]
     * con comprensión bruta [raw] que cierra la racha: dos altas antes y esta, tres.
     */
    fun tercera(
        current: Int,
        raw: Double = 0.92,
    ): Triple<AdaptiveState, Observation, List<Observation>> {
        val previas = historial(20)
        val nueva = Fixtures.observation(current.toDouble(), corrected(raw, 4))
        val estado = inicial.copy(
            currentTargetWpm = current,
            consecutiveHighComprehension = 2,
            lastComprehension = 0.92,
            observationCount = previas.size,
        )
        return Triple(estado, nueva, previas + nueva)
    }

    "gana el suelo: CURVE_EXPLORE, el objetivo sube el 5 % de §6.3 y la racha se consume" {
        // La curva sigue diciendo ≈ 443 —no ha visto leer más deprisa— y el lector lleva tres
        // sesiones ≥ 90 % a 440: el suelo, 440 × 1,05 = 462, gana.
        val (estado, nueva, obs) = tercera(current = 440)

        val out = explorer.update(estado, report(nueva, raw = 0.92), bucket(obs))
        val sostenible = out.adjustment.sustainable.shouldNotBeNull().wpm
        withClue("la curva propone $sostenible, por debajo del suelo 462") { sostenible shouldBeLessThanOrEqual 461 }
        out.adjustment.reason shouldBe AdjustmentReason.CURVE_EXPLORE
        out.adjustment.targetAfter shouldBe 462
        out.adjustment.curveActive shouldBe true
        out.state.consecutiveHighComprehension shouldBe 0
        withClue("sin sondeo por racha, el sondeo sigue siendo cosa de la meseta") {
            out.adjustment.probeNext shouldBe false
            out.adjustment.probeWpm.shouldBeNull()
        }
        withClue("con el mecanismo apagado, la misma entrada sigue a la curva y no consume la racha") {
            val quieto = plain.update(estado, report(nueva, raw = 0.92), bucket(obs))
            quieto.adjustment.reason shouldBe AdjustmentReason.CURVE
            quieto.adjustment.targetAfter shouldBe sostenible
            quieto.state.consecutiveHighComprehension shouldBe 3
        }
    }

    "gana la curva: CURVE con el objetivo de la curva, y la racha se consume igual" {
        // Desde 400 el suelo es 420 y la curva propone ≈ 443, dentro del ±15 %: manda la curva. La
        // racha se consume también, porque el disparador es «la racha llegó a tres» y dispara una
        // vez por racha; si no, la cuarta sesión alta volvería a poner un suelo encima de la curva.
        val (estado, nueva, obs) = tercera(current = 400)

        val out = explorer.update(estado, report(nueva, raw = 0.92), bucket(obs))
        val sostenible = out.adjustment.sustainable.shouldNotBeNull().wpm
        withClue("la curva propone $sostenible, por encima del suelo 420") { sostenible shouldBeGreaterThan 420 }
        out.adjustment.reason shouldBe AdjustmentReason.CURVE
        out.adjustment.targetAfter shouldBe sostenible
        out.state.consecutiveHighComprehension shouldBe 0
        withClue("apagado, el objetivo es el mismo y la racha sigue en tres") {
            val quieto = plain.update(estado, report(nueva, raw = 0.92), bucket(obs))
            quieto.adjustment.targetAfter shouldBe sostenible
            quieto.state.consecutiveHighComprehension shouldBe 3
        }
    }

    "el disparador compara la comprensión bruta con el umbral, no la corregida" {
        // 0,90 bruto son 0,867 corregidos con cuatro opciones: con la bruta la racha llega a tres
        // y explora; con la corregida no llegaría al umbral de subida (0,90) y no pasaría nada.
        val (estado, nueva, obs) = tercera(current = 440, raw = 0.90)
        withClue("la sesión trae 0,90 bruto y ${nueva.comprehensionCorrected} corregido") {
            (nueva.comprehensionCorrected < snapshot.comprehensionIncreaseThreshold) shouldBe true
        }

        val out = explorer.update(estado, report(nueva, raw = 0.90), bucket(obs))
        out.adjustment.reason shouldBe AdjustmentReason.CURVE_EXPLORE
        out.adjustment.targetAfter shouldBe 462
        out.state.consecutiveHighComprehension shouldBe 0
    }

    "con dos sesiones altas todavía no: la tercera es la que dispara" {
        val (estado, nueva, obs) = tercera(current = 440)
        val dos = estado.copy(consecutiveHighComprehension = 1)

        val out = both.update(dos, report(nueva, raw = 0.92), bucket(obs))
        out.adjustment.reason shouldBe AdjustmentReason.CURVE
        out.adjustment.probeNext shouldBe false
        out.state.consecutiveHighComprehension shouldBe 2
    }

    "una sesión entre umbrales corta la racha y no explora" {
        val (estado, nueva, obs) = tercera(current = 440, raw = 0.85)

        val out = both.update(estado, report(nueva, raw = 0.85), bucket(obs))
        out.adjustment.reason shouldBe AdjustmentReason.CURVE
        out.adjustment.probeNext shouldBe false
        out.state.consecutiveHighComprehension shouldBe 0
    }

    "el suelo respeta el tope del 15 %: un increasePercent del 20 % se recorta y el motivo sigue siendo CURVE_EXPLORE" {
        // 390 × 1,20 = 468, por encima de la curva (≈ 443) y del tope, que deja ⌊390 × 1,15⌋ = ⌊448,5⌋
        // = 448. Que el tope no pierda un WPM cuando el producto es entero (400 → 460) lo fija
        // `AdaptiveControllerTest`. Como una subida por regla que pase del tope, conserva su motivo:
        // CURVE_CAPPED es de la curva.
        val (estado, nueva, obs) = tercera(current = 390)
        val veinte = snapshot.copy(increasePercent = 0.20)

        val out = explorer.update(estado, report(nueva, raw = 0.92, snap = veinte), bucket(obs))
        out.adjustment.reason shouldBe AdjustmentReason.CURVE_EXPLORE
        out.adjustment.targetAfter shouldBe 448
    }

    "con freno de fatiga manda la fatiga: FATIGUE_BRAKE al 90 % de la actual, y la racha se consume igual" {
        val (estado, nueva, obs) = tercera(current = 440)
        val alta = List(3) { Fixtures.fatigue(8) }

        val out = both.update(estado, report(nueva, raw = 0.92, fatigue = alta.last()), bucket(obs, alta))
        out.adjustment.reason shouldBe AdjustmentReason.FATIGUE_BRAKE
        withClue("el 90 % de 440") { out.adjustment.targetAfter shouldBe 396 }
        out.state.consecutiveHighComprehension shouldBe 0
        withClue("el sondeo por racha se programa igual: leer más deprisa una sesión no es subir el objetivo") {
            out.adjustment.probeNext shouldBe true
        }
    }

    "ni el suelo ni el sondeo pasan del maxWpm del snapshot" {
        // El suelo pide 462 y el sondeo, el 115 % de la sostenible al paso de 25 (≈ 431 → 496 →
        // 500); con el lector topado en 450 los dos se quedan ahí.
        val (estado, nueva, obs) = tercera(current = 440)
        val topado = snapshot.copy(maxWpm = 450)

        val out = both.update(estado, report(nueva, raw = 0.92, snap = topado), bucket(obs))
        out.adjustment.reason shouldBe AdjustmentReason.CURVE_EXPLORE
        out.adjustment.targetAfter shouldBe 450
        out.adjustment.probeWpm shouldBe 450
        withClue("sin tope, el sondeo es el 115 % de la sostenible al paso de 25: 500") {
            val libre = both.update(estado, report(nueva, raw = 0.92), bucket(obs))
            libre.adjustment.probeWpm shouldBe 500
        }
    }

    "con objetivo inalcanzable no explora ni sondea: mandan las reglas de §6.3 y el motivo lo dice" {
        // El bucket de techo bajo de `AdaptiveControllerTest`: la asíntota ajustada queda por debajo
        // del 0,80 corregido. Con la racha en tres, la regla sube el 5 % —y consume la racha— bajo
        // el motivo TARGET_UNREACHABLE; ni CURVE_EXPLORE ni sondeo, porque no hay sostenible a la
        // que subir ni al 115 % de la que leer.
        val techoBajo =
            base.copy(prior = CurveParams(0.7, 500.0, 30.0), exploreOnHighStreak = true, probeOnHighStreak = true)
        val controlador = AdaptiveController(techoBajo)
        val partida = AdaptiveState.initial(startTargetWpm = 400, comprehensionTarget = objetivo, config = techoBajo)
        val bajo = CurveParams(0.5, 500.0, 30.0)
        val obs = List(40) { i -> 150.0 + 10.0 * i }.map { Fixtures.observation(it, CurveSolver.predict(bajo, it)) }
        val conRacha = partida.copy(consecutiveHighComprehension = 2, lastComprehension = 0.92, observationCount = 39)

        val out = controlador.update(conRacha, report(obs.last(), raw = 0.92), bucket(obs))
        out.state.sustainableWpm shouldBe 0
        out.adjustment.reason shouldBe AdjustmentReason.TARGET_UNREACHABLE
        out.adjustment.targetAfter shouldBe 420
        out.state.consecutiveHighComprehension shouldBe 0
        out.adjustment.probeNext shouldBe false
        out.adjustment.probeWpm.shouldBeNull()
    }

    "sin curva activa no dispara ninguno: gobiernan las reglas, RULE_INCREASE y sin sondeo" {
        val previas = historial(3)
        val nueva = Fixtures.observation(400.0, corrected(0.92, 4))
        val estado = inicial.copy(consecutiveHighComprehension = 2, lastComprehension = 0.92, observationCount = 3)

        val out = both.update(estado, report(nueva, raw = 0.92), bucket(previas + nueva))
        out.adjustment.curveActive shouldBe false
        out.adjustment.reason shouldBe AdjustmentReason.RULE_INCREASE
        out.adjustment.targetAfter shouldBe 420
        out.adjustment.probeNext shouldBe false
        out.state.consecutiveHighComprehension shouldBe 0
    }

    "sondeo por racha: la sesión siguiente es de sondeo al 115 % de la sostenible, al paso, y la racha se consume" {
        // Desde 400, para que el WPM del sondeo diga de dónde sale: el 115 % de la sostenible
        // (≈ 428 → 492) al paso de 25 es 500, y el del objetivo (400 → 460) sería 450. Desde 440
        // los dos daban 500 (440 → 506) y un sondeo calculado sobre el objetivo pasaba igual.
        val (estado, nueva, obs) = tercera(current = 400)

        val out = prober.update(estado, report(nueva, raw = 0.92), bucket(obs))
        val sostenible = out.adjustment.sustainable.shouldNotBeNull().wpm
        withClue("sin exploración, el objetivo sigue a la curva") {
            out.adjustment.reason shouldBe AdjustmentReason.CURVE
            out.adjustment.targetAfter shouldBe sostenible
        }
        out.adjustment.probeNext shouldBe true
        withClue("el 115 % de la sostenible $sostenible al paso de 25, no el del objetivo 400") {
            out.adjustment.probeWpm shouldBe 500
        }
        out.state.consecutiveHighComprehension shouldBe 0
        withClue("sin meseta: el sondeo es de la racha, no del contador") {
            out.state.plateauDetected shouldBe false
            out.state.probeDue(base) shouldBe false
        }
        withClue("el contador no se toca al programarlo: va a cero cuando el sondeo entra, como con el de meseta") {
            out.state.sessionsSinceProbe shouldBe estado.sessionsSinceProbe + 1
        }
    }

    "sin sondeos en el bucket (probesAllowed), la racha no programa ninguno ni se gasta en él" {
        // La página libre no admite sondeos: el de racha no existe, y la racha sigue siendo la
        // de §6.3 para lo que venga después.
        val sinSondeos = AdaptiveController(base.copy(probeOnHighStreak = true, probesAllowed = false))
        val (estado, nueva, obs) = tercera(current = 400)

        val out = sinSondeos.update(estado, report(nueva, raw = 0.92), bucket(obs))
        out.adjustment.reason shouldBe AdjustmentReason.CURVE
        out.adjustment.probeNext shouldBe false
        out.adjustment.probeWpm.shouldBeNull()
        out.state.consecutiveHighComprehension shouldBe 3
        withClue("con la exploración encendida, esa sí gasta la racha") {
            val explora = AdaptiveController(base.copy(exploreOnHighStreak = true, probesAllowed = false))
            val (e, n, o) = tercera(current = 440)
            val explorado = explora.update(e, report(n, raw = 0.92), bucket(o))
            explorado.adjustment.reason shouldBe AdjustmentReason.CURVE_EXPLORE
            explorado.adjustment.probeNext shouldBe false
            explorado.state.consecutiveHighComprehension shouldBe 0
        }
    }

    "el sondeo de la racha entra como uno cualquiera: contador a cero, PROBE_RESULT, y no dispara dos veces seguidas" {
        val (estado, nueva, obs) = tercera(current = 440)
        val programado = prober.update(estado, report(nueva, raw = 0.92), bucket(obs))
        val sondeo = lectura(programado.adjustment.probeWpm!!.toDouble(), probe = true)
        val historialConSondeo = obs + sondeo

        val leido = prober.update(
            programado.state,
            SessionReport(snapshot, listOf(sondeo), 0.5, null),
            bucket(historialConSondeo),
        )
        leido.adjustment.reason shouldBe AdjustmentReason.PROBE_RESULT
        leido.state.sessionsSinceProbe shouldBe 0
        withClue("el sondeo no toca la racha, que quedó consumida") {
            leido.state.consecutiveHighComprehension shouldBe 0
        }
        leido.adjustment.probeNext shouldBe false

        withClue("la sesión alta siguiente empieza la racha en uno: hacen falta tres más") {
            val alta = Fixtures.observation(leido.state.currentTargetWpm.toDouble(), corrected(0.92, 4))
            val siguiente = prober.update(leido.state, report(alta, raw = 0.92), bucket(historialConSondeo + alta))
            siguiente.state.consecutiveHighComprehension shouldBe 1
            siguiente.adjustment.probeNext shouldBe false
        }
    }

    "los dos juntos: gana el suelo, CURVE_EXPLORE, y además queda programado el sondeo" {
        val (estado, nueva, obs) = tercera(current = 440)

        val out = both.update(estado, report(nueva, raw = 0.92), bucket(obs))
        out.adjustment.reason shouldBe AdjustmentReason.CURVE_EXPLORE
        out.adjustment.targetAfter shouldBe 462
        out.adjustment.probeNext shouldBe true
        out.adjustment.probeWpm.shouldNotBeNull()
        out.state.consecutiveHighComprehension shouldBe 0
    }

    "una sesión de sondeo no dispara nada, aunque la racha guardada estuviera en tres" {
        // Una racha en tres solo queda guardada con los mecanismos apagados; al encenderlos, el
        // primer sondeo no la lee: el sondeo no toca las rachas (§6.5).
        val previas = historial(20)
        val sondeo = lectura(560.0, probe = true)
        val estado = inicial.copy(
            currentTargetWpm = 440,
            consecutiveHighComprehension = 3,
            lastComprehension = 0.92,
            observationCount = 20,
        )

        val out = both.update(estado, SessionReport(snapshot, listOf(sondeo), 0.4, null), bucket(previas + sondeo))
        out.adjustment.reason shouldBe AdjustmentReason.PROBE_RESULT
        out.adjustment.probeNext shouldBe false
        out.state.consecutiveHighComprehension shouldBe 3
    }
})
