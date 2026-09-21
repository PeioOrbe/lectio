package app.lectio.tools.simulator

import app.lectio.engine.adaptive.CurveParams
import app.lectio.engine.metrics.corrected
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random

/** El lector sintético acierta en promedio lo que dice su curva, y es determinista con su semilla. */
class SyntheticReaderTest : StringSpec({

    val target = corrected(0.85, 4)

    "la curva verdadera es la logística de docs/04 §6.2 y su sostenible, la fórmula del documento" {
        val curve = ReaderProfiles.NARROW.curve
        TrueCurve.comprehension(curve, curve.w50) shouldBe (curve.asymptote / 2 plusOrMinus 1e-12)
        // 450 + 30 · ln(0,92 / 0,80 − 1) = 450 − 56,9
        TrueCurve.sustainableWpm(curve, target) shouldBe (393.1 plusOrMinus 0.1)
        TrueCurve.comprehension(curve, TrueCurve.sustainableWpm(curve, target)) shouldBe (target plusOrMinus 1e-9)
    }

    "acierta en promedio lo que dice su curva: la media de muchas sesiones está en la probabilidad bruta" {
        checkAll(PropTestConfig(iterations = 12), Arb.int(150..600), Arb.int(1..1000)) { wpm, seed ->
            val reader = SyntheticReader(ReaderProfiles.WIDE, Random(seed))
            val sessions = 400
            val meanRaw = List(sessions) { reader.read(wpm, probe = false).comprehensionRaw }.average()
            val p = reader.hitProbability(wpm.toDouble())
            // Error típico de la media de 400 × 6 respuestas binomiales; cuatro veces, un margen que no
            // falla por azar.
            val tolerance = 4 * sqrt(p * (1 - p) / (sessions * SyntheticReader.ITEMS))
            withClue("a $wpm WPM, p = $p, media $meanRaw, tolerancia $tolerance") {
                abs(meanRaw - p) shouldBeLessThan tolerance
            }
        }
    }

    "la probabilidad bruta lleva el azar: con la curva a 0 aún se acierta uno de cada cuatro" {
        val reader = SyntheticReader(ReaderProfile("plano", "curva a cero", CurveParams(0.3, 100.0, 5.0)), Random(1))
        reader.hitProbability(2000.0) shouldBe (0.25 plusOrMinus 1e-6)
    }

    "la observación lleva la comprensión corregida con la misma función que la medida y el peso de los ítems" {
        val reader = SyntheticReader(ReaderProfiles.NARROW, Random(7))
        val reading = reader.read(300, probe = true)

        reading.comprehensionRaw shouldBe (reading.hits.toDouble() / SyntheticReader.ITEMS plusOrMinus 1e-12)
        reading.observation.comprehensionCorrected shouldBe corrected(reading.comprehensionRaw, SyntheticReader.OPTIONS)
        reading.observation.weight shouldBe SyntheticReader.ITEMS.toDouble()
        reading.observation.wpm shouldBe 300.0
        reading.observation.probe shouldBe true
    }

    "misma semilla, mismas respuestas; otra semilla, otras" {
        fun hits(seed: Int): List<Int> {
            val reader = SyntheticReader(ReaderProfiles.NARROW, Random(seed))
            return List(30) { reader.read(380, probe = false).hits }
        }

        hits(3) shouldBe hits(3)
        (hits(3) == hits(4)) shouldBe false
    }

    "la deriva mueve la curva del lector y con ella su sostenible" {
        val reader = SyntheticReader(ReaderProfiles.NARROW, Random(1))
        val before = reader.trueSustainable(target)
        reader.driftTo(Drift.Step(atSession = 1).curveAt(1, reader.profile.curve))

        reader.curve.w50 shouldBe (450.0 * 1.15 plusOrMinus 1e-9)
        reader.trueSustainable(target) shouldBe (before + 450.0 * 0.15 plusOrMinus 1e-9)
    }

    "la rampa sube a partes iguales y se queda arriba; el escalón cae de golpe" {
        val base = ReaderProfiles.NARROW.curve
        val ramp = Drift.Gradual(fromSession = 10, sessions = 4)

        ramp.curveAt(9, base).w50 shouldBe base.w50
        ramp.curveAt(10, base).w50 shouldBe (base.w50 * (1 + 0.15 / 4) plusOrMinus 1e-9)
        ramp.curveAt(13, base).w50 shouldBe (base.w50 * 1.15 plusOrMinus 1e-9)
        ramp.curveAt(50, base).w50 shouldBe (base.w50 * 1.15 plusOrMinus 1e-9)
        ramp.endSession shouldBe 13

        val step = Drift.Step(atSession = 10)
        step.curveAt(9, base) shouldBe base
        step.curveAt(10, base).w50 shouldBe (base.w50 * 1.15 plusOrMinus 1e-9)
        Drift.None.curveAt(100, base) shouldBe base
    }

    "la cota de información: 27 WPM para la transición ancha con 240 ítems, 9 para la estrecha" {
        // Cramér-Rao sobre una binomial en el cruce: √(p(1−p)/n) / pendiente bruta.
        val items = 40 * SyntheticReader.ITEMS
        TrueCurve.crossingStandardError(ReaderProfiles.WIDE.curve, target, items, 4) shouldBe (26.6 plusOrMinus 0.5)
        TrueCurve.crossingStandardError(ReaderProfiles.NARROW.curve, target, items, 4) shouldBe (8.9 plusOrMinus 0.3)
        TrueCurve.crossingStandardError(ReaderProfiles.LOW_CEILING.curve, target, items, 4) shouldBe
            (26.2 plusOrMinus 0.5)
        // Cuatro veces más ítems, la mitad de error.
        TrueCurve.crossingStandardError(ReaderProfiles.WIDE.curve, target, 4 * items, 4) shouldBe
            (TrueCurve.crossingStandardError(ReaderProfiles.WIDE.curve, target, items, 4) / 2 plusOrMinus 1e-9)
    }
})
