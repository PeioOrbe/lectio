package app.lectio.feature.drills

import app.lectio.core.model.DrillType
import app.lectio.domain.DrillProgress
import app.lectio.engine.drills.DrillConfig
import app.lectio.engine.drills.DrillThreshold
import app.lectio.engine.drills.StopReason
import app.lectio.engine.drills.staircase.Censoring
import app.lectio.engine.drills.staircase.ParameterUnit
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

/**
 * La lista y los umbrales tal como se enseñan (docs/07 §4–§5, docs/04 §8.1): el orden, el nivel de la
 * próxima pasada, el último umbral con el nivel en que se midió, las unidades —las exposiciones y el ritmo
 * en ms, nunca en WPM— y los límites censurados.
 */
class DrillsMappingTest : StringSpec({
    "la lista pone el campo visual y las columnas primero, y los de procesamiento en el orden de docs/07 §5" {
        val state = DrillsMapping.state(emptyMap())
        state.field.map { it.type } shouldBe listOf(DrillType.VISUAL_FIELD, DrillType.COLUMN_SWITCH)
        state.processing.map { it.type } shouldBe listOf(
            DrillType.ODD_ONE_OUT,
            DrillType.TARGET_DETECTION,
            DrillType.NUMBER_FLASH,
            DrillType.LETTER_FLASH,
            DrillType.COUNTING,
            DrillType.WORD_GROUP_FLASH,
            DrillType.AGREEMENT,
            DrillType.SCATTERED_SERIES,
        )
        (state.field + state.processing).forAll {
            it.last.shouldBeNull()
            it.stalled shouldBe false
        }
        state.field.first().levelName shouldBe "A"
        state.field.first().levelCount shouldBe 7
        state.processing.first().levelName shouldBe "1"
    }

    "tras una pasada que llega al corte, el nivel es el siguiente y el último umbral lleva el suyo" {
        val record = DrillFixtures.saved(DrillFixtures.pass(DrillType.NUMBER_FLASH), second = 10)
        val item = DrillsMapping.item(DrillType.NUMBER_FLASH, listOf(record))
        item.levelName shouldBe "2"
        val last = item.last.shouldNotBeNull()
        last.levelName shouldBe "1"
        last.threshold.kind shouldBe ThresholdKind.DIGITS
        // acertarlo todo deja la escalera contra el tope: un límite, no un número
        last.threshold.bound shouldBe Bound.AT_LEAST
        last.threshold.censoredAtHardEnd.shouldBeTrue()
    }

    "el último umbral es el de la última pasada que midió lo pedido, no el de una que no cuenta" {
        val good = DrillFixtures.saved(DrillFixtures.pass(DrillType.ODD_ONE_OUT), second = 10)
        val wrong = DrillFixtures.pass(DrillType.ODD_ONE_OUT, seed = 9L) { DrillFixtures.wrong(it.answer) }
        val later = DrillFixtures.saved(wrong, second = 20)
        val expected = ThresholdView.of(DrillType.ODD_ONE_OUT, DrillProgress.thresholdOf(good).shouldNotBeNull())
        expected shouldNotBe ThresholdView.of(DrillType.ODD_ONE_OUT, DrillProgress.thresholdOf(later).shouldNotBeNull())
        // el refresco medido no era el declarado: sus milisegundos no valen
        val invalid = later.copy(timingValid = false)
        DrillsMapping.item(DrillType.ODD_ONE_OUT, listOf(good, invalid)).last.shouldNotBeNull().threshold shouldBe
            expected
        // la pantalla no presentaba los estímulos el tiempo pedido
        val stopped = later.copy(stopReason = StopReason.TOO_MANY_FLAGGED.name)
        DrillsMapping.item(DrillType.ODD_ONE_OUT, listOf(good, stopped)).last.shouldNotBeNull().threshold shouldBe
            expected
        // la que cuenta, aunque sea mala, sí es la última
        DrillsMapping.item(DrillType.ODD_ONE_OUT, listOf(good, later)).last.shouldNotBeNull().threshold shouldNotBe
            expected
        // si ninguna cuenta no hay umbral que enseñar, pero sí hubo pasadas
        DrillsMapping.item(DrillType.ODD_ONE_OUT, listOf(invalid, stopped)).let {
            it.last.shouldBeNull()
            it.hasPasses.shouldBeTrue()
        }
        DrillsMapping.item(DrillType.ODD_ONE_OUT, emptyList()).hasPasses shouldBe false
    }

    "dos pasadas por debajo del 70 % se ven como progresión detenida" {
        val wrong = { seed: Long ->
            DrillFixtures.pass(DrillType.ODD_ONE_OUT, seed = seed) { DrillFixtures.wrong(it.answer) }
        }
        val first = DrillFixtures.saved(wrong(1L), second = 20)
        val second = DrillFixtures.saved(wrong(2L), second = 30)
        DrillsMapping.item(DrillType.ODD_ONE_OUT, listOf(first, second)).stalled.shouldBeTrue()
    }

    "una exposición se enseña en ms, y el ritmo de las columnas en ms por salto: nunca en WPM" {
        val frames = DrillThreshold(5.0, ParameterUnit.FRAMES, 83.3, Censoring.NONE, false, 6)
        ThresholdView.of(DrillType.ODD_ONE_OUT, frames) shouldBe
            ThresholdView(ThresholdKind.EXPOSURE_MS, 83.3, Bound.NONE, false, 6)
        ThresholdView.of(DrillType.COLUMN_SWITCH, frames).kind shouldBe ThresholdKind.JUMP_MS
        ThresholdKind.EXPOSURE_MS.wholeNumber.shouldBeTrue()
        ThresholdKind.JUMP_MS.format shouldBe R.string.drills_threshold_jump_ms
    }

    "un umbral en un extremo es un límite: ≤ en el suelo, ≥ en el tope; sin reversiones, sin umbral" {
        val floor = DrillThreshold(1.0, ParameterUnit.FRAMES, 16.7, Censoring.AT_FLOOR, true, 0)
        ThresholdView.of(DrillType.ODD_ONE_OUT, floor).bound shouldBe Bound.AT_MOST
        val ceiling = DrillThreshold(12.0, ParameterUnit.DIGITS, null, Censoring.AT_CEILING, true, 0)
        ThresholdView.of(DrillType.NUMBER_FLASH, ceiling).let {
            it.bound shouldBe Bound.AT_LEAST
            it.value shouldBe 12.0
        }
        val none = DrillThreshold(null, ParameterUnit.DEGREES, null, Censoring.NONE, false, 2)
        ThresholdView.of(DrillType.VISUAL_FIELD, none).let {
            it.value.shouldBeNull()
            it.countedReversals shouldBe 2
            it.kind shouldBe ThresholdKind.DEGREES
        }
    }

    "el corte de subida se enseña como el límite que hay que alcanzar, en su unidad" {
        ThresholdView.cutOf(DrillConfig.defaultFor(DrillType.ODD_ONE_OUT)) shouldBe
            ThresholdView(ThresholdKind.EXPOSURE_MS, 70.0, Bound.AT_MOST)
        ThresholdView.cutOf(DrillConfig.defaultFor(DrillType.NUMBER_FLASH)) shouldBe
            ThresholdView(ThresholdKind.DIGITS, 6.5, Bound.AT_LEAST)
        ThresholdView.cutOf(DrillConfig.defaultFor(DrillType.COLUMN_SWITCH)) shouldBe
            ThresholdView(ThresholdKind.JUMP_MS, 220.0, Bound.AT_MOST)
        ThresholdView.cutOf(DrillConfig.defaultFor(DrillType.VISUAL_FIELD)) shouldBe
            ThresholdView(ThresholdKind.DEGREES, 4.0, Bound.AT_LEAST)
        ThresholdView.cutOf(DrillConfig.defaultFor(DrillType.COUNTING).copy(advanceAt = null)).shouldBeNull()
    }

    "cada ejercicio tiene su familia, que decide sus avisos" {
        DrillFamily.of(DrillType.VISUAL_FIELD) shouldBe DrillFamily.VISUAL_FIELD
        DrillFamily.of(DrillType.COLUMN_SWITCH) shouldBe DrillFamily.COLUMNS
        DrillFamily.ORDER.drop(2).forAll { DrillFamily.of(it) shouldBe DrillFamily.PROCESSING }
        DrillFamily.ORDER.toSet() shouldBe DrillType.entries.toSet()
    }
})
