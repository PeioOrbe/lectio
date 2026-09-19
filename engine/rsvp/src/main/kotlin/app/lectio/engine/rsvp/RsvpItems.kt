package app.lectio.engine.rsvp

import app.lectio.engine.tokenizer.Token

/** Qué ocupa cada ítem de la línea temporal. */
enum class ItemKind {
    /** Una palabra o una cifra entera. */
    WORD,

    /** Un trozo de una palabra que no cabe en pantalla, partida por sílabas (docs/10 §44b, hueco G3). */
    WORD_PART,

    /** Signos sin palabra, como `***`: se presentan, pero no cuentan como palabra. */
    SYMBOL,

    /** Pausa de final de frase: punto de fijación tenue (docs/10 §37c, hueco G2). */
    SENTENCE_PAUSE,

    /** Pausa de final de párrafo: punto de fijación y raya (docs/10 §36b, hueco G2). */
    PARAGRAPH_PAUSE,
}

/**
 * La secuencia de ítems de un texto, en arrays planos para que el bucle de fotograma no asigne
 * nada (docs/02 §5). No depende del WPM: la misma disposición sirve para cualquier velocidad, y
 * solo las duraciones de [RsvpPlan] cambian con ella.
 *
 * Un ítem es una palabra, un trozo de palabra, un signo suelto o una pausa. En modo natural hay
 * una pausa por frase y por párrafo; en constante, solo por párrafo.
 */
class RsvpItems private constructor(b: Builder) {
    /**
     * El modo con que se dispuso: de él depende qué pausas hay (frase y párrafo en natural; solo
     * párrafo en constante), así que se mide con el mismo.
     */
    val mode: TimingMode = b.mode
    val params: NaturalParams = b.params

    /** El token al que pertenece cada ítem; en una pausa, el token que la precede. */
    val tokenIndex: IntArray = b.token.toIntArray()
    val kinds: Array<ItemKind> = b.kind.toTypedArray()

    /** Inicio del texto del ítem en el texto original; en una pausa, el final del token. */
    val charStart: IntArray = b.start.toIntArray()
    val charEnd: IntArray = b.end.toIntArray()

    /** En un [ItemKind.WORD_PART], su posición entre las partes de la palabra; 0 en el resto. */
    val partIndex: IntArray = b.part.toIntArray()

    /** En un [ItemKind.WORD_PART], cuántas partes tiene la palabra; 1 en el resto. */
    val partCount: IntArray = b.parts.toIntArray()

    /**
     * Índice de palabra (0-based, entre las palabras del texto) al que pertenece cada ítem: el de
     * la palabra que empieza en él o la última que empezó antes. -1 en un signo suelto anterior a
     * la primera palabra. Es el `wordIndex` de `presentation_sample` e `interaction_event`.
     */
    val wordIndex: IntArray = IntArray(tokenIndex.size).also { w ->
        var current = -1
        for (i in w.indices) {
            if (kinds[i] == ItemKind.WORD || (kinds[i] == ItemKind.WORD_PART && partIndex[i] == 0)) current++
            w[i] = current
        }
    }

    val size: Int get() = tokenIndex.size

    /** Si con el ítem [i] aparece una palabra nueva: una palabra entera o la primera parte de una partida. */
    fun startsWord(i: Int): Boolean = kinds[i] == ItemKind.WORD || (kinds[i] == ItemKind.WORD_PART && partIndex[i] == 0)

    /** Palabras que empiezan en `[from, to)`: el denominador del WPM de un tramo. */
    fun wordCount(
        from: Int = 0,
        to: Int = size,
    ): Int = (from until to).count(::startsWord)

    /** El primer ítem de la palabra [word] (índice de palabra), o -1 si no existe. */
    fun firstItemOfWord(word: Int): Int {
        val i = wordIndex.binarySearch(word)
        if (i < 0) return -1
        var first = i
        while (first > 0 && wordIndex[first - 1] == word) first--
        return first
    }

    /** El primer ítem del token [token], o -1 si ese token no tiene ítems (un salto de párrafo). */
    fun firstItemOf(token: Int): Int {
        var first = tokenIndex.binarySearch(token)
        while (first > 0 && tokenIndex[first - 1] == token) first--
        return first.coerceAtLeast(-1)
    }

    companion object {
        /**
         * Dispone los ítems de [tokens]. [splits] devuelve, para el índice de un token que no cabe
         * en pantalla, los puntos de corte dentro de su núcleo (de `SpanishSyllables.hyphenationPoints`,
         * elegidos al medir); `null` si cabe entero. Qué finales llevan pausa lo dice [hasPause].
         */
        fun layout(
            tokens: List<Token>,
            mode: TimingMode,
            p: NaturalParams,
            splits: (Int) -> IntArray? = { null },
        ): RsvpItems {
            val b = Builder(mode, p, tokens.size)
            tokens.forEachIndexed { t, token ->
                if (token.kind == Token.Kind.PARAGRAPH_BREAK) return@forEachIndexed
                val cuts = splits(t)
                    ?.filter { it in 1 until token.length }
                    ?.distinct()
                    ?.sorted()
                    ?.takeIf { it.isNotEmpty() && token.kind == Token.Kind.WORD }
                when {
                    cuts != null -> b.addParts(t, token, cuts)
                    token.isWord -> b.add(t, ItemKind.WORD, token.start, token.end)
                    else -> b.add(t, ItemKind.SYMBOL, token.start, token.end)
                }
                if (hasPause(token, mode, p)) {
                    val kind = if (token.isParagraphEnd) ItemKind.PARAGRAPH_PAUSE else ItemKind.SENTENCE_PAUSE
                    b.add(t, kind, token.end, token.end)
                }
            }
            return RsvpItems(b)
        }
    }

    private class Builder(
        val mode: TimingMode,
        val params: NaturalParams,
        capacity: Int,
    ) {
        val token = ArrayList<Int>(capacity)
        val kind = ArrayList<ItemKind>(capacity)
        val start = ArrayList<Int>(capacity)
        val end = ArrayList<Int>(capacity)
        val part = ArrayList<Int>(capacity)
        val parts = ArrayList<Int>(capacity)

        fun add(
            t: Int,
            k: ItemKind,
            s: Int,
            e: Int,
        ) {
            token += t
            kind += k
            start += s
            end += e
            part += 0
            parts += 1
        }

        fun addParts(
            t: Int,
            tok: Token,
            cuts: List<Int>,
        ) {
            val bounds = listOf(0) + cuts + tok.length
            for (k in 0 until bounds.size - 1) {
                add(t, ItemKind.WORD_PART, tok.start + bounds[k], tok.start + bounds[k + 1])
                part[part.lastIndex] = k
                parts[parts.lastIndex] = bounds.size - 1
            }
        }
    }
}
