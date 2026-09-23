package app.lectio.core.model

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll

/**
 * El generador con semilla de los repartos y los estímulos: su secuencia no puede cambiar nunca,
 * porque las semillas guardadas (`orpAbSeed`, `drill_result.seed`) tienen que reconstruir lo mismo
 * años después. Los vectores no salen de este código: el de 1234567 es el de la implementación de
 * referencia de SplitMix64 (Vigna), y el de 42 es el que fijó `OrpTest` en la fase 1.
 */
class SplitMix64RandomTest : StringSpec({

    "la semilla 1234567 da la secuencia de la implementación de referencia" {
        // nextBits(32) avanza el estado una vez y devuelve los 32 bits altos de una salida de 64:
        // aquí, las mitades altas de 0x599ED017FB08FC85, 0x2C73F08458540FA5 y 0x883EBCE5A3F27C77.
        val random = SplitMix64Random(1_234_567L)
        List(3) { random.nextBits(32).toUInt() } shouldBe
            listOf(0x599ED017u, 0x2C73F084u, 0x883EBCE5u)
    }

    "la semilla 42 da el vector que fijó la fase 1 para el reparto A/B" {
        val random = SplitMix64Random(42L)
        List(3) { random.nextBits(32).toUInt().toLong() } shouldBe listOf(3184996902L, 686809907L, 1196582743L)
    }

    "con cero bits devuelve cero" {
        SplitMix64Random(42L).nextBits(0) shouldBe 0
    }

    "nextBits(n) son los n bits altos de la misma salida de 64 bits" {
        checkAll(Arb.long(), Arb.int(1..32)) { seed, bits ->
            val high = SplitMix64Random(seed).nextBits(32).toUInt()
            SplitMix64Random(seed).nextBits(bits).toUInt() shouldBe (high shr (32 - bits))
        }
    }

    "misma semilla, misma secuencia" {
        checkAll(Arb.long()) { seed ->
            val a = SplitMix64Random(seed)
            val b = SplitMix64Random(seed)
            List(16) { a.nextBits(32) } shouldBe List(16) { b.nextBits(32) }
        }
    }
})
