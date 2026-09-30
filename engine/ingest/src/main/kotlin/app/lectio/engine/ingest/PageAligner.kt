package app.lectio.engine.ingest

import app.lectio.engine.ingest.cleaners.CharacterNormalizer

/**
 * Los números de [PageAligner]. Los tres son hipótesis de la app (docs/01 🟦, fase 9), elegidos sin
 * calibrar contra ningún PDF real:
 *
 * - [anchorChars]: 40 letras son unas siete palabras. Que se repitan tal cual en otro punto del
 *   libro es raro fuera de un estribillo o una cita, y son pocas para que una corrección cerca del
 *   principio de la página las toque.
 * - [minAnchorChars]: con menos de 12, dos o tres palabras, el ancla de una página casi vacía (una
 *   lámina con su pie, un «Fin») aparecería en cualquier sitio.
 * - [searchWindowFactor]: cuánto más lejos que lo que predice el documento puede estar la página
 *   siguiente en el cuerpo. Con 4 cabe mucho texto añadido a mano entre dos páginas; más allá, un
 *   ancla que se repite lejos ya no se toma por la de su página.
 */
data class PageAlignConfig(
    /** Letras y cifras (plegadas a minúscula) que forman el ancla de cada página. */
    val anchorChars: Int = DEFAULT_ANCHOR_CHARS,
    /** Una página con menos letras de cuerpo no tiene ancla fiable y no entra en el mapa. */
    val minAnchorChars: Int = DEFAULT_MIN_ANCHOR_CHARS,
    /**
     * El ancla de una página tiene que empezar, como mucho, en cursor + factor × (letras de cuerpo de
     * las páginas desde la última localizada, ella incluida, + letras de la página): la distancia
     * que predice el documento limpio, multiplicada.
     */
    val searchWindowFactor: Int = DEFAULT_SEARCH_WINDOW_FACTOR,
) {
    init {
        require(minAnchorChars in 1..anchorChars) { "mínimo del ancla fuera de [1, $anchorChars]: $minAnchorChars" }
        require(searchWindowFactor >= 1) { "factor de la ventana menor que 1: $searchWindowFactor" }
    }

    companion object {
        const val DEFAULT_ANCHOR_CHARS: Int = 40
        const val DEFAULT_MIN_ANCHOR_CHARS: Int = 12
        const val DEFAULT_SEARCH_WINDOW_FACTOR: Int = 4
    }
}

/**
 * Dónde empieza cada página del original en el cuerpo final. [pages] son índices del original
 * ([Page.index], desde 0) y [offsets], offsets de carácter en el cuerpo, cada uno al principio de un
 * token. Las dos listas son estrictamente crecientes y sin negativos; una página que no se localizó
 * no está.
 */
class PageStarts(
    val pages: IntArray,
    val offsets: IntArray,
) {
    init {
        require(pages.size == offsets.size) { "${pages.size} páginas y ${offsets.size} offsets" }
        require(pages.isAscending() && offsets.isAscending()) { "páginas u offsets negativos o que no crecen" }
    }

    val size: Int get() = pages.size
}

/**
 * El mapa de páginas de un PDF (fase 9): en qué punto del cuerpo final empieza cada página del
 * original. El original no se guarda (docs/10 §28a), así que se calcula una vez, al importar, con lo
 * único que queda de él: el documento limpio (`PipelineResult.cleaned`), cuyas páginas conservan su
 * índice.
 *
 * El cuerpo final no es la concatenación de las páginas: los limpiadores unen palabras cortadas y
 * renglones, la composición aparta títulos y notas, y el usuario puede haberlo editado en la
 * revisión. Por eso no se cuentan caracteres, se buscan **anclas**: por página, sus primeras
 * [PageAlignConfig.anchorChars] letras o cifras de las líneas [LineRole.BODY], en minúscula y sin
 * nada más, en el cuerpo reducido igual, en el orden de [DocumentModel.pages], desde el final del
 * ancla anterior y dentro de una ventana ([PageAlignConfig.searchWindowFactor]).
 *
 * - Una página localizada empieza al principio del token donde cae la primera letra de su ancla:
 *   una palabra cortada entre dos páginas («concen-» / «tración») y unida por la ingesta lleva la
 *   página siguiente al comienzo de «concentración», que es donde el lector la verá empezar. Solo
 *   se registra si su offset y su índice quedan estrictamente detrás de los de la anterior
 *   registrada: dos páginas en el mismo token se quedan con la primera.
 * - Una página que no se localiza —su ancla cae en una zona editada, o tiene menos de
 *   [PageAlignConfig.minAnchorChars] letras de cuerpo— no entra, y sus palabras quedan en la
 *   anterior: el error es de ±1 página, y solo alrededor de lo editado.
 * - La página es la del PDF original ([Page.index]), también con un rango de páginas: no es la
 *   numeración impresa del libro, que puede empezar en romanos o saltarse las portadillas.
 *
 * La distancia que predice el documento, la que da la ventana, cuenta también las letras de las
 * páginas que se saltaron desde la última localizada: sin ellas, una página larga perdida en una zona
 * editada dejaría fuera de la ventana a la siguiente, que sí está.
 *
 * Los números de [PageAlignConfig] son hipótesis de la app (docs/01 🟦). Sin normalización propia:
 * el cuerpo y las líneas ya pasaron por [CharacterNormalizer] (NFC incluida). Corre una vez al
 * importar, no por fotograma.
 */
object PageAligner {
    /**
     * [doc] es el documento limpio, cuyas páginas conservan el índice del original; [body], el cuerpo
     * final (`ComposedText.body`, editado o no).
     */
    fun align(
        doc: DocumentModel,
        body: String,
        config: PageAlignConfig = PageAlignConfig(),
    ): PageStarts {
        val reduced = Reduced.of(body)
        val anchor = CharArray(config.anchorChars)
        val found = Found(doc.pages.size)
        var cursor = 0
        // Letras de cuerpo, según el documento, que hay entre el cursor y la página que se busca: las
        // de la última página localizada y las de todas las que se han saltado después.
        var behind = 0L
        for (page in doc.pages) {
            val letters = anchorOf(page, anchor)
            val length = minOf(letters, anchor.size)
            val lastStart = cursor + config.searchWindowFactor.toLong() * (behind + letters)
            val at = if (letters >= config.minAnchorChars && page.index > found.lastPage) {
                reduced.find(anchor, length, cursor, lastStart)
            } else {
                NOT_FOUND
            }
            if (at == NOT_FOUND) {
                behind += letters
            } else {
                found.add(page.index, tokenStart(body, reduced.offsetOf(at), found.lastOffset))
                cursor = at + length
                behind = letters.toLong()
            }
        }
        return found.toPageStarts()
    }

    /**
     * Llena [into] con las primeras letras y cifras de cuerpo de [page], en minúscula, y devuelve
     * cuántas tiene la página en total.
     */
    private fun anchorOf(
        page: Page,
        into: CharArray,
    ): Int {
        var letters = 0
        for (run in bodyRuns(page)) letters = collect(run.text, into, letters)
        return letters
    }

    private fun bodyRuns(page: Page): Sequence<TextRun> =
        page.lines.asSequence().filter { it.role == LineRole.BODY }.flatMap { it.runs.asSequence() }

    /**
     * Sigue llenando [into] desde la posición [from] con las letras y cifras de [text], en minúscula;
     * el total que devuelve cuenta también las que ya no caben.
     */
    private fun collect(
        text: String,
        into: CharArray,
        from: Int,
    ): Int {
        var n = from
        for (c in text) {
            if (!c.isLetterOrDigit()) continue
            if (n < into.size) into[n] = c.lowercaseChar()
            n++
        }
        return n
    }

    /**
     * El principio del token de [at]: hacia atrás mientras el carácter anterior no separe. Nunca por
     * debajo de [floor], el último offset registrado: lo que no pase de él no se registra, y así un
     * cuerpo sin espacios no se recorre entero en cada página.
     */
    private fun tokenStart(
        body: String,
        at: Int,
        floor: Int,
    ): Int {
        var off = at
        while (off > maxOf(floor, 0) && !separates(body[off - 1])) off--
        return off
    }

    /**
     * Los espacios que separan tokens para el tokenizador (`TextScanner`): los blancos y los saltos,
     * menos el espacio fino y el estrecho sin ruptura, que hacen de `EE. UU.` un solo token.
     */
    private fun separates(c: Char): Boolean = (c.isWhitespace() || c == NEXT_LINE) &&
        c != CharacterNormalizer.THIN_SPACE &&
        c != CharacterNormalizer.NARROW_NO_BREAK_SPACE

    /** U+0085: salto para el tokenizador aunque no sea blanco para Java. */
    private val NEXT_LINE = Char(0x85)

    private const val NOT_FOUND = -1

    /** El cuerpo con solo sus letras y cifras, en minúscula, y el offset de cada una en el cuerpo. */
    private class Reduced(
        private val chars: CharArray,
        private val offsets: IntArray,
        private val size: Int,
    ) {
        fun offsetOf(i: Int): Int = offsets[i]

        /** El primer i de [from]..[lastStart] donde empieza `needle[0, length)`, o [NOT_FOUND]. */
        fun find(
            needle: CharArray,
            length: Int,
            from: Int,
            lastStart: Long,
        ): Int {
            val last = minOf(lastStart, (size - length).toLong()).toInt()
            var i = from
            while (i <= last && !matchesAt(needle, length, i)) i++
            return if (i <= last) i else NOT_FOUND
        }

        private fun matchesAt(
            needle: CharArray,
            length: Int,
            at: Int,
        ): Boolean {
            var k = 0
            while (k < length && chars[at + k] == needle[k]) k++
            return k == length
        }

        companion object {
            fun of(body: String): Reduced {
                val chars = CharArray(body.length)
                val offsets = IntArray(body.length)
                var n = 0
                body.forEachIndexed { i, c ->
                    if (c.isLetterOrDigit()) {
                        chars[n] = c.lowercaseChar()
                        offsets[n] = i
                        n++
                    }
                }
                return Reduced(chars, offsets, n)
            }
        }
    }

    /** Las páginas registradas, con la última a mano para las dos guardas de monotonía. */
    private class Found(capacity: Int) {
        private val pages = IntArray(capacity)
        private val offsets = IntArray(capacity)
        private var count = 0

        var lastPage: Int = -1
            private set
        var lastOffset: Int = -1
            private set

        /** Solo entra un offset estrictamente mayor que el último registrado. */
        fun add(
            page: Int,
            offset: Int,
        ) {
            if (offset <= lastOffset) return
            pages[count] = page
            offsets[count] = offset
            count++
            lastPage = page
            lastOffset = offset
        }

        fun toPageStarts(): PageStarts = PageStarts(pages.copyOf(count), offsets.copyOf(count))
    }
}
