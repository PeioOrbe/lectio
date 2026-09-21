package app.lectio.engine.rsvp

import app.lectio.engine.tokenizer.Token

/**
 * Hasta [words] tokens seguidos por grupo, sin cruzar nunca un final de párrafo, y el salto de
 * párrafo solo. No busca cortes buenos: busca ser una partición legal cualquiera, porque los
 * invariantes de la disposición y del reparto tienen que valer para todas.
 */
internal fun naiveGroups(
    tokens: List<Token>,
    words: Int,
): List<IntRange> {
    val groups = ArrayList<IntRange>()
    var start = 0
    while (start < tokens.size) {
        val end = if (tokens[start].kind == Token.Kind.PARAGRAPH_BREAK) start + 1 else groupEnd(tokens, start, words)
        groups += start until end
        start = end
    }
    return groups
}

/** Dónde acaba el grupo que empieza en [start]: tras [words] tokens, antes de un salto o tras un final de párrafo. */
private fun groupEnd(
    tokens: List<Token>,
    start: Int,
    words: Int,
): Int {
    var end = start
    while (end < tokens.size && end - start < words && tokens[end].kind != Token.Kind.PARAGRAPH_BREAK) {
        end++
        if (tokens[end - 1].isParagraphEnd) break
    }
    return end
}

/** La agrupación ingenua de [text] en grupos de hasta [words] tokens. */
internal fun naiveGrouping(
    text: String,
    tokens: List<Token>,
    words: Int,
    timing: ChunkTiming = ChunkTiming.FixedPlusLinear(),
): Grouping = Grouping(naiveGroups(tokens, words), timing, text)
