package app.lectio.engine.scheduling

import app.lectio.engine.rsvp.NaturalParams
import app.lectio.engine.rsvp.RsvpItems
import app.lectio.engine.rsvp.RsvpPlan
import app.lectio.engine.rsvp.TimingMode
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Las invariantes de temporización de docs/08 §6.2, las del criterio de aceptación de la fase 1
 * (docs/08 §8): del texto a las duraciones nominales y de ahí a la línea temporal cuantizada a 60,
 * 90 y 120 Hz.
 *
 * El WPM efectivo se calcula con las palabras que **escribió el generador** (`text.wordCount` en
 * docs/08 §6.2), no con las que cuenta el plan: el plan renormaliza hacia su propio recuento, así
 * que dividir por él solo comprobaría que la bisección converge, y un `layout` que perdiera o
 * duplicara palabras pasaría igual. Por la misma razón, los instantes cuantizados se comparan con
 * la suma acumulada de las duraciones del plan, no con los instantes nominales del propio
 * planificador.
 */
class TimingProperties : StringSpec({
    val p = NaturalParams()
    val natural = TimingMode.Natural(p)
    val tokenizer = Tokenizer()
    val wpms = Arb.int(100..900)
    val refreshRates = Arb.element(60, 90, 120)

    fun plan(
        text: String,
        wpm: Int,
        mode: TimingMode,
    ): RsvpPlan {
        val tokens = tokenizer.tokenize(text)
        return RsvpPlan.build(tokens, RsvpItems.layout(tokens, mode, p), wpm)
    }

    "modo natural: el WPM efectivo se mantiene dentro del ±2 % del nominal" {
        checkAll(SpanishText.config, SpanishText.sample(), wpms) { sample, wpm ->
            val effective = sample.words * 60_000.0 / plan(sample.text, wpm, natural).durationsMillis.sum()
            effective shouldBe (wpm.toDouble() plusOrMinus wpm * 0.02)
        }
    }

    "modo constante: dentro del ±0,5 %" {
        checkAll(SpanishText.config, SpanishText.sample(), wpms) { sample, wpm ->
            val effective = sample.words * 60_000.0 / plan(sample.text, wpm, TimingMode.Constant).durationsMillis.sum()
            effective shouldBe (wpm.toDouble() plusOrMinus wpm * 0.005)
        }
    }

    "tras cuantizar a 60, 90 y 120 Hz el WPM del bloque sigue dentro del ±2 %" {
        // el test que habría detectado el redondeo por duración de docs/02 §2.3
        checkAll(SpanishText.config, SpanishText.sample(), wpms, refreshRates) { sample, wpm, hz ->
            val scheduler = PresentationScheduler(plan(sample.text, wpm, natural).durationsNanos(), 1_000_000_000L / hz)
            val effective = sample.words * 60e9 / scheduler.totalNanos
            effective shouldBe (wpm.toDouble() plusOrMinus wpm * 0.02)
        }
    }

    "y en modo constante, cuantizado, dentro del ±0,5 %" {
        checkAll(SpanishText.config, SpanishText.sample(), wpms, refreshRates) { sample, wpm, hz ->
            val durations = plan(sample.text, wpm, TimingMode.Constant).durationsNanos()
            val scheduler = PresentationScheduler(durations, 1_000_000_000L / hz)
            val effective = sample.words * 60e9 / scheduler.totalNanos
            effective shouldBe (wpm.toDouble() plusOrMinus wpm * 0.005)
        }
    }

    "ningún instante cuantizado se aleja más de medio fotograma del nominal" {
        checkAll(SpanishText.config, SpanishText.text(), wpms, refreshRates) { text, wpm, hz ->
            val plan = plan(text, wpm, natural)
            val frame = 1_000_000_000L / hz
            val scheduler = PresentationScheduler(plan.durationsNanos(), frame)
            // referencia independiente: la suma acumulada de las duraciones del plan
            var nominal = 0.0
            val onsets = LongArray(plan.durationsMillis.size) { i ->
                (nominal * 1e6).roundToLong().also { nominal += plan.durationsMillis[i] }
            }
            // 1 µs de holgura: el planificador suma nanosegundos ya redondeados, la referencia no
            onsets.indices.filter { abs(scheduler.onsetOf(it) - onsets[it]) > frame / 2 + 1_000 }.shouldBeEmpty()
        }
    }
})
