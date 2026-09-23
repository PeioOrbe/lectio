package app.lectio.engine.scheduling

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

/** El periodo de fotograma de [frameNanosOf]: el que usan el lector, el modo 1 y los ejercicios. */
class FramePeriodTest : StringSpec({
    "las tasas de refresco de los móviles, truncadas al nanosegundo" {
        listOf(
            60f to 16_666_666L,
            90f to 11_111_111L,
            120f to 8_333_333L,
            144f to 6_944_444L,
            // un modo de 59,94 Hz dura un poco más que uno de 60
            59.94f to 16_683_350L,
        ).forEach { (hz, nanos) -> withClue("$hz Hz") { frameNanosOf(hz) shouldBe nanos } }
    }

    "con una tasa entera es la división entera de un segundo: truncar nunca da un fotograma más largo" {
        checkAll(Arb.int(1..1_000)) { hz ->
            frameNanosOf(hz.toFloat()) shouldBe 1_000_000_000L / hz
        }
    }

    "una pantalla que no refresca no tiene periodo" {
        listOf(0f, -60f, Float.NaN, Float.POSITIVE_INFINITY).forEach { hz ->
            shouldThrow<IllegalArgumentException> { frameNanosOf(hz) }
        }
    }
})
