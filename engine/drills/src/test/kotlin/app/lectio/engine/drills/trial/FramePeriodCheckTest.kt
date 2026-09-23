package app.lectio.engine.drills.trial

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.common.ExperimentalKotest
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

/**
 * La comprobación del periodo real de una pasada (`drill_result.timingValid`): la mediana de los
 * intervalos entre fotogramas de las fijaciones frente al periodo declarado, con un 2 % de tolerancia.
 */
@OptIn(ExperimentalKotest::class) // checkAll con PropTestConfig, que fija las iteraciones
class FramePeriodCheckTest : StringSpec({
    val frame60 = 16_666_666L

    "la mediana: el central, o la media de los dos centrales" {
        FramePeriodCheck.median(listOf(5L, 1L, 3L)) shouldBe 3L
        FramePeriodCheck.median(listOf(4L, 1L, 3L, 2L)) shouldBe 2L // (2 + 3) / 2, hacia abajo
        FramePeriodCheck.median(listOf(-3L, -1L)) shouldBe -2L
        shouldThrow<IllegalArgumentException> { FramePeriodCheck.median(emptyList()) }
    }

    "filas: el periodo declarado pasa; un 1,5 % de más también; un 2,5 % o el doble, no" {
        fun verdict(period: Long) = FramePeriodCheck.evaluate(List(40) { period }, frame60)
        verdict(frame60).valid.shouldBeTrue()
        verdict(frame60 * 1_015 / 1_000).valid.shouldBeTrue()
        verdict(frame60 * 985 / 1_000).valid.shouldBeTrue()
        verdict(frame60 * 1_025 / 1_000).valid.shouldBeFalse()
        verdict(frame60 / 2).valid.shouldBeFalse() // un display a 120 Hz declarado a 60
        verdict(frame60 * 2).valid.shouldBeFalse() // uno a 30 Hz, o que pierde uno de cada dos
        verdict(frame60 * 1_025 / 1_000).relativeDeviation!! shouldBe (0.025 plusOrMinus 1e-6)
    }

    "sin bastantes intervalos no se afirma nada" {
        FramePeriodCheck.evaluate(List(19) { frame60 }, frame60).valid.shouldBeFalse()
        FramePeriodCheck.evaluate(List(20) { frame60 }, frame60).valid.shouldBeTrue()
        FramePeriodCheck.evaluate(emptyList(), frame60).let {
            it.valid.shouldBeFalse()
            it.medianIntervalNanos.shouldBeNull()
            it.relativeDeviation.shouldBeNull()
        }
        shouldThrow<IllegalArgumentException> { FramePeriodCheck.evaluate(listOf(1L), 0L) }
    }

    "una pasada simulada con ±0,5 ms de ruido y algún fotograma perdido es válida" {
        checkAll(PropTestConfig(iterations = 200), Arb.element(60, 90, 120), Arb.long()) { hz, seed ->
            val declared = 1_000_000_000L / hz
            val intervals = fixationIntervals(trials = 10, declared, real = declared, Random(seed), loss = 0.05)
            val verdict = FramePeriodCheck.evaluate(intervals, declared)
            withClue("a $hz Hz la mediana fue ${verdict.medianIntervalNanos}") { verdict.valid.shouldBeTrue() }
        }
    }

    "si el display va a otro ritmo, la pasada no vale aunque ningún ensayo se marque" {
        checkAll(
            PropTestConfig(iterations = 200),
            Arb.element(60, 90, 120),
            Arb.element(0.95, 1.05, 0.5, 2.0),
            Arb.long(),
        ) {
                hz,
                ratio,
                seed,
            ->
            val declared = 1_000_000_000L / hz
            val real = (declared * ratio).toLong()
            val intervals = fixationIntervals(trials = 10, declared, real, Random(seed), loss = 0.0)
            FramePeriodCheck.evaluate(intervals, declared).valid.shouldBeFalse()
        }
    }
}) {
    companion object {
        /**
         * Los intervalos de las fijaciones de [trials] ensayos presentados en un display de periodo
         * [real] (con ±0,5 ms de ruido y una fracción [loss] de fotogramas que no llegan) cuando se
         * declaró [declared].
         */
        fun fixationIntervals(
            trials: Int,
            declared: Long,
            real: Long,
            random: Random,
            loss: Double,
        ): List<Long> {
            val intervals = ArrayList<Long>()
            repeat(trials) {
                val run = TrialRun(TrialTimeline.of(declared, 500, listOf(3), 100))
                var k = 0L
                while (k < 5_000) {
                    if (k == 0L || random.nextDouble() >= loss) {
                        val item = run.onFrame(1_000_000_000L + k * real + random.nextLong(-500_000L, 500_001L))
                        if (item < 0) break
                    }
                    k++
                }
                intervals += run.evaluate().fixationIntervalsNanos
            }
            return intervals
        }
    }
}
