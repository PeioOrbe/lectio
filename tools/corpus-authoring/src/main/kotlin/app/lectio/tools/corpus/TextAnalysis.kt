package app.lectio.tools.corpus

import app.lectio.engine.tokenizer.Token

/**
 * El cuerpo de un texto del corpus con lo que hace falta para juzgar sus offsets: dónde acaban sus
 * frases, dónde empiezan sus párrafos y qué palabras parte un índice.
 *
 * Todo se mide sobre el texto **tal como está en el fichero**, sin normalizar nada: normalizar
 * desplazaría los offsets y estaríamos validando un texto que no es el que se va a leer.
 */
class TextAnalysis(
    val body: String,
    val measured: Measured,
) {

    /** Las frases, como intervalos semiabiertos sobre [body]. */
    val sentences: List<IntRange> = buildSentences(measured.tokens)

    /** Los párrafos, separados por una o más líneas en blanco. */
    val paragraphs: List<IntRange> = buildParagraphs(body)

    /** Las palabras y cifras, que son las que no se pueden partir. */
    private val words: List<Token> = measured.tokens.filter { it.isWord }

    /** Un offset parte una palabra si cae dentro de su núcleo, ni al principio ni al final. */
    fun splitsWord(offset: Int): Boolean = words.any { offset > it.start && offset < it.end }

    /** Cuántas frases caben enteras en un hueco. Es lo que decide si dos evidencias están pegadas. */
    fun fullSentencesIn(gap: IntRange): Int = sentences.count { it.first >= gap.first && it.last <= gap.last }

    /** Cuántas palabras hay en un tramo. */
    fun wordsIn(range: IntRange): Int = words.count { it.start >= range.first && it.end <= range.last + 1 }

    /** En qué párrafo cae un offset, contando desde 1; 0 si se sale del texto. */
    fun paragraphOf(offset: Int): Int {
        val index = paragraphs.indexOfFirst { offset >= it.first && offset <= it.last }
        return if (index < 0) 0 else index + 1
    }

    /**
     * Los saltos de línea sueltos: un `\n` que no forma parte de una línea en blanco. El formato
     * pide una línea en blanco entre párrafos (docs/06 §2.2) y el piloto tenía los dos convenios a
     * la vez, uno por fichero.
     */
    fun singleLineBreaks(): List<Int> = body.indices.filter { i ->
        body[i] == '\n' &&
            (i == 0 || body[i - 1] != '\n') &&
            (i == body.lastIndex || body[i + 1] != '\n')
    }

    /** El tramo del texto que cita una pregunta, verbatim. */
    fun fragment(
        start: Int,
        end: Int,
    ): String = body.substring(start, end)

    /** Dónde cae un offset dentro del texto, de 0 a 1. Para decir «al 99 %». */
    fun positionOf(offset: Int): Double = if (body.isEmpty()) 0.0 else offset.toDouble() / body.length

    private companion object {
        fun buildSentences(tokens: List<Token>): List<IntRange> {
            val out = mutableListOf<IntRange>()
            var start: Int? = null
            tokens.filter { it.isWord }.forEach { token ->
                val from = start ?: token.start
                if (token.isSentenceEnd) {
                    out += from..(token.end + token.trailingPunct.length - 1)
                    start = null
                } else {
                    start = from
                }
            }
            val pending = start
            val last = tokens.lastOrNull { it.isWord }
            if (pending != null && last != null) out += pending..(last.end - 1)
            return out
        }

        fun buildParagraphs(body: String): List<IntRange> {
            val out = mutableListOf<IntRange>()
            var start = 0
            var i = 0
            while (i < body.length) {
                if (body[i] == '\n' && i + 1 < body.length && body[i + 1] == '\n') {
                    if (i > start) out += start..(i - 1)
                    var j = i
                    while (j < body.length && body[j] == '\n') j++
                    start = j
                    i = j
                } else {
                    i++
                }
            }
            if (start < body.length) out += start..body.lastIndex
            return out
        }
    }
}
