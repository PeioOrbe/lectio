package app.lectio.engine.tokenizer

import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll

/**
 * La consulta de pertenencia del léxico, que usa la reunión de palabras cortadas a final de línea
 * (docs/05 §3.4): mira la lista entera, mientras que la rareza (docs/04 §5.2) solo mira las
 * primeras.
 */
class LexiconTest : StringSpec({
    "sin lista, ninguna palabra está en ella ni es rara" {
        NoLexicon.id shouldBe "NONE"
        (SpanishText.words + "xyzzy").forAll {
            NoLexicon.contains(it).shouldBeFalse()
            NoLexicon.isRare(it).shouldBeFalse()
        }
    }

    "una forma de rango mayor que el umbral está en la lista y es rara a la vez" {
        val lexicon = RankedLexicon("TEST", mapOf("la" to 1, "casa" to 300, "cigüeña" to 9_000))
        listOf(
            // forma, en la lista, rara
            Triple("la", true, false),
            Triple("casa", true, false),
            Triple("cigüeña", true, true),
            Triple("xyzzy", false, true),
        ).forAll { (word, contained, rare) ->
            lexicon.contains(word) shouldBe contained
            lexicon.isRare(word) shouldBe rare
        }
    }

    "el umbral de rareza no cambia qué formas están en la lista" {
        val ranks = mapOf("la" to 1, "casa" to 300, "cigüeña" to 9_000)
        val strict = RankedLexicon("TEST", ranks, rareAbove = 100)
        strict.isRare("casa").shouldBeTrue()
        strict.contains("casa").shouldBeTrue()
        strict.id shouldBe "TEST@100"
    }

    "la consulta es en minúsculas, como la de rareza: la forma la pasa quien llama" {
        val lexicon = RankedLexicon("TEST", mapOf("casa" to 300))
        lexicon.contains("casa").shouldBeTrue()
        lexicon.contains("Casa").shouldBeFalse()
    }

    "está en la lista lo que tiene rango, sea cual sea; lo que no es rara, está" {
        checkAll(rankedLists) { (ranks, rareAbove) ->
            val lexicon = RankedLexicon("TEST", ranks, rareAbove)
            (SpanishText.words + "xyzzy")
                .filter { lexicon.contains(it) != (it in ranks) || (!lexicon.isRare(it) && !lexicon.contains(it)) }
                .shouldBeEmpty()
        }
    }
})

/** Una lista con parte del vocabulario de [SpanishText], rangos de 1 a 50.000 y un umbral de 1 a 10.000. */
private val rankedLists: Arb<Pair<Map<String, Int>, Int>> = arbitrary { rs ->
    val r = rs.random
    val ranks = SpanishText.words.filter { r.nextBoolean() }.associateWith { r.nextInt(1, 50_001) }
    ranks to r.nextInt(1, 10_001)
}
