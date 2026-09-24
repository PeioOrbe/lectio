package app.lectio.engine.tokenizer

import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe

/**
 * La lista de P7 (docs/04 §5.2): desde la fase 2, las 50.000 formas de FrequencyWords 2018. Rara es la
 * palabra que queda fuera de las 5.000 primeras; la lista entera sirve para reunir palabras cortadas
 * (docs/05 §3.4).
 */
class SpanishFrequencyListTest : StringSpec({
    val lexicon = SpanishFrequencyList.load()

    "el id lleva la lista y el umbral, que es lo que congela la sesión" {
        lexicon.id shouldBe "FREQUENCYWORDS_ES_2018@5000"
    }

    "las palabras de todos los días no son raras" {
        listOf("de", "que", "casa", "cerebro", "lectura", "jardín", "árboles").forAll {
            lexicon.isRare(it).shouldBeFalse()
        }
    }

    "las que quedan fuera de las 5.000, y las que no están, sí" {
        listOf("comprensión", "extraordinariamente", "otorrinolaringólogo", "xyzzy").forAll {
            lexicon.isRare(it).shouldBeTrue()
        }
    }

    "están en la lista sus formas, y ninguna otra (docs/05 §3.4)" {
        listOf("de", "que", "casa", "cerebro", "lectura", "jardín", "árboles").forAll {
            lexicon.contains(it).shouldBeTrue()
        }
        listOf("xyzzy", "concenxtración").forAll { lexicon.contains(it).shouldBeFalse() }
    }

    "una forma más allá de las 5.000 está en la lista y a la vez es rara" {
        listOf("comprensión", "concentración", "extraordinariamente").forAll {
            lexicon.contains(it).shouldBeTrue()
            lexicon.isRare(it).shouldBeTrue()
        }
    }

    "las formas salen en el orden de la lista, las primeras que se piden y ninguna repetida" {
        val forms = SpanishFrequencyList.forms()
        forms.take(4) shouldBe listOf("de", "que", "no", "a")
        forms.size shouldBe forms.distinct().size
        forms.forAll { lexicon.isRare(it).shouldBeFalse() }
        SpanishFrequencyList.forms(limit = 10).size shouldBe 10
        forms.contains("comprensión").shouldBeFalse()
    }

    "con la lista, el tokenizador marca las raras y no las funcionales" {
        // «amplia» también es rara en subtítulos: la lista es de lengua hablada
        val text = "La casa tiene una comprensión extraordinariamente buena."
        val tokens = Tokenizer(SpanishProfile(lexicon)).tokenize(text)
        tokens.filter { it.isRare }.map { text.substring(it.start, it.end) } shouldBe
            listOf("comprensión", "extraordinariamente")
        lexicon.isRare("amplia").shouldBeTrue()
    }
})
