package app.lectio.engine.drills.trial

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.longs.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlin.math.abs

/** La línea temporal de un ensayo en fotogramas enteros (docs/07 §4, docs/10 §116b). */
class TrialTimelineTest : StringSpec({

    fun frame(hz: Int) = 1_000_000_000L / hz

    "500 ms de fijación y 100 de máscara, en fotogramas enteros a cada refresco" {
        // (Hz, fotogramas de 500 ms, fotogramas de 100 ms): 100 ms a 144 Hz son 14 (97,2 ms)
        listOf(
            Triple(60, 30, 6),
            Triple(90, 45, 9),
            Triple(120, 60, 12),
            Triple(144, 72, 14),
        ).forAll { (hz, fixation, mask) ->
            TrialTimeline.framesFor(500.0, frame(hz)) shouldBe fixation
            TrialTimeline.framesFor(100.0, frame(hz)) shouldBe mask
        }
    }

    "150 ms no son un número entero de fotogramas a 90 Hz: se redondea, con las mitades hacia arriba" {
        TrialTimeline.framesFor(150.0, frame(90)) shouldBe 14 // 13,5
        TrialTimeline.framesFor(150.0, frame(60)) shouldBe 9
        TrialTimeline.framesFor(150.0, frame(120)) shouldBe 18
    }

    "como mínimo un fotograma, aunque se pida menos" {
        TrialTimeline.framesFor(0.0, frame(60)) shouldBe 1
        TrialTimeline.framesFor(5.0, frame(60)) shouldBe 1
        TrialTimeline.framesFor(9.0, frame(60)) shouldBe 1
        TrialTimeline.framesFor(9.0, frame(120)) shouldBe 1
        shouldThrow<IllegalArgumentException> { TrialTimeline.framesFor(-1.0, frame(60)) }
        shouldThrow<IllegalArgumentException> { TrialTimeline.framesFor(10.0, 0) }
    }

    "el redondeo se queda a medio fotograma de lo pedido" {
        checkAll(Arb.element(60, 90, 120, 144), Arb.int(0..3_000)) { hz, millis ->
            val f = frame(hz)
            val frames = TrialTimeline.framesFor(millis.toDouble(), f)
            if (frames > 1) abs(frames * f - millis * 1_000_000L) shouldBeLessThanOrEqual f / 2 + 1
            TrialTimeline.millisOf(frames.toDouble(), f) shouldBe (frames * f / 1e6 plusOrMinus 1e-9)
        }
    }

    "fijación, estímulos y máscara: ítems, fases y duraciones múltiplos exactos del periodo" {
        checkAll(Arb.element(60, 90, 120), Arb.list(Arb.int(1..60), 1..12)) { hz, stimuli ->
            val f = frame(hz)
            val timeline = TrialTimeline.of(f, fixationMillis = 500, stimulusFrames = stimuli, maskMillis = 100)
            timeline.itemCount shouldBe stimuli.size + 2
            timeline.phaseOf(0) shouldBe TrialPhase.FIXATION
            (1..stimuli.size).toList().forAll { timeline.phaseOf(it) shouldBe TrialPhase.STIMULUS }
            timeline.phaseOf(timeline.maskItem) shouldBe TrialPhase.MASK
            timeline.plannedStimulusFrames shouldBe stimuli.sum()
            timeline.durationsNanos().toList() shouldBe
                (listOf(timeline.fixationFrames) + stimuli + timeline.maskFrames).map { it * f }
            timeline.scheduler().totalNanos shouldBe timeline.totalFrames * f
            stimuli.indices.toList().forAll { timeline.framesOf(timeline.stimulusItem(it)) shouldBe stimuli[it] }
        }
    }

    "no hay ensayo sin estímulo ni fases de menos de un fotograma" {
        val f = frame(60)
        shouldThrow<IllegalArgumentException> { TrialTimeline(f, 30, emptyList(), 6) }
        shouldThrow<IllegalArgumentException> { TrialTimeline(f, 30, listOf(0), 6) }
        shouldThrow<IllegalArgumentException> { TrialTimeline(f, 0, listOf(3), 6) }
        shouldThrow<IllegalArgumentException> { TrialTimeline(f, 30, listOf(3), 0) }
        shouldThrow<IllegalArgumentException> { TrialTimeline(0, 30, listOf(3), 6) }
        val timeline = TrialTimeline(f, 30, listOf(3, 4), 6)
        shouldThrow<IllegalArgumentException> { timeline.phaseOf(4) }
        shouldThrow<IllegalArgumentException> { timeline.stimulusItem(2) }
        (0 until timeline.itemCount).map(timeline::framesOf) shouldContainExactly listOf(30, 3, 4, 6)
    }
})
