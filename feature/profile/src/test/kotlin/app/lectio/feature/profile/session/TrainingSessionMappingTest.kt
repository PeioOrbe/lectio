package app.lectio.feature.profile.session

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DrillType
import app.lectio.domain.StepDestination
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

/**
 * Del paso que toca a lo que enseña el anfitrión (docs/fase-6-diseno.md §4): «3 de 11 · Campo visual · unos
 * 3 min».
 */
class TrainingSessionMappingTest : StringSpec({
    val steps = SessionFixtures.FULL
    fun card(index: Int) = TrainingSessionMapping.card(StepDestination.of(steps[index], steps.size), "Sobre la memoria")

    "los minutos del plan, redondeados: el par son unos 3, sus preguntas menos de uno, el minuto y medio son 2" {
        TrainingSessionMapping.minutesOf(200_000) shouldBe 3
        TrainingSessionMapping.minutesOf(40_000) shouldBe 1
        TrainingSessionMapping.minutesOf(20_000) shouldBe 0
        TrainingSessionMapping.minutesOf(90_000) shouldBe 2
        TrainingSessionMapping.minutesOf(0).shouldBeNull()
    }

    "el calentamiento se puede saltar y es el paso 1 de 11" {
        val warmup = card(0)
        warmup.skippable shouldBe true
        warmup.index shouldBe 0
        warmup.total shouldBe 11
        warmup.plannedMinutes shouldBe 2
        warmup.textTitle.shouldBeNull()
    }

    "una lectura lleva su texto y el WPM del plan; las del par lo dicen" {
        card(1).let {
            it.kind shouldBe BlockKind.FIXATION
            it.textTitle shouldBe "Sobre la memoria"
            it.targetWpm shouldBe 250
            it.paired shouldBe false
            it.skippable shouldBe false
        }
        card(5).let {
            it.kind shouldBe BlockKind.RSVP_ORP
            it.paired shouldBe true
            it.targetWpm shouldBe 300
        }
        card(8).forLevel shouldBe true
    }

    "el paso de grupos lleva sus palabras por fijación, que es lo que lo nombra; los demás, no" {
        // Con una sola por fijación el paso se presenta palabra a palabra y se llama así (planStepName):
        // el anfitrión decía «Lectura por grupos», que en el nivel 1 es falso (D3 del emulador).
        card(7).let {
            it.kind shouldBe BlockKind.CHUNKED
            it.wordsPerFixation shouldBe SessionFixtures.CONFIG.wordsPerFixation
        }
        card(1).wordsPerFixation.shouldBeNull()
        card(5).wordsPerFixation.shouldBeNull()
    }

    "un ejercicio va por su tipo, sin texto" {
        card(2).drillType shouldBe DrillType.VISUAL_FIELD
        card(2).textTitle.shouldBeNull()
    }

    "unas preguntas dicen de qué lectura, no cuántas; la retención se distingue de las inmediatas" {
        card(4).let {
            it.retention shouldBe false
            it.aboutIndex shouldBe 3
        }
        card(10).let {
            it.retention shouldBe true
            it.aboutIndex shouldBe 3
            it.textTitle.shouldBeNull()
        }
    }
})
