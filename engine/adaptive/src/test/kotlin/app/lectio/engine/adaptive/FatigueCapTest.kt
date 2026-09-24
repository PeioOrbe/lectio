package app.lectio.engine.adaptive

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll

/** Las filas de docs/04 §6.4, la nota del documento y las rachas de docs/10 §137. */
class FatigueCapTest : StringSpec({

    val config = AdaptiveConfig()
    fun f(
        visual: Int,
        mental: Int = visual,
    ) = Fixtures.fatigue(visual, mental)

    "vía libre: fatiga baja deja pasar la propuesta" {
        FatigueCap.apply(listOf(f(2), f(3), f(4)), currentWpm = 400, proposedWpm = 440, config) shouldBe
            FatigueDecision(440, FatigueLimit.NONE, null)
    }

    "no subir: media visual o mental ≥ 5 devuelve min(propuesta, actual)" {
        // La nota del documento: sin currentWpm, «no subir» devolvía la propuesta tal cual.
        FatigueCap.apply(listOf(f(5), f(5), f(5)), 400, 440, config) shouldBe
            FatigueDecision(400, FatigueLimit.HOLD, 400)
        withClue("y si la propuesta ya baja, la deja bajar") {
            FatigueCap.apply(listOf(f(5), f(5), f(5)), 400, 370, config).wpm shouldBe 370
        }
        withClue("basta con una de las dos escalas") {
            FatigueCap.apply(listOf(f(1, 6), f(1, 6), f(1, 6)), 400, 440, config).limit shouldBe FatigueLimit.HOLD
        }
    }

    "frenar: media ≥ 7 devuelve min(propuesta, 90 % de la actual)" {
        // Sin currentWpm, «frenar» dejaba pasar una subida si la propuesta superaba en más de un
        // 11 % a la actual: 0,9 × 460 = 414 > 400.
        FatigueCap.apply(listOf(f(7), f(8), f(7)), 400, 460, config) shouldBe
            FatigueDecision(360, FatigueLimit.BRAKE, 360)
        FatigueCap.apply(listOf(f(7), f(8), f(7)), 400, 350, config).wpm shouldBe 350
    }

    "solo cuentan las tres últimas muestras" {
        val antiguasAltas = listOf(f(9), f(9), f(9), f(1), f(1), f(1))

        FatigueCap.apply(antiguasAltas, 400, 440, config).limit shouldBe FatigueLimit.NONE
    }

    "sin muestras, vía libre: la media de una lista vacía es NaN, y NaN no es «sin fatiga»" {
        FatigueCap.apply(emptyList(), 400, 440, config) shouldBe FatigueDecision(440, FatigueLimit.NONE, null)
    }

    "la fatiga nunca sube la propuesta" {
        checkAll(Arb.list(Arb.int(0..10), 0..6), Arb.int(100..900), Arb.int(100..900)) { visuales, actual, propuesta ->
            val muestras = visuales.map { f(it, (it + 3) % 11) }
            (FatigueCap.apply(muestras, actual, propuesta, config).wpm <= propuesta) shouldBe true
        }
    }

    "la racha cuenta sesiones seguidas cuya fatiga visual supera 7 (docs/10 §137), y una sesión sin muestra la corta" {
        FatigueCap.nextStreak(2, f(8, 0), config) shouldBe 3
        withClue("un 7 no «supera 7»") { FatigueCap.nextStreak(2, f(7, 0), config) shouldBe 0 }
        withClue("la mental no cuenta para la racha") { FatigueCap.nextStreak(2, f(6, 10), config) shouldBe 0 }
        FatigueCap.nextStreak(2, null, config) shouldBe 0
    }

    "tres seguidas → acortar la sesión; seis → dos días de descanso (docs/10 §137 c → d)" {
        FatigueCap.advice(2, config) shouldBe FatigueAdvice.NONE
        FatigueCap.advice(3, config) shouldBe FatigueAdvice.SHORTEN_SESSION
        FatigueCap.advice(5, config) shouldBe FatigueAdvice.SHORTEN_SESSION
        FatigueCap.advice(6, config) shouldBe FatigueAdvice.REST_TWO_DAYS
        FatigueCap.advice(9, config) shouldBe FatigueAdvice.REST_TWO_DAYS
    }

    "la fatiga sube si la media de las tres últimas supera la de las tres anteriores, en cualquiera de las dos" {
        FatigueCap.rising(listOf(f(3), f(3), f(3), f(4), f(4), f(4))) shouldBe true
        FatigueCap.rising(listOf(f(3, 5), f(3, 5), f(3, 5), f(3, 6), f(3, 6), f(3, 6))) shouldBe true
        FatigueCap.rising(listOf(f(4), f(4), f(4), f(4), f(4), f(4))) shouldBe false
        withClue("con menos de seis muestras no se sabe") {
            FatigueCap.rising(listOf(f(1), f(1), f(9), f(9), f(9))) shouldBe false
        }
    }

    "una muestra fuera de 0..10 no es una fatiga" {
        shouldThrow<IllegalArgumentException> { FatigueSample(11, 0) }
        shouldThrow<IllegalArgumentException> { FatigueSample(0, -1) }
    }
})
