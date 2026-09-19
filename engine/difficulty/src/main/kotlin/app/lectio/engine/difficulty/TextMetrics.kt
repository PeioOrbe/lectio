package app.lectio.engine.difficulty

import app.lectio.engine.tokenizer.Lexicon
import app.lectio.engine.tokenizer.NoLexicon
import app.lectio.engine.tokenizer.Token

/**
 * Los indicadores de un texto que guarda `TextEntity` (docs/03 §2.1) y de los que sale su
 * dificultad (docs/04 §5). Se calculan sin red, a partir de los tokens.
 *
 * [charCount] cuenta las letras y cifras de las palabras, sin espacios ni signos: es el
 * denominador de los caracteres por minuto (docs/04 §7.3), que tienen que depender lo menos
 * posible de la lengua y de la puntuación. docs/03 no lo precisaba.
 *
 * Las cifras cuentan como palabras para el WPM ([wordCount]) pero no entran en las fórmulas de
 * legibilidad: no tienen sílabas (docs/04 §1), y con ellas en P y fuera de S, un texto con muchas
 * cifras daba un INFLESZ por encima de 100. Hallazgo de la revisión de la fase 1. Por lo mismo,
 * las proporciones de palabras raras y de sufijos de abstracción se calculan sobre las palabras
 * sin cifras: una cifra no puede ser rara ni llevar sufijo, y contarla en el denominador rebajaba
 * las dos.
 */
data class TextMetrics(
    val wordCount: Int,
    val charCount: Int,
    val syllableCount: Int,
    val sentenceCount: Int,
    val paragraphCount: Int,
    /** Letras y cifras por palabra: [charCount] / [wordCount]. */
    val meanWordLength: Double,
    /** Palabras por frase. */
    val meanSentenceLength: Double,
    /**
     * Proporción, sobre las palabras sin cifras, de las que quedan fuera de las N más frecuentes
     * del léxico en uso; null sin léxico (P7).
     */
    val rareWordRatio: Double?,
    /**
     * Proporción, sobre las palabras sin cifras, de las que llevan sufijo de abstracción: -ción,
     * -sión, -idad, -ismo, -encia, -miento.
     */
    val abstractSuffixRatio: Double,
    /** Conectores de subordinación por cada 100 palabras (docs/04 §5.2). */
    val subordinationDensity: Double,
    /** Índice de Szigriszt-Pazos, escala INFLESZ; null sin palabras o sin frases. */
    val inflesz: Double?,
    /** Fernández Huerta, corregido; señal secundaria ([fernandezHuerta]). */
    val fernandezHuerta: Double?,
) {
    companion object {
        /** Con sus plurales: `comunicaciones` también cuenta. */
        private val ABSTRACT_SUFFIXES = listOf(
            "ción", "ciones", "sión", "siones", "idad", "idades", "ismo", "ismos", "encia", "encias",
            "miento", "mientos",
        )

        /** Letras que tiene que haber delante del sufijo: `mismo`, `sismo` o `edad` no son abstracción. */
        private const val MIN_STEM = 3

        /** Conectores de docs/04 §5.2, en minúsculas y palabra a palabra. */
        private val SUBORDINATORS: List<List<String>> = listOf(
            listOf("aunque"),
            listOf("mediante"),
            listOf("en", "tanto", "que"),
            listOf("por", "cuanto"),
            listOf("dado", "que"),
        )

        private const val PER_HUNDRED = 100.0

        fun of(
            text: String,
            tokens: List<Token>,
            lexicon: Lexicon = NoLexicon,
        ): TextMetrics {
            val words = tokens.filter { it.isWord }
            val lower = words.map { text.substring(it.start, it.end).lowercase() }
            val wordCount = words.size
            val syllables = words.sumOf { it.syllables }
            val readable = words.count { it.kind == Token.Kind.WORD } // P de las fórmulas: sin cifras
            val sentences = tokens.count { it.isSentenceEnd }
            val charCount = words.sumOf { t -> (t.start until t.end).count { text[it].isLetterOrDigit() } }
            fun ratio(n: Int) = if (wordCount == 0) 0.0 else n.toDouble() / wordCount
            fun wordRatio(n: Int) = if (readable == 0) 0.0 else n.toDouble() / readable
            return TextMetrics(
                wordCount = wordCount,
                charCount = charCount,
                syllableCount = syllables,
                sentenceCount = sentences,
                paragraphCount = tokens.count { it.isParagraphEnd },
                meanWordLength = ratio(charCount),
                meanSentenceLength = if (sentences == 0) 0.0 else wordCount.toDouble() / sentences,
                rareWordRatio = if (lexicon.id == NoLexicon.id) null else wordRatio(words.count { it.isRare }),
                abstractSuffixRatio = wordRatio(lower.count(::hasAbstractSuffix)),
                subordinationDensity = ratio(countSequences(lower, SUBORDINATORS)) * PER_HUNDRED,
                inflesz = inflesz(syllables, readable, sentences),
                fernandezHuerta = fernandezHuerta(syllables, readable, sentences),
            )
        }

        private fun hasAbstractSuffix(word: String): Boolean =
            ABSTRACT_SUFFIXES.any { word.endsWith(it) && word.length - it.length >= MIN_STEM }

        private fun countSequences(
            words: List<String>,
            sequences: List<List<String>>,
        ): Int = words.indices.count { i ->
            sequences.any { seq -> seq.indices.all { k -> words.getOrNull(i + k) == seq[k] } }
        }
    }
}
