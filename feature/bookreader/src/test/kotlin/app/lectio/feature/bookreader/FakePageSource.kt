package app.lectio.feature.bookreader

import app.lectio.feature.bookreader.page.BookLayoutInput
import app.lectio.feature.bookreader.page.ChapterRange
import app.lectio.feature.bookreader.page.ComfortGeometry
import app.lectio.feature.bookreader.page.LaidOutPage
import app.lectio.feature.bookreader.page.PageSource
import app.lectio.feature.bookreader.page.SectionKey
import app.lectio.feature.bookreader.page.SectionRange
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Una [PageSource] sin medir nada, para probar el lector cómodo en la JVM: corta cada capítulo en páginas de unos
 * [charsPerPage] caracteres, cada una empezando en una palabra, contiguas y sin maqueta (`slices` vacíos). Lo único
 * que el ViewModel mira de una página son sus offsets, su capítulo y su número, así que no hace falta más.
 *
 * - **Con [splitWords]** corta justo a los [charsPerPage] caracteres, también a mitad de una palabra, como el
 *   paginador tras un guion de corte (G603): la palabra partida empieza en una página y es de la siguiente, que es
 *   lo que distingue aterrizar con `landingOffsetOf` de hacerlo con `startOffsetOf` (capa C).
 * - **Las fronteras ya cortadas** de cada capítulo salen de [cutPages]: con null, todo el libro está cortado; con un
 *   número por capítulo, solo sus primeras páginas, y pedir más allá da una página **provisional** (sin número) que
 *   empieza en el párrafo del sitio pedido, con sus propias fronteras, como la del paginador (ajuste 13). [cutAll]
 *   corta el resto y lo publica en [paginatedUpTo] y [chapterPageCounts].
 * - **Cada página es siempre el mismo objeto**, así que el test puede compararlas por identidad.
 * - Apunta los offsets que se le piden ([requests]) y si se cerró ([closed]).
 */
internal class FakePageSource(
    private val input: BookLayoutInput,
    override val geometry: ComfortGeometry,
    private val charsPerPage: Int,
    cutPages: Map<Int, Int>? = null,
    private val splitWords: Boolean = false,
) : PageSource {
    private val chapters: List<ChapterRange> =
        input.chapters.ifEmpty { listOf(ChapterRange(0, null, "", 0, input.body.length)) }

    override val sections: List<SectionRange> =
        chapters.map { SectionRange(SectionKey(it.index, 0), it.bodyStart, it.bodyEnd) }

    /** Las páginas de verdad de cada capítulo, por su `index`. */
    val real: Map<Int, List<LaidOutPage>> = chapters.associate { it.index to cut(it, it.bodyStart, numbered = true) }

    private val cutCounts: MutableMap<Int, Int> =
        chapters.associate { it.index to (cutPages?.get(it.index) ?: real.getValue(it.index).size) }.toMutableMap()
    private val provisional = mutableMapOf<Int, List<LaidOutPage>>()
    private val upTo = MutableStateFlow(publishedUpTo())
    private val counts = MutableStateFlow(publishedCounts())

    override val chapterPageCounts: StateFlow<Map<Int, Int>> = counts
    override val paginatedUpTo: StateFlow<Map<Int, Int>> = upTo

    /** Los offsets pedidos con [pageAt], en orden. */
    val requests = mutableListOf<Int>()

    var closed = false
        private set

    override suspend fun pageAt(bodyOffset: Int): LaidOutPage {
        requests += bodyOffset
        val target = bodyOffset.coerceIn(0, input.body.length)
        val chapter = chapterAt(target)
        return if (isCut(chapter, target)) {
            containing(real.getValue(chapter.index), target)
        } else {
            val run = cut(chapter, paragraphStart(chapter, target), numbered = false)
            provisional[chapter.index] = run
            containing(run, target)
        }
    }

    override suspend fun next(page: LaidOutPage): LaidOutPage? {
        val run = runOf(page)
        val i = run.indexOf(page)
        return run.getOrNull(i + 1) ?: firstOf(page.section.chapter + 1)
    }

    override suspend fun previous(page: LaidOutPage): LaidOutPage? {
        val run = runOf(page)
        val i = run.indexOf(page)
        return when {
            i > 0 -> run[i - 1]
            page.provisional -> containing(real.getValue(page.section.chapter), page.startOffset - 1)
            else -> real[page.section.chapter - 1]?.last()
        }
    }

    override fun close() {
        closed = true
    }

    /** Corta todo lo que faltaba y lo publica, como el paginador al terminar en segundo plano. */
    fun cutAll() {
        chapters.forEach { cutCounts[it.index] = real.getValue(it.index).size }
        upTo.value = publishedUpTo()
        counts.value = publishedCounts()
    }

    /** La página de verdad que contiene el offset [bodyOffset]. */
    fun realAt(bodyOffset: Int): LaidOutPage = containing(real.getValue(chapterAt(bodyOffset).index), bodyOffset)

    private fun chapterAt(offset: Int): ChapterRange =
        chapters.lastOrNull { it.bodyStart <= offset } ?: chapters.first()

    private fun isCut(
        chapter: ChapterRange,
        target: Int,
    ): Boolean {
        val pages = real.getValue(chapter.index)
        val n = cutCounts.getValue(chapter.index)
        return n == pages.size || (n > 0 && pages[n - 1].endOffset > target)
    }

    private fun runOf(page: LaidOutPage): List<LaidOutPage> =
        if (page.provisional) provisional.getValue(page.section.chapter) else real.getValue(page.section.chapter)

    private fun firstOf(chapter: Int): LaidOutPage? = real[chapter]?.first()

    private fun publishedUpTo(): Map<Int, Int> = chapters
        .filter { cutCounts.getValue(it.index) > 0 }
        .associate { it.index to real.getValue(it.index)[cutCounts.getValue(it.index) - 1].endOffset }

    private fun publishedCounts(): Map<Int, Int> = chapters
        .filter { cutCounts.getValue(it.index) == real.getValue(it.index).size }
        .associate { it.index to real.getValue(it.index).size }

    /** La última página que empieza en [target] o antes; la primera si va antes de todas. */
    private fun containing(
        run: List<LaidOutPage>,
        target: Int,
    ): LaidOutPage = run.lastOrNull { it.startOffset <= target } ?: run.first()

    /** El principio del párrafo de [target], sin salir del capítulo. */
    private fun paragraphStart(
        chapter: ChapterRange,
        target: Int,
    ): Int = (input.body.lastIndexOf('\n', target - 1) + 1).coerceIn(chapter.bodyStart, chapter.bodyEnd)

    /**
     * Las páginas de [chapter] desde [from]: de unos [charsPerPage] caracteres, cortando tras un blanco o, con
     * [splitWords], donde caiga.
     */
    private fun cut(
        chapter: ChapterRange,
        from: Int,
        numbered: Boolean,
    ): List<LaidOutPage> {
        val body = input.body
        val pages = ArrayList<LaidOutPage>()
        var start = from
        while (start < chapter.bodyEnd || pages.isEmpty()) {
            var end = minOf(start + charsPerPage, chapter.bodyEnd)
            while (!splitWords && end < chapter.bodyEnd && !body[end - 1].isWhitespace()) end++
            pages += LaidOutPage(
                section = SectionKey(chapter.index, 0),
                index = if (numbered) pages.size else null,
                startOffset = start,
                endOffset = end,
                slices = emptyList(),
            )
            if (end <= start) break
            start = end
        }
        return pages
    }
}
