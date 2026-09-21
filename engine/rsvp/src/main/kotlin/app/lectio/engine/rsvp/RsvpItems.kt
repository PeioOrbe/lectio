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

    /**
     * Varias palabras presentadas como una sola unidad (modo 4, docs/04 §4), o una zona de un
     * renglón (modo 5, §4.4). Va al final del enum porque los nombres pueden acabar guardados.
     */
    GROUP,
}

/**
 * Cómo se agrupa un texto: los rangos de tokens que eligió el agrupador (docs/04 §4.2) o las zonas
 * de un renglón (§4.4), cómo se reparte el tiempo entre ellos (§4.3) y el texto al que apuntan los
 * tokens, que hace falta para contar letras.
 */
data class Grouping(
    /** Los rangos, que deben cubrir los tokens en orden y sin huecos. */
    val groups: List<IntRange>,
    val timing: ChunkTiming,
    /** El texto original: los offsets de los tokens apuntan a él. */
    val text: String,
) {
    /**
     * Letras y cifras del tramo `[start, end)` del texto: la `c` de `a + b·c`, con la definición de
     * `TextMetrics.charCount`. Se cuenta sobre el **tramo**, y no token a token, para que un grupo,
     * una palabra suelta y un trozo de palabra partida se midan igual: entre dos palabras no hay
     * letras ni cifras, así que para un grupo da lo mismo que sumar las de sus palabras.
     */
    fun lettersBetween(
        start: Int,
        end: Int,
    ): Int {
        var n = 0
        for (i in start until end) if (text[i].isLetterOrDigit()) n++
        return n
    }
}

/**
 * La secuencia de ítems de un texto, en arrays planos para que el bucle de fotograma no asigne
 * nada (docs/02 §5). No depende del WPM: la misma disposición sirve para cualquier velocidad, y
 * solo las duraciones de [RsvpPlan] cambian con ella.
 *
 * Un ítem es una palabra, un trozo de palabra, un signo suelto, una pausa o —desde la fase 4— un
 * **grupo** de palabras. En modo natural hay una pausa por frase y por párrafo; en constante, solo
 * por párrafo. Con grupos, una frase que termina *dentro* de un grupo no tiene pausa propia: el
 * grupo se la llevó por delante, que es lo que docs/10 §50b permite con penalización.
 *
 * Los grupos viven aquí y no en `:engine:chunking` por una razón práctica que es también de
 * diseño: el lector entero —el planificador, el registro del timing, los tramos, el retomar—
 * consume esta clase. Si el modo 4 tuviera su propia línea temporal, cada uno de ellos tendría dos
 * caminos, y el experimento D compararía dos implementaciones en vez de dos disposiciones.
 */
class RsvpItems private constructor(b: Builder) {
    /**
     * El modo con que se dispuso: de él depende qué pausas hay (frase y párrafo en natural; solo
     * párrafo en constante), así que se mide con el mismo.
     */
    val mode: TimingMode = b.mode
    val params: NaturalParams = b.params

    /**
     * Cómo se reparte el tiempo entre los grupos (docs/04 §4.3), o `null` si la disposición no
     * agrupa. Se guarda aquí por lo mismo que [mode]: la disposición y su forma de medirse van
     * juntas, y así [RsvpPlan.build] no necesita que nadie se la vuelva a decir en cada tramo.
     */
    val chunkTiming: ChunkTiming? = b.chunkTiming

    /** El primer token de cada ítem; en una pausa, el token que la precede. */
    val tokenIndex: IntArray = b.token.toIntArray()

    /** El token siguiente al último del ítem: `tokenIndex + 1` salvo en un grupo. */
    val tokenEnd: IntArray = b.tokenEnd.toIntArray()
    val kinds: Array<ItemKind> = b.kind.toTypedArray()

    /** Inicio del texto del ítem en el texto original; en una pausa, el final del token. */
    val charStart: IntArray = b.start.toIntArray()
    val charEnd: IntArray = b.end.toIntArray()

    /** En un [ItemKind.WORD_PART], su posición entre las partes de la palabra; 0 en el resto. */
    val partIndex: IntArray = b.part.toIntArray()

    /** En un [ItemKind.WORD_PART], cuántas partes tiene la palabra; 1 en el resto. */
    val partCount: IntArray = b.parts.toIntArray()

    /**
     * Palabras que **empiezan** en cada ítem: 1 en una palabra o en la primera parte de una
     * partida, n en un grupo de n palabras, 0 en una pausa, en un signo o en una parte que no es la
     * primera. Es el denominador de todo WPM: sin él, un bloque de quinientas palabras agrupadas de
     * cinco en cinco declararía cien.
     */
    val wordsIn: IntArray = b.words.toIntArray()

    /**
     * En una disposición agrupada, las letras y cifras de cada ítem que se presenta —grupo, palabra
     * suelta o trozo de palabra—, con la definición de `TextMetrics.charCount`: es la `c` de
     * `msGrupo = a + b·c`, y tiene que ser la misma cuenta en todos o la `b` se resolvería sobre una
     * mezcla. 0 en las pausas y en una disposición sin grupos, donde el modelo lineal no se aplica.
     */
    val groupChars: IntArray = b.chars.toIntArray()

    /**
     * Índice de palabra (0-based, entre las palabras del texto) al que pertenece cada ítem: el de
     * la **primera** palabra que empieza en él o, si no empieza ninguna, el mismo que el ítem
     * anterior. -1 en un signo suelto anterior a la primera palabra. Es el `wordIndex` de
     * `presentation_sample` e `interaction_event`.
     *
     * Sin grupos coincide con «la palabra que empieza en él o la última que empezó antes». Con
     * grupos no es lo mismo, y por eso se define así: la pausa que sigue a un grupo tiene que
     * apuntar al grupo, no a su última palabra, o buscar esa palabra encontraría la pausa.
     */
    val wordIndex: IntArray = IntArray(tokenIndex.size).also { w ->
        var next = 0
        for (i in w.indices) {
            val n = wordsIn[i]
            w[i] = when {
                n > 0 -> next.also { next += n }
                i > 0 -> w[i - 1]
                else -> -1
            }
        }
    }

    val size: Int get() = tokenIndex.size

    /** Si con el ítem [i] aparece al menos una palabra nueva. */
    fun startsWord(i: Int): Boolean = wordsIn[i] > 0

    /** Las palabras que empiezan en el ítem [i]; vacío si no empieza ninguna. */
    fun wordsOf(i: Int): IntRange = if (wordsIn[i] > 0) wordIndex[i] until wordIndex[i] + wordsIn[i] else IntRange.EMPTY

    /**
     * Los caracteres del ítem [i] que van a `presentation_sample.itemChars`. En una disposición
     * agrupada, sus letras y cifras ([groupChars]), las mismas en un grupo que en una palabra suelta:
     * en un grupo `charEnd - charStart` metería los espacios y los signos del medio. Sin grupos, el
     * núcleo de la palabra o del trozo, como desde la fase 1; las dos cuentas solo difieren en los
     * tokens con signos por dentro («1.500», «franco-alemán»).
     */
    fun itemChars(i: Int): Int = if (chunkTiming != null) groupChars[i] else charEnd[i] - charStart[i]

    /** Palabras que empiezan en `[from, to)`: el denominador del WPM de un tramo. */
    fun wordCount(
        from: Int = 0,
        to: Int = size,
    ): Int {
        var sum = 0
        for (i in from until to) sum += wordsIn[i]
        return sum
    }

    /**
     * El primer ítem que contiene la palabra [word] (índice de palabra), o -1 si no existe. Con
     * grupos, una palabra del interior de un grupo no empieza ningún ítem: lo que se devuelve es
     * el grupo, que es donde el lector la vio.
     */
    fun firstItemOfWord(word: Int): Int {
        val found = if (word < 0) -1 else wordIndex.binarySearch(word)
        // si no está, el candidato es el último ítem que empezó antes que ella
        var i = if (found >= 0 || word < 0) found else -found - 2
        while (i > 0 && wordIndex[i - 1] == wordIndex[i]) i--
        val contains = i >= 0 && (wordIndex[i] == word || (wordIndex[i] >= 0 && wordIndex[i] + wordsIn[i] > word))
        return if (contains) i else -1
    }

    /**
     * El primer ítem que contiene el token [token], o -1 si ese token no tiene ítem (un salto de
     * párrafo). Con grupos, un token interior no empieza ningún ítem, y devolver -1 ahí haría que
     * retroceder a una frase engullida por un grupo saltara al principio del bloque sin avisar.
     */
    fun firstItemOf(token: Int): Int {
        // el último ítem que empieza en el token o antes (con repetidos, la búsqueda cae en cualquiera)
        val found = tokenIndex.binarySearch(token)
        var j = if (found >= 0) found else -found - 2
        while (j + 1 < size && tokenIndex[j + 1] <= token) j++

        // Hacia atrás, el primero que lo contiene. Las pausas no contienen ningún token —van tras
        // uno— y se saltan: la que sigue a un grupo apunta a su último token, y encontrarla a ella
        // en vez de al grupo es justo el fallo que esto evita. En cuanto un ítem que no es pausa
        // acaba antes del token, ninguno anterior puede contenerlo.
        var result = -1
        while (j >= 0) {
            val pause = kinds[j] == ItemKind.SENTENCE_PAUSE || kinds[j] == ItemKind.PARAGRAPH_PAUSE
            if (!pause) {
                if (token < tokenEnd[j]) result = j else break
            }
            j--
        }
        return result
    }

    companion object {
        /**
         * Dispone los ítems de [tokens], uno por token. [splits] devuelve, para el índice de un
         * token que no cabe en pantalla, los puntos de corte dentro de su núcleo (de
         * `SpanishSyllables.hyphenationPoints`, elegidos al medir); `null` si cabe entero. Qué
         * finales llevan pausa lo dice [hasPause].
         */
        fun layout(
            tokens: List<Token>,
            mode: TimingMode,
            p: NaturalParams,
            splits: (Int) -> IntArray? = { null },
        ): RsvpItems {
            val b = Builder(mode, p, tokens.size, grouping = null)
            tokens.forEachIndexed { t, token ->
                if (token.kind == Token.Kind.PARAGRAPH_BREAK) return@forEachIndexed
                b.addToken(t, token, splits(t))
                b.addPauseAfter(t, token)
            }
            return RsvpItems(b)
        }

        /**
         * Dispone los ítems de [tokens] **agrupados** según [grouping].
         *
         * Un grupo de un solo token se dispone como sin agrupar: si es una palabra que no cabe, se
         * parte por [splits] igual que en el modo palabra a palabra (docs/10 §44b). Un grupo que
         * solo tiene un salto de párrafo no da ítem, como el salto en [layout].
         *
         * Tras cada grupo va la pausa que le toque a su **último** token. Las frases que terminan
         * dentro de un grupo no la tienen: el grupo se las llevó por delante.
         */
        fun layoutGroups(
            tokens: List<Token>,
            mode: TimingMode,
            p: NaturalParams,
            grouping: Grouping,
            splits: (Int) -> IntArray? = { null },
        ): RsvpItems {
            val b = Builder(mode, p, tokens.size, grouping = grouping)
            var expected = 0
            for (g in grouping.groups) {
                require(g.first == expected) { "los grupos tienen que cubrir el texto en orden: $g tras $expected" }
                expected = g.last + 1
                val shown = g.filter { tokens[it].kind != Token.Kind.PARAGRAPH_BREAK }
                when {
                    shown.isEmpty() -> Unit
                    shown.size == 1 -> b.addToken(shown[0], tokens[shown[0]], splits(shown[0]))
                    else -> b.addGroup(tokens, shown.first(), shown.last() + 1)
                }
                if (shown.isNotEmpty()) b.addPauseAfter(shown.last(), tokens[shown.last()])
            }
            require(expected == tokens.size) { "los grupos se quedan en el token $expected de ${tokens.size}" }
            return RsvpItems(b)
        }
    }

    private class Builder(
        val mode: TimingMode,
        val params: NaturalParams,
        capacity: Int,
        val grouping: Grouping?,
    ) {
        val chunkTiming: ChunkTiming? = grouping?.timing

        val token = ArrayList<Int>(capacity)
        val tokenEnd = ArrayList<Int>(capacity)
        val kind = ArrayList<ItemKind>(capacity)
        val start = ArrayList<Int>(capacity)
        val end = ArrayList<Int>(capacity)
        val part = ArrayList<Int>(capacity)
        val parts = ArrayList<Int>(capacity)
        val words = ArrayList<Int>(capacity)
        val chars = ArrayList<Int>(capacity)

        /** Un token solo: una palabra, una cifra, un signo o una palabra partida en trozos. */
        fun addToken(
            t: Int,
            tok: Token,
            splits: IntArray?,
        ) {
            val cuts = splits
                ?.filter { it in 1 until tok.length }
                ?.distinct()
                ?.sorted()
                ?.takeIf { it.isNotEmpty() && tok.kind == Token.Kind.WORD }
            when {
                cuts != null -> addParts(t, tok, cuts)
                tok.isWord -> add(
                    t,
                    t + 1,
                    ItemKind.WORD,
                    tok.start,
                    tok.end,
                    words = 1,
                    chars = letters(tok.start, tok.end),
                )
                else -> add(t, t + 1, ItemKind.SYMBOL, tok.start, tok.end, words = 0, chars = 0)
            }
        }

        fun addGroup(
            tokens: List<Token>,
            first: Int,
            endExclusive: Int,
        ) {
            val w = (first until endExclusive).count { tokens[it].isWord }
            val s = tokens[first].start
            val e = tokens[endExclusive - 1].end
            add(first, endExclusive, ItemKind.GROUP, s, e, w, letters(s, e))
        }

        fun addPauseAfter(
            t: Int,
            tok: Token,
        ) {
            if (!hasPause(tok, mode, params)) return
            val k = if (tok.isParagraphEnd) ItemKind.PARAGRAPH_PAUSE else ItemKind.SENTENCE_PAUSE
            add(t, t + 1, k, tok.end, tok.end, words = 0, chars = 0)
        }

        private fun addParts(
            t: Int,
            tok: Token,
            cuts: List<Int>,
        ) {
            val bounds = listOf(0) + cuts + tok.length
            for (k in 0 until bounds.size - 1) {
                val s = tok.start + bounds[k]
                val e = tok.start + bounds[k + 1]
                add(t, t + 1, ItemKind.WORD_PART, s, e, words = if (k == 0) 1 else 0, chars = letters(s, e))
                part[part.lastIndex] = k
                parts[parts.lastIndex] = bounds.size - 1
            }
        }

        /** La `c` de un tramo en una disposición agrupada; 0 sin grupos, donde no se usa. */
        private fun letters(
            start: Int,
            end: Int,
        ): Int = grouping?.lettersBetween(start, end) ?: 0

        @Suppress("LongParameterList") // una columna por array: agruparlas solo movería el problema
        private fun add(
            t: Int,
            tEnd: Int,
            k: ItemKind,
            s: Int,
            e: Int,
            words: Int,
            chars: Int,
        ) {
            token += t
            tokenEnd += tEnd
            kind += k
            start += s
            end += e
            part += 0
            parts += 1
            this.words += words
            this.chars += chars
        }
    }
}
