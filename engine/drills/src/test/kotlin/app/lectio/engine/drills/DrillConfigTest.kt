package app.lectio.engine.drills

import app.lectio.core.model.DrillType
import app.lectio.engine.drills.levels.DrillLevels
import app.lectio.engine.drills.levels.OddOneOutLevel
import app.lectio.engine.drills.levels.SymbolFlashLevel
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

/**
 * `DrillConfig` se congela en `drill_result.configJson`: el JSON tiene que ser estable —los mismos
 * campos, en el mismo orden, con sus valores por defecto— y leerse de vuelta igual.
 */
class DrillConfigTest : StringSpec({

    "el JSON de la configuración por defecto del elemento distinto, letra a letra" {
        DrillConfig.defaultFor(DrillType.ODD_ONE_OUT).toJson() shouldBe
            """{"drillType":"ODD_ONE_OUT","level":1,""" +
            """"levelParams":{"kind":"oddOneOut","elements":4,"minWordLength":3,"maxWordLength":5},""" +
            """"staircase":{"unit":"FRAMES","harderWhen":"LOWER","start":150.0,"floor":0.0,"ceiling":500.0,""" +
            """"gridStep":1.0,"initialStep":25.0,"minStepGrids":0.25,"stepDecay":0.5,"discardReversals":2,""" +
            """"minCountedReversals":4,"minTrialsAtBound":5,"maxTrials":70,"maxReversals":16,""" +
            """"maxFlaggedTrials":20,"censoringAlpha":0.05},""" +
            """"fixationMillis":500,"maskMillis":100,"targetAccuracy":0.8,"framePeriodTolerance":0.02,""" +
            """"minFrameIntervals":20,"leftTrialEvery":4,"geometry":null,"generatorVersion":1}"""
    }

    "toda configuración por defecto se lee de vuelta igual, con su geometría" {
        DrillType.entries.forAll { type ->
            (1..DrillLevels.count(type)).toList().forAll { level ->
                val config = DrillConfig.defaultFor(type, level, Fixtures.PHONE)
                DrillConfig.fromJson(config.toJson()) shouldBe config
            }
        }
        DrillConfig.defaultFor(DrillType.VISUAL_FIELD, 3, Fixtures.PHONE).toJson() shouldContain
            """"geometry":{"pxPerMm":16.535433070866144,"eyeDistanceCm":35.0"""
    }

    "un JSON guardado sin los campos que se añadan al final se lee con sus valores por defecto" {
        val saved = DrillConfig.defaultFor(DrillType.NUMBER_FLASH).toJson()
            .replace(""","leftTrialEvery":4,"geometry":null,"generatorVersion":1}""", "}")
        DrillConfig.fromJson(saved) shouldBe DrillConfig.defaultFor(DrillType.NUMBER_FLASH)
    }

    "el nivel tiene que existir y ser del tipo de su ejercicio" {
        shouldThrow<IllegalArgumentException> { DrillConfig.defaultFor(DrillType.ODD_ONE_OUT, 9) }
        shouldThrow<IllegalArgumentException> {
            DrillConfig.defaultFor(DrillType.ODD_ONE_OUT).copy(levelParams = SymbolFlashLevel(150))
        }
        // otros valores del mismo tipo sí: lo que se congela es lo que se usó
        DrillConfig.defaultFor(DrillType.ODD_ONE_OUT).copy(levelParams = OddOneOutLevel(7, 3, 6)).level shouldBe 1
        shouldThrow<IllegalArgumentException> {
            DrillConfig.defaultFor(DrillType.ODD_ONE_OUT).copy(targetAccuracy = 1.0)
        }
        shouldThrow<IllegalArgumentException> { DrillConfig.defaultFor(DrillType.ODD_ONE_OUT).copy(leftTrialEvery = 1) }
        shouldThrow<IllegalArgumentException> { DrillConfig.defaultFor(DrillType.ODD_ONE_OUT).copy(maskMillis = 0) }
        shouldThrow<IllegalArgumentException> {
            DrillConfig.defaultFor(DrillType.ODD_ONE_OUT).copy(generatorVersion = 0)
        }
    }

    "la versión de los generadores se congela, y una pasada solo se hace con la de este código" {
        val current = DrillConfig.defaultFor(DrillType.COUNTING)
        current.generatorVersion shouldBe DrillConfig.GENERATOR_VERSION
        val future = current.copy(generatorVersion = DrillConfig.GENERATOR_VERSION + 1)
        DrillConfig.fromJson(future.toJson()) shouldBe future
        shouldThrow<IllegalArgumentException> { DrillPass(future, 1L, Fixtures.POOL, Fixtures.frameNanosOf(60)) }
    }
})
