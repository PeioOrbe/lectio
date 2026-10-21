package app.lectio.feature.drills.run

import app.lectio.core.model.DrillType
import app.lectio.engine.drills.DrillConfig
import app.lectio.engine.drills.DrillPass
import app.lectio.engine.drills.DrillTrial
import app.lectio.engine.drills.StopReason
import app.lectio.engine.drills.field.Side
import app.lectio.engine.drills.stimulus.AgreementAnswer
import app.lectio.engine.drills.stimulus.WordRowStimulus
import app.lectio.engine.drills.trial.TrialFlag
import app.lectio.feature.drills.Bound
import app.lectio.feature.drills.DrillFixtures
import app.lectio.feature.drills.R
import app.lectio.feature.drills.ThresholdKind
import app.lectio.feature.drills.ThresholdView
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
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
        // y los que mueven la escalera, los de la derecha, se dicen aparte: son los que deciden la parada
        summary.staircaseCounted shouldBe summary.counted - summary.leftCounted
        summary.staircaseCounted shouldBe saved.staircaseTrialCount
        summary.staircaseCorrect shouldBe saved.staircaseCorrectCount
        summary.staircaseDiffers.shouldBeTrue()
        summary.flaggedByTiming shouldBe 0
        summary.flaggedByPause shouldBe 0
        summary.eyeDistanceCm shouldBe 35
        summary.threshold.kind shouldBe ThresholdKind.DEGREES
        summary.timingValid.shouldBeTrue()
        summary.stoppedByTime.shouldBeFalse()
        summary.series shouldHaveSize 1
        summary.inSession.shouldBeFalse()
    }

    "si ningún ensayo que cuenta movió la escalera no hay segunda cifra: 0 de 0 no es un 0 %" {
        // la pasada se cortó con los de la derecha marcados y solo quedan los de la izquierda: la tasa de la
        // escalera es «sin medir» (null en el motor) y no detiene nada, así que el resumen no la enseña
        val full = DrillFixtures.pass(DrillType.VISUAL_FIELD)
        val left = full.trials.filter { it.side == Side.LEFT.name && !it.flagged }
        val onlyLeft = full.copy(
            trials = left,
            trialCount = left.size,
            correctCount = left.count { it.isCorrect },
            staircaseTrialCount = 0,
            staircaseCorrectCount = 0,
            flaggedCount = 0,
            accuracy = left.count { it.isCorrect }.toDouble() / left.size,
        )
        onlyLeft.staircaseAccuracy.shouldBeNull()
        val saved = DrillFixtures.saved(onlyLeft, second = 40)
        val summary = SummaryMapping.summary(onlyLeft, saved, listOf(saved), inSession = false)
        summary.counted shouldBeGreaterThan 0
        summary.staircaseCounted shouldBe 0
        summary.staircaseDiffers.shouldBeFalse()
    }

    "un umbral en un extremo llega al resumen como el límite que es, y el de la serie también" {
        // acertarlo todo lleva las cifras al tope: «≥ 12 cifras», no «12 cifras»
        val ceiling = DrillFixtures.pass(DrillType.NUMBER_FLASH)
        val ceilingSaved = DrillFixtures.saved(ceiling, second = 10)
        SummaryMapping.summary(ceiling, ceilingSaved, listOf(ceilingSaved), inSession = false).let {
            it.threshold.value shouldBe 12.0
            it.threshold.bound shouldBe Bound.AT_LEAST
            it.threshold.censoredAtHardEnd.shouldBeTrue()
            it.series.last().bound shouldBe Bound.AT_LEAST
            // sin lados, las dos cifras son la misma y el resumen no las repite
            it.staircaseCounted shouldBe it.counted
            it.staircaseCorrect shouldBe it.correct
            it.staircaseDiffers.shouldBeFalse()
        }
        // y la exposición del elemento distinto al suelo: «≤ 17 ms», el extremo difícil
        val floor = DrillFixtures.pass(DrillType.ODD_ONE_OUT)
        val floorSaved = DrillFixtures.saved(floor, second = 20)
        SummaryMapping.summary(floor, floorSaved, listOf(floorSaved), inSession = false).let {
            it.threshold.kind shouldBe ThresholdKind.EXPOSURE_MS
            it.threshold.bound shouldBe Bound.AT_MOST
            it.threshold.censoredAtHardEnd.shouldBeTrue()
            it.series.last().bound shouldBe Bound.AT_MOST
        }
    }

    "un ensayo detenido a mitad se cuenta aparte de los que la pantalla no presentó bien" {
        val pass = DrillFixtures.pass(DrillType.ODD_ONE_OUT)
        fun trial(reason: String?) = pass.trials.first().copy(flagged = reason != null, flagReason = reason)
        val trials = listOf(
            trial(TrialFlag.STIMULUS_DURATION.name),
            trial("${TrialFlag.PAUSED.name},${TrialFlag.INTERRUPTED.name}"),
            trial("${TrialFlag.PAUSED.name},${TrialFlag.STIMULUS_DURATION.name}"),
            trial(TrialFlag.SHORT_MASK.name),
            trial(null),
        )
        trials.map(SummaryMapping::stoppedHalfway) shouldBe listOf(false, true, true, false, false)
        val mixed = pass.copy(trials = pass.trials + trials.take(4), flaggedCount = 4)
        val saved = DrillFixtures.saved(pass, second = 10)
        SummaryMapping.summary(mixed, saved, listOf(saved), inSession = false).let {
            it.flaggedByTiming shouldBe 2
            it.flaggedByPause shouldBe 2
            it.stoppedByPauses.shouldBeFalse()
        }
        val stoppedByPauses = mixed.copy(
            trials = mixed.trials + trial(TrialFlag.PAUSED.name),
            flaggedCount = 5,
            stopReason = StopReason.TOO_MANY_FLAGGED,
        )
        SummaryMapping.summary(stoppedByPauses, saved, listOf(saved), inSession = false).let {
            it.stoppedByFlags.shouldBeTrue()
            it.stoppedByPauses.shouldBeTrue()
        }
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

    "la concordancia cuenta los aciertos de las frases que concuerdan y de las que no, por separado" {
        // acierta las que concuerdan y falla las que no: quien dice siempre «sí»
        val pass = DrillFixtures.pass(DrillType.AGREEMENT) { AgreementAnswer.YES }
        val saved = DrillFixtures.saved(pass, second = 10)
        val split = SummaryMapping.summary(pass, saved, listOf(saved), false).agreement.shouldNotBeNull()
        val counted = pass.trials.filter { !it.flagged }
        split.agreeingCounted shouldBe counted.count { it.expected == AgreementAnswer.YES }
        split.agreeingCorrect shouldBe split.agreeingCounted
        split.disagreeingCounted shouldBe counted.size - split.agreeingCounted
        split.disagreeingCorrect shouldBe 0
        // y en los demás ejercicios no hay tal cifra
        val other = DrillFixtures.pass(DrillType.ODD_ONE_OUT)
        val otherSaved = DrillFixtures.saved(other, second = 20)
        SummaryMapping.summary(other, otherSaved, listOf(otherSaved), false).agreement.shouldBeNull()
    }

    "en el último nivel no hay nivel siguiente" {
        // el recuento llega al 6: los dos de «¿cuál no salió?» van detrás de los cuatro (docs/04 §8.3)
        val last = DrillFixtures.pass(DrillType.COUNTING, level = 6) { DrillFixtures.wrong(it.answer) }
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

    "la serie se dibuja a escala desde cero, no estirada entre el menor y el mayor, y con lo mejor arriba" {
        fun ms(vararg values: Double) = values.map { ThresholdView(ThresholdKind.EXPOSURE_MS, it) }
        // 84 ms y 83 ms casi a la misma altura: un milisegundo no es un salto de toda la altura
        val (worse, better) = seriesHeights(ms(84.0, 83.0)).map { it.shouldNotBeNull() }
        (better - worse).toDouble() shouldBe (1.0 / 84 plusOrMinus 1e-6)
        // en ms mejorar es bajar, y se dibuja arriba: la mitad del peor está a media altura
        seriesHeights(ms(100.0, 50.0)) shouldBe listOf(0f, 0.5f)
        // en cifras, grados o palabras mejorar es subir, y también arriba
        val digits = listOf(3.5, 7.0).map { ThresholdView(ThresholdKind.DIGITS, it) }
        seriesHeights(digits) shouldBe listOf(0.5f, 1f)
        // un punto sin valor no se dibuja
        seriesHeights(listOf(ThresholdView(ThresholdKind.DEGREES, null))) shouldBe listOf(null)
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
