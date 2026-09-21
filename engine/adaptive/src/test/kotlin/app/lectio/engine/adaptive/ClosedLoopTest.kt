package app.lectio.engine.adaptive

import app.lectio.engine.metrics.corrected
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.shouldBe
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.random.Random

/**
 * Un lector sintético mínimo, solo para encadenar el motor: acierta cada ítem con la probabilidad
 * bruta `0,25 + 0,75·C(w)` (docs/04 §6.1). El de verdad, con perfiles, deriva y los criterios de
 * §6.5, vive en `:tools:simulator`.
 */
private class SimulatedReader(
    private val curve: CurveParams,
    private val random: Random,
) {
    fun read(
        wpm: Int,
        probe: Boolean,
    ): Pair<Observation, Double> {
        val p = 0.25 + 0.75 * CurveSolver.predict(curve, wpm.toDouble())
        val hits = (1..ITEMS).count { random.nextDouble() < p }
        val raw = hits.toDouble() / ITEMS
        return Observation(wpm.toDouble(), corrected(raw, 4), ITEMS.toDouble(), probe) to raw
    }

    companion object {
        const val ITEMS = 6
    }
}

/** Lo que deja cada sesión encadenada: el objetivo antes y después, el motivo y si la curva gobernaba. */
private data class Step(
    val targetBefore: Int,
    val targetAfter: Int,
    val reason: AdjustmentReason,
    val curveActive: Boolean,
)

/**
 * El motor en lazo cerrado, como lo encadenará `:domain`: cada sesión lee al objetivo que dejó la
 * anterior —o al WPM de sondeo cuando toca— y `update` recibe el historial con la observación nueva
 * al final. Aquí solo se prueban las invariantes **del motor** en ese encadenamiento; los tres
 * criterios de aceptación de docs/04 §6.5 —converge, no oscila, sigue la deriva— los mide
 * `SimulatorAcceptanceTest` en `:tools:simulator`, sobre lectores con perfil y deriva, y es el que
 * bloquea (docs/10 §159a). Antes de que existiera el simulador, esa medida vivía en este fichero.
 */
class ClosedLoopTest : StringSpec({

    val config = AdaptiveConfig()
    val controller = AdaptiveController(config)
    val snapshot = Fixtures.snapshot
    val sessions = 60

    /** Tres lectores: transición media, estrecha y ancha. */
    val readers = listOf(CurveParams(0.92, 500.0, 40.0), CurveParams(0.90, 450.0, 25.0), CurveParams(0.95, 600.0, 60.0))

    fun simulate(
        curve: CurveParams,
        seed: Int,
        baseline: Int = 280,
    ): List<Step> {
        val reader = SimulatedReader(curve, Random(seed))
        var state = AdaptiveState.fromBaseline(baseline, snapshot.comprehensionTarget, config)
        val observations = mutableListOf<Observation>()
        val sustainables = mutableListOf<Int>()
        var probeNext = false
        var probeWpm: Int? = null
        return List(sessions) {
            val wpm = if (probeNext) probeWpm!! else state.currentTargetWpm
            val (obs, raw) = reader.read(wpm, probe = probeNext)
            observations += obs
            val out = controller.update(
                state,
                SessionReport(snapshot, listOf(obs), raw, null),
                BucketHistory(observations.takeLast(config.window), sustainables.toList(), emptyList()),
            )
            state = out.state
            sustainables += state.sustainableWpm
            probeNext = out.adjustment.probeNext
            probeWpm = out.adjustment.probeWpm
            Step(
                out.adjustment.targetBefore,
                out.adjustment.targetAfter,
                out.adjustment.reason,
                out.adjustment.curveActive,
            )
        }
    }

    "encadenado, el objetivo nunca se aleja más del 15 % del anterior ni sale de los límites del lector" {
        // docs/10 §88b, sesión a sesión y venga de donde venga la propuesta: reglas, curva o sondeo.
        readers.forEach { curve ->
            (1..3).forEach { seed ->
                simulate(curve, seed).forEach { step ->
                    withClue(
                        "lector $curve, semilla $seed, ${step.targetBefore} → ${step.targetAfter} (${step.reason})",
                    ) {
                        val low =
                            maxOf(ceil(step.targetBefore * (1 - config.maxStepFraction)).toInt(), config.minTargetWpm)
                        val high =
                            minOf(floor(step.targetBefore * (1 + config.maxStepFraction)).toInt(), snapshot.maxWpm)
                        step.targetAfter shouldBeInRange low..high
                        (
                            abs(
                                step.targetAfter - step.targetBefore,
                            ).toDouble() / step.targetBefore
                            ) shouldBeLessThanOrEqual
                            config.maxStepFraction
                    }
                }
            }
        }
    }

    "la curva gobierna desde la octava observación, y antes las reglas" {
        // docs/10 §87b. Con una observación por sesión, la octava sesión es la primera con curva.
        val steps = simulate(readers.first(), seed = 1)
        val rules = setOf(AdjustmentReason.RULE_INCREASE, AdjustmentReason.RULE_HOLD, AdjustmentReason.RULE_DECREASE)

        steps.take(config.minObservationsForCurve - 1).forEach { step ->
            step.curveActive shouldBe false
            rules shouldContain step.reason
        }
        steps.drop(config.minObservationsForCurve - 1).forEach { step ->
            withClue("con la curva activa el motivo es de curva o de sondeo: ${step.reason}") {
                step.curveActive shouldBe true
                (step.reason in rules) shouldBe false
            }
        }
    }

    "el lazo es determinista: misma semilla, misma trayectoria; otra semilla, otra" {
        simulate(readers.first(), seed = 7) shouldBe simulate(readers.first(), seed = 7)
        (simulate(readers.first(), seed = 7) == simulate(readers.first(), seed = 8)) shouldBe false
    }
})
