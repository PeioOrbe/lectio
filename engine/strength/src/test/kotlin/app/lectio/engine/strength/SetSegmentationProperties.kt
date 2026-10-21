package app.lectio.engine.strength

import app.lectio.engine.strength.StrengthFixtures.SECOND
import app.lectio.engine.strength.StrengthFixtures.rep
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.longs.shouldBeGreaterThanOrEqual
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll

/**
 * Cerrar las series por la pausa (docs/04 §9): ninguna rep se pierde ni se repite, dentro de una serie toda pausa es
 * menor que el umbral, y entre dos series, igual o mayor. Las reps se generan en orden, con pausas por debajo del
 * umbral, justo en él y por encima, y llegan barajadas: el orden de llegada no lo promete nadie.
 */
class SetSegmentationProperties : StringSpec({
    // Una sesión: cada rep dura de 0,5 a 4 s, y la pausa que la sigue cae por debajo del umbral, en él justo o por
    // encima, a partes iguales; así salen series de una rep, series largas y fronteras exactas.
    val sessions = arbitrary { rs ->
        val pause = rs.random.nextLong(SECOND / 2, 30 * SECOND)
        var cursor = rs.random.nextLong(0, 10 * SECOND)
        val reps = List(rs.random.nextInt(0, 30)) {
            val duration = rs.random.nextLong(SECOND / 2, 4 * SECOND)
            val observed = rep(startMicros = cursor, endMicros = cursor + duration)
            val gap = when (rs.random.nextInt(3)) {
                0 -> rs.random.nextLong(0, pause)
                1 -> pause
                else -> pause + rs.random.nextLong(1, 3 * pause)
            }
            cursor += duration + gap
            observed
        }
        Session(pause = pause, reps = reps.shuffled(rs.random))
    }

    "ninguna rep se pierde ni se repite: aplanar las series da las reps en orden de inicio" {
        checkAll(sessions) { (pause, reps) ->
            SetSegmentation.segment(reps, pause).flatten() shouldBe reps.sortedBy { it.startMicros }
        }
    }

    "dentro de una serie toda pausa es menor que el umbral, y entre dos series, igual o mayor" {
        checkAll(sessions) { (pause, reps) ->
            val sets = SetSegmentation.segment(reps, pause)
            sets.forEach { set ->
                set.shouldNotBeEmpty()
                set.zipWithNext { a, b -> b.startMicros - a.endMicros }.forEach { it shouldBeLessThan pause }
            }
            sets.zipWithNext { a, b -> b.first().startMicros - a.last().endMicros }.forEach { gap ->
                withClue("una pausa de $gap µs entre dos series, con un umbral de $pause µs") {
                    gap shouldBeGreaterThanOrEqual pause
                }
            }
        }
    }

    "da lo mismo el orden en que lleguen las reps" {
        checkAll(sessions) { (pause, reps) ->
            SetSegmentation.segment(reps.reversed(), pause) shouldBe SetSegmentation.segment(reps, pause)
        }
    }

    "sin reps no hay series, y una pausa que no dura nada no cierra nada" {
        SetSegmentation.segment(emptyList(), SECOND).shouldBeEmpty()
        shouldThrow<IllegalArgumentException> { SetSegmentation.segment(emptyList(), 0) }
        shouldThrow<IllegalArgumentException> { SetSegmentation.segment(listOf(rep(0)), -SECOND) }
    }

    "una pausa igual al umbral cierra la serie, y una de un micro menos, no" {
        val pause = 15 * SECOND
        val first = rep(startMicros = 0, endMicros = 2 * SECOND)
        val atPause = rep(startMicros = 2 * SECOND + pause)
        SetSegmentation.segment(listOf(first, atPause), pause) shouldBe listOf(listOf(first), listOf(atPause))
        val justBefore = rep(startMicros = 2 * SECOND + pause - 1)
        SetSegmentation.segment(listOf(first, justBefore), pause) shouldBe listOf(listOf(first, justBefore))
    }

    "tres series de una sesión, con las reps llegando desordenadas" {
        val pause = 15 * SECOND
        val squat = List(5) { rep(startMicros = it * 3 * SECOND) }
        val bench = List(3) { rep(startMicros = 120 * SECOND + it * 3 * SECOND) }
        val pullUps = List(4) { rep(startMicros = 300 * SECOND + it * 4 * SECOND) }
        val arrived = (pullUps + squat + bench).reversed()
        SetSegmentation.segment(arrived, pause) shouldBe listOf(squat, bench, pullUps)
    }

    "dos reps que se solapan son de la misma serie" {
        val first = rep(startMicros = 0, endMicros = 3 * SECOND)
        val second = rep(startMicros = 2 * SECOND, endMicros = 4 * SECOND)
        SetSegmentation.segment(listOf(second, first), SECOND) shouldBe listOf(listOf(first, second))
    }

    "una rep imposible no se construye: el giro fuera de su inicio y su fin, o una confianza fuera de 0..1" {
        fun observation(
            turn: Long,
            exerciseConfidence: Double = 0.5,
            confidence: Double = 0.5,
        ) = RepObservation(
            startMicros = 0,
            turnMicros = turn,
            endMicros = 2 * SECOND,
            exercise = null,
            exerciseConfidence = exerciseConfidence,
            confidence = confidence,
            bottomReached = null,
            topReached = null,
            meanConcentricVelocityCmPerS = null,
            rangeOfMotionCm = null,
        )
        observation(turn = 0).turnMicros shouldBe 0L
        observation(turn = 2 * SECOND, exerciseConfidence = 1.0, confidence = 0.0).turnMicros shouldBe 2 * SECOND
        shouldThrow<IllegalArgumentException> { observation(turn = -1) }
        shouldThrow<IllegalArgumentException> { observation(turn = 2 * SECOND + 1) }
        shouldThrow<IllegalArgumentException> { observation(turn = SECOND, exerciseConfidence = 1.5) }
        shouldThrow<IllegalArgumentException> { observation(turn = SECOND, exerciseConfidence = Double.NaN) }
        shouldThrow<IllegalArgumentException> { observation(turn = SECOND, confidence = -0.1) }
    }
})

private data class Session(
    val pause: Long,
    val reps: List<RepObservation>,
)
