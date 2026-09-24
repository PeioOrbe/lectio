package app.lectio.engine.adaptive

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import kotlin.random.Random

/** La detección de meseta de docs/04 §6.5: regresión sobre ocho puntos y la t de Student. */
class PlateauDetectorTest : StringSpec({

    val config = AdaptiveConfig()

    "una pendiente clara no es una meseta" {
        val subiendo = listOf(400, 410, 418, 431, 440, 452, 458, 470)

        val r = PlateauDetector.detect(subiendo, config)
        r.detected shouldBe false
        r.plateauWpm.shouldBeNull()
        r.slopePerSession!! shouldBeGreaterThan 8.0
    }

    "una serie plana con ruido es una meseta, y plateauWpm es su media" {
        val plana = listOf(430, 436, 428, 433, 431, 437, 429, 432)

        val r = PlateauDetector.detect(plana, config)
        r.detected shouldBe true
        r.plateauWpm shouldBe 432
    }

    "una serie exactamente plana es una meseta aunque no tenga dispersión" {
        val r = PlateauDetector.detect(List(8) { 420 }, config)

        r.detected shouldBe true
        r.slopePerSession shouldBe (0.0 plusOrMinus 1e-12)
        r.plateauWpm shouldBe 420
    }

    "una serie exactamente lineal con pendiente no lo es, aunque tampoco tenga dispersión" {
        PlateauDetector.detect(List(8) { 400 + 5 * it }, config).detected shouldBe false
    }

    "una serie suave con deriva despreciable es una meseta: la t de Student sola diría que no" {
        // La serie real sale de reajustes sobre ventanas que se solapan casi enteras: sus puntos
        // son casi iguales, no independientes. Aquí la pendiente es 0,52 WPM por sesión (un 0,1 %)
        // con t ≈ 12 sobre 2,447, y ganar 3,7 WPM en ocho sesiones no es una tendencia.
        val suave = listOf(430, 431, 431, 432, 432, 433, 433, 434)

        val r = PlateauDetector.detect(suave, config)
        r.detected shouldBe true
        r.plateauWpm shouldBe 432
        r.slopePerSession!! shouldBe (0.524 plusOrMinus 0.001)

        PlateauDetector.detect(listOf(440, 440, 441, 441, 441, 442, 442, 442), config).detected shouldBe true
    }

    "la tolerancia práctica es del 3 % del nivel en toda la ventana: +3 WPM por sesión ya es tendencia" {
        // 21 WPM en ocho sesiones sobre un nivel de 410 son un 5 %.
        PlateauDetector.detect(List(8) { 400 + 3 * it }, config).detected shouldBe false
        withClue("y con tolerancia cero solo queda el criterio estadístico") {
            val soloEstadistico = config.copy(plateauSlopeTolerance = 0.0)
            val suave = listOf(430, 431, 431, 432, 432, 433, 433, 434)
            PlateauDetector.detect(suave, soloEstadistico).detected shouldBe false
        }
    }

    "con menos de ocho puntos no se decide" {
        PlateauDetector.detect(List(7) { 420 }, config) shouldBe PlateauResult.NONE
        PlateauDetector.detect(emptyList(), config) shouldBe PlateauResult.NONE
    }

    "solo miran las últimas ocho: una subida antigua seguida de ocho planas es meseta" {
        val serie = listOf(300, 340, 380) + listOf(430, 436, 428, 433, 431, 437, 429, 432)

        PlateauDetector.detect(serie, config).detected shouldBe true
    }

    "la t crítica bilateral al 95 %: 2,447 con 6 g.l., y la asintótica por encima de la tabla" {
        PlateauDetector.criticalT(6) shouldBe 2.447
        PlateauDetector.criticalT(3) shouldBe 3.182
        PlateauDetector.criticalT(30) shouldBe 2.042
        PlateauDetector.criticalT(31) shouldBe 1.960
        PlateauDetector.criticalT(1) shouldBe 12.706
    }

    "una tendencia de +5 WPM por sesión con ruido pequeño se detecta siempre como tendencia" {
        checkAll(Arb.int(1..50)) { seed ->
            val random = Random(seed)
            val conTendencia = List(8) { 400 + 5 * it + random.nextInt(-2, 3) }
            withClue("con tendencia $conTendencia") {
                PlateauDetector.detect(conTendencia, config).detected shouldBe
                    false
            }
        }
    }

    "una serie plana con ruido se detecta como meseta el 95 % de las veces, que es lo que promete el test" {
        // Un contraste al 5 % rechaza una meseta verdadera una vez de cada veinte: eso no es un
        // fallo del detector, es su definición. Con semillas fijas, el recuento es determinista.
        val detectadas = (1..100).count { seed ->
            val random = Random(seed)
            PlateauDetector.detect(List(8) { 420 + random.nextInt(-2, 3) }, config).detected
        }

        withClue("detectadas $detectadas de 100") { (detectadas >= 88) shouldBe true }
    }
})
