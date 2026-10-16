package app.lectio.engine.strength

import app.lectio.core.model.StrengthDefinitions
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

/**
 * El 1RM estimado de Epley (G717) 🟦: monótono en la carga y en las reps dentro de 1..12, nunca por debajo de la
 * carga, la carga misma con una rep, y sin estimar fuera de ese rango ni con una fórmula que el motor no conoce.
 */
class OneRepMaxProperties : StringSpec({
    val epley = StrengthDefinitions.EPLEY_V1
    val loads = Arb.double(0.0..300.0, includeNaNs = false)
    val reps = Arb.int(1..12)

    "más carga con las mismas reps nunca estima menos" {
        checkAll(loads, loads, reps) { a, b, count ->
            val light = OneRepMax.estimate(epley, minOf(a, b), count).shouldNotBeNull()
            val heavy = OneRepMax.estimate(epley, maxOf(a, b), count).shouldNotBeNull()
            light shouldBeLessThanOrEqual heavy
        }
    }

    "más reps con la misma carga nunca estiman menos" {
        checkAll(loads, reps, reps) { load, a, b ->
            val fewer = OneRepMax.estimate(epley, load, minOf(a, b)).shouldNotBeNull()
            val more = OneRepMax.estimate(epley, load, maxOf(a, b)).shouldNotBeNull()
            fewer shouldBeLessThanOrEqual more
        }
    }

    "nunca por debajo de la carga, y con una rep, la carga misma" {
        checkAll(loads, reps) { load, count ->
            OneRepMax.estimate(epley, load, count).shouldNotBeNull() shouldBeGreaterThanOrEqual load
            OneRepMax.estimate(epley, load, 1) shouldBe load
        }
    }

    "fuera de 1..12 reps no se extrapola" {
        checkAll(loads, Arb.int(-5..60)) { load, count ->
            val estimate = OneRepMax.estimate(epley, load, count)
            if (count in 1..12) estimate.shouldNotBeNull() else estimate.shouldBeNull()
        }
    }

    "filas de Epley: la carga por (1 + reps/30), de 2 a 12 reps" {
        OneRepMax.estimate(epley, 100.0, 1) shouldBe 100.0
        OneRepMax.estimate(epley, 80.0, 2).shouldNotBeNull() shouldBe (85.33333333333333 plusOrMinus 1e-9)
        OneRepMax.estimate(epley, 100.0, 5).shouldNotBeNull() shouldBe (116.66666666666667 plusOrMinus 1e-9)
        OneRepMax.estimate(epley, 100.0, 10).shouldNotBeNull() shouldBe (133.33333333333333 plusOrMinus 1e-9)
        OneRepMax.estimate(epley, 60.0, 12).shouldNotBeNull() shouldBe (84.0 plusOrMinus 1e-9)
        OneRepMax.estimate(epley, 100.0, 13).shouldBeNull()
        OneRepMax.estimate(epley, 100.0, 0).shouldBeNull()
    }

    "una fórmula que el motor no conoce, o una carga que no es una carga, no estiman nada" {
        OneRepMax.estimate("brzycki_v1", 100.0, 5).shouldBeNull()
        OneRepMax.estimate(epley, Double.NaN, 5).shouldBeNull()
        OneRepMax.estimate(epley, Double.POSITIVE_INFINITY, 5).shouldBeNull()
        OneRepMax.estimate(epley, -20.0, 5).shouldBeNull()
        OneRepMax.estimate(epley, 0.0, 5) shouldBe 0.0
    }
})
