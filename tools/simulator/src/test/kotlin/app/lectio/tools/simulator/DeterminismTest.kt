package app.lectio.tools.simulator

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith

/** El simulador es determinista: misma semilla, mismo CSV. Sin esto, un criterio que falla no se podría depurar. */
class DeterminismTest : StringSpec({

    val sim = SimulationConfig(seeds = 1..2)
    val short = Scenario(Drift.Step(atSession = 30), sessions = 60)

    "misma semilla, mismo CSV" {
        val a = Csv.render(listOf(ClosedLoop(sim).run(ReaderProfiles.NARROW, seed = 5, scenario = short)))
        val b = Csv.render(listOf(ClosedLoop(sim).run(ReaderProfiles.NARROW, seed = 5, scenario = short)))

        a shouldBe b
        a shouldStartWith Csv.HEADER
        a.lines().size shouldBe 60 + 2 // cabecera, 60 filas y la línea vacía del final
    }

    "otra semilla, otro CSV; y otro lector, otro CSV" {
        val base = Csv.render(listOf(ClosedLoop(sim).run(ReaderProfiles.NARROW, seed = 5, scenario = short)))

        Csv.render(listOf(ClosedLoop(sim).run(ReaderProfiles.NARROW, seed = 6, scenario = short))) shouldNotBe base
        Csv.render(listOf(ClosedLoop(sim).run(ReaderProfiles.WIDE, seed = 5, scenario = short))) shouldNotBe base
    }

    "el CSV lleva el escenario, el sondeo y la verdad con punto decimal" {
        val csv = Csv.render(listOf(ClosedLoop(sim).run(ReaderProfiles.NARROW, seed = 1, scenario = short)))

        csv shouldContain "estrecha,1,escalon,1,"
        // La sostenible verdadera de la estrecha, 393,1, y tras el escalón el 15 % más: 452,0.
        csv shouldContain ",393.1,"
        csv shouldContain ",452.0,"
        csv shouldContain "CURVE"
    }

    "la evaluación entera también: dos pasadas dan los mismos veredictos" {
        val options =
            Options(
                seeds = 1,
                sessions = Evaluation.minimumSessions(CriteriaConfig()),
                profiles = listOf(ReaderProfiles.NARROW),
            )
        val a = Simulate.run(options)
        val b = Simulate.run(options)

        a.output shouldBe b.output
    }
})
