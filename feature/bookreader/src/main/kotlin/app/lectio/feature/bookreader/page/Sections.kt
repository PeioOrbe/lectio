package app.lectio.feature.bookreader.page

/**
 * Las secciones de cálculo del libro (ajuste 13, que sustituye a G625): el tramo de un capítulo que se mide
 * de una vez. Un capítulo de hasta [SINGLE_SECTION_MAX_WORDS] palabras es una sola sección; uno más largo se
 * parte en tramos de unas [SECTION_WORDS], en el primer límite de trozo donde las palabras acumuladas pasan
 * de un múltiplo de [SECTION_WORDS], llevado al principio de párrafo siguiente si el trozo empieza a mitad de
 * uno. Un texto sin capítulos es un solo capítulo, `[0, longitud)`.
 *
 * **Una sección no empieza página.** Solo acota cuánto se mide seguido y cuánto se guarda en la caché: el
 * corte en páginas ([PageBreaker]) fluye por el capítulo entero, y lo único que empieza página es un
 * capítulo. Cómo se parta en secciones no cambia ni los bloques ([RichBlocks]) ni las páginas.
 *
 * Las palabras salen de los trozos ([ChunkRange.words]), que nunca cruzan un capítulo: no se tokeniza nada.
 * Las secciones de un capítulo cubren su tramo entero, seguidas y en orden.
 */
object Sections {
    /** Hasta aquí, el capítulo se mide entero 🟦: unos 300 ms al abrir a mitad de uno así (ajuste 13). */
    const val SINGLE_SECTION_MAX_WORDS: Int = 12_000

    /** El tamaño de los tramos de un capítulo más largo 🟦. */
    const val SECTION_WORDS: Int = 6_000

    fun of(
        body: String,
        chapters: List<ChapterRange>,
        chunks: List<ChunkRange>,
    ): List<SectionRange> {
        val ordered = chunks.sortedBy { it.bodyStart }
        val whole = chapters.ifEmpty { listOf(ChapterRange(0, null, "", 0, body.length)) }
        return whole.flatMap { sectionsOf(body, it, ordered) }
    }

    private fun sectionsOf(
        body: String,
        chapter: ChapterRange,
        chunks: List<ChunkRange>,
    ): List<SectionRange> {
        val inside = chunks.filter { it.bodyStart >= chapter.bodyStart && it.bodyStart < chapter.bodyEnd }
        val isLong = inside.sumOf { it.words.toLong() } > SINGLE_SECTION_MAX_WORDS
        val cuts = if (isLong) cutsOf(body, chapter, inside) else emptyList()
        val starts = listOf(chapter.bodyStart) + cuts
        val ends = cuts + chapter.bodyEnd
        return starts.indices.map { SectionRange(SectionKey(chapter.index, it), starts[it], ends[it]) }
    }

    /** Dónde se parte un capítulo largo: offsets del cuerpo, crecientes y dentro de él. */
    private fun cutsOf(
        body: String,
        chapter: ChapterRange,
        chunks: List<ChunkRange>,
    ): List<Int> {
        val cuts = ArrayList<Int>()
        var words = 0L
        var threshold = SECTION_WORDS.toLong()
        for (chunk in chunks) {
            if (words > threshold) {
                val cut = paragraphStartFrom(body, chunk.bodyStart, chapter.bodyEnd)
                if (cut != null && cut > (cuts.lastOrNull() ?: chapter.bodyStart)) cuts += cut
                // el siguiente múltiplo por encima de lo acumulado: un trozo enorme no deja varios cortes juntos
                threshold = (words / SECTION_WORDS + 1) * SECTION_WORDS
            }
            words += chunk.words
        }
        return cuts
    }

    /** El principio de párrafo en [from] o el primero después, si cae antes de [limit]; si no, null. */
    private fun paragraphStartFrom(
        body: String,
        from: Int,
        limit: Int,
    ): Int? {
        val start = when {
            from == 0 || body[from - 1] == '\n' -> from
            else -> body.indexOf('\n', from).let { if (it < 0) limit else it + 1 }
        }
        return start.takeIf { it < limit }
    }
}
