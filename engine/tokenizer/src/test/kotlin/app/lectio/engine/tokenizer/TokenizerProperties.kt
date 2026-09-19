package app.lectio.engine.tokenizer

import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.property.checkAll

/**
 * Invariantes del tokenizador sobre prosa generada. Cada propiedad reúne primero los tokens que
 * la incumplen y hace una sola aserción: así el mensaje de fallo dice cuáles son, y un texto de
 * 600 palabras no se convierte en 2.000 aserciones por iteración.
 */
class TokenizerProperties : StringSpec({
    val tokenizer = Tokenizer()

    "no se pierde ni se duplica ningún carácter visible, y el orden se conserva" {
        checkAll(SpanishText.config, SpanishText.text()) { text ->
            val rebuilt = tokenizer.tokenize(text)
                .filter { it.kind != Token.Kind.PARAGRAPH_BREAK }
                .joinToString("") { it.display(text) }
            rebuilt.filterNot { it.isWhitespace() } shouldBe text.filterNot { it.isWhitespace() }
        }
    }

    "cuenta las mismas palabras y frases que escribió el generador: el denominador del WPM" {
        checkAll(SpanishText.config, SpanishText.sample()) { sample ->
            val tokens = tokenizer.tokenize(sample.text)
            tokens.wordCount() shouldBe sample.words
            tokens.count { it.isSentenceEnd } shouldBe sample.sentences
        }
    }

    "los tokens van en orden y no se solapan" {
        checkAll(SpanishText.config, SpanishText.text()) { text ->
            tokenizer.tokenize(text).zipWithNext().filter { (a, b) -> b.start < a.end }.shouldBeEmpty()
        }
    }

    "el núcleo de una palabra empieza y acaba en letra o cifra y no contiene espacios que separen" {
        checkAll(SpanishText.config, SpanishText.text()) { text ->
            tokenizer.tokenize(text)
                .filter { it.isWord }
                .map { text.substring(it.start, it.end) }
                .filter { core ->
                    !core.first().isLetterOrDigit() || !core.last().isLetterOrDigit() || ' ' in core || '\n' in core
                }
                .shouldBeEmpty()
        }
    }

    "¿ y ¡ nunca quedan detrás de una palabra" {
        checkAll(SpanishText.config, SpanishText.text()) { text ->
            tokenizer.tokenize(text).filter { '¿' in it.trailingPunct || '¡' in it.trailingPunct }.shouldBeEmpty()
        }
    }

    "las frases se abren y se cierran por turnos" {
        checkAll(SpanishText.config, SpanishText.text()) { text ->
            val words = tokenizer.tokenize(text).filter { it.isWord }
            words.first().isSentenceStart shouldBe true
            words.last().isSentenceEnd shouldBe true
            words.zipWithNext().filter { (a, b) -> b.isSentenceStart != a.isSentenceEnd }.shouldBeEmpty()
        }
    }

    "cada párrafo tiene un único final, justo antes del salto" {
        checkAll(SpanishText.config, SpanishText.text()) { text ->
            val tokens = tokenizer.tokenize(text)
            val breaks = tokens.count { it.kind == Token.Kind.PARAGRAPH_BREAK }
            tokens.count { it.isParagraphEnd } shouldBe breaks + 1
            tokens.zipWithNext()
                .filter { (a, b) -> b.kind == Token.Kind.PARAGRAPH_BREAK && !a.isParagraphEnd }
                .shouldBeEmpty()
        }
    }

    "solo las palabras tienen sílabas, y al menos una" {
        checkAll(SpanishText.config, SpanishText.text()) { text ->
            tokenizer.tokenize(text)
                .filter { if (it.kind == Token.Kind.WORD) it.syllables < 1 else it.syllables != 0 }
                .shouldBeEmpty()
        }
    }
})
