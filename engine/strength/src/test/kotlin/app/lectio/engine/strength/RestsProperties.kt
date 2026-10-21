package app.lectio.engine.strength

import app.lectio.engine.strength.StrengthFixtures.SECOND
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.longs.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll

/**
 * Los descansos, derivados de dos series consecutivas y nunca guardados (docs/04 §9, G770): `n` series dan `n − 1`
 * descansos, y las series más los descansos cubren la sesión de la primera rep a la última, sin hueco ni solape.
 */
class RestsProperties : StringSpec({
    // Una sesión de series que no se solapan: cada una dura hasta minuto y medio —o nada, una serie de una rep
    // instantánea— y el descanso hasta la siguiente, hasta cinco minutos, o nada. Llegan barajadas.
    val sessions = arbitrary { rs ->
        var cursor = rs.random.nextLong(0, 60 * SECOND)
        val spans = List(rs.random.nextInt(0, 15)) {
            val start = cursor
            val end = start + rs.random.nextLong(0, 90 * SECOND)
            cursor = end + rs.random.nextLong(0, 300 * SECOND)
            SetSpan(start, end)
        }
        spans to spans.shuffled(rs.random)
    }

    "n series dan n − 1 descansos, ninguno negativo, y llegar en otro orden no cambia nada" {
        checkAll(sessions) { (ordered, arrived) ->
            val rests = Rests.between(arrived)
            rests.size shouldBe maxOf(ordered.size - 1, 0)
            rests.forEach { it shouldBeGreaterThanOrEqual 0L }
            rests shouldBe Rests.between(ordered)
        }
    }

    "las series más los descansos van de la primera rep a la última" {
        checkAll(sessions) { (ordered, arrived) ->
            if (ordered.isNotEmpty()) {
                val sets = ordered.sumOf { it.endMicros - it.startMicros }
                sets + Rests.between(arrived).sum() shouldBe ordered.last().endMicros - ordered.first().startMicros
            }
        }
    }

    "sin series, o con una, no hay descansos" {
        Rests.between(emptyList()).shouldBeEmpty()
        Rests.between(listOf(SetSpan(0, 30 * SECOND))).shouldBeEmpty()
    }

    "tres series, dos descansos: del final de una al inicio de la siguiente" {
        val spans = listOf(
            SetSpan(100 * SECOND, 120 * SECOND),
            SetSpan(0, 10 * SECOND),
            SetSpan(25 * SECOND, 40 * SECOND),
        )
        Rests.between(spans) shouldBe listOf(15 * SECOND, 60 * SECOND)
    }

    "dos series que se tocan descansan 0; dos que se solapan no son dos series" {
        Rests.between(listOf(SetSpan(0, 10 * SECOND), SetSpan(10 * SECOND, 20 * SECOND))) shouldBe listOf(0L)
        shouldThrow<IllegalArgumentException> {
            Rests.between(listOf(SetSpan(0, 10 * SECOND), SetSpan(5 * SECOND, 20 * SECOND)))
        }
    }

    "una serie que acaba antes de empezar no se construye" {
        shouldThrow<IllegalArgumentException> { SetSpan(10 * SECOND, 5 * SECOND) }
    }
})
