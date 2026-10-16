package app.lectio.feature.experiments

import app.lectio.core.model.ExperimentMetric
import app.lectio.core.model.ReadingMode
import app.lectio.domain.ExperimentPlan
import app.lectio.domain.ExperimentSlotProblem
import app.lectio.domain.OtherDeviceNote
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

/**
 * Lo que la pantalla del informe enseña de lo que `experimentReportOf` ya calculó (docs/08 §3.2).
 *
 * **Aquí no se comprueba ninguna aritmética**: la diferencia, la dispersión y el veredicto son de
 * `:engine:metrics` y tienen sus tests allí. Lo que se comprueba es lo que la pantalla no puede hacer
 * mal sin faltar a la verdad: que las cinco filas estén siempre, que una condición sin sesiones no
 * traiga un cero, que la fila que no compara se enseñe igual y que la siguiente plaza sea la de este
 * experimento y no la de otro.
 */
class RunMappingTest : StringSpec({

    "las cinco medidas están siempre, y en el orden de docs/08 §3.2" {
        // El de la tabla del documento, que **no** es el del enum: `ExperimentMetric` se guarda por su
        // nombre y su orden es el de cuándo se añadió cada medida, así que reordenarlo invalidaría datos
        // ya escritos. El valor esperado se escribe aquí como lo escribe §3.2, y no leyéndolo del enum:
        // un test que lee el código no prueba nada (.claude/rules/tests.md).
        val rows = RunMapping.rows(RunSamples.report())
        rows.map { it.metric } shouldContainExactly listOf(
            ExperimentMetric.ACHIEVED_WPM,
            ExperimentMetric.COMPREHENSION_RAW,
            ExperimentMetric.EFFECTIVE_WPM,
            ExperimentMetric.BACKTRACKS_PER_100_WORDS,
            ExperimentMetric.VISUAL_FATIGUE,
        )
    }

    "el WPM real y su comprensión salen del mismo informe: no se puede pintar uno sin el otro" {
        val rows = RunMapping.rows(RunSamples.report(rows = RunSamples.measuredRows()))
        withClue("regla 2 de CLAUDE.md: ningún WPM de resultado se enseña sin su comprensión") {
            rows.any { it.metric == ExperimentMetric.ACHIEVED_WPM } shouldBe true
            rows.any { it.metric == ExperimentMetric.COMPREHENSION_RAW } shouldBe true
        }
    }

    "una condición sin sesiones no trae media: es nula y no un cero" {
        val rows = RunMapping.rows(RunSamples.report())
        val effective = rows.first { it.metric == ExperimentMetric.EFFECTIVE_WPM }
        withClue("un cero se leería como una velocidad de cero, y aquí no se midió nada") {
            effective.first.mean.shouldBeNull()
            effective.second.mean.shouldBeNull()
        }
        effective.first.sessions shouldBe 0
    }

    "cada celda dice sobre cuántas sesiones va, que es su denominador" {
        val rows = RunMapping.rows(RunSamples.report(rows = RunSamples.measuredRows(sessions = 4)))
        val comprehension = rows.first { it.metric == ExperimentMetric.COMPREHENSION_RAW }
        comprehension.first.sessions shouldBe 4
        comprehension.second.sessions shouldBe 4
        comprehension.first.mean.shouldNotBeNull() shouldBe (0.84 plusOrMinus TOLERANCE)
    }

    "la fila que no compara entre estas dos condiciones viene sin números y se enseña igual" {
        val report = RunSamples.report(
            rows = RunSamples.rows(
                values = mapOf(ExperimentMetric.EFFECTIVE_WPM to (listOf(300.0, 310.0) to listOf(290.0, 295.0))),
                notComparable = setOf(ExperimentMetric.BACKTRACKS_PER_100_WORDS),
            ),
        )
        val backtracks = RunMapping.rows(report).first { it.metric == ExperimentMetric.BACKTRACKS_PER_100_WORDS }
        withClue("la fila existe y aquí no dice nada; si faltara se leería como «no se midió»") {
            backtracks.comparable.shouldBeFalse()
            backtracks.first.mean.shouldBeNull()
            backtracks.difference.shouldBeNull()
            backtracks.dispersion.shouldBeNull()
        }
    }

    "con sesiones en una sola condición hay medida y no hay con qué comparar, que son dos cosas" {
        val report = RunSamples.report(
            done = 2,
            rows = RunSamples.rows(
                values = mapOf(ExperimentMetric.EFFECTIVE_WPM to (listOf(300.0, 310.0) to emptyList<Double>())),
            ),
        )
        withClue("decir «no hay datos» de unas lecturas que sí se midieron es el error simétrico de P1") {
            RunMapping.anySession(RunMapping.rows(report)).shouldBeTrue()
        }
        report.hasData.shouldBeFalse()
    }

    "sin ninguna sesión medida no hay tabla que enseñar" {
        RunMapping.anySession(RunMapping.rows(RunSamples.report())).shouldBeFalse()
    }

    "las plazas de cada condición se cuentan de las plazas que hay" {
        val run = ExperimentSamples.run()
        val perArm = RunMapping.perArm(ExperimentSamples.slots(), run.arms)
        perArm.first shouldBe ExperimentSamples.TOTAL_SLOTS / 2
        perArm.second shouldBe ExperimentSamples.TOTAL_SLOTS / 2
    }

    "la plaza que toca se numera desde uno, y la base la guarda desde cero" {
        val run = ExperimentSamples.run()
        val next = RunMapping.next(RunSamples.readyPlan(run, sessionIndex = 4), run.id, ExperimentSamples.TOTAL_SLOTS)
        val ready = next.shouldBeInstanceOf<NextSession.Ready>()
        ready.sessionNumber shouldBe 5
        ready.totalSessions shouldBe ExperimentSamples.TOTAL_SLOTS
        ready.arm shouldBe ReadingMode.RSVP.name
    }

    "la plaza de otro experimento no se enseña como si fuera de este" {
        val other = ExperimentSamples.run(id = "otro")
        RunMapping.next(ExperimentPlan.AllSlotsRead(other), "exp-1", ExperimentSamples.TOTAL_SLOTS).shouldBeNull()
        RunMapping.next(null, "exp-1", ExperimentSamples.TOTAL_SLOTS).shouldBeNull()
    }

    "sin plazas sin cumplir, lo que queda es cerrar" {
        val run = ExperimentSamples.run()
        val next = RunMapping.next(ExperimentPlan.AllSlotsRead(run), run.id, ExperimentSamples.TOTAL_SLOTS)
        next.shouldBeInstanceOf<NextSession.AllRead>().totalSessions shouldBe ExperimentSamples.TOTAL_SLOTS
    }

    "una plaza que no se puede leer viaja con su motivo, y no se salta" {
        val run = ExperimentSamples.run()
        val slot = ExperimentSamples.slots().first()
        val plan = ExperimentPlan.Missing(run, slot, ExperimentSlotProblem.NO_UNUSED_CURATED_VARIANT)
        val next = RunMapping.next(plan, run.id, ExperimentSamples.TOTAL_SLOTS)
        next.shouldBeInstanceOf<NextSession.Blocked>().problem shouldBe
            ExperimentSlotProblem.NO_UNUSED_CURATED_VARIANT
    }

    "lo que congeló el preregistro viaja tal cual, sin interpretarse" {
        val run = ExperimentSamples.run()
        val frozen = RunMapping.frozen(run)
        frozen.hypothesis shouldBe run.hypothesis
        frozen.genre shouldBe run.genre
        frozen.targetWpm shouldBe run.targetWpm
        frozen.chunkWordsPerFixation shouldBe run.chunkWordsPerFixation
        frozen.deviceModel shouldBe run.deviceModel
    }

    // docs/10 §14a: un experimento vale en un solo móvil. Lo que el informe apartó llega a la pantalla tal
    // cual, para que la línea que lo dice salga; sin lecturas de otro móvil no llega nada que pintar.
    "las lecturas de otro móvil llegan a la pantalla, y sin ninguna no hay nada que decir" {
        val other = OtherDeviceNote(count = 2, models = listOf("Google Pixel 6"))
        val withOther = RunMapping.content(RunSamples.report(otherDevice = other), ExperimentSamples.slots(), null)
        withOther.otherDevice shouldBe other
        withOther.otherDevice.any.shouldBeTrue()
        val without = RunMapping.content(RunSamples.report(), ExperimentSamples.slots(), null)
        without.otherDevice.any.shouldBeFalse()
    }
})

/** Las medias son sumas de decimales: se comparan con margen, no con igualdad exacta. */
private const val TOLERANCE = 1e-9
