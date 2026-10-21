package app.lectio.engine.strength

import app.lectio.engine.strength.StrengthFixtures.SECOND
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeIn
import io.kotest.matchers.longs.shouldBeLessThanOrEqual
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import kotlin.math.abs

/**
 * Volver a casar las series provisionales con las de la pasada definitiva por su inicio (G771): nadie se casa dos
 * veces, solo dentro de la tolerancia, el par más cercano de todos siempre se casa, y no queda sin casar ninguna
 * pareja que se pudiera casar.
 */
class ReconciliationProperties : StringSpec({
    // Inicios en cinco minutos, de décima en décima de segundo para que haya distancias iguales, y tolerancias de 0 a
    // 5 s: hay de todo, desde nadie con pareja hasta todos con varias candidatas.
    val starts = Arb.list(Arb.long(0L..3_000L).map { it * SECOND / 10 }, 0..10)
    val tolerances = Arb.long(0L..50L).map { it * SECOND / 10 }

    "nadie se casa dos veces, y solo dentro de la tolerancia" {
        checkAll(starts, starts, tolerances) { previous, definitive, tolerance ->
            val matched = Reconciliation.match(previous, definitive, tolerance)
            matched.values.toSet().size shouldBe matched.size
            matched.forEach { (i, j) ->
                i shouldBeIn previous.indices.toList()
                j shouldBeIn definitive.indices.toList()
                abs(previous[i] - definitive[j]) shouldBeLessThanOrEqual tolerance
            }
        }
    }

    "no queda sin casar ninguna pareja que se pudiera casar" {
        checkAll(starts, starts, tolerances) { previous, definitive, tolerance ->
            val matched = Reconciliation.match(previous, definitive, tolerance)
            val freeDefinitive = definitive.indices - matched.values.toSet()
            for (i in previous.indices.filter { it !in matched }) {
                for (j in freeDefinitive) {
                    withClue("la provisional $i y la definitiva $j, sin casar") {
                        (abs(previous[i] - definitive[j]) > tolerance).shouldBeTrue()
                    }
                }
            }
        }
    }

    "el par más cercano de todos siempre se casa" {
        checkAll(starts, starts, tolerances) { previous, definitive, tolerance ->
            val closest = previous.indices
                .flatMap { i -> definitive.indices.map { j -> Triple(abs(previous[i] - definitive[j]), i, j) } }
                .filter { (distance, _, _) -> distance <= tolerance }
                .minWithOrNull(compareBy<Triple<Long, Int, Int>> { it.first }.thenBy { it.second }.thenBy { it.third })
            val matched = Reconciliation.match(previous, definitive, tolerance)
            if (closest != null) matched[closest.second] shouldBe closest.third
        }
    }

    "se casa con la más cercana, no con la primera que entra en la tolerancia" {
        val matched = Reconciliation.match(listOf(10 * SECOND), listOf(8_500_000L, 10_200_000L), 2 * SECOND)
        matched shouldBe mapOf(0 to 1)
    }

    "con dos pares igual de cercanos, primero la provisional anterior, y luego la definitiva anterior" {
        Reconciliation.match(listOf(0L, 200_000L), listOf(100_000L), SECOND) shouldBe mapOf(0 to 0)
        Reconciliation.match(listOf(100_000L), listOf(0L, 200_000L), SECOND) shouldBe mapOf(0 to 0)
    }

    "la tolerancia entra entera, y un micro más ya no" {
        Reconciliation.match(listOf(0L), listOf(2 * SECOND), 2 * SECOND) shouldBe mapOf(0 to 0)
        Reconciliation.match(listOf(0L), listOf(2 * SECOND + 1), 2 * SECOND).shouldBeEmpty()
    }

    "una pasada definitiva con una serie de menos: la que no encuentra pareja se queda fuera del mapa" {
        val previous = listOf(0L, 120 * SECOND, 240 * SECOND)
        val definitive = listOf(SECOND / 2, 241 * SECOND)
        Reconciliation.match(previous, definitive, 2 * SECOND) shouldBe mapOf(0 to 0, 2 to 1)
    }

    "sin series no hay pareja, y una tolerancia negativa se rechaza" {
        Reconciliation.match(emptyList(), listOf(0L), SECOND).shouldBeEmpty()
        Reconciliation.match(listOf(0L), emptyList(), SECOND).shouldBeEmpty()
        shouldThrow<IllegalArgumentException> { Reconciliation.match(listOf(0L), listOf(0L), -1) }
    }
})
