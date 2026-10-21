package app.lectio.domain

import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextSegmentRecord
import app.lectio.engine.difficulty.TextMetrics
import app.lectio.engine.tokenizer.LanguageProfile
import app.lectio.engine.tokenizer.Token
import app.lectio.engine.tokenizer.Tokenizer

/**
 * De un offset del cuerpo a una palabra del libro, y al revés (fase 11, G603): lo que une la página rica, que se
 * maqueta sobre el cuerpo entero, con las sesiones, que cuentan palabras dentro de un trozo.
 *
 * **Dos numeraciones de la misma palabra.**
 * - La **global** numera las páginas ([PageSpan]): las palabras de los trozos anteriores —su `wordCount`, por
 *   `orderIndex`— más la palabra dentro del trozo, como [BookContext]. Así el porcentaje ([percentAt]) dice lo mismo
 *   en el lector cómodo que en la ficha y el inicio.
 * - La **local** es la que guardan los fragmentos: la del trozo leído aparte, con el recorte y el tokenizador de
 *   `PrepareReading` ([ChunkText]). `SegmentPlanner` cuenta en `wordCount` esas mismas palabras —lo vigila una
 *   propiedad de `SegmentPlannerTest`—, y por eso las dos numeraciones casan.
 *
 * Si alguna vez se separaran —otro tokenizador, un trozo guardado por una versión vieja—, la palabra local se
 * **acota** a `[0, wordCount]`: la global sigue creciendo con el offset y las páginas no se desordenan.
 *
 * **Perezoso.** Tokenizar el libro entero al abrirlo costaba demasiado: cada trozo se tokeniza la primera vez que
 * hace falta, y se guardan los [CACHED_CHUNKS] usados más recientemente. [locate], [globalOf] y [percentAt] no
 * tokenizan nada: les basta con los `wordCount`. Es seguro entre hilos —lo usan el paginador, fuera del hilo
 * principal, y la pantalla— y tokeniza fuera del cerrojo: si dos hilos tokenizan a la vez el mismo trozo, se queda
 * el primero que lo guarda, y los dos dan lo mismo.
 *
 * [chunks] son los segmentos CHUNK del texto, en cualquier orden: se ordenan por `orderIndex`, y el índice de un
 * trozo en [bounds], [locate] y [counts] es su posición en ese orden.
 */
class BodyWordMap(
    private val body: String,
    chunks: List<TextSegmentRecord>,
    profile: LanguageProfile,
) {
    private val ordered: List<TextSegmentRecord> = chunks.sortedBy { it.orderIndex }

    init {
        require(ordered.isNotEmpty()) { "un texto sin trozos no tiene palabras que situar" }
        require(ordered.all { it.kind == SegmentKind.CHUNK }) { "solo trozos: ${ordered.map { it.kind }.toSet()}" }
        require(ordered.all { it.charStart in 0..it.charEnd && it.charEnd <= body.length && it.wordCount >= 0 }) {
            "un trozo fuera del cuerpo de ${body.length} caracteres, o con palabras negativas"
        }
    }

    /** Dónde empieza y acaba cada trozo en palabras globales. */
    val bounds: ChunkBounds = ChunkBounds(
        starts = ordered.runningFold(0) { before, chunk -> before + chunk.wordCount }.dropLast(1).toIntArray(),
        totalWords = ordered.sumOf { it.wordCount },
    )

    /** Las palabras del libro: la suma de los `wordCount` de sus trozos. */
    val totalWords: Int = bounds.totalWords

    private val tokenizer = Tokenizer(profile)
    private val charEnds = IntArray(ordered.size) { ordered[it].charEnd }
    private val indexById: Map<String, Int> = ordered.withIndex().associate { (i, chunk) -> chunk.id to i }

    /** El libro entero como un solo trozo: el porcentaje sale de [BookContext.placeAt] sin repetir su regla. */
    private val wholeBook = BookContext(
        chapterId = null,
        chapterLabel = "",
        firstChunkOfChapter = true,
        wordsBefore = 0,
        chunkWords = totalWords,
        totalWords = totalWords,
        pageMap = null,
        pageCount = null,
    )

    /** Los trozos ya tokenizados, del usado hace más tiempo al más reciente; nunca más de [CACHED_CHUNKS]. */
    private val cache = object : LinkedHashMap<Int, ChunkWords>(CACHE_CAPACITY, CACHE_LOAD_FACTOR, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, ChunkWords>?): Boolean =
            size > CACHED_CHUNKS
    }

    /**
     * La palabra global del offset [bodyOffset] del cuerpo: la palabra cuyo **núcleo** lo contiene o, si cae en un
     * blanco o en un signo (`¿`, `«`, la coma de detrás), la siguiente. Es la que se le da a la página que empieza en
     * ese offset, también si empieza dentro de una palabra partida con guion (y por eso la página de una palabra se
     * busca con [landingOffsetOf]). Lo de antes del cuerpo es la palabra 0; después de la última palabra, [totalWords].
     */
    fun wordAt(bodyOffset: Int): Int {
        val chunk = firstAbove(charEnds, bodyOffset)
        if (chunk == ordered.size) return totalWords
        val tokenized = wordsOf(chunk)
        val local = tokenized.firstEndingAfter(bodyOffset - tokenized.text.base)
        return bounds.startOf(chunk) + local.coerceAtMost(ordered[chunk].wordCount)
    }

    /**
     * Dónde empieza en el cuerpo el núcleo de la palabra global [global], sin los signos que lleva delante;
     * [totalWords] y lo de después, al final del cuerpo. Es la inversa de [wordAt]: `wordAt(startOffsetOf(w)) == w`.
     *
     * **No es el offset con que se busca la página de una palabra**: ese es [landingOffsetOf]. Una palabra partida
     * entre dos páginas empieza en la anterior, pero es de la siguiente.
     */
    fun startOffsetOf(global: Int): Int {
        val word = global.coerceAtLeast(0)
        if (word >= totalWords) return body.length
        val chunk = bounds.chunkOf(word)
        // solo si wordCount y el tokenizador no casan falta la palabra; entonces, el final de su trozo
        return wordsOf(chunk).bodyStartOf(word - bounds.startOf(chunk)) ?: ordered[chunk].charEnd
    }

    /**
     * El offset con que se busca **la página** de la palabra global [global] (`PageSource.pageAt`): el último
     * carácter de su núcleo; [totalWords] y lo de después, el final del cuerpo. También es inversa de [wordAt]:
     * `wordAt(landingOffsetOf(w)) == w`.
     *
     * Por qué el último y no el primero ([startOffsetOf]): una página empieza en el principio de su primer renglón,
     * y ese principio cae **dentro** de una palabra cuando el renglón de antes acaba en un guion de corte
     * («felici-» / «dad») o tras el guion de un compuesto («teórico-» / «práctico»), que es una sola palabra.
     * [wordAt] le da esa palabra a la página que empieza a mitad de ella, así que su primer carácter está en la
     * página anterior y el último, en la suya: una palabra cruza como mucho un corte de página, así que su último
     * carácter cae en la página a la que pertenece. Es el offset con que se aterriza en la palabra del marcador, en
     * la del regreso del RSVP y en la primera de la página que se veía antes de repaginar.
     */
    fun landingOffsetOf(global: Int): Int {
        val word = global.coerceAtLeast(0)
        if (word >= totalWords) return body.length
        val chunk = bounds.chunkOf(word)
        val segment = ordered[chunk]
        // como en startOffsetOf, solo falta la palabra si wordCount y el tokenizador no casan: el final de su trozo
        return wordsOf(chunk).bodyLastOf(word - bounds.startOf(chunk))
            ?: (segment.charEnd - 1).coerceAtLeast(segment.charStart)
    }

    /**
     * El trozo y la palabra local de la palabra global [global], acotada al libro. [totalWords] es el final del
     * último trozo, `(último, su wordCount)`: así lo cuenta el lector cuando ha leído un trozo entero.
     */
    fun locate(global: Int): WordPlace {
        val word = global.coerceIn(0, totalWords)
        val chunk = bounds.chunkOf(word)
        val segment = ordered[chunk]
        return WordPlace(chunk, segment.id, (word - bounds.startOf(chunk)).coerceIn(0, segment.wordCount))
    }

    /**
     * La palabra global de la palabra local [word] del trozo [segmentId], acotada al trozo; `word == wordCount` es el
     * final del trozo, que es la primera palabra del siguiente. null si el trozo no es de este texto.
     */
    fun globalOf(
        segmentId: String,
        word: Int,
    ): Int? = indexById[segmentId]?.let { chunk -> bounds.startOf(chunk) + word.coerceIn(0, ordered[chunk].wordCount) }

    /**
     * Las palabras, las letras y cifras y las sílabas de las palabras locales [fromLocal]..[toLocalIncl] del trozo
     * [chunk], las dos incluidas: lo que suma un fragmento a su sesión. Salen de `TextMetrics.of` sobre los tokens
     * del trozo, así que las letras y cifras son las de `TextMetrics.charCount` y las sílabas, las de los tokens, como
     * en `SessionProgress`. Un rango vacío no tiene nada.
     */
    fun counts(
        chunk: Int,
        fromLocal: Int,
        toLocalIncl: Int,
    ): WordCounts {
        val tokenized = wordsOf(chunk)
        val from = fromLocal.coerceAtLeast(0)
        val to = toLocalIncl.coerceAtMost(tokenized.size - 1)
        if (from > to) return WordCounts(words = 0, chars = 0, syllables = 0)
        val metrics = TextMetrics.of(tokenized.text.content, tokenized.words.subList(from, to + 1))
        return WordCounts(words = metrics.wordCount, chars = metrics.charCount, syllables = metrics.syllableCount)
    }

    /**
     * El porcentaje del libro en la palabra global [global], con la regla de [BookContext.placeAt]: el suelo de
     * `100 · global / totalWords`, así que llega a 100 solo cuando no queda nada.
     */
    fun percentAt(global: Int): Int = wholeBook.placeAt(global).percent

    /** Las palabras del trozo [chunk], tokenizado ahora o antes. */
    private fun wordsOf(chunk: Int): ChunkWords {
        synchronized(cache) { cache[chunk] }?.let { return it }
        val fresh = ChunkWords(ChunkText.of(body, ordered[chunk]), tokenizer)
        return synchronized(cache) { cache.getOrPut(chunk) { fresh } }
    }

    private companion object {
        /** Trozos tokenizados que se guardan (G603): unas páginas a cada lado de la que se lee, y las del paginador. */
        const val CACHED_CHUNKS = 8
        const val CACHE_CAPACITY = 16
        const val CACHE_LOAD_FACTOR = 0.75f
    }
}

/** Una palabra del libro, situada en su trozo: el índice del trozo por `orderIndex`, su id y la palabra local. */
data class WordPlace(
    val chunk: Int,
    val segmentId: String,
    val word: Int,
)

/**
 * Lo que suma un fragmento a su sesión: palabras, letras y cifras (la unidad de `TextMetrics.charCount`) y sílabas.
 */
data class WordCounts(
    val words: Int,
    val chars: Int,
    val syllables: Int,
)

/**
 * El texto de un trozo tal como lo lee el lector, y dónde empieza en el cuerpo.
 *
 * [content] es `body.substring(charStart, charEnd).trim()`, **la regla de `PrepareReading`** (G17): es el texto que
 * el lector tokeniza, y los índices de palabra de los fragmentos son los de sus tokens. [base] es el offset del
 * cuerpo de su primer carácter —`charStart` más los blancos que quita el recorte—, así que el token que empieza en
 * `t.start` de [content] empieza en `base + t.start` del cuerpo.
 *
 * La regla está escrita aquí una segunda vez, pero no en silencio: `BodyWordMapTest` compara [content] y sus
 * palabras con las de `PrepareReading` sobre los mismos trozos, y `PrepareReading` puede llamar a [of] en lugar de
 * repetirla.
 */
internal class ChunkText(
    val content: String,
    val base: Int,
) {
    companion object {
        fun of(
            body: String,
            chunk: TextSegmentRecord,
        ): ChunkText {
            val raw = body.substring(chunk.charStart, chunk.charEnd)
            // `trim` y `trimStart` quitan los mismos blancos: lo que falta al principio es lo que mueve la base
            return ChunkText(content = raw.trim(), base = chunk.charStart + raw.length - raw.trimStart().length)
        }
    }
}

/** Un trozo tokenizado: su texto y sus palabras, con los finales de sus núcleos para buscar por bisección. */
private class ChunkWords(
    val text: ChunkText,
    tokenizer: Tokenizer,
) {
    /** Las palabras y cifras del trozo, como las numera el lector; offsets sobre [ChunkText.content]. */
    val words: List<Token> = tokenizer.tokenize(text.content).filter { it.isWord }
    private val ends = IntArray(words.size) { words[it].end }

    val size: Int get() = words.size

    /**
     * La primera palabra cuyo núcleo acaba después de [local], un offset de [ChunkText.content]: la que lo contiene
     * o, si no lo contiene ninguna, la siguiente. [size] si no queda ninguna en el trozo.
     */
    fun firstEndingAfter(local: Int): Int = firstAbove(ends, local)

    /** Dónde empieza en el cuerpo el núcleo de la palabra [local]; null si el trozo no tiene tantas. */
    fun bodyStartOf(local: Int): Int? = words.getOrNull(local)?.let { text.base + it.start }

    /** El offset del cuerpo del último carácter del núcleo de la palabra [local]; null si el trozo no tiene tantas. */
    fun bodyLastOf(local: Int): Int? = words.getOrNull(local)?.let { text.base + it.end - 1 }
}

/** El primer índice de [sorted] —en orden no decreciente— cuyo valor pasa de [value]; `sorted.size` si ninguno. */
internal fun firstAbove(
    sorted: IntArray,
    value: Int,
): Int {
    var lo = 0
    var hi = sorted.size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (sorted[mid] <= value) lo = mid + 1 else hi = mid
    }
    return lo
}
