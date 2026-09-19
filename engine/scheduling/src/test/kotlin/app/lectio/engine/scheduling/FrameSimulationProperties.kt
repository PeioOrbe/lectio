package app.lectio.engine.scheduling

import app.lectio.engine.rsvp.NaturalParams
import app.lectio.engine.rsvp.RsvpItems
import app.lectio.engine.rsvp.RsvpPlan
import app.lectio.engine.rsvp.TimingMode
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.longs.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

/**
 * El bucle de fotograma del lector con un display simulado: [PresentationClock],
 * [PresentationScheduler] y [TimingRecorder] juntos, como en `withFrameNanos`. Lo que no se puede
 * simular —la cámara a 240 fps— es la verificación en dispositivo de docs/08 §7.
 */
class FrameSimulationProperties : StringSpec({
    val p = NaturalParams()
    val tokenizer = Tokenizer()
    val wpms = Arb.int(100..900)
    val refreshRates = Arb.element(60, 90, 120)
    // textos cortos: a 100 WPM y 120 Hz, 300 palabras ya son 21.600 fotogramas por iteración
    val texts = SpanishText.text(minWords = 60, maxWords = 300)

    fun durations(
        text: String,
        wpm: Int,
    ): LongArray {
        val tokens = tokenizer.tokenize(text)
        return RsvpPlan.build(tokens, RsvpItems.layout(tokens, TimingMode.Natural(p), p), wpm).durationsNanos()
    }

    "con vsync perfecto, cada ítem aparece una vez, en orden, y el bloque es válido" {
        checkAll(SpanishText.config, texts, wpms, refreshRates) { text, wpm, hz ->
            val frame = 1_000_000_000L / hz
            val scheduler = PresentationScheduler(durations(text, wpm), frame)
            val run = simulate(scheduler) { k -> START + k * frame }
            run.items shouldBe (0 until scheduler.itemCount).toList()
            run.report.p95AbsErrorNanos shouldBeLessThanOrEqual frame / 2
            run.report.timingValid.shouldBeTrue()
            run.clock.elapsedNanos shouldBe scheduler.totalNanos
        }
    }

    "con ruido de ±0,5 ms en las marcas de vsync, nada se retrasa un fotograma y sigue siendo válido" {
        checkAll(SpanishText.config, texts, wpms, refreshRates, Arb.long()) { text, wpm, hz, seed ->
            val frame = 1_000_000_000L / hz
            val scheduler = PresentationScheduler(durations(text, wpm), frame)
            val noise = Random(seed)
            val run = simulate(scheduler) { k -> START + k * frame + noise.nextLong(-JITTER, JITTER + 1) }
            run.items shouldBe (0 until scheduler.itemCount).toList()
            // el error de un ítem es el de su instante cuantizado más la diferencia entre dos ruidos
            run.report.maxAbsErrorNanos shouldBeLessThanOrEqual frame / 2 + 2 * JITTER
            run.report.timingValid.shouldBeTrue()
        }
    }

    "si el periodo real difiere del declarado un 0,5 %, no hay deriva: el tiempo es absoluto" {
        checkAll(SpanishText.config, texts, wpms, refreshRates, Arb.element(-5L, 5L)) { text, wpm, hz, perMil ->
            val frame = 1_000_000_000L / hz
            val realFrame = frame + frame * perMil / 1_000
            val scheduler = PresentationScheduler(durations(text, wpm), frame)
            val run = simulate(scheduler) { k -> START + k * realFrame }
            // medio fotograma de cuantización más, como mucho, medio de desfase: nunca más de uno
            run.report.maxAbsErrorNanos shouldBeLessThanOrEqual maxOf(frame, realFrame)
            run.report.timingValid.shouldBeTrue()
        }
    }

    "las pausas no cuentan: al terminar, el tiempo de bloque es el total de la línea temporal" {
        checkAll(SpanishText.config, texts, wpms, refreshRates, Arb.long()) { text, wpm, hz, seed ->
            val frame = 1_000_000_000L / hz
            val scheduler = PresentationScheduler(durations(text, wpm), frame)
            val pauses = Random(seed)
            val run = simulate(scheduler, pauseEvery = { pauses.nextInt(200) == 0 }) { k -> START + k * frame }
            run.clock.elapsedNanos shouldBe scheduler.totalNanos
            run.report.timingValid.shouldBeTrue()
            run.items.zipWithNext().filter { (a, b) -> b != a + 1 }.shouldBeEmpty()
        }
    }
}) {
    /** Lo que deja una simulación: el reloj, el orden de aparición y el informe de timing. */
    class Run(
        val clock: PresentationClock,
        val items: List<Int>,
        val report: TimingReport,
    )

    companion object {
        const val START = 5_000_000_000L
        const val JITTER = 500_000L

        /**
         * Corre el bucle hasta que el bloque termina. [frameTime] da la marca del fotograma k. Si
         * [pauseEvery] dice que sí, el lector se pausa y reanuda 2 s después: el reloj no las cuenta.
         */
        fun simulate(
            scheduler: PresentationScheduler,
            pauseEvery: () -> Boolean = { false },
            frameTime: (Long) -> Long,
        ): Run {
            val recorder = TimingRecorder(scheduler.itemCount, scheduler.frameNanos)
            val clock = PresentationClock(recorder)
            clock.startTramo(scheduler)
            val shown = ArrayList<Int>()
            var pausedFor = 0L
            var k = 0L
            while (true) {
                val item = clock.onFrame(frameTime(k) + pausedFor)
                if (item < 0) break
                if (shown.lastOrNull() != item) shown += item
                if (pauseEvery()) {
                    clock.pause()
                    // Compose entrega un fotograma más antes de parar el bucle: no debe mover nada
                    clock.onFrame(frameTime(k + 1) + pausedFor)
                    pausedFor += 2_000_000_000L
                    clock.resume()
                }
                k++
            }
            return Run(clock, shown, recorder.report())
        }
    }
}
