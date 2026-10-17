package app.lectio.domain

import java.text.Normalizer

/**
 * La búsqueda dentro de un libro (fase 11, G611): sin mayúsculas ni tildes, con el capítulo y un recorte de cada
 * acierto. Tocar un acierto es un salto (G581): el lector aterriza en la página de su primera palabra.
 *
 * **Plegado uno a uno.** El cuerpo se pliega **carácter a carácter**, sin cambiar su longitud: cada carácter pasa a
 * minúscula y a la base de su forma NFD —«á» es «a», «ü» es «u» y la «ñ» cuenta como «n»—, y todo blanco, también
 * el salto de línea, pasa a ser un espacio. Como el plegado no quita ni añade caracteres, el offset de un acierto en
 * el cuerpo plegado **es** su offset en el cuerpo: los aciertos se pintan y se aterriza en ellos sin ningún mapa. La
 * consulta se pliega igual, tras pasarla a NFC y quitarle las marcas combinantes sueltas, los blancos de los extremos
 * y los repetidos.
 *
 * Límite conocido: el cuerpo ya viene en NFC de la ingesta, pero si trajera una tilde combinante suelta, esa tilde se
 * quedaría como está —plegar uno a uno no puede quitarla— y una consulta no la encontraría a través de ella.
 *
 * Pliega el cuerpo una vez, al construirse; [find] no vuelve a recorrerlo más que para buscar.
 */
class BookSearch(private val body: String) {
    private val folded: String = fold(body)

    /**
     * Los aciertos de [query] en el cuerpo, en orden y sin solaparse, como mucho [limit] (los primeros). [chapters]
     * dice el capítulo de cada uno: el último que empieza en su primer carácter o antes. Una consulta vacía, o que solo
     * tiene blancos o marcas, no encuentra nada.
     */
    fun find(
        query: String,
        chapters: List<BookChapter>,
        limit: Int = DEFAULT_LIMIT,
    ): List<SearchHit> {
        val needle = foldQuery(query)
        if (needle.isEmpty() || limit <= 0) return emptyList()
        val byStart = chapters.sortedBy { it.bodyStart }
        val starts = IntArray(byStart.size) { byStart[it].bodyStart }
        val hits = ArrayList<SearchHit>()
        var from = 0
        while (hits.size < limit) {
            val start = folded.indexOf(needle, from)
            if (start < 0) break
            val end = start + needle.length
            // antes del primer capítulo no hay texto en un libro troceado; si lo hubiera, es del primero
            val chapter = byStart.getOrNull(firstAbove(starts, start) - 1) ?: byStart.firstOrNull()
            hits += hitAt(start, end, chapter?.index ?: NO_CHAPTER)
            from = end
        }
        return hits
    }

    /**
     * El acierto `[start, end)` con su recorte: hasta [SNIPPET_CONTEXT] caracteres a cada lado, sin salir de su
     * párrafo ni cortar una palabra si se puede evitar, con «…» donde se recorta y los blancos como espacios.
     */
    private fun hitAt(
        start: Int,
        end: Int,
        chapter: Int,
    ): SearchHit {
        val lineStart = body.lastIndexOf('\n', start - 1) + 1
        val lineEnd = body.indexOf('\n', end).let { if (it < 0) body.length else it }
        val from = snippetStart(maxOf(lineStart, start - SNIPPET_CONTEXT), lineStart, start)
        val to = snippetEnd(minOf(lineEnd, end + SNIPPET_CONTEXT), lineEnd, end)
        val head = if (from > lineStart) ELLIPSIS else ""
        val tail = if (to < lineEnd) ELLIPSIS else ""
        val text = body.substring(from, to).map { if (it.isWhitespace()) ' ' else it }.joinToString("")
        return SearchHit(
            start = start,
            end = end,
            chapter = chapter,
            snippet = head + text + tail,
            match = (head.length + start - from) until (head.length + end - from),
        )
    }

    /** Si [cut] parte una palabra, el recorte empieza tras el siguiente blanco, sin pasar del acierto en [start]. */
    private fun snippetStart(
        cut: Int,
        lineStart: Int,
        start: Int,
    ): Int {
        if (cut <= lineStart || body[cut - 1].isWhitespace()) return cut
        val blank = (cut until start).firstOrNull { body[it].isWhitespace() }
        return if (blank == null) cut else blank + 1
    }

    /**
     * Si [cut] parte una palabra, el recorte acaba en el blanco anterior, sin entrar en el acierto, que acaba en [end].
     */
    private fun snippetEnd(
        cut: Int,
        lineEnd: Int,
        end: Int,
    ): Int {
        if (cut >= lineEnd || body[cut].isWhitespace()) return cut
        return (cut - 1 downTo end).firstOrNull { body[it].isWhitespace() } ?: cut
    }

    companion object {
        /** Cuántos aciertos se dan como mucho: los de una palabra frecuente en una novela no caben en una lista. */
        const val DEFAULT_LIMIT = 200

        /** El capítulo de un acierto cuando no se dio ninguno. */
        const val NO_CHAPTER = -1

        /** Los caracteres de contexto a cada lado del acierto en su recorte. 🟦 */
        const val SNIPPET_CONTEXT = 40

        private const val ELLIPSIS = "…"
        private const val ASCII_END = 128
        private val REPEATED_SPACES = Regex(" {2,}")

        /**
         * [text] plegado uno a uno: cada blanco es un espacio y cada carácter, su minúscula sin tilde ni diéresis
         * (la base de su NFD). La misma longitud que [text], carácter por carácter.
         */
        internal fun fold(text: String): String {
            val bases = HashMap<Char, Char>()
            val out = CharArray(text.length) { i ->
                val c = text[i]
                when {
                    c.isWhitespace() -> ' '
                    c.code < ASCII_END -> c.lowercaseChar()
                    else -> bases.getOrPut(c) { baseOf(c) }
                }
            }
            return String(out)
        }

        /** La minúscula de [c] sin tilde ni diéresis: el primer carácter de su NFD, que es la letra base. */
        private fun baseOf(c: Char): Char = Normalizer.normalize(c.lowercaseChar().toString(), Normalizer.Form.NFD)[0]

        /** La consulta plegada como el cuerpo, en NFC, sin marcas combinantes sueltas ni blancos de sobra. */
        private fun foldQuery(query: String): String {
            val composed = Normalizer.normalize(query, Normalizer.Form.NFC)
                .filterNot { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }
            return fold(composed).trim().replace(REPEATED_SPACES, " ")
        }
    }
}

/**
 * Un acierto de [BookSearch]: `[start, end)` en el cuerpo, con offsets exactos; [chapter], el `index` de su
 * [BookChapter] ([BookSearch.NO_CHAPTER] si no se dio ninguno); [snippet], el recorte que se enseña, en una línea; y
 * [match], dónde está el acierto dentro de [snippet].
 */
data class SearchHit(
    val start: Int,
    val end: Int,
    val chapter: Int,
    val snippet: String,
    val match: IntRange,
)
