package app.lectio.engine.drills.stimulus

import app.lectio.core.model.DrillType
import app.lectio.engine.drills.DrillConfig
import app.lectio.engine.drills.DrillPass
import app.lectio.engine.drills.Fixtures
import app.lectio.engine.drills.SeededDraws
import app.lectio.engine.drills.levels.AgreementLevel
import app.lectio.engine.drills.levels.AgreementStructure
import app.lectio.engine.drills.levels.DrillLevels
import io.kotest.assertions.withClue
import io.kotest.common.ExperimentalKotest
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeIn
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll

/** El léxico y el generador de la concordancia (docs/04 §8.2). */
@OptIn(ExperimentalKotest::class) // checkAll con PropTestConfig, que fija las iteraciones
class AgreementGeneratorTest : StringSpec({
    val config = PropTestConfig(iterations = 500)
    val frame = Fixtures.frameNanosOf(60)
    val forms = AgreementLexicon.forms

    fun generator(level: Int) =
        StimulusGenerator.of(DrillType.AGREEMENT, DrillLevels.params(DrillType.AGREEMENT, level), Fixtures.POOL, frame)

    "cada forma aparece una sola vez, y con unos solos rasgos" {
        forms.map { it.text to it.wordClass }.distinct().size shouldBe forms.size
    }

    "cada sustantivo tiene sus dos números y cada adjetivo variable sus cuatro formas" {
        forms.groupBy { it.wordClass to it.lemma }.forAll { (key, group) ->
            val (wordClass, lemma) = key
            withClue("$wordClass $lemma") {
                when {
                    wordClass == WordClass.NOUN -> {
                        group.map { it.number }.toSet() shouldBe GrammaticalNumber.entries.toSet()
                        group.map { it.gender }.distinct().size shouldBe 1
                    }
                    group.first().gender == Gender.COMMON -> group.size shouldBe 2
                    else -> group.map { it.gender to it.number }.toSet().size shouldBe 4
                }
            }
        }
    }

    "los sustantivos llevan el género de su terminación, y no entra ninguno de los excluidos" {
        AgreementLexicon.of(WordClass.NOUN).filter { it.number == GrammaticalNumber.SINGULAR }.forAll { noun ->
            val expected = if (noun.text.endsWith("o")) Gender.MASCULINE else Gender.FEMININE
            noun.text.last() shouldBeIn listOf('o', 'a')
            noun.gender shouldBe expected
        }
        val excluded =
            listOf("agua", "mar", "testigo", "crisis", "mano", "mapa", "día", "problema", "vino", "cuenta", "bajo")
        forms.none { it.text in excluded }.shouldBeTrue()
    }

    "la concordancia: un número, y un género entre los que lo marcan" {
        fun form(
            text: String,
            wordClass: WordClass,
        ) = forms.first { it.text == text && it.wordClass == wordClass }
        val los = form("los", WordClass.ARTICLE)
        val gatos = form("gatos", WordClass.NOUN)
        AgreementLexicon.agree(listOf(los, gatos, form("negros", WordClass.ADJECTIVE))).shouldBeTrue()
        AgreementLexicon.agree(listOf(los, gatos, form("verdes", WordClass.ADJECTIVE))).shouldBeTrue()
        AgreementLexicon.agree(listOf(los, gatos, form("negro", WordClass.ADJECTIVE))).shouldBeFalse()
        AgreementLexicon.agree(listOf(form("la", WordClass.ARTICLE), form("gato", WordClass.NOUN))).shouldBeFalse()
        AgreementLexicon.agree(listOf(gatos, form("negras", WordClass.ADJECTIVE))).shouldBeFalse()
    }

    "cambiar un rasgo da la otra forma del mismo lema; el invariable no tiene otro género" {
        forms.forAll { form ->
            AgreementFeature.entries.forEach { feature ->
                val other = AgreementLexicon.flipped(form, feature)
                when {
                    feature == AgreementFeature.GENDER &&
                        (form.gender == Gender.COMMON || form.wordClass == WordClass.NOUN) ->
                        other shouldBe null
                    else -> {
                        requireNotNull(other)
                        other.lemma shouldBe form.lemma
                        other.text shouldNotBe form.text
                        if (feature == AgreementFeature.NUMBER) other.number shouldNotBe form.number
                        if (feature == AgreementFeature.GENDER) other.gender shouldNotBe form.gender
                    }
                }
            }
        }
    }

    "el ensayo concuerda si se pide, y si no, difiere de una frase que concuerda en una palabra y un rasgo" {
        checkAll(config, Arb.long(), Arb.int(1..4), Arb.boolean(), Arb.int(1..40)) { seed, level, agrees, frames ->
            val trial = generator(level).generate(frames.toDouble(), null, SeededDraws(seed), agrees)
            val stimulus = trial.stimulus as AgreementStimulus
            val params = DrillLevels.params(DrillType.AGREEMENT, level) as AgreementLevel
            stimulus.words.size shouldBe params.structure.words
            stimulus.agrees shouldBe agrees
            trial.answer.expected shouldBe if (agrees) AgreementAnswer.YES else AgreementAnswer.NO
            trial.answer.options shouldBe listOf(AgreementAnswer.YES, AgreementAnswer.NO)
            trial.answer.guessRate shouldBe 0.5
            trial.stimulusFrames shouldBe listOf(frames)
            // las palabras existen en el léxico, y la etiqueta es la de la función de concordancia
            val shown = stimulus.words.mapIndexed { i, text ->
                val wordClass = when (params.structure) {
                    AgreementStructure.ARTICLE_NOUN -> listOf(WordClass.ARTICLE, WordClass.NOUN)[i]
                    AgreementStructure.NOUN_ADJECTIVE -> listOf(WordClass.NOUN, WordClass.ADJECTIVE)[i]
                    AgreementStructure.ARTICLE_NOUN_ADJECTIVE ->
                        listOf(WordClass.ARTICLE, WordClass.NOUN, WordClass.ADJECTIVE)[i]
                }
                forms.first { it.text == text && it.wordClass == wordClass }
            }
            AgreementLexicon.agree(shown) shouldBe agrees
            if (!agrees) {
                val index = requireNotNull(stimulus.changedIndex)
                val restored = AgreementLexicon.flipped(shown[index], requireNotNull(stimulus.changedFeature))
                AgreementLexicon.agree(
                    shown.toMutableList().apply {
                        set(index, requireNotNull(restored))
                    },
                ).shouldBeTrue()
            }
            // en el nivel 4, el sustantivo y el adjetivo son largos
            shown.filter { it.wordClass != WordClass.ARTICLE }.forAll {
                it.text.length shouldBeInRange params.minWordLength..params.maxWordLength
            }
        }
    }

    "la misma semilla da la misma frase, y la descripción dice qué se cambió" {
        val a = generator(3).generate(12.0, null, SeededDraws(7), false)
        val b = generator(3).generate(12.0, null, SeededDraws(7), false)
        a.stimulus shouldBe b.stimulus
        a.stimulus.description.contains(";agrees=false;changed=").shouldBeTrue()
        generator(
            3,
        ).generate(12.0, null, SeededDraws(7), true).stimulus.description.endsWith(";agrees=true").shouldBeTrue()
    }

    "en la pasada, cada tanda de cuatro ensayos lleva dos que concuerdan y dos que no" {
        (1L..20L).toList().forAll { seed ->
            val pass = DrillPass(DrillConfig.defaultFor(DrillType.AGREEMENT, 1), seed, Fixtures.POOL, frame)
            val agrees = ArrayList<Boolean>()
            repeat(40) {
                val trial = requireNotNull(pass.nextTrial())
                agrees += (trial.stimulus as AgreementStimulus).agrees
                pass.submit(trial, Fixtures.present(trial).second, trial.answer.expected, 500L)
            }
            agrees.chunked(DrillPass.AGREEMENT_BATCH).forAll { batch -> batch.count { it } shouldBe 2 }
        }
    }

    "la pasada guarda el léxico como su conjunto de palabras" {
        val pass = DrillPass(DrillConfig.defaultFor(DrillType.AGREEMENT, 1), 3L, Fixtures.POOL, frame)
        pass.result().wordPoolId shouldBe AgreementLexicon.ID
    }
})
