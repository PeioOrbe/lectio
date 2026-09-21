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

    "la deriva mueve la curva del lector y su sostenible sube justo el 15 %: el escalón es el mismo en los tres" {
        // w50 se desplaza 0,15 · sostenible, no un 15 % de sí mismo: la sostenible es afín en w50 con
        // pendiente 1, así que sube el 15 % del documento. Con w50 × 1,15 subía 393 → 461 (+17 %) en
        // el estrecho, 329 → 404 (+23 %) en el ancho y 189 → 234 (+24 %) en el techo bajo.
        ReaderProfiles.STANDARD.forEach { profile ->
            val reader = SyntheticReader(profile, Random(1))
            val before = reader.trueSustainable(target)
            reader.driftTo(Drift.Step(atSession = 1).curveAt(1, profile.curve, target))

            withClue(profile.id) {
                reader.curve.w50 shouldBe (profile.curve.w50 + 0.15 * before plusOrMinus 1e-9)
                reader.trueSustainable(target) shouldBe (before * 1.15 plusOrMinus 1e-9)
            }
        }
        // Estrecha: 450 + 0,15 · 393,1 = 509,0; ancha 549,4; techo bajo 328,4.
        Drift.shifted(ReaderProfiles.NARROW.curve, target, 0.15).w50 shouldBe (509.0 plusOrMinus 0.05)
        Drift.shifted(ReaderProfiles.WIDE.curve, target, 0.15).w50 shouldBe (549.4 plusOrMinus 0.05)
        Drift.shifted(ReaderProfiles.LOW_CEILING.curve, target, 0.15).w50 shouldBe (328.4 plusOrMinus 0.05)
    }

    "la rampa sube a partes iguales y se queda arriba; el escalón cae de golpe" {
        val base = ReaderProfiles.NARROW.curve
        val sustainable = TrueCurve.sustainableWpm(base, target)
        val ramp = Drift.Gradual(fromSession = 10, sessions = 4)

        ramp.curveAt(9, base, target).w50 shouldBe base.w50
        ramp.curveAt(10, base, target).w50 shouldBe (base.w50 + 0.15 / 4 * sustainable plusOrMinus 1e-9)
        ramp.curveAt(13, base, target).w50 shouldBe (base.w50 + 0.15 * sustainable plusOrMinus 1e-9)
        ramp.curveAt(50, base, target).w50 shouldBe (base.w50 + 0.15 * sustainable plusOrMinus 1e-9)
        TrueCurve.sustainableWpm(ramp.curveAt(11, base, target), target) shouldBe (sustainable * 1.075 plusOrMinus 1e-9)
        ramp.endSession shouldBe 13

        val step = Drift.Step(atSession = 10)
        step.curveAt(9, base, target) shouldBe base
        step.curveAt(10, base, target).w50 shouldBe (base.w50 + 0.15 * sustainable plusOrMinus 1e-9)
        Drift.None.curveAt(100, base, target) shouldBe base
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

    "la cota depende de dónde se lee: los mismos 240 ítems en w50 dan 16,5 WPM en la ancha, el 5 % de 329" {
        // En w50 la curva es más empinada (g = 0,5) y cada ítem informa 2,6 veces más sobre el cruce
        // en las transiciones estrecha y ancha, y 10,6 en el techo bajo. La cota no es un límite del
        // criterio (a): es el precio de leer siempre en la sostenible, que es lo que el lazo hace.
        val items = 40 * SyntheticReader.ITEMS
        fun atW50(profile: ReaderProfile) =
            TrueCurve.crossingStandardError(profile.curve, target, items, 4, readingAtWpm = profile.curve.w50)
        fun atCrossing(profile: ReaderProfile) = TrueCurve.crossingStandardError(profile.curve, target, items, 4)

        atW50(ReaderProfiles.WIDE) shouldBe (16.5 plusOrMinus 0.2)
        atW50(ReaderProfiles.WIDE) / TrueCurve.sustainableWpm(ReaderProfiles.WIDE.curve, target) shouldBe
            (0.050 plusOrMinus 0.001)
        (atCrossing(ReaderProfiles.WIDE) / atW50(ReaderProfiles.WIDE)).let { it * it } shouldBe (2.6 plusOrMinus 0.05)
        (atCrossing(ReaderProfiles.NARROW) / atW50(ReaderProfiles.NARROW)).let { it * it } shouldBe
            (2.6 plusOrMinus 0.05)
        (atCrossing(ReaderProfiles.LOW_CEILING) / atW50(ReaderProfiles.LOW_CEILING)).let { it * it } shouldBe
            (10.6 plusOrMinus 0.1)
        // Leer en el cruce es el valor por defecto: la cota de siempre.
        val crossing = TrueCurve.sustainableWpm(ReaderProfiles.WIDE.curve, target)
        TrueCurve.crossingStandardError(ReaderProfiles.WIDE.curve, target, items, 4, readingAtWpm = crossing) shouldBe
            (atCrossing(ReaderProfiles.WIDE) plusOrMinus 1e-9)
    }
})
