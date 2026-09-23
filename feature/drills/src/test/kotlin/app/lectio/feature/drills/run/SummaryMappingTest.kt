package app.lectio.feature.drills.run

import app.lectio.core.model.DrillType
import app.lectio.engine.drills.DrillConfig
import app.lectio.engine.drills.DrillPass
import app.lectio.engine.drills.DrillTrial
import app.lectio.engine.drills.field.Side
import app.lectio.engine.drills.stimulus.WordRowStimulus
import app.lectio.feature.drills.Bound
import app.lectio.feature.drills.DrillFixtures
import app.lectio.feature.drills.R
import app.lectio.feature.drills.ThresholdKind
import app.lectio.feature.drills.ThresholdView
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe

/**
 * El resumen de una pasada (docs/07 §4–§5): los aciertos como dice el contrato, los de la izquierda aparte,
 * los repetidos, la serie de umbrales comparables y lo que pasa con el nivel. Y las preguntas de cada
 * ejercicio.
 */
class SummaryMappingTest : StringSpec({
    "los aciertos cuentan todos los no marcados, y los de la izquierda del campo visual se dicen aparte" {
        val pass = DrillFixtures.pass(DrillType.VISUAL_FIELD) {
            if (it.index % 3 == 0) DrillFixtures.wrong(it.answer) else it.answer.expected
        }
        val saved = DrillFixtures.saved(pass, second = 10)
        val summary = SummaryMapping.summary(pass, saved, listOf(saved), inSession = false)
        summary.correct shouldBe saved.correctCount
        summary.counted shouldBe pass.trialCount - pass.flaggedCount
        summary.leftCounted shouldBe pass.trials.count { it.side == Side.LEFT.name && !it.flagged }
        summary.leftCounted shouldBeGreaterThan 0
        summary.leftCorrect shouldBe pass.trials.count { it.side == Side.LEFT.name && it.isCorrect && !it.flagged }
        summary.flagged shouldBe 0
        summary.eyeDistanceCm shouldBe 35
        summary.threshold.kind shouldBe ThresholdKind.DEGREES
        summary.timingValid.shouldBeTrue()
        summary.stoppedByTime.shouldBeFalse()
        summary.series shouldHaveSize 1
        summary.inSession.shouldBeFalse()
    }

    "llegar al corte sube de nivel; si no, se sigue con el corte a la vista; con dos pasadas malas, detenido" {
        val best = DrillFixtures.pass(DrillType.NUMBER_FLASH)
        val bestSaved = DrillFixtures.saved(best, second = 10)
        SummaryMapping.levelNews(best, listOf(bestSaved)) shouldBe LevelNews.Up("2")

        val bad1 = DrillFixtures.pass(DrillType.ODD_ONE_OUT, seed = 1L) { DrillFixtures.wrong(it.answer) }
        val saved1 = DrillFixtures.saved(bad1, second = 20)
        SummaryMapping.levelNews(bad1, listOf(saved1)) shouldBe
            LevelNews.Stay("1", ThresholdView(ThresholdKind.EXPOSURE_MS, 70.0, Bound.AT_MOST))
        val bad2 = DrillFixtures.pass(DrillType.ODD_ONE_OUT, seed = 2L) { DrillFixtures.wrong(it.answer) }
        val saved2 = DrillFixtures.saved(bad2, second = 30)
        SummaryMapping.levelNews(bad2, listOf(saved1, saved2)) shouldBe LevelNews.Stalled
    }

    "en el último nivel no hay nivel siguiente" {
        val last = DrillFixtures.pass(DrillType.COUNTING, level = 4) { DrillFixtures.wrong(it.answer) }
        SummaryMapping.levelNews(last, listOf(DrillFixtures.saved(last, second = 10))) shouldBe LevelNews.Last
    }

    "la serie solo junta pasadas comparables: las del mismo nivel que midieron lo pedido" {
        val a = DrillFixtures.pass(DrillType.LETTER_FLASH, seed = 1L)
        val b = DrillFixtures.pass(DrillType.LETTER_FLASH, seed = 2L)
        val savedA = DrillFixtures.saved(a, second = 10)
        val savedB = DrillFixtures.saved(b, second = 20)
        val invalid = savedA.copy(id = "x", timingValid = false)
        val otherLevel = savedA.copy(id = "y", level = 2)
        SummaryMapping.summary(b, savedB, listOf(savedA, invalid, otherLevel, savedB), false).series shouldHaveSize 2
    }

    "cada ejercicio pregunta lo suyo" {
        // la pregunta sale del primer ensayo de una pasada de cada tipo, con una semilla fija
        fun firstTrial(type: DrillType): DrillTrial {
            val config = DrillConfig.defaultFor(type, 1, DrillFixtures.PHONE)
            return DrillPass(config, 7L, DrillFixtures.WORDS, DrillFixtures.FRAME_NANOS).nextTrial().shouldNotBeNull()
        }
        questionOf(firstTrial(DrillType.ODD_ONE_OUT)) shouldBe UiText.Res(R.string.drills_question_odd)
        questionOf(firstTrial(DrillType.NUMBER_FLASH)) shouldBe UiText.Res(R.string.drills_question_digits)
        questionOf(firstTrial(DrillType.LETTER_FLASH)) shouldBe UiText.Res(R.string.drills_question_letters)
        questionOf(firstTrial(DrillType.COLUMN_SWITCH)) shouldBe UiText.Res(R.string.drills_question_columns)
        // «¿cuál salió tres veces?»: las veces de la correcta en la serie, las del nivel
        questionOf(firstTrial(DrillType.COUNTING)) shouldBe UiText.Res(R.string.drills_question_counting, listOf(3))
        val target = firstTrial(DrillType.TARGET_DETECTION)
        questionOf(target) shouldBe
            UiText.Res(R.string.drills_question_target, listOf((target.stimulus as WordRowStimulus).target!!))
        val group = firstTrial(DrillType.WORD_GROUP_FLASH)
        questionOf(group) shouldBe UiText.Plural(R.plurals.drills_question_group, 2)
        selectionSize(group) shouldBe 2
        selectionSize(target) shouldBe 0
        val field = firstTrial(DrillType.VISUAL_FIELD)
        questionOf(field) shouldBe UiText.Res(
            if (field.side == Side.LEFT) R.string.drills_question_field_left else R.string.drills_question_field_right,
        )
    }
})
