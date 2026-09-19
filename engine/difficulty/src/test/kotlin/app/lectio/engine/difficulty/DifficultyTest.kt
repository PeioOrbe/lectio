package app.lectio.engine.difficulty

import app.lectio.engine.tokenizer.RankedLexicon
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.engine.tokenizer.Token
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeBetween
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.checkAll

/** Fórmulas de docs/04 §5, con los números calculados a mano. */
class DifficultyTest : StringSpec({
    "INFLESZ: 206,835 − 62,3 · S/P − P/F" {
        // 150 sílabas, 100 palabras, 5 frases: 206,835 − 93,45 − 20
        inflesz(150, 100, 5)!! shouldBe (93.385 plusOrMinus 1e-9)
        inflesz(0, 0, 0).shouldBeNull()
        inflesz(10, 5, 0).shouldBeNull()
    }

    "Fernández Huerta corregido: 206,84 − 60 · S/P − 1,02 · P/F" {
        fernandezHuerta(150, 100, 5)!! shouldBe (96.44 plusOrMinus 1e-9)
        fernandezHuerta(0, 0, 3).shouldBeNull()
    }

    "las cinco franjas de INFLESZ" {
        listOf(
            10.0 to InfleszLabel.VERY_DIFFICULT,
            39.9 to InfleszLabel.VERY_DIFFICULT,
            40.0 to InfleszLabel.SOMEWHAT_DIFFICULT,
            55.0 to InfleszLabel.NORMAL,
            64.9 to InfleszLabel.NORMAL,
            65.0 to InfleszLabel.FAIRLY_EASY,
            80.0 to InfleszLabel.VERY_EASY,
            101.0 to InfleszLabel.VERY_EASY,
        ).forAll { (index, label) -> InfleszLabel.of(index) shouldBe label }
    }

    "la puntuación compuesta, término a término" {
        val m = TextMetrics(
            wordCount = 100, charCount = 500, syllableCount = 200, sentenceCount = 4, paragraphCount = 1,
            meanWordLength = 5.0, meanSentenceLength = 26.0, rareWordRatio = 0.125, abstractSuffixRatio = 0.04,
            subordinationDensity = 3.0, inflesz = 60.0, fernandezHuerta = null,
        )
        // 0,30·0,4 + 0,20·0,5 + 0,25·0,5 + 0,10·0,5 + 0,15·0,5
        difficultyScore(m) shouldBe (0.47 plusOrMinus 1e-9)
        difficultyScore(m.copy(inflesz = null)) shouldBe (0.47 + 0.30 * 0.1 plusOrMinus 1e-9)
        // sin léxico: los otros cuatro términos (0,345) sobre 0,75
        difficultyScore(m.copy(rareWordRatio = null)) shouldBe (0.345 / 0.75 plusOrMinus 1e-9)
    }

    "los indicadores de un texto" {
        val text = "La concentración mejora mediante la práctica. Aunque cuesta, sirve.\nDado que funciona, sigo."
        val m = TextMetrics.of(text, Tokenizer().tokenize(text))
        m.wordCount shouldBe 13
        m.sentenceCount shouldBe 3
        m.paragraphCount shouldBe 2
        m.syllableCount shouldBe 29
        m.charCount shouldBe text.count { it.isLetter() }
        m.abstractSuffixRatio shouldBe (1.0 / 13 plusOrMinus 1e-9)
        // mediante, aunque, dado que
        m.subordinationDensity shouldBe (300.0 / 13 plusOrMinus 1e-9)
        m.meanSentenceLength shouldBe (13.0 / 3 plusOrMinus 1e-9)
        m.rareWordRatio shouldBe null // sin léxico no se sabe
        m.inflesz!! shouldBe (206.835 - 62.3 * 29 / 13 - 13.0 / 3 plusOrMinus 1e-9)
    }

    "las cifras cuentan para el WPM pero no entran en INFLESZ, que no tiene sílabas para ellas" {
        val text = "En 2008 la inflación subió un 4,1 % y el paro llegó al 11,3 % en 1.200 municipios."
        val m = TextMetrics.of(text, Tokenizer().tokenize(text))
        m.wordCount shouldBe 16
        m.syllableCount shouldBe 20
        // 12 palabras sin las cifras: 206,835 − 62,3 · 20/12 − 12/1
        m.inflesz!! shouldBe (206.835 - 62.3 * 20 / 12 - 12.0 plusOrMinus 1e-9)
        // «inflación», entre las 12 palabras sin cifras: una cifra no puede llevar sufijo
        m.abstractSuffixRatio shouldBe (1.0 / 12 plusOrMinus 1e-9)
    }

    "los sufijos de abstracción cuentan en plural y no en mismo ni en edad" {
        val text = "Las comunicaciones y las investigaciones de las universidades. Lo mismo dijo él a su edad."
        val m = TextMetrics.of(text, Tokenizer().tokenize(text))
        m.abstractSuffixRatio shouldBe (3.0 / m.wordCount plusOrMinus 1e-9)
    }

    "un texto vacío no tiene legibilidad" {
        TextMetrics.of("", emptyList()).let {
            it.wordCount shouldBe 0
            it.inflesz.shouldBeNull()
            it.meanWordLength shouldBe 0.0
            it.meanSentenceLength shouldBe 0.0
        }
    }

    "la dificultad queda siempre en [0, 1] y los recuentos cuadran con los del tokenizador" {
        val lexicon = RankedLexicon("TEST", SpanishText.words.take(40).withIndex().associate { (i, w) -> w to i })
        val tokenizer = Tokenizer(SpanishProfile(lexicon))
        checkAll(SpanishText.config, SpanishText.sample()) { sample ->
            val tokens = tokenizer.tokenize(sample.text)
            val m = TextMetrics.of(sample.text, tokens, lexicon)
            m.wordCount shouldBe sample.words
            m.sentenceCount shouldBe sample.sentences
            val readable = tokens.count { it.kind == Token.Kind.WORD }
            m.rareWordRatio shouldBe (tokens.count { it.kind == Token.Kind.WORD && it.isRare }.toDouble() / readable)
            TextMetrics.of(sample.text, tokens).rareWordRatio shouldBe null
            difficultyScore(m).shouldBeBetween(0.0, 1.0, 0.0)
        }
    }
})
