package app.lectio.engine.strength

import app.lectio.engine.strength.StrengthFixtures.SECOND
import app.lectio.engine.strength.StrengthFixtures.rep
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll

/**
 * El número de reps de una serie es dudoso en cuanto una rep está por debajo del umbral de las reps (encargo §3,
 * G720): la confianza de la serie es la de su rep menos segura. Confianzas y umbrales en múltiplos de 1/1024, como en
 * el ejercicio, para probar la frontera tal cual.
 */
class RepCountVerdictsProperties : StringSpec({
    val thresholds = Arb.int(512..1014).map { it / 1024.0 }
    val observed = arbitrary { rs ->
        rep(rs.random.nextLong(0, 600) * SECOND, confidence = rs.random.nextInt(0, 1025) / 1024.0)
    }
    val series = Arb.list(observed, 1..15)

    "la confianza es la de la rep menos segura, y es dudosa justo cuando alguna rep no llega al umbral" {
        checkAll(series, thresholds) { reps, threshold ->
            RepCountVerdicts.of(reps, threshold) shouldBe RepCountVerdict(
                confidence = reps.minOf { it.confidence },
                doubtful = reps.any { it.confidence < threshold },
            )
        }
    }

    "una rep segura de más no cambia nada, y una dudosa de más la vuelve dudosa" {
        checkAll(series, thresholds) { reps, threshold ->
            val before = RepCountVerdicts.of(reps, threshold)
            RepCountVerdicts.of(reps + rep(0, confidence = 1.0), threshold) shouldBe before
            val unsure = rep(0, confidence = threshold - 1.0 / 1024)
            RepCountVerdicts.of(reps + unsure, threshold).doubtful.shouldBeTrue()
        }
    }

    "todas en el umbral o por encima: no se pregunta, aunque alguna esté justo en él" {
        val reps = listOf(
            rep(0, confidence = 0.75),
            rep(3 * SECOND, confidence = 0.875),
            rep(6 * SECOND, confidence = 1.0),
        )
        RepCountVerdicts.of(reps, 0.75) shouldBe RepCountVerdict(confidence = 0.75, doubtful = false)
    }

    "una sola rep por debajo basta, aunque las demás sean seguras" {
        val reps = List(9) { rep(it * 3 * SECOND, confidence = 1.0) } + rep(30 * SECOND, confidence = 0.5)
        RepCountVerdicts.of(reps, 0.8) shouldBe RepCountVerdict(confidence = 0.5, doubtful = true)
    }

    "una serie sin reps, o un umbral fuera de 0..1, se rechazan" {
        shouldThrow<IllegalArgumentException> { RepCountVerdicts.of(emptyList(), 0.8) }
        shouldThrow<IllegalArgumentException> { RepCountVerdicts.of(listOf(rep(0)), -0.1) }
        shouldThrow<IllegalArgumentException> { RepCountVerdicts.of(listOf(rep(0)), Double.NaN) }
    }
})
