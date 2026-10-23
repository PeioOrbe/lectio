package app.lectio.qgen.local

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import kotlin.random.Random

/**
 * Lo que hace que un cloze mida el texto y no la forma (docs/06 §3.1, G910–G912): los distractores con la
 * forma de la palabra oculta y de fuera de la frase, huecos que son contenido y frases que no se repiten
 * con otros ítems.
 */
class ClozeGeneratorTest : StringSpec({

    val source = PASSAGE.trim()
    val sentences = sentencesOfPassage(source)

    fun draft(seed: Long = 1L) = Draft(source, sentences, optionCount = 4, random = Random(seed))

    "los distractores tienen la forma gramatical de la palabra oculta, con cualquier semilla" {
        val items = (1L..30L).flatMap { ClozeGenerator.generate(draft(it), count = 4) }
        items.size shouldBeGreaterThan 0
        items.forAll { item ->
            val shape = GrammaticalShape.of(item.correct)
            withClue("«${item.correct}» ($shape) con ${item.options}") {
                item.options.forAll { GrammaticalShape.of(it) shouldBe shape }
            }
        }
    }

    "y vienen de fuera de la frase: ninguna opción falsa está en el enunciado" {
        val items = (1L..30L).flatMap { ClozeGenerator.generate(draft(it), count = 4) }
        items.forAll { item ->
            val stemWords = item.stem.lowercase().split(Regex("[^\\p{L}]+")).toSet()
            item.options.filterIndexed { i, _ -> i != item.correctIndex }.forAll { option ->
                withClue("«$option» está en «${item.stem}»") { stemWords shouldNotContain option.lowercase() }
            }
        }
    }

    "un hueco es contenido: nunca gramática, nunca una palabra con mayúscula" {
        val items = (1L..30L).flatMap { ClozeGenerator.generate(draft(it), count = 4) }
        items.forAll { item ->
            ClozeGenerator.STOP_WORDS shouldNotContain item.correct.lowercase()
            item.correct.first().isLowerCase().shouldBeTrue()
            item.options.forAll { option ->
                ClozeGenerator.STOP_WORDS shouldNotContain option.lowercase()
                option.first().isLowerCase().shouldBeTrue()
            }
        }
    }

    "las frases que otros ítems enseñan enteras no se preguntan con hueco mientras haya otras" {
        val first = ClozeGenerator.generate(draft(), count = 1).single()
        val shown = sentences.first { it.start <= first.sourceCharStart!! && first.sourceCharEnd!! <= it.end }
        val avoiding = ClozeGenerator.generate(draft(), count = 1, avoid = setOf(shown.index)).single()
        withClue("el hueco cayó otra vez en «${shown.text(source).take(40)}…»") {
            (avoiding.sourceCharStart!! >= shown.end || avoiding.sourceCharEnd!! <= shown.start).shouldBeTrue()
        }
    }

    "la misma semilla da los mismos huecos, y otra semilla puede dar otros" {
        ClozeGenerator.generate(draft(7L), count = 4) shouldBe ClozeGenerator.generate(draft(7L), count = 4)
        val variants = (1L..20L).map { ClozeGenerator.generate(draft(it), count = 4) }.distinct()
        variants.size shouldBeGreaterThan 1
    }

    "las palabras del trozo llevan su clase y sus determinantes, y los distractores respetan la concordancia" {
        val vocabulary = ClozeVocabulary.of(draft())
        // «canal» va tras «el» dos veces: un nombre masculino singular; «crecida» tras «la» y «una»
        vocabulary.categoryOf("canal") shouldBe WordCategory.NOUN
        vocabulary.fitsDeterminer("canal", DeterminerAgreement('m', plural = false)) shouldBe true
        vocabulary.fitsDeterminer("canal", DeterminerAgreement('f', plural = false)) shouldBe false
        vocabulary.recurs("canal").shouldBeTrue()
        vocabulary.categoryOf("crecida") shouldBe WordCategory.NOUN
        vocabulary.recurs("crecida").shouldBeTrue()
        // «desbordó» va tras «se»: un verbo
        vocabulary.categoryOf("desbordó") shouldBe WordCategory.VERB
        // y la gramática no entra en el vocabulario
        vocabulary.words shouldNotContain "entonces"
        vocabulary.words shouldNotContain "marta"
    }
})
