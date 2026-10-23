package app.lectio.engine.drills

import app.lectio.core.model.DrillType
import app.lectio.engine.drills.levels.DrillLevels
import app.lectio.engine.drills.levels.OddOneOutLevel
import app.lectio.engine.drills.levels.SymbolFlashLevel
import app.lectio.engine.drills.staircase.Censoring
import app.lectio.engine.drills.staircase.ParameterUnit
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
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
            """"minFrameIntervals":20,"leftTrialEvery":4,"geometry":null,"generatorVersion":2,"advanceAt":70.0}"""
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
        val full = DrillConfig.defaultFor(DrillType.NUMBER_FLASH).toJson()
        val saved = full.replace(""","leftTrialEvery":4,"geometry":null,"generatorVersion":2,"advanceAt":6.5}""", "}")
        saved shouldNotBe full
        // sin corte de subida guardado, solo sube un umbral censurado en el extremo difícil; y sin versión de
        // los generadores, es de la 1, la primera, no de la de este código
        DrillConfig.fromJson(saved) shouldBe
            DrillConfig.defaultFor(DrillType.NUMBER_FLASH).copy(advanceAt = null, generatorVersion = 1)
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

    "el corte de subida: en ms en las exposiciones, el mismo a cualquier refresco; censurado, según el extremo" {
        fun frames(
            value: Double,
            frameNanos: Long,
            censoring: Censoring = Censoring.NONE,
        ) = DrillThreshold(
            value = value,
            unit = ParameterUnit.FRAMES,
            millis = value * frameNanos / 1e6,
            censoring = censoring,
            censoredAtHardEnd = censoring == Censoring.AT_FLOOR,
            countedReversals = 14,
        )
        val odd = DrillConfig.defaultFor(DrillType.ODD_ONE_OUT) // 70 ms, menos es más difícil
        odd.advanceAt shouldBe 70.0
        odd.reachesAdvance(frames(4.0, Fixtures.frameNanosOf(60))).shouldBeTrue() // 66,7 ms
        odd.reachesAdvance(frames(10.0, Fixtures.frameNanosOf(144))).shouldBeTrue() // 69,4 ms
        odd.reachesAdvance(frames(4.3, Fixtures.frameNanosOf(60))).shouldBeFalse() // 71,7 ms
        odd.reachesAdvance(frames(11.0, Fixtures.frameNanosOf(144))).shouldBeFalse() // 76,4 ms
        // un fotograma ya no es el criterio: 1 a 60 Hz son 16,7 ms, 1 a 144, 6,9
        odd.reachesAdvance(frames(1.0, Fixtures.frameNanosOf(60), Censoring.AT_FLOOR)).shouldBeTrue()
        odd.reachesAdvance(frames(30.0, Fixtures.frameNanosOf(60), Censoring.AT_CEILING)).shouldBeFalse()
        odd.reachesAdvance(frames(4.0, Fixtures.frameNanosOf(60)).copy(value = null, millis = null)).shouldBeFalse()

        fun digits(value: Double) = DrillThreshold(value, ParameterUnit.DIGITS, null, Censoring.NONE, false, 14)
        val numbers = DrillConfig.defaultFor(DrillType.NUMBER_FLASH) // 6,5 cifras, más es más difícil
        numbers.reachesAdvance(digits(6.5)).shouldBeTrue()
        numbers.reachesAdvance(digits(6.49)).shouldBeFalse()
        // sin corte, solo el extremo difícil
        numbers.copy(advanceAt = null).reachesAdvance(digits(11.0)).shouldBeFalse()
        numbers.copy(advanceAt = null)
            .reachesAdvance(DrillThreshold(12.0, ParameterUnit.DIGITS, null, Censoring.AT_CEILING, true, 3))
            .shouldBeTrue()
        shouldThrow<IllegalArgumentException> { numbers.copy(advanceAt = 0.0) }
    }

    "la versión de los generadores se congela, y una pasada solo se hace con la de este código" {
        val current = DrillConfig.defaultFor(DrillType.COUNTING)
        current.generatorVersion shouldBe DrillConfig.GENERATOR_VERSION
        val future = current.copy(generatorVersion = DrillConfig.GENERATOR_VERSION + 1)
        DrillConfig.fromJson(future.toJson()) shouldBe future
        shouldThrow<IllegalArgumentException> { DrillPass(future, 1L, Fixtures.POOL, Fixtures.frameNanosOf(60)) }
    }

    "dos pasadas enseñan los mismos estímulos si ninguna versión entre las dos cambió los de su ejercicio" {
        // la 2 cambió las falsas del campo visual, las columnas, el grupo, la palabra objetivo y «¿cuál no salió?»
        val field = DrillConfig.defaultFor(DrillType.VISUAL_FIELD, 1, Fixtures.PHONE)
        val fieldV1 = field.copy(generatorVersion = 1)
        field.sameStimuliAs(field).shouldBeTrue()
        field.sameStimuliAs(fieldV1).shouldBeFalse()
        fieldV1.sameStimuliAs(field).shouldBeFalse()
        listOf(DrillType.COLUMN_SWITCH, DrillType.WORD_GROUP_FLASH, DrillType.TARGET_DETECTION).forAll { type ->
            val current = DrillConfig.defaultFor(type)
            current.sameStimuliAs(current.copy(generatorVersion = 1)).shouldBeFalse()
        }
        // el recuento solo en los niveles que preguntan «¿cuál no salió?»
        val counting = DrillConfig.defaultFor(DrillType.COUNTING, 1)
        counting.sameStimuliAs(counting.copy(generatorVersion = 1)).shouldBeTrue()
        val absent = DrillConfig.defaultFor(DrillType.COUNTING, 5)
        absent.sameStimuliAs(absent.copy(generatorVersion = 1)).shouldBeFalse()
        // y los demás no cambiaron: sus umbrales de la 1 siguen en la misma serie
        listOf(
            DrillType.ODD_ONE_OUT,
            DrillType.NUMBER_FLASH,
            DrillType.LETTER_FLASH,
            DrillType.AGREEMENT,
            DrillType.SCATTERED_SERIES,
        ).forAll { type ->
            val current = DrillConfig.defaultFor(type)
            current.sameStimuliAs(current.copy(generatorVersion = 1)).shouldBeTrue()
        }
        // otro ejercicio u otro nivel nunca son los mismos estímulos
        field.sameStimuliAs(DrillConfig.defaultFor(DrillType.VISUAL_FIELD, 2, Fixtures.PHONE)).shouldBeFalse()
        counting.sameStimuliAs(DrillConfig.defaultFor(DrillType.ODD_ONE_OUT)).shouldBeFalse()
    }
})
