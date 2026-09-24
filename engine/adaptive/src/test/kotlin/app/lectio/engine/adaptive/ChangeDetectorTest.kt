package app.lectio.engine.adaptive

import app.lectio.engine.metrics.corrected
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * El detector de cambio en el ajuste (`AdaptiveConfig.changeDetection`, [ChangeDetector]), fila a
 * fila y sin ruido: lo que el detector ve cuando los datos son la curva misma, para que cada fila
 * tenga su valor esperado calculado a mano. Lo que hace con ruido, en lazo cerrado y sobre los
 * criterios de docs/04 §6.5, lo mide la rejilla de `:tools:simulator`.
 *
 * El lector es el estrecho del simulador (A = 0,92, w50 = 450, s = 30), que lee como el lazo: a su
 * sostenible, 393 WPM con el objetivo en 0,80 corregido, y una sesión de cada cinco de sondeo al
 * 115 %, 452. El escalón desplaza w50 el 15 % de la sostenible, 59 WPM, como el de (c).
 */
class ChangeDetectorTest : StringSpec({

    val config = AdaptiveConfig()
    val options = 4
    val items = 6.0
    val antes = CurveParams(0.92, 450.0, 30.0)
    val sostenible = antes.w50 + antes.slope * ln(antes.asymptote / corrected(0.85, options) - 1.0)
    val lectura = sostenible.roundToInt().toDouble()
    val sondeo = (sostenible * 1.15).roundToInt().toDouble()
    val subida = antes.copy(w50 = antes.w50 + 0.15 * sostenible)
    val bajada = antes.copy(w50 = antes.w50 - 0.15 * sostenible)

    /** La sesión [i] (desde 1) del lazo sin ruido: a la sostenible, y una de cada cinco al 115 %. */
    fun sesion(
        curva: CurveParams,
        i: Int,
    ): Observation {
        val wpm = if (i % 5 == 0) sondeo else lectura
        return Observation(wpm, CurveSolver.predict(curva, wpm), items, probe = i % 5 == 0)
    }

    /** 35 sesiones con la curva de antes y [despues] con [nueva], contadas desde el escalón. */
    fun ventana(
        nueva: CurveParams,
        despues: Int,
    ): List<Observation> = List(35) { sesion(antes, it + 1) } + List(despues) { sesion(nueva, it + 1) }

    fun detector(
        h: Double,
        m: Int = ChangeDetection.DEFAULT_MIN_OBSERVATIONS,
        prior: ChangePrior = ChangePrior.PRE_CHANGE_FIT,
        weight: Double? = null,
    ) = config.copy(changeDetection = ChangeDetection(h, minObservations = m, prior = prior, priorWeight = weight))

    /** La primera sesión tras el escalón que cierra con un cambio, y en qué dirección; `null` si en 20 no llega. */
    fun primeraAlarma(
        nueva: CurveParams,
        con: AdaptiveConfig,
    ): Pair<Int, ChangeDirection>? = (1..20).firstNotNullOfOrNull { j ->
        ChangeDetector.detect(ventana(nueva, j), antes, options, con)?.let { j to it.direction }
    }

    "el residuo estandarizado: dos filas calculadas a mano, una por encima del suelo de ruido y otra en él" {
        // En w50: C = 0,46, q = 0,25 + 0,75 · 0,46 = 0,595, varianza por ítem en corregida
        // 0,595 · 0,405 / 0,5625 = 0,4284, σ = √(0,4284 / 6) = 0,2672, z = (0,80 − 0,46) / σ = 1,2724.
        val enW50 = Observation(450.0, 0.80, items)
        ChangeDetector.standardizedResidual(enW50, antes, options, config.unitNoiseVariance) shouldBe
            (1.2724 plusOrMinus 1e-4)
        // A 300, en la meseta: C = 0,9138, q = 0,9354 y la varianza por ítem 0,1075 queda bajo el
        // suelo de 0,15, así que σ = √(0,15 / 6) = 0,1581; un 5/6 (0,7778 corregido) da −0,8605.
        val enMeseta = Observation(300.0, corrected(5.0 / 6.0, options), items)
        ChangeDetector.standardizedResidual(enMeseta, antes, options, config.unitNoiseVariance) shouldBe
            (-0.8605 plusOrMinus 1e-4)
    }

    "sin cambio no dispara: cuarenta sesiones de la misma curva, con cualquier umbral de la rejilla" {
        val quieta = List(40) { sesion(antes, it + 1) }
        listOf(3.0, 5.0, 8.0).forEach { h ->
            withClue("h = $h") { ChangeDetector.detect(quieta, antes, options, detector(h)).shouldBeNull() }
        }
    }

    "sin cambio no dispara, con cualquier lector: datos de su propia curva leídos cerca de su sostenible" {
        // Sin ruido, lo único que aparta los datos de la curva ajustada es el prior, que en una
        // ventana de 8 a 40 observaciones apenas pesa: ningún residuo llega a κ = 0,25.
        checkAll(
            PropTestConfig(iterations = 60),
            Arb.int(85..95).map { it / 100.0 },
            Arb.int(300..600).map { it.toDouble() },
            Arb.int(25..90).map { it.toDouble() },
            Arb.int(8..40),
        ) { a, w50, s, n ->
            val curva = CurveParams(a, w50, s)
            val sost = w50 + s * ln(a / corrected(0.85, options) - 1.0)
            val obs = List(n) { i ->
                val wpm = (if (i % 5 == 4) sost * 1.15 else sost * (0.95 + 0.01 * (i % 7))).coerceAtLeast(60.0)
                Observation(wpm, CurveSolver.predict(curva, wpm), items)
            }
            withClue("lector $curva, $n observaciones") {
                ChangeDetector.detect(obs, curva, options, detector(3.0)).shouldBeNull()
            }
        }
    }

    "un escalón del +15 % de la sostenible se detecta hacia arriba en la sesión 15 con h = 3; con h = 5 u 8, no" {
        // La cuenta contra la curva de antes, sin ruido: a 393 la comprensión pasa de 0,80 a 0,901, un
        // residuo de 0,52 σ por sesión, y el sondeo a 452 de 0,445 a 0,80, 1,33 σ. Con κ = 0,25 el
        // CUSUM suma 0,27 por sesión y 1,08 por sondeo, y pasaría de 3 en la novena (3,23), de 5 en la
        // decimotercera y de 8 en la vigésima. Es la cota: los residuos se miden contra la curva
        // ajustada **con** las sesiones nuevas dentro, que se mueve hacia ellas y los achica, así que
        // con h = 3 la alarma llega en la 15 y con h = 5 u 8 el ajuste absorbe el escalón antes de que
        // el CUSUM llegue: sin ruido, no se detecta en las veinte sesiones que mira la fila (ni en
        // cuarenta, medido el 21-09-2026). Lejos, en los dos casos, de las 5 sesiones de retraso del
        // criterio (c) de docs/04 §6.5; la rejilla de `:tools:simulator` lo mide con ruido.
        val (sesion, direccion) = primeraAlarma(subida, detector(3.0)).shouldNotBeNull()
        direccion shouldBe ChangeDirection.UP
        sesion shouldBe 15
        primeraAlarma(subida, detector(5.0)).shouldBeNull()
        primeraAlarma(subida, detector(8.0)).shouldBeNull()
    }

    "un escalón del −15 % se detecta hacia abajo en la sesión 3, 5 y 9 con h = 3, 5 y 8" {
        // A 393 la comprensión cae de 0,80 a 0,445: −1,83 σ por sesión, 1,58 por encima de κ, y la
        // cuenta contra la curva de antes pasa de 3 en la segunda sesión, de 5 en la cuarta y de 8 en
        // la sexta. Con el ajuste que ya incluye las nuevas, una sesión más tarde con h = 3 y h = 5 y
        // tres con h = 8. Bajar es fácil de ver: la lectura cae en la parte empinada de la curva nueva,
        // justo lo contrario que al subir.
        listOf(3.0 to 3, 5.0 to 5, 8.0 to 9).forEach { (h, esperada) ->
            withClue("h = $h") {
                primeraAlarma(bajada, detector(h)) shouldBe (esperada to ChangeDirection.DOWN)
            }
        }
    }

    "el punto de cambio cae en el escalón, y el cambio dice cuántas observaciones hay detrás" {
        val obs = ventana(bajada, 6)
        val cambio = ChangeDetector.detect(obs, antes, options, detector(3.0)).shouldNotBeNull()

        // La ventana son las 40 últimas de 41: la primera de después del escalón es la 35 de la ventana.
        val ventana = obs.takeLast(config.window)
        cambio.since shouldBe ventana.size - 6
        cambio.observationsAfter shouldBe 6
        (cambio.statistic > 3.0) shouldBe true
    }

    "tras el cambio, la estimación se acerca a la verdad nueva y la curva sigue gobernando" {
        // Cuatro sesiones después de la alarma: el ajuste de siempre sigue con casi todo el peso en
        // las 35 de antes; el reajuste solo cree las posteriores, desde el ajuste de antes.
        val obs = ventana(subida, 15)
        val objetivo = corrected(0.85, options)
        val verdad = subida.w50 + subida.slope * ln(subida.asymptote / objetivo - 1.0)
        val deSiempre = PsychometricFit.fit(obs, antes, config)
        val reajuste = ChangeDetector.refit(obs, antes, options, detector(3.0))

        reajuste.change.shouldNotBeNull().direction shouldBe ChangeDirection.UP
        val conReajuste = reajuste.fit.sustainableWpm(objetivo)
        val sinReajuste = deSiempre.sustainableWpm(objetivo)
        val error = abs(conReajuste - verdad)
        withClue("verdad $verdad, de siempre $sinReajuste, reajuste $conReajuste") {
            error shouldBeLessThan abs(sinReajuste - verdad)
            error shouldBeLessThan 0.08 * verdad
        }
        withClue("el recuento es el de la ventana, no el del segmento: §87b cuenta observaciones") {
            reajuste.fit.observationCount shouldBe config.window
            reajuste.fit.fitConfidence shouldBe deSiempre.fitConfidence
        }
    }

    "el controlador usa el reajuste: con el detector, la sostenible del ajuste es la del reajuste" {
        val obs = ventana(subida, 15)
        val snapshot = Fixtures.snapshot
        val estado = AdaptiveState.fromBaseline(lectura.toInt(), snapshot.comprehensionTarget, config)
            .copy(observationCount = obs.size - 1)
        val ultima = obs.last()
        val sesion = SessionReport(snapshot, listOf(ultima), 1.0, null)
        val historial = BucketHistory(obs, emptyList(), emptyList())
        val con = detector(3.0)

        val out = AdaptiveController(con).update(estado, sesion, historial)
        val esperado = ChangeDetector.refit(obs, estado.prior, snapshot.optionCount, con).fit
        val objetivo = corrected(snapshot.comprehensionTarget, snapshot.optionCount)
        out.state.sustainableWpm shouldBe esperado.sustainableWpm(objetivo).roundToInt()
        out.state.w50 shouldBe esperado.w50
        out.adjustment.curveActive shouldBe true
        withClue("sin detector, el mismo historial da otra sostenible: la del ajuste de siempre") {
            AdaptiveController(config).update(estado, sesion, historial).state.sustainableWpm shouldNotBe
                out.state.sustainableWpm
        }
    }

    "con m igual a la ventana y el prior del bucket o el de antes del cambio, el reajuste es el ajuste de siempre" {
        // Con m = 40 el segmento es la ventana entera; el ajuste de antes del cambio sobre cero
        // observaciones es el prior; y el mismo prior sobre las mismas observaciones da la misma curva.
        val obs = ventana(subida, 15)
        val deSiempre = PsychometricFit.fit(obs, antes, config)
        ChangePrior.entries.forEach { prior ->
            val reajuste = ChangeDetector.refit(obs, antes, options, detector(3.0, m = config.window, prior = prior))
            withClue(prior) {
                reajuste.change.shouldNotBeNull()
                reajuste.fit.params shouldBe deSiempre.params
            }
        }
    }

    "el prior del reajuste importa: el del bucket y el de antes del cambio dan curvas distintas" {
        val obs = ventana(subida, 15)
        val bucket = CurveParams(0.92, 400.0, 90.0)
        val previo = ChangeDetector.refit(obs, bucket, options, detector(3.0, prior = ChangePrior.PRE_CHANGE_FIT))
        val delBucket = ChangeDetector.refit(obs, bucket, options, detector(3.0, prior = ChangePrior.BUCKET_PRIOR))

        previo.change.shouldNotBeNull()
        delBucket.change.shouldNotBeNull()
        previo.fit.params shouldNotBe delBucket.fit.params
    }

    "un prior más pesado en el reajuste frena el salto: la sostenible cae entre la de siempre y la del ligero" {
        val obs = ventana(subida, 15)
        val objetivo = corrected(0.85, options)
        val deSiempre = PsychometricFit.fit(obs, antes, config).sustainableWpm(objetivo)
        val ligero = ChangeDetector.refit(obs, antes, options, detector(3.0)).fit.sustainableWpm(objetivo)
        val pesado = ChangeDetector.refit(obs, antes, options, detector(3.0, weight = 30.0)).fit
            .sustainableWpm(objetivo)

        withClue("de siempre $deSiempre, peso 30 $pesado, peso de la configuración $ligero") {
            (pesado > deSiempre) shouldBe true
            (pesado < ligero) shouldBe true
        }
    }

    "con menos observaciones de las que activan la curva no hay detector, aunque el cambio sea enorme" {
        val corta = List(4) { sesion(antes, it + 1) } + List(3) { sesion(bajada, it + 1) }
        (corta.size < config.minObservationsForCurve) shouldBe true

        ChangeDetector.detect(corta, antes, options, detector(0.5)).shouldBeNull()
        ChangeDetector.refit(corta, antes, options, detector(0.5)).change.shouldBeNull()
    }

    "con el detector a null, nada cambia: ni detecta ni reajusta" {
        // Que el controlador entero sea bit a bit el de antes lo vigila la huella de ClosedLoopTest.
        val obs = ventana(bajada, 6)
        config.changeDetection.shouldBeNull()

        ChangeDetector.detect(obs, antes, options, config).shouldBeNull()
        val reajuste = ChangeDetector.refit(obs, antes, options, config)
        reajuste.change.shouldBeNull()
        reajuste.fit.params shouldBe PsychometricFit.fit(obs, antes, config).params
    }
})
