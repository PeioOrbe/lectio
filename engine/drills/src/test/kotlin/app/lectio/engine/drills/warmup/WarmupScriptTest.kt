package app.lectio.engine.drills.warmup

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.math.PI
import kotlin.math.hypot

/** El guion del calentamiento (docs/10 §120 b+d y §121d): duraciones, partes, consignas y el punto. */
class WarmupScriptTest : StringSpec({
    val second = 1_000_000_000L

    "2 minutos en la completa y 1 en la corta, repartidos entre las tres partes" {
        WarmupScript.full().let {
            it.totalNanos shouldBe 120 * second
            it.partNanos shouldBe listOf(60 * second, 36 * second, 24 * second)
        }
        WarmupScript.short().let {
            it.totalNanos shouldBe 60 * second
            it.partNanos shouldBe listOf(30 * second, 18 * second, 12 * second)
            it.partNanos.sum() shouldBe it.totalNanos
        }
    }

    "las partes van en orden, sin huecos, y fuera del calentamiento no hay ninguna" {
        val script = WarmupScript.full()
        script.partAt(0) shouldBe WarmupPart.SMOOTH_PURSUIT
        script.partAt(60 * second - 1) shouldBe WarmupPart.SMOOTH_PURSUIT
        script.partAt(60 * second) shouldBe WarmupPart.FOCUS_SHIFT
        script.partAt(96 * second) shouldBe WarmupPart.BLINKING
        script.partAt(120 * second - 1) shouldBe WarmupPart.BLINKING
        script.partAt(120 * second).shouldBeNull()
        script.partAt(-1).shouldBeNull()
        script.cueAt(120 * second).shouldBeNull()
        script.isFinished(120 * second).shouldBeTrue()
        script.isFinished(119 * second).shouldBeFalse()
        WarmupPart.entries.forAll { part -> script.partAt(script.startOf(part)) shouldBe part }
    }

    "las consignas: seguir el punto; lejos y cerca cada 6 s; ojos cerrados 1 s de cada 4" {
        val script = WarmupScript.full()
        script.cueAt(10 * second) shouldBe WarmupCue.FOLLOW_DOT
        val focus = script.startOf(WarmupPart.FOCUS_SHIFT)
        listOf(0L, 5L, 6L, 11L, 12L, 35L).map { script.cueAt(focus + it * second) } shouldBe
            listOf(
                WarmupCue.LOOK_FAR,
                WarmupCue.LOOK_FAR,
                WarmupCue.LOOK_NEAR,
                WarmupCue.LOOK_NEAR,
                WarmupCue.LOOK_FAR,
                WarmupCue.LOOK_NEAR,
            )
        val blink = script.startOf(WarmupPart.BLINKING)
        listOf(0L, 999L, 1_000L, 3_999L, 4_000L).map { script.cueAt(blink + it * 1_000_000L) } shouldBe
            listOf(
                WarmupCue.CLOSE_EYES,
                WarmupCue.CLOSE_EYES,
                WarmupCue.OPEN_EYES,
                WarmupCue.OPEN_EYES,
                WarmupCue.CLOSE_EYES,
            )
    }

    "el punto empieza en el centro, no sale del rectángulo y solo existe durante el seguimiento" {
        val script = WarmupScript.full()
        script.dotAt(0) shouldBe DotPosition(0.5, 0.5)
        script.dotAt(script.startOf(WarmupPart.FOCUS_SHIFT)).shouldBeNull()
        checkAll(Arb.long(0L, 60 * second - 1)) { t ->
            val dot = requireNotNull(script.dotAt(t))
            dot.x shouldBeGreaterThanOrEqual 0.1 - 1e-12
            dot.x shouldBeLessThanOrEqual 0.9 + 1e-12
            dot.y shouldBeGreaterThanOrEqual 0.1 - 1e-12
            dot.y shouldBeLessThanOrEqual 0.9 + 1e-12
        }
    }

    "el punto se mueve sin saltos: en un fotograma no avanza más de lo que permite su velocidad máxima" {
        // velocidad máxima: 2π·0,4/6 s en y (el periodo más corto), unos 0,42 rectángulos por segundo
        val script = WarmupScript.full()
        val maxPerNano = hypot(2 * PI * 0.4 / 8.0, 2 * PI * 0.4 / 6.0) / 1e9
        checkAll(Arb.long(0L, 60 * second - 20_000_000L), Arb.long(1L, 16_666_667L)) { t, dt ->
            val a = requireNotNull(script.dotAt(t))
            val b = requireNotNull(script.dotAt(t + dt))
            hypot(b.x - a.x, b.y - a.y) shouldBeLessThanOrEqual maxPerNano * dt + 1e-12
        }
        // y es función pura del tiempo; las lecturas por fotograma, sin objeto, dan lo mismo
        script.dotAt(12_345_678_901L) shouldBe WarmupScript.full().dotAt(12_345_678_901L)
        checkAll(Arb.long(0L, 60 * second - 1)) { t ->
            script.dotAt(t) shouldBe DotPosition(script.dotX(t), script.dotY(t))
        }
        script.dotX(4 * second) shouldBe (0.5 plusOrMinus 1e-9) // medio periodo en x
    }

    "una configuración imposible no se construye" {
        shouldThrow<IllegalArgumentException> { WarmupConfig(totalMillis = 0) }
        shouldThrow<IllegalArgumentException> { WarmupConfig(60_000, pursuitShare = 0.7, focusShare = 0.3) }
        shouldThrow<IllegalArgumentException> { WarmupConfig(60_000, pursuitAmplitude = 0.6) }
        shouldThrow<IllegalArgumentException> { WarmupConfig(60_000, blinkClosedMillis = 4_000) }
    }
})
