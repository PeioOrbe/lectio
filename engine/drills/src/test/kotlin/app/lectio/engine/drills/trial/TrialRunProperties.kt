package app.lectio.engine.drills.trial

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.common.ExperimentalKotest
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.math.abs
import kotlin.random.Random

/**
 * El criterio de aceptación de la fase 6 (docs/08 §8): «ningún estímulo que se desvía un fotograma
 * pasa sin quedar marcado». Con un display simulado como el de `FrameSimulationProperties` de
 * :engine:scheduling —el fotograma k llega en `k·F`, con o sin ±0,5 ms de ruido, y algunos no llegan—
 * y una verdad calculada aparte: lo que la pantalla enseña en cada refresco es lo que decidió el
 * último fotograma que llegó, así que un fotograma perdido deja en pantalla lo anterior.
 */
@OptIn(ExperimentalKotest::class) // checkAll con PropTestConfig, que fija las iteraciones
class TrialRunProperties : StringSpec({
    val config = PropTestConfig(iterations = 300)
    val rates = Arb.element(60, 90, 120)
    val single = Arb.int(1..60)
    val series = Arb.list(Arb.int(1..8), 1..10)

    "con vsync perfecto, cada estímulo dura exactamente lo pedido y nada se marca" {
        checkAll(config, rates, single) { hz, frames ->
            val sim = simulate(timeline(hz, listOf(frames)))
            sim.timing.flags shouldBe emptySet()
            sim.timing.flagReason.shouldBeNull()
            sim.timing.stimulusShownFrames shouldBe listOf(frames)
            sim.timing.stimulusNanos shouldBe frames * sim.frame
            sim.timing.shownMaskFrames shouldBe sim.timeline.maskFrames
            sim.timing.maskNanos shouldBe sim.timeline.maskFrames * sim.frame
            // la fijación: todos sus fotogramas, a un periodo exacto
            sim.timing.fixationIntervalsNanos shouldBe List(sim.timeline.fixationFrames - 1) { sim.frame }
        }
    }

    "con ±0,5 ms de ruido en las marcas de vsync, tampoco: el ruido no cambia el redondeo" {
        checkAll(config, rates, series, Arb.long()) { hz, frames, seed ->
            val sim = simulate(timeline(hz, frames), noise = Random(seed))
            withClue("a $hz Hz, ${sim.timing}") {
                sim.timing.flagged.shouldBeFalse()
                sim.timing.stimulusShownFrames shouldBe frames
                sim.timing.shownStimulusFrames shouldBe frames.sum()
            }
        }
    }

    "si se pierde el fotograma que enseña el estímulo, queda marcado: más corto o sin ver" {
        checkAll(config, rates, single, Arb.long()) { hz, frames, seed ->
            val t = timeline(hz, listOf(frames))
            val sim = simulate(t, noise = Random(seed), dropped = setOf(t.fixationFrames.toLong()))
            sim.timing.flagged.shouldBeTrue()
            if (frames == 1) {
                sim.timing.flags shouldContain TrialFlag.STIMULUS_NOT_SHOWN
            } else {
                sim.timing.flags shouldContain TrialFlag.STIMULUS_DURATION
                sim.timing.stimulusShownFrames shouldBe listOf(frames - 1)
            }
        }
    }

    "si se pierde el que lo quita, se vio un fotograma de más y queda marcado" {
        checkAll(config, rates, single, Arb.long()) { hz, frames, seed ->
            val t = timeline(hz, listOf(frames))
            val offset = (t.fixationFrames + frames).toLong()
            val sim = simulate(t, noise = Random(seed), dropped = setOf(offset))
            sim.timing.flags shouldContain TrialFlag.STIMULUS_DURATION
            sim.timing.stimulusShownFrames shouldBe listOf(frames + 1)
            // y la máscara, que empezó tarde, duró uno menos
            sim.timing.flags shouldContain TrialFlag.SHORT_MASK
        }
    }

    "un fotograma perdido con el estímulo ya en pantalla no lo desvía: sigue viéndose, y no se marca" {
        checkAll(config, rates, Arb.int(3..60), Arb.long()) { hz, frames, seed ->
            val t = timeline(hz, listOf(frames))
            val inside = t.fixationFrames + 1 + Random(seed).nextInt(frames - 2)
            val sim = simulate(t, noise = Random(seed), dropped = setOf(inside.toLong()))
            sim.timing.flagged.shouldBeFalse()
            sim.timing.stimulusShownFrames shouldBe listOf(frames)
        }
    }

    "en una serie, un fotograma perdido entre dos estímulos se marca aunque la suma cuadre" {
        checkAll(config, rates, Arb.list(Arb.int(2..8), 2..10), Arb.long()) { hz, frames, seed ->
            val t = timeline(hz, frames)
            val boundary = Random(seed).nextInt(1, frames.size)
            val tick = t.fixationFrames + frames.take(boundary).sum()
            val sim = simulate(t, noise = Random(seed), dropped = setOf(tick.toLong()))
            sim.timing.flags shouldContain TrialFlag.STIMULUS_DURATION
            sim.timing.shownStimulusFrames shouldBe frames.sum()
            sim.timing.stimulusShownFrames[boundary - 1] shouldBe frames[boundary - 1] + 1
            sim.timing.stimulusShownFrames[boundary] shouldBe frames[boundary] - 1
        }
    }

    "con fotogramas perdidos al azar, se marca justo cuando la pantalla se desvió de lo pedido" {
        checkAll(PropTestConfig(iterations = 1_000), rates, series, Arb.element(0.05, 0.2), Arb.long()) {
                hz,
                frames,
                loss,
                seed,
            ->
            val t = timeline(hz, frames)
            val random = Random(seed)
            val dropped = (1L..t.totalFrames + 20L).filter { random.nextDouble() < loss }.toSet()
            val sim = simulate(t, noise = random, dropped = dropped)
            val truth = sim.truth
            val deviated = truth.stimulus != frames || truth.mask < t.maskFrames
            withClue("pedido $frames, visto ${truth.stimulus}, máscara ${truth.mask}; midió ${sim.timing}") {
                sim.timing.flagged shouldBe deviated
                if (!deviated) sim.timing.stimulusShownFrames shouldBe frames
                truth.stimulus.forEachIndexed { i, seen ->
                    if (seen == 0) sim.timing.flags shouldContain TrialFlag.STIMULUS_NOT_SHOWN
                    if (seen != 0 && seen != frames[i]) sim.timing.flags shouldContain TrialFlag.STIMULUS_DURATION
                }
            }
        }
    }

    "si el display va a otro ritmo que el declarado, se marca justo cuando una exposición no dura lo pedido" {
        // (declarado, real): cambios de modo con razón no entera, en los dos sentidos
        val pairs = Arb.element(60 to 90, 60 to 50, 60 to 48, 120 to 144, 90 to 60, 144 to 120)
        checkAll(PropTestConfig(iterations = 1_000), pairs, series) { (declared, real), frames ->
            val t = timeline(declared, frames)
            val refresh = 1_000_000_000L / real
            val sim = simulate(t, refreshNanos = refresh)
            val tolerance = TrialRun.CADENCE_TOLERANCE_NANOS
            val stimulusOff = sim.truth.stimulus.zip(frames).any { (seen, asked) ->
                abs(seen * refresh - asked * t.frameNanos) > tolerance
            }
            val maskShort = sim.truth.mask * refresh < t.maskFrames * t.frameNanos - tolerance
            val seen = sim.truth.stimulus
            withClue("a $real Hz declarado a $declared: pedido $frames, visto $seen; midió ${sim.timing}") {
                sim.timing.flagged shouldBe (stimulusOff || maskShort)
                if (stimulusOff) sim.timing.flags shouldContain TrialFlag.STIMULUS_DURATION
                if (maskShort) sim.timing.flags shouldContain TrialFlag.SHORT_MASK
            }
        }
    }

    "declarado a 60 Hz y yendo a 90, 3 fotogramas redondean a 3 pero duran 44,4 ms: se marca" {
        val t = timeline(60, listOf(3))
        val sim = simulate(t, refreshNanos = 1_000_000_000L / 90)
        sim.timing.stimulusShownFrames shouldBe listOf(3) // el redondeo no lo ve
        sim.timing.stimulusNanos shouldBe 4 * (1_000_000_000L / 90)
        sim.timing.flags shouldContain TrialFlag.STIMULUS_DURATION
    }

    "una pausa marca el ensayo aunque se reanude y todo dure lo pedido; no deja intervalos falsos" {
        checkAll(config, rates, single, Arb.long()) { hz, frames, seed ->
            val t = timeline(hz, listOf(frames))
            val pauseAt = Random(seed).nextLong(1L, t.totalFrames.toLong())
            val sim = simulate(t, pauseAtTick = pauseAt)
            sim.timing.flags shouldContain TrialFlag.PAUSED
            sim.timing.fixationIntervalsNanos.all { it == sim.frame }.shouldBeTrue()
        }
    }

    "un resume() sin pause() antes no cambia lo que se ve ni lo que se mide" {
        checkAll(config, rates, single, Arb.long()) { hz, frames, seed ->
            val t = timeline(hz, listOf(frames))
            // con el estímulo en pantalla: un efecto de ciclo de vida que reanuda sin haber pausado
            val at = t.fixationFrames + Random(seed).nextLong(0L, frames.toLong())
            val sim = simulate(t, spuriousResumeAtTick = at)
            withClue("resume suelto en el refresco $at; vio ${sim.truth.stimulus}, midió ${sim.timing}") {
                sim.truth.stimulus shouldBe listOf(frames)
                sim.timing.flagged.shouldBeFalse()
                sim.timing.stimulusShownFrames shouldBe listOf(frames)
            }
        }
    }

    "un ensayo abandonado a mitad queda marcado como interrumpido" {
        checkAll(config, rates, single, Arb.long()) { hz, frames, seed ->
            val t = timeline(hz, listOf(frames))
            val stopAt = Random(seed).nextLong(0L, t.totalFrames.toLong())
            val sim = simulate(t, stopAfterTick = stopAt)
            sim.timing.flags shouldContain TrialFlag.INTERRUPTED
            sim.timing.flags shouldContain TrialFlag.SHORT_MASK
            sim.run.finished.shouldBeFalse()
        }
    }

    "el tiempo de respuesta cuenta desde el fotograma en que terminó la máscara" {
        val t = timeline(60, listOf(5))
        val sim = simulate(t)
        val end = START + t.totalFrames * sim.frame
        sim.run.endFrameNanos shouldBe end
        sim.run.responseMillis(end + 734_500_000L) shouldBe 734L
        shouldThrow<IllegalArgumentException> { sim.run.responseMillis(end - 1) }
        shouldThrow<IllegalStateException> { TrialRun(t).responseMillis(end) }
        TrialRun(t).endFrameNanos shouldBe TrialRun.NOT_ENDED
    }

    "los motivos van por su nombre y en un orden fijo" {
        val t = timeline(60, listOf(1))
        // tras reanudar, el primer fotograma vuelve a fijar el origen: el refresco k enseña el
        // instante k − 1, así que el estímulo cae en el refresco 31 y es el que se pierde
        val sim = simulate(t, pauseAtTick = 5, dropped = setOf(t.fixationFrames + 1L))
        sim.timing.flagReason shouldBe "PAUSED,STIMULUS_NOT_SHOWN"
        sim.timing.flags shouldNotContain TrialFlag.INTERRUPTED
    }
}) {
    /** Lo que la pantalla enseñó de verdad, en refrescos: por estímulo y la máscara. */
    class Truth(
        val stimulus: List<Int>,
        val mask: Int,
    )

    class Sim(
        val timeline: TrialTimeline,
        val run: TrialRun,
        val timing: TrialTiming,
        val truth: Truth,
    ) {
        val frame: Long get() = timeline.frameNanos
    }

    companion object {
        const val START = 7_000_000_000L
        const val JITTER = 500_000L

        fun timeline(
            hz: Int,
            stimuli: List<Int>,
        ) = TrialTimeline.of(1_000_000_000L / hz, 500, stimuli, 100)

        /**
         * Corre el ensayo en un display cuyo refresco k llega en `START + k·R` (más ruido de hasta
         * ±0,5 ms si hay [noise]), con R = [refreshNanos], el periodo declarado si no se dice otro;
         * los refrescos de [dropped] no llegan a la app. Con [pauseAtTick],
         * el ensayo se pausa en ese refresco y se reanuda dos segundos después; con [stopAfterTick],
         * se abandona; con [spuriousResumeAtTick], se llama a `resume()` sin haber pausado. La verdad
         * sale de los refrescos que llegaron, no del registro.
         */
        @Suppress("LongParameterList") // cada avería del display con su nombre; el test pone solo las suyas
        fun simulate(
            timeline: TrialTimeline,
            noise: Random? = null,
            dropped: Set<Long> = emptySet(),
            pauseAtTick: Long? = null,
            stopAfterTick: Long? = null,
            spuriousResumeAtTick: Long? = null,
            refreshNanos: Long = timeline.frameNanos,
        ): Sim {
            val run = TrialRun(timeline)
            val f = refreshNanos
            val shownAt = ArrayList<Pair<Long, Int>>() // (refresco, ítem) de cada fotograma que llegó
            var pausedFor = 0L
            var k = 0L
            var ended = false // el ensayo terminó o se abandonó
            while (!ended && k < MAX_TICKS) {
                if (k !in dropped) {
                    val jitter = noise?.nextLong(-JITTER, JITTER + 1) ?: 0L
                    val item = run.onFrame(START + k * f + jitter + pausedFor)
                    shownAt += k to item
                    ended = item < 0
                    if (!ended && k == pauseAtTick) {
                        run.pause()
                        run.onFrame(START + (k + 1) * f + pausedFor) // el fotograma que llega tras pausar
                        pausedFor += 2_000_000_000L
                        run.resume()
                    }
                    if (!ended && k == spuriousResumeAtTick) run.resume()
                }
                ended = ended || k == stopAfterTick
                k++
            }
            return Sim(timeline, run, run.evaluate(), truthOf(timeline, shownAt))
        }

        /** Refrescos en que la pantalla enseñó cada ítem: lo decidido por el último fotograma que llegó. */
        private fun truthOf(
            timeline: TrialTimeline,
            shownAt: List<Pair<Long, Int>>,
        ): Truth {
            val counts = IntArray(timeline.itemCount)
            for (i in 0 until shownAt.size - 1) {
                val (tick, item) = shownAt[i]
                if (item >= 0) counts[item] += (shownAt[i + 1].first - tick).toInt()
            }
            val last = shownAt.last()
            if (last.second >= 0) counts[last.second] = -1 // sin terminar: no se sabe cuánto
            return Truth(
                stimulus = timeline.stimulusFrames.indices.map { counts[timeline.stimulusItem(it)] },
                mask = counts[timeline.maskItem],
            )
        }

        private const val MAX_TICKS = 10_000L
    }
}
