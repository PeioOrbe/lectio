package app.lectio.engine.ingest

/**
 * El mapa de páginas de un texto (fase 9): página del original (índice desde 0, [Page.index]) →
 * primera palabra del cuerpo por la que empieza. La palabra es el índice **global**, el de los
 * tokens con `Token.isWord` del cuerpo entero contados desde 0, y no un offset de carácter: así el
 * lector, la ficha y el inicio sitúan una palabra con solo los segmentos, sin cargar el cuerpo.
 *
 * Solo están las páginas que [PageAligner] localizó. Una palabra cae en la última página que empieza
 * en ella o antes ([pageAt]), así que las palabras de una página que no se localizó quedan en la
 * anterior: ±1 página alrededor de lo editado. La página es la del PDF original, no la numeración
 * impresa del libro.
 *
 * Se guarda en `text.pageMap` como [encode], `pm1:p,w;p,w…`. Los otros dos estados de la columna no
 * son mapas y [decode] los devuelve como null: null, un texto sin páginas (pegado, TXT, Markdown o
 * curado), y `UNKNOWN`, un PDF importado antes de la v11, cuando el mapa no se calculaba. `pm1:` sin
 * entradas es un PDF en el que no se localizó ninguna página.
 *
 * El índice de palabra depende del tokenizador: si cambiara cómo cuenta, las páginas de los PDF ya
 * importados se moverían. El prefijo del formato ([FORMAT]) es lo que deja reconocerlos y rehacerlos.
 *
 * [pages] y [firstWords] son estrictamente crecientes y sin negativos.
 */
class PageMap(
    val pages: IntArray,
    val firstWords: IntArray,
) {
    init {
        require(pages.size == firstWords.size) { "${pages.size} páginas y ${firstWords.size} palabras" }
        require(pages.isAscending() && firstWords.isAscending()) { "páginas o palabras negativas o que no crecen" }
    }

    val size: Int get() = pages.size

    /**
     * La página de la palabra [wordIndex]: la de la última entrada con `firstWords[i] <= wordIndex`;
     * null antes de la primera entrada o en un mapa vacío.
     */
    fun pageAt(wordIndex: Int): Int? {
        // búsqueda binaria de la última entrada que empieza en wordIndex o antes
        var lo = 0
        var hi = size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (firstWords[mid] <= wordIndex) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return if (found < 0) null else pages[found]
    }

    /** `pm1:` y las entradas `p,w` separadas por `;`; nada tras los dos puntos si no hay ninguna. */
    fun encode(): String = buildString {
        append(PREFIX)
        for (i in 0 until size) {
            if (i > 0) append(ENTRY_SEPARATOR)
            append(pages[i]).append(FIELD_SEPARATOR).append(firstWords[i])
        }
    }

    override fun equals(other: Any?): Boolean =
        other is PageMap && pages.contentEquals(other.pages) && firstWords.contentEquals(other.firstWords)

    override fun hashCode(): Int = 31 * pages.contentHashCode() + firstWords.contentHashCode()

    override fun toString(): String = "PageMap(${encode()})"

    companion object {
        const val FORMAT: String = "pm1"

        private const val PREFIX = "$FORMAT:"
        private const val ENTRY_SEPARATOR = ';'
        private const val FIELD_SEPARATOR = ','

        val EMPTY: PageMap = PageMap(IntArray(0), IntArray(0))

        /**
         * Pasa los offsets de carácter de [starts] a palabras. [wordStarts] son los `Token.start` de
         * las palabras del cuerpo, en orden. Cada offset va a la primera palabra con `start >= offset`
         * (búsqueda binaria): un offset al principio del token, delante de un `¿` o una raya, va a la
         * palabra que abre. Si dos páginas caen en la misma palabra, se queda la posterior, que es la
         * que el lector ve empezar ahí; un offset más allá de la última palabra no entra.
         */
        fun of(
            starts: PageStarts,
            wordStarts: IntArray,
        ): PageMap {
            require(wordStarts.isAscending()) { "los inicios de palabra no crecen" }
            val pages = IntArray(starts.size)
            val words = IntArray(starts.size)
            var n = 0
            for (i in 0 until starts.size) {
                val word = firstAtOrAfter(wordStarts, starts.offsets[i])
                // los offsets crecen: si este ya no tiene palabra, los siguientes tampoco
                if (word == wordStarts.size) break
                if (n > 0 && words[n - 1] == word) n--
                pages[n] = starts.pages[i]
                words[n] = word
                n++
            }
            return PageMap(pages.copyOf(n), words.copyOf(n))
        }

        /**
         * El mapa de [encoded], o null si no lo es: null, `UNKNOWN`, otro formato o cualquier cosa mal
         * formada (números que no son dígitos, que no caben en un Int o que no crecen). Nunca lanza.
         */
        fun decode(encoded: String?): PageMap? {
            val entries = encoded?.takeIf { it.startsWith(PREFIX) }?.substring(PREFIX.length) ?: return null
            return if (entries.isEmpty()) EMPTY else parse(entries)
        }

        private fun parse(entries: String): PageMap? {
            val parts = entries.split(ENTRY_SEPARATOR)
            val pages = IntArray(parts.size)
            val words = IntArray(parts.size)
            var complete = true
            for ((i, part) in parts.withIndex()) {
                val comma = part.indexOf(FIELD_SEPARATOR)
                val page = number(part, 0, comma)
                val word = number(part, comma + 1, part.length)
                if (page == null || word == null) {
                    complete = false
                    break
                }
                pages[i] = page
                words[i] = word
            }
            return if (complete && pages.isAscending() && words.isAscending()) PageMap(pages, words) else null
        }

        /**
         * Los dígitos ASCII de `text[from, to)` como número; null si el tramo está vacío (también sin
         * coma, con `to` = -1), lleva otra cosa o no cabe en un Int.
         */
        private fun number(
            text: String,
            from: Int,
            to: Int,
        ): Int? = if (from in 0 until to && (from until to).all { text[it] in '0'..'9' }) {
            text.substring(from, to).toIntOrNull()
        } else {
            null
        }

        /** El primer índice con `values[i] >= target`, o `values.size` si no hay ninguno. */
        private fun firstAtOrAfter(
            values: IntArray,
            target: Int,
        ): Int {
            var lo = 0
            var hi = values.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (values[mid] < target) lo = mid + 1 else hi = mid
            }
            return lo
        }
    }
}

/** Estrictamente creciente y sin negativos (con crecer, basta mirar el primero). */
internal fun IntArray.isAscending(): Boolean =
    (isEmpty() || this[0] >= 0) && (1 until size).all { this[it] > this[it - 1] }
