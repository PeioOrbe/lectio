package app.lectio.engine.ingest

import app.lectio.engine.tokenizer.Token

/**
 * El tamaño de un trozo de entrenamiento, en palabras ([Token.isWord]): 400–600 por defecto, unos
 * 90 s a 400 WPM, configurable en Ajustes (docs/10 §68d). No va al snapshot: no cambia la
 * presentación, y cada trozo guarda sus palabras.
 */
data class ChunkConfig(
    val minWords: Int = DEFAULT_MIN_WORDS,
    val maxWords: Int = DEFAULT_MAX_WORDS,
) {
    init {
        require(minWords >= 1) { "un trozo necesita al menos una palabra: minWords = $minWords" }
        require(maxWords >= minWords) { "maxWords ($maxWords) menor que minWords ($minWords)" }
    }

    companion object {
        const val DEFAULT_MIN_WORDS = 400
        const val DEFAULT_MAX_WORDS = 600
    }
}

/**
 * Un trozo de entrenamiento: `[charStart, charEnd)` del texto limpio, con sus palabras. Es la unidad
 * de una sesión (docs/05 §5) y se guarda como segmento `CHUNK` (docs/03 §2.1).
 */
data class Chunk(
    val charStart: Int,
    val charEnd: Int,
    val wordCount: Int,
)

/**
 * Corta el texto limpio en trozos de entrenamiento (docs/05 §5). Una sesión no se hace con un libro
 * entero sino con trozos de tamaño comparable, y esa comparabilidad es lo que permite comparar
 * sesiones.
 *
 * **Dónde se puede cortar.** En fin de párrafo (docs/10 §69b). Un párrafo de más de
 * [ChunkConfig.maxWords] palabras se puede partir además en fin de frase ([Token.isSentenceEnd]).
 * Una frase de más de `maxWords` no se parte nunca: queda entera en un trozo mayor que el máximo,
 * porque cortarla dejaría una frase a medias al principio de la sesión siguiente.
 *
 * **Qué cortes se eligen.** No se corta a ciegas cada 600 palabras: con párrafos de 100, una sección
 * de 1.250 daría 600 + 600 + 50 y el resto no tendría arreglo. Se busca, por programación dinámica
 * sobre los cortes posibles, la partición que minimiza, por este orden:
 *
 * 1. las palabras que quedan fuera de `[minWords, maxWords]`, sumadas trozo a trozo;
 * 2. los trozos fuera del rango;
 * 3. los cortes dentro de un párrafo;
 * 4. la distancia al centro del rango, al cuadrado: trozos parecidos entre sí.
 *
 * De ahí salen las reglas de la especificación y sus excepciones, que son las únicas:
 *
 * - Si existe una partición con todos los trozos dentro del rango, se encuentra.
 * - Una sección de menos de `minWords` palabras es un solo trozo.
 * - Ningún trozo baja de `minWords / 2` salvo que la sección entera lo haga: un resto así se suma al
 *   trozo de al lado, que es el anterior cuando el resto es el final. Sumarlo siempre deja menos
 *   palabras fuera del rango que dejarlo solo.
 * - Un trozo pasa de `maxWords` por una frase más larga que el máximo, o cuando ninguna partición
 *   cabe en el rango (una sección de 650 palabras con el rango por defecto es un trozo de 650; con
 *   párrafos de 150, 600 y 150 palabras, uno de 900). Sin una frase así no llega nunca al doble del
 *   máximo: partirlo dejaría menos palabras fuera del rango.
 *
 * **Secciones.** Los trozos no cruzan nunca un capítulo: su título es la etiqueta de sus trozos
 * (docs/10 §65b). Cada sección se cubre entera, sin huecos ni solapes: el primer trozo empieza en el
 * inicio de la sección, cada uno donde acaba el anterior y el último en el fin de la sección. Una
 * sección sin palabras (dos títulos seguidos, un `* * *`) no da trozo: no hay nada que leer.
 *
 * **El punto de corte** es el principio de lo que sigue: tras el salto de párrafo, o tras los signos
 * de cierre de la frase y el espacio. El salto y el espacio quedan al final del trozo anterior, y los
 * signos de apertura (`¿`, `«`, la raya) con su palabra al principio del siguiente: cada trozo,
 * tokenizado aparte, presenta las mismas palabras con los mismos signos que dentro del texto.
 */
object TrainingChunker {
    /**
     * [tokens] son los del `Tokenizer` sobre [text], que llega en NFC con los párrafos separados por
     * `\n`. [sections] son los capítulos como rangos de caracteres `inicio until fin`, contiguos y en
     * orden; vacío es el texto entero. Los tokens que empiezan fuera de toda sección no van a ningún
     * trozo.
     */
    fun chunk(
        text: String,
        tokens: List<Token>,
        sections: List<IntRange> = emptyList(),
        config: ChunkConfig = ChunkConfig(),
    ): List<Chunk> {
        val bounds = if (sections.isEmpty()) listOf(0 until text.length) else sections
        requireContiguous(bounds, text.length)
        val content = tokens.filter { it.kind != Token.Kind.PARAGRAPH_BREAK }
        val chunks = ArrayList<Chunk>()
        var next = 0
        for (section in bounds) {
            while (next < content.size && content[next].start < section.first) next++
            val from = next
            while (next < content.size && content[next].start <= section.last) next++
            chunks += SectionChunker(text, content.subList(from, next), config)
                .chunks(section.first, section.last + 1)
        }
        return chunks
    }

    private fun requireContiguous(
        sections: List<IntRange>,
        length: Int,
    ) {
        require(sections.first().first >= 0 && sections.last().last < length) {
            "secciones fuera del texto (0 until $length): $sections"
        }
        require(sections.all { it.last + 1 >= it.first }) { "una sección al revés: $sections" }
        require(sections.zipWithNext().all { (a, b) -> b.first == a.last + 1 }) {
            "las secciones tienen que ser contiguas y estar en orden: $sections"
        }
    }
}

/**
 * Lo mínimo que no se parte: un párrafo, o una frase de un párrafo de más de `maxWords` palabras.
 * [lastToken] es su último token en la lista de la sección.
 */
private class Atom(
    val lastToken: Int,
    val words: Int,
    val endsParagraph: Boolean,
)

/**
 * El coste de una partición, comparado por orden: palabras fuera del rango, trozos fuera del rango,
 * cortes dentro de un párrafo y dispersión alrededor del centro del rango.
 */
private data class Cost(
    val outsideWords: Long,
    val outsideChunks: Int,
    val midParagraphCuts: Int,
    val spread: Long,
) : Comparable<Cost> {
    operator fun plus(o: Cost) = Cost(
        outsideWords + o.outsideWords,
        outsideChunks + o.outsideChunks,
        midParagraphCuts + o.midParagraphCuts,
        spread + o.spread,
    )

    override fun compareTo(other: Cost): Int = compareValuesBy(
        this,
        other,
        Cost::outsideWords,
        Cost::outsideChunks,
        Cost::midParagraphCuts,
        Cost::spread,
    )

    companion object {
        val ZERO = Cost(0, 0, 0, 0)
    }
}

/** Los trozos de una sección: [tokens] son los suyos, sin saltos de párrafo. */
private class SectionChunker(
    private val text: String,
    private val tokens: List<Token>,
    private val config: ChunkConfig,
) {
    fun chunks(
        start: Int,
        end: Int,
    ): List<Chunk> {
        val atoms = atoms()
        if (atoms.sumOf { it.words } == 0) return emptyList()
        val plan = plan(atoms)
        return plan.map { (a, b) ->
            Chunk(
                charStart = if (a == 0) start else cutAfter(atoms[a - 1]),
                charEnd = if (b == atoms.size) end else cutAfter(atoms[b - 1]),
                wordCount = (a until b).sumOf { atoms[it].words },
            )
        }
    }

    /**
     * Los párrafos de la sección, y en los de más de `maxWords` palabras sus frases. Lo último de la
     * sección cuenta como fin de párrafo aunque el capítulo siguiente empiece a mitad de uno.
     */
    private fun atoms(): List<Atom> {
        val atoms = ArrayList<Atom>()
        var paragraphStart = 0
        for (i in tokens.indices) {
            if (tokens[i].isParagraphEnd || i == tokens.lastIndex) {
                addParagraph(paragraphStart, i, atoms)
                paragraphStart = i + 1
            }
        }
        return atoms
    }

    private fun addParagraph(
        from: Int,
        to: Int,
        atoms: MutableList<Atom>,
    ) {
        val words = (from..to).count { tokens[it].isWord }
        if (words <= config.maxWords) {
            atoms += Atom(to, words, endsParagraph = true)
            return
        }
        var sentenceWords = 0
        for (i in from..to) {
            if (tokens[i].isWord) sentenceWords++
            if (tokens[i].isSentenceEnd || i == to) {
                atoms += Atom(i, sentenceWords, endsParagraph = i == to)
                sentenceWords = 0
            }
        }
    }

    /**
     * La partición de coste mínimo, como pares `[a, b)` de índices de [atoms]. Un trozo no mira
     * más atrás de [WINDOW_FACTOR] veces el máximo de palabras, sin contar una frase que ya pase del
     * máximo: ninguno tan largo puede salir mejor que partirlo, y así el coste es lineal en el
     * número de párrafos.
     */
    private fun plan(atoms: List<Atom>): List<Pair<Int, Int>> {
        val n = atoms.size
        // best[b]: la mejor partición de los b primeros; previous[b]: dónde empieza su último trozo
        val best = ArrayList<Cost>(n + 1).apply { add(Cost.ZERO) }
        val previous = IntArray(n + 1)
        val window = WINDOW_FACTOR.toLong() * config.maxWords
        for (b in 1..n) {
            var words = atoms[b - 1].words.toLong()
            var largest = atoms[b - 1].words
            var choice = b - 1
            var choiceCost = best[choice] + chunkCost(atoms, choice, words)
            for (a in b - 2 downTo 0) {
                words += atoms[a].words
                largest = maxOf(largest, atoms[a].words)
                val oversized = if (largest > config.maxWords) largest else 0
                if (words - oversized > window) break
                val cost = best[a] + chunkCost(atoms, a, words)
                if (cost < choiceCost) {
                    choice = a
                    choiceCost = cost
                }
            }
            best += choiceCost
            previous[b] = choice
        }
        val plan = ArrayList<Pair<Int, Int>>()
        var b = n
        while (b > 0) {
            plan += previous[b] to b
            b = previous[b]
        }
        return plan.asReversed()
    }

    /** El coste del trozo que empieza en el átomo [first] y tiene [words] palabras. */
    private fun chunkCost(
        atoms: List<Atom>,
        first: Int,
        words: Long,
    ): Cost {
        val midCut = first > 0 && !atoms[first - 1].endsParagraph
        val outside = when {
            words < config.minWords -> config.minWords - words
            words > config.maxWords -> words - config.maxWords
            else -> 0L
        }
        val offCentre = 2 * words - config.minWords - config.maxWords
        return Cost(
            outsideWords = outside,
            outsideChunks = if (outside > 0) 1 else 0,
            midParagraphCuts = if (midCut) 1 else 0,
            spread = offCentre * offCentre,
        )
    }

    /**
     * Dónde empieza lo que sigue a [atom]: tras los signos pegados detrás de su último token (que
     * pueden ir tras un espacio, como un `»` suelto) y tras el espacio o el salto de párrafo. Nunca
     * pasa del núcleo del token siguiente, que está en la misma sección.
     */
    private fun cutAfter(atom: Atom): Int {
        val last = tokens[atom.lastToken]
        val limit = tokens[atom.lastToken + 1].start
        var p = last.end
        for (c in last.trailingPunct) {
            while (p < limit && text[p] != c) p++
            if (p < limit) p++
        }
        while (p < limit && text[p].isWhitespace()) p++
        return p
    }

    private companion object {
        const val WINDOW_FACTOR = 3
    }
}
