package app.lectio.feature.bookreader.page

/**
 * Lo que el paginador necesita saber del libro sin medir nada: sus capítulos, sus secciones de cálculo
 * ([Sections]), los bloques de cada capítulo en el orden del flujo ([RichBlocks]) y cuántas palabras hay
 * entre dos offsets, contadas por trozos. Kotlin puro y sin cerrojo: lo usa solo el hilo del paginador.
 *
 * Los capítulos se nombran por su **posición** en la lista, desde 0; fuera, en [PageSource], por su
 * [ChapterRange.index] ([positionOf] y [keyOf] pasan de uno a otro). Un texto sin capítulos es un solo
 * capítulo `[0, longitud)`, el mismo que usa [Sections].
 */
internal class BookIndex(private val input: BookLayoutInput) {
    val chapters: List<ChapterRange> = input.chapters.ifEmpty {
        listOf(ChapterRange(0, null, "", 0, input.body.length))
    }

    val sections: List<SectionRange> = Sections.of(input.body, input.chapters, input.chunks)

    val body: String get() = input.body

    private val sectionsByChapter: List<List<SectionRange>> =
        chapters.map { chapter -> sections.filter { it.key.chapter == chapter.index } }

    private val positions: Map<Int, Int> =
        chapters.withIndex().associate { (position, chapter) -> chapter.index to position }

    private val chunkStarts: IntArray
    private val wordsBeforeChunk: LongArray

    private val blocks = arrayOfNulls<List<RichBlock>>(chapters.size)

    init {
        val ordered = input.chunks.sortedBy { it.bodyStart }
        chunkStarts = IntArray(ordered.size) { ordered[it].bodyStart }
        wordsBeforeChunk = LongArray(ordered.size + 1)
        ordered.forEachIndexed { i, chunk -> wordsBeforeChunk[i + 1] = wordsBeforeChunk[i] + chunk.words }
    }

    /** La posición del capítulo cuyo [ChapterRange.index] es [key]; la del primero si no hay ninguno así. */
    fun positionOf(key: Int): Int = positions[key] ?: 0

    /** El [ChapterRange.index] del capítulo en [position]. */
    fun keyOf(position: Int): Int = chapters[position].index

    /** La posición del capítulo de [offset]: el último que empieza en él o antes; el primero si ninguno. */
    fun chapterAt(offset: Int): Int = chapters.indexOfLast { it.bodyStart <= offset }.coerceAtLeast(0)

    /** La sección del capítulo en [position] donde cae [offset]: la última que empieza en él o antes. */
    fun sectionAt(
        position: Int,
        offset: Int,
    ): SectionKey {
        val own = sectionsByChapter[position]
        return (own.lastOrNull { it.bodyStart <= offset } ?: own.firstOrNull())?.key
            ?: SectionKey(keyOf(position), 0)
    }

    /**
     * Cuántas palabras hay entre [from] y [to], contadas por trozos enteros: las de los que empiezan en
     * `[from, to)`. Es una cota para decidir si se llega pronto a un sitio, no un recuento exacto.
     */
    fun wordsBetween(
        from: Int,
        to: Int,
    ): Long = if (to <= from) 0L else wordsBeforeChunk[chunksBefore(to)] - wordsBeforeChunk[chunksBefore(from)]

    /** Los bloques del capítulo en [position], en el orden del flujo: los de sus secciones, uno detrás de otro. */
    fun blocksOf(position: Int): List<RichBlock> = blocks[position] ?: sectionsByChapter[position]
        .flatMap { RichBlocks.of(input.body, it, input.styles, chapters[position]) }
        .also { blocks[position] = it }

    /** Cuántos trozos empiezan antes de [offset]. */
    private fun chunksBefore(offset: Int): Int {
        var low = 0
        var high = chunkStarts.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (chunkStarts[mid] < offset) low = mid + 1 else high = mid
        }
        return low
    }
}
