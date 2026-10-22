package app.lectio.engine.strength

import app.lectio.core.model.BodyWeightRecord
import app.lectio.engine.strength.StrengthFixtures.weight
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll
import java.time.Duration
import java.time.Instant

/**
 * El peso corporal vigente de una sesión (G773): el apuntado más cerca de su inicio, antes o después, a
 * `validityDays` días o menos; a igual distancia, el anterior. Apuntarlo al terminar de entrenar cuenta.
 */
class BodyWeightsTest : StringSpec({
    val start = Instant.parse("2026-10-16T18:00:00Z")

    fun validFor(
        entries: List<BodyWeightRecord>,
        validityDays: Int = 7,
    ): BodyWeightRecord? = BodyWeights.validFor(start, entries, validityDays)

    "tres días antes contra dos después: el de después, que está más cerca" {
        val before = weight("hace tres días", start.minus(Duration.ofDays(3)))
        val after = weight("dentro de dos días", start.plus(Duration.ofDays(2)))
        validFor(listOf(before, after)) shouldBeSameInstanceAs after
        validFor(listOf(after, before)) shouldBeSameInstanceAs after
    }

    "apuntado al terminar la sesión, cuenta" {
        val atEnd = weight("al terminar", start.plus(Duration.ofMinutes(45)))
        validFor(listOf(atEnd)) shouldBeSameInstanceAs atEnd
    }

    "justo a siete días vale, antes o después; a ocho, no" {
        val sevenBefore = weight("hace siete días", start.minus(Duration.ofDays(7)))
        val sevenAfter = weight("dentro de siete días", start.plus(Duration.ofDays(7)))
        validFor(listOf(sevenBefore)) shouldBeSameInstanceAs sevenBefore
        validFor(listOf(sevenAfter)) shouldBeSameInstanceAs sevenAfter
        validFor(listOf(weight("hace ocho días", start.minus(Duration.ofDays(8))))).shouldBeNull()
        validFor(listOf(weight("dentro de ocho días", start.plus(Duration.ofDays(8))))).shouldBeNull()
        validFor(listOf(weight("un instante de más", start.minus(Duration.ofDays(7)).minusNanos(1)))).shouldBeNull()
    }

    "a igual distancia, el anterior; y con dos en el mismo instante, el último de la lista" {
        val before = weight("ayer", start.minus(Duration.ofDays(1)))
        val after = weight("mañana", start.plus(Duration.ofDays(1)))
        validFor(listOf(after, before)) shouldBeSameInstanceAs before
        validFor(listOf(before, after)) shouldBeSameInstanceAs before
        val twin = weight("ayer, otra vez", start.minus(Duration.ofDays(1)), kg = 81.0)
        validFor(listOf(before, twin, after)) shouldBeSameInstanceAs twin
        validFor(listOf(twin, before)) shouldBeSameInstanceAs before
    }

    "sin ninguno a tiempo, ninguno; con cero días, solo el del mismo instante; con días negativos, se rechaza" {
        validFor(emptyList()).shouldBeNull()
        validFor(listOf(weight("ayer", start.minus(Duration.ofDays(1)))), validityDays = 0).shouldBeNull()
        val atStart = weight("al empezar", start)
        validFor(listOf(atStart), validityDays = 0) shouldBeSameInstanceAs atStart
        shouldThrow<IllegalArgumentException> { validFor(emptyList(), validityDays = -1) }
    }

    "el vigente está a tiempo y ninguno lo está más cerca, ni igual de cerca y antes; sin ninguno a tiempo, ninguno" {
        // Días enteros alrededor del inicio, para que haya empates y fronteras justas, y a veces unos minutos de más.
        val minutes = listOf(0L, 0L, 10L, 45L)
        val cases = arbitrary { rs ->
            val entries = List(rs.random.nextInt(0, 8)) { index ->
                val day = Duration.ofDays(rs.random.nextLong(-12, 13))
                weight("p$index", start.plus(day).plus(Duration.ofMinutes(minutes.random(rs.random))))
            }
            entries to rs.random.nextInt(1, 11)
        }
        checkAll(cases) { (entries, days) ->
            val valid = BodyWeights.validFor(start, entries, days)
            val distance = { entry: BodyWeightRecord -> Duration.between(start, entry.recordedAt).abs() }
            val inTime = entries.filter { distance(it) <= Duration.ofDays(days.toLong()) }
            if (inTime.isEmpty()) {
                valid.shouldBeNull()
            } else {
                val nearest = inTime.minOf { distance(it) }
                val earliest = inTime.filter { distance(it) == nearest }.minOf { it.recordedAt }
                valid shouldBeSameInstanceAs inTime.last { distance(it) == nearest && it.recordedAt == earliest }
            }
        }
    }
})
