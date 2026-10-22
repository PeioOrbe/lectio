package app.lectio.feature.profile

import app.lectio.core.model.DrillType
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.UserPreferences
import app.lectio.domain.ChunkPosition
import app.lectio.domain.LibraryEntry
import app.lectio.domain.ReadingRequirement
import app.lectio.domain.TextRequirement
import app.lectio.domain.TrainingPlan
import app.lectio.engine.adaptive.AdaptiveConfig
import app.lectio.engine.adaptive.FatigueAdvice
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

/**
 * Lo que «Entrenar» enseña del plan (docs/07 §7.1–7.2, docs/07 §7.1) y qué sesión sale
 * elegida al entrar (decidido al abrir la fase 6; docs/10 §137c).
 */
class TrainMappingTest : StringSpec({

    "la completa: once pasos en su orden, con su tipo, sus minutos y el número desde 1" {
        val steps = TrainMapping.content(TrainSamples.full()).shouldBeInstanceOf<TrainContent.Ready>().steps
        steps.map { it.kind } shouldContainExactly listOf(
            TrainStepKind.WARMUP,
            TrainStepKind.FIXATION,
            TrainStepKind.VISUAL_FIELD,
            TrainStepKind.RSVP,
            TrainStepKind.QUESTIONS,
            TrainStepKind.RSVP_ORP,
            TrainStepKind.QUESTIONS,
            TrainStepKind.CHUNKED,
            TrainStepKind.LEVEL_TEXT,
            TrainStepKind.QUESTIONS,
            TrainStepKind.RETENTION,
        )
        steps.map { it.number } shouldBe (1..11).toList()
        steps.map { it.plannedSeconds } shouldContainExactly
            listOf(120L, 180L, 180L, 200L, 40L, 200L, 40L, 180L, 240L, 120L, 60L)
    }

    "con un libro elegido se cuentan los pasos que leen otro texto; sin elegir, ninguno" {
        val full = TrainSamples.full()
        TrainMapping.content(full).shouldBeInstanceOf<TrainContent.Ready>().stepsOutsideBook shouldBe 0
        TrainMapping.content(full, bookId = "t").shouldBeInstanceOf<TrainContent.Ready>().stepsOutsideBook shouldBe 0
        TrainMapping.content(full, bookId = "otro").shouldBeInstanceOf<TrainContent.Ready>().stepsOutsideBook shouldBe
            full.steps.count { it.reading != null }
    }

    "el menú del libro: cada texto con sus trozos sin leer, y un elegido que no está se queda sin elegir" {
        val entries = listOf(
            LibraryEntry(TrainSamples.text("a", "Uno"), chunkCount = 8, chunksRead = 3, lastReadAt = null),
            LibraryEntry(TrainSamples.text("b", "Dos"), chunkCount = 1, chunksRead = 0, lastReadAt = null),
        )
        val book = TrainMapping.books(entries, chosenId = "b")
        book.options shouldContainExactly listOf(BookOption("a", "Uno", 5, 8), BookOption("b", "Dos", 1, 1))
        book.selected?.title shouldBe "Dos"
        TrainMapping.books(entries, chosenId = "quitado").selectedId.shouldBeNull()
        TrainMapping.books(entries, chosenId = null).selected.shouldBeNull()
    }

    "cada paso trae lo suyo: la guía, las palabras del nivel, el ejercicio, cuántas preguntas y de qué paso" {
        val steps = TrainMapping.content(TrainSamples.full()).shouldBeInstanceOf<TrainContent.Ready>().steps
        steps[1].guideLevel shouldBe 3
        steps[2].drillType shouldBe DrillType.VISUAL_FIELD
        withClue("los grupos del nivel 2 aplican su palanca: dos palabras (G133)") {
            steps[7].wordsPerFixation shouldBe 2
        }
        steps[8].guideLevel shouldBe 3
        steps[8].forLevel.shouldBeTrue()
        withClue("el paso del nivel que no es un sondeo cuenta para el nivel") {
            steps[8].countsForLevel.shouldBeTrue()
        }
        steps.count { it.forLevel } shouldBe 1
        steps.count { it.countsForLevel } shouldBe 1
        // las preguntas nombran la lectura por su número, no por su índice
        steps[4].questionCount shouldBe 3
        steps[4].aboutNumber shouldBe 4
        steps[9].questionCount shouldBe 6
        steps[9].aboutNumber shouldBe 9
        withClue("la retención es del primero del par") { steps[10].aboutNumber shouldBe 4 }
        // lo que no le toca a un paso no se enseña
        steps[0].guideLevel.shouldBeNull()
        steps[3].guideLevel.shouldBeNull()
        steps[3].wordsPerFixation.shouldBeNull()
        steps[0].text.shouldBeNull()
        steps[0].pace.shouldBeNull()
    }

    "los pasos que leen dicen su texto y su trozo, y el WPM de partida con su procedencia" {
        val steps = TrainMapping.content(TrainSamples.full()).shouldBeInstanceOf<TrainContent.Ready>().steps
        steps[1].text shouldBe StepText("Sobre la memoria", ChunkLabel("Capítulo 2", number = 3, of = 8), 520)
        steps[1].pace shouldBe StepPace(250, fromAdaptive = false, probe = false, fixedInPair = false)
        withClue("los dos del par: el mismo WPM, que no se cambia al leer") {
            steps[3].pace shouldBe StepPace(325, fromAdaptive = true, probe = false, fixedInPair = true)
            steps[5].pace shouldBe StepPace(325, fromAdaptive = true, probe = false, fixedInPair = true)
        }
        steps[7].pace.shouldNotBeNull().fixedInPair.shouldBeFalse()
        steps[8].pace.shouldNotBeNull().fixedInPair.shouldBeFalse()
        steps.filter { it.kind == TrainStepKind.QUESTIONS || it.kind == TrainStepKind.RETENTION }
            .forEach { it.pace.shouldBeNull() }
    }

    "la corta: un ejercicio de procesamiento, un texto completo sin posición y un sondeo que se dice" {
        val steps = TrainMapping.content(TrainSamples.short()).shouldBeInstanceOf<TrainContent.Ready>().steps
        steps.map { it.kind } shouldContainExactly
            listOf(TrainStepKind.WARMUP, TrainStepKind.DRILL, TrainStepKind.LEVEL_TEXT, TrainStepKind.QUESTIONS)
        steps[1].drillType shouldBe DrillType.NUMBER_FLASH
        steps[2].text shouldBe StepText("El faro", chunk = null, wordCount = 720)
        steps[2].pace shouldBe StepPace(345, fromAdaptive = true, probe = true, fixedInPair = false)
        steps[2].guideLevel shouldBe 1
        steps[3].questionCount shouldBe 4
    }

    "el paso del nivel en sondeo sigue siendo el del nivel, pero su comprensión no cuenta (docs/07 §6)" {
        val steps = TrainMapping.content(TrainSamples.short()).shouldBeInstanceOf<TrainContent.Ready>().steps
        steps[2].forLevel.shouldBeTrue()
        steps[2].countsForLevel.shouldBeFalse()
        steps.none { it.countsForLevel }.shouldBeTrue()
    }

    "la palanca de grupos se da por aplicada solo si el plan tiene paso de grupos: la corta de los niveles 2 y 4, no" {
        TrainMapping.content(TrainSamples.full()).shouldBeInstanceOf<TrainContent.Ready>()
            .leverOutsidePlan.shouldBeFalse()
        val shortAtTwo = TrainSamples.short(levelId = 2)
        TrainMapping.content(shortAtTwo).shouldBeInstanceOf<TrainContent.Ready>().leverOutsidePlan.shouldBeTrue()
        withClue("en un nivel cuya palanca no son los grupos, la corta no tiene nada que decir") {
            TrainMapping.content(TrainSamples.short()).shouldBeInstanceOf<TrainContent.Ready>()
                .leverOutsidePlan.shouldBeFalse()
        }
    }

    "sin plan pasa lo que falta tal cual: el texto del nivel, los trozos seguidos del par, o los dos" {
        val requirement = TextRequirement(chunk = true, minWords = 400, maxWords = 600, difficultyAbove = null)
        val pair = ReadingRequirement(chunks = 4, consecutive = 2)
        TrainMapping.content(TrainingPlan.Missing(SessionPlanKind.FULL, Samples.table[1], requirement, pair)) shouldBe
            TrainContent.Missing(Samples.table[1], requirement, pair)
        TrainMapping.content(TrainingPlan.Missing(SessionPlanKind.FULL, Samples.table[3], null, pair)) shouldBe
            TrainContent.Missing(Samples.table[3], null, pair)
        withClue("y si al texto del nivel le falta un trozo porque los demás pasos se llevaron los que había") {
            TrainMapping.content(TrainingPlan.Missing(SessionPlanKind.FULL, Samples.table[1], requirement, null, pair))
                .shouldBeInstanceOf<TrainContent.Missing>().levelTextAfterOthers shouldBe pair
        }
    }

    "sale elegida la de Ajustes; sin racha de fatiga no hay consejo" {
        TrainMapping.choice(UserPreferences(), fatigueStreak = 0, chosen = null).let {
            it.selected shouldBe SessionPlanKind.FULL
            it.preferred shouldBe SessionPlanKind.FULL
            it.fatigueAdvice shouldBe FatigueAdvice.NONE
        }
        TrainMapping.choice(UserPreferences(defaultSessionKind = SessionPlanKind.SHORT), 0, chosen = null)
            .selected shouldBe SessionPlanKind.SHORT
    }

    "con la racha de fatiga en la de acortar, la corta primero, con el consejo y sus números (docs/10 §137c)" {
        val config = AdaptiveConfig()
        val streak = config.fatigueShortenStreak
        TrainMapping.choice(UserPreferences(), streak - 1, chosen = null).selected shouldBe SessionPlanKind.FULL
        TrainMapping.choice(UserPreferences(), streak, chosen = null, config = config) shouldBe SessionChoice(
            selected = SessionPlanKind.SHORT,
            preferred = SessionPlanKind.SHORT,
            fatigueAdvice = FatigueAdvice.SHORTEN_SESSION,
            fatigueStreak = streak,
            fatigueAbove = config.fatigueStreakAbove,
        )
        withClue("si sigue, descansar; y si se entrena, la corta") {
            TrainMapping.choice(UserPreferences(), config.fatigueRestStreak, chosen = null).let {
                it.fatigueAdvice shouldBe FatigueAdvice.REST_TWO_DAYS
                it.selected shouldBe SessionPlanKind.SHORT
            }
        }
    }

    "propone, no obliga: la elegida a mano manda sobre la propuesta, y la propuesta sigue diciéndose" {
        TrainMapping.choice(UserPreferences(), fatigueStreak = 4, chosen = SessionPlanKind.FULL).let {
            it.selected shouldBe SessionPlanKind.FULL
            it.preferred shouldBe SessionPlanKind.SHORT
            it.fatigueAdvice shouldBe FatigueAdvice.SHORTEN_SESSION
        }
    }

    "una posición sin trozos no da etiqueta: «trozo 0 de 5» no dice nada" {
        TrainMapping.chunkLabel(ChunkPosition(index = -1, total = 5, label = "")).shouldBeNull()
        TrainMapping.chunkLabel(ChunkPosition(index = 0, total = 0, label = "")).shouldBeNull()
        TrainMapping.chunkLabel(null).shouldBeNull()
    }
})
