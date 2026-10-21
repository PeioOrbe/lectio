package app.lectio.engine.drills.stimulus

import app.lectio.core.model.DrillType
import app.lectio.engine.drills.Fixtures
import app.lectio.engine.drills.SeededDraws
import app.lectio.engine.drills.levels.DrillLevels
import app.lectio.engine.drills.levels.ScatteredItem
import app.lectio.engine.drills.levels.ScatteredSeriesLevel
import io.kotest.common.ExperimentalKotest
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll

/** La serie dispersa y el recuento con «¿cuál no salió?» (docs/04 §8.3). */
@OptIn(ExperimentalKotest::class) // checkAll con PropTestConfig, que fija las iteraciones
class ScatteredSeriesGeneratorTest : StringSpec({
    val config = PropTestConfig(iterations = 300)
    val frame = Fixtures.frameNanosOf(60)

    fun generator(
        type: DrillType,
        level: Int,
    ) = StimulusGenerator.of(type, DrillLevels.params(type, level), Fixtures.POOL, frame)

    "serie dispersa: un valor sale dos veces, nunca seguidas; cada elemento en otra casilla que el anterior" {
        checkAll(config, Arb.long(), Arb.int(1..4), Arb.int(1..60)) { seed, level, frames ->
            val params = DrillLevels.params(DrillType.SCATTERED_SERIES, level) as ScatteredSeriesLevel
            val trial = generator(
                DrillType.SCATTERED_SERIES,
                level,
            ).generate(frames.toDouble(), null, SeededDraws(seed))
            val stimulus = trial.stimulus as ScatteredSeriesStimulus
            stimulus.items.size shouldBe params.items
            stimulus.columns shouldBe params.columns
            stimulus.rows shouldBe params.rows
            trial.stimulusFrames shouldBe List(params.items) { frames }
            stimulus.cells.zipWithNext().forAll { (a, b) -> a shouldNotBe b }
            val values = stimulus.items.flatMap { it.split("  ") }
            val repeated = trial.answer.expected
            values.count { it == repeated } shouldBe 2
            values.filter { it != repeated }.let { it.distinct().size shouldBe it.size }
            if (params.item == ScatteredItem.WORD_PAIR) {
                stimulus.items.forAll { it.split("  ").size shouldBe 2 }
                // en dos pares distintos, no los dos en el mismo
                stimulus.items.count { repeated in it.split("  ") } shouldBe 2
            } else {
                values.zipWithNext().forAll { (a, b) -> a shouldNotBe b }
            }
            if (params.item == ScatteredItem.DIGIT) values.forAll { it.single().isDigit().shouldBeTrue() }
            // cuatro opciones: el repetido y tres que salieron una vez
            trial.answer.format shouldBe AnswerFormat.CHOICE
            trial.answer.options.size shouldBe 4
            trial.answer.options.forAll { values shouldContain it }
        }
    }

    "serie dispersa: la descripción dice cada elemento con su casilla" {
        val trial = generator(DrillType.SCATTERED_SERIES, 1).generate(30.0, null, SeededDraws(11))
        val stimulus = trial.stimulus as ScatteredSeriesStimulus
        stimulus.description shouldBe "grid=3x4;items=" +
            stimulus.items.indices.joinToString(",") { "${stimulus.items[it]}@${stimulus.cells[it]}" }
    }

    "«¿cuál no salió?»: la serie no repite, y una sola opción no está en ella" {
        checkAll(config, Arb.long(), Arb.int(5..20), Arb.int(5..6)) { seed, length, level ->
            val trial = generator(DrillType.COUNTING, level).generate(length.toDouble(), null, SeededDraws(seed))
            val stimulus = trial.stimulus as WordSeriesStimulus
            stimulus.asksAbsent.shouldBeTrue()
            stimulus.words.size shouldBe length
            stimulus.words.distinct().size shouldBe length
            trial.answer.options.size shouldBe 4
            trial.answer.options.count { it !in stimulus.words } shouldBe 1
            (trial.answer.expected in stimulus.words) shouldBe false
            stimulus.description.endsWith(";asks=absent").shouldBeTrue()
        }
    }

    "los cuatro niveles del recuento de siempre siguen preguntando por las tres veces, con su descripción" {
        (1..4).toList().forAll { level ->
            val stimulus = generator(DrillType.COUNTING, level).generate(9.0, null, SeededDraws(5)).stimulus
            (stimulus as WordSeriesStimulus).asksAbsent shouldBe false
            stimulus.description.contains("asks").shouldBe(false)
        }
    }
})
