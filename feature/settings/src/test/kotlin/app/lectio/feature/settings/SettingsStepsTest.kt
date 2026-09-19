package app.lectio.feature.settings

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import kotlin.math.round

/** Los pasos decimales no acumulan error binario y no se salen del rango. */
class SettingsStepsTest : StringSpec({
    "diez pasos de 0,05 desde 0 dan exactamente 0,50, y diez hacia atrás vuelven a 0" {
        var v = 0.0
        repeat(10) { v = SettingsSteps.stepped(v, 0.05, +1, 0.0..1.0) }
        v shouldBe 0.5
        repeat(10) { v = SettingsSteps.stepped(v, 0.05, -1, 0.0..1.0) }
        v shouldBe 0.0
    }

    "cualquier secuencia de pasos deja dos decimales exactos y queda dentro del rango" {
        checkAll(
            Arb.double(0.0, 6.0, includeNaNs = false),
            Arb.element(0.01, 0.05, 0.5),
            Arb.int(-40, 40),
        ) { start, step, n ->
            var v = SettingsSteps.stepped(start, step, 0, 0.0..6.0) // el valor de partida también se cuantiza
            repeat(kotlin.math.abs(n)) { v = SettingsSteps.stepped(v, step, if (n < 0) -1 else 1, 0.0..6.0) }
            round(v * 100) / 100 shouldBe v
            v shouldBeGreaterThanOrEqual 0.0
            v shouldBeLessThanOrEqual 6.0
        }
    }

    "en Float también: el tamaño de letra sube de dos en dos sin restos" {
        var sp = 34f
        repeat(15) { sp = SettingsSteps.stepped(sp, 2f, +1, 18f..64f) }
        sp shouldBe 64f
        sp = SettingsSteps.stepped(sp, 2f, +1, 18f..64f)
        sp shouldBe 64f
    }
})
