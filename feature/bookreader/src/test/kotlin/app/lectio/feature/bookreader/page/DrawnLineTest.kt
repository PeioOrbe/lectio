package app.lectio.feature.bookreader.page

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

/**
 * La cuenta del reparto de un renglón justificado ([justificationExtra], C3-1), en la JVM. Que [DrawnLine]
 * sigue a la tinta de verdad lo prueban `HighlightPathsTest` y `PageHitTesterTest` con Robolectric; aquí, lo
 * que hace que el arreglo **se apague solo**: si Android ya diera las posiciones justificadas, el final
 * natural y el dibujado coincidirían y no se sumaría nada.
 */
class DrawnLineTest : StringSpec({

    "un renglón cuyo final natural ya es el dibujado no se corrige: el arreglo no corrige dos veces" {
        checkAll(PropTestConfig(seed = SEED), Arb.int(0..2_000), Arb.int(-49..49), Arb.int(1..30)) { right, cents, n ->
            justificationExtra(right.toFloat(), right + cents / 100f, n) shouldBe 0f
        }
    }

    "el reparto lleva el final natural al dibujado, al estirar y al encoger" {
        checkAll(
            PropTestConfig(seed = SEED),
            Arb.int(0..2_000),
            Arb.int(1..400),
            Arb.int(1..30),
            Arb.boolean(),
        ) { right, gap, spaces, shrinks ->
            val natural = (if (shrinks) right + gap else right - gap).toFloat()
            val extra = justificationExtra(right.toFloat(), natural, spaces)
            natural + extra * spaces shouldBe (right.toFloat() plusOrMinus 0.01f)
            (extra < 0f) shouldBe shrinks
        }
    }

    "un renglón sin espacios no tiene reparto" {
        justificationExtra(900f, 700f, 0) shouldBe 0f
    }
}) {
    private companion object {
        /** Los módulos Android no fijan la semilla de kotest como los motores: va aquí. */
        const val SEED = 20261017L
    }
}
