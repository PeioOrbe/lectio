package app.lectio.feature.bookreader

import app.lectio.core.model.ReadingMode
import app.lectio.domain.BodyWordMap
import app.lectio.domain.BookChapter
import app.lectio.domain.ComfortBook
import app.lectio.domain.PageKind
import app.lectio.domain.PageSpan
import app.lectio.domain.TextOverview
import app.lectio.domain.nextToReadAfter
import app.lectio.feature.bookreader.page.BookLayoutInput
import app.lectio.feature.bookreader.page.ChapterRange
import app.lectio.feature.bookreader.page.ChunkRange
import app.lectio.feature.bookreader.page.LaidOutPage
import app.lectio.feature.bookreader.page.PageSource
import kotlinx.coroutines.flow.first

/**
 * De las páginas maquetadas a las que se leen (fase 11, capas-cd §4 «De página a palabras»): las palabras de cada
 * página, las dos de fin y por dónde se pasa de una a otra. Lo que corta y maqueta es la [source]; aquí solo se
 * decide qué página va detrás de cuál.
 *
 * - **Una página del cuerpo** es `PageSpan(wordAt(startOffset), wordAt(endOffset))`: la palabra de su primer
 *   carácter y la de la siguiente, así que dos páginas seguidas se tocan sin hueco y la última del libro acaba en
 *   el total (`BodyWordMap.wordAt` da el total tras la última palabra).
 * - **«Fin del capítulo»** es `[endWord, endWord)` del capítulo y solo sale si sus preguntas están listas (G632):
 *   entre su última página y la primera del siguiente, en los dos sentidos.
 * - **«Fin»** es `[total, total)`, detrás de todo (G583). Desde ella no hay página siguiente.
 * - **«Página X de Y» del capítulo** (G607): X es la posición de la página en su capítulo, desde 1, y no existe
 *   en una provisional (ajuste 13); Y, las páginas del capítulo cuando está cortado entero.
 *
 * Para aterrizar en una **palabra** se pide la página de su último carácter (`landingOffsetOf`, capa C): una
 * palabra partida entre dos páginas empieza en la anterior y es de la siguiente.
 */
@Suppress("TooManyFunctions") // una por cada cosa que se pregunta de una página: sus palabras, sus vecinas, su número
internal class BookPages(
    private val source: PageSource,
    private val words: BodyWordMap,
    chapters: List<BookChapter>,
    private val bodyLength: Int,
) {
    private val ordered: List<BookChapter> = chapters.sortedBy { it.index }
    private val byIndex: Map<Int, BookChapter> = ordered.associateBy { it.index }

    /** Las palabras de [page]. */
    fun spanOf(page: LaidOutPage): PageSpan {
        val first = words.wordAt(page.startOffset)
        return PageSpan(first, maxOf(first, words.wordAt(page.endOffset)))
    }

    /** [page] como página a la vista. */
    fun textOf(page: LaidOutPage): ShownPage.Text = ShownPage.Text(page, spanOf(page), page.section.chapter)

    /** La página que contiene el offset [bodyOffset] del cuerpo. */
    suspend fun textAt(bodyOffset: Int): ShownPage.Text = textOf(source.pageAt(bodyOffset))

    /** La página de la palabra global [word]: la de su último carácter. */
    suspend fun pageOfWord(word: Int): ShownPage.Text = textAt(words.landingOffsetOf(word))

    /** «Fin del capítulo» de [chapter] (su `index`) si tiene preguntas listas en [quizzes]; null si no. */
    fun chapterEnd(
        chapter: Int,
        quizzes: Map<String, Int>,
    ): ShownPage.ChapterEnd? {
        val c = byIndex[chapter]
        val id = c?.segmentId?.takeIf { it in quizzes }
        return if (c != null && id != null) {
            ShownPage.ChapterEnd(c.index, id, PageSpan(c.endWord, c.endWord, PageKind.CHAPTER_END))
        } else {
            null
        }
    }

    /** «Fin», con lo que dice la ficha: si el libro está leído y cuántos trozos faltan. */
    fun bookEnd(
        finished: Boolean,
        chunksLeft: Int,
    ): ShownPage.BookEnd = ShownPage.BookEnd(
        finished = finished,
        chunksLeft = chunksLeft,
        span = PageSpan(words.totalWords, words.totalWords, PageKind.BOOK_END),
    )

    /** «Fin» con lo que dice la ficha [view]; sin ficha, sin terminar y sin trozos que contar. */
    fun bookEnd(view: TextOverview?): ShownPage.BookEnd {
        val left = view?.let { (it.chunkCount - it.chunksRead).coerceAtLeast(0) } ?: 0
        return bookEnd(finished = view != null && view.chunkCount > 0 && left == 0, chunksLeft = left)
    }

    /**
     * El offset que vuelve a dar [page] (`PageSource.pageAt`): el de aterrizaje de su primera palabra, su principio
     * si no tiene ninguna, y el final del cuerpo para «Fin». Es lo que se guarda por si muere el proceso.
     */
    fun requestOf(page: ShownPage): Int = when {
        page is ShownPage.BookEnd -> bodyLength
        page is ShownPage.Text && page.span.first == page.span.end -> page.page.startOffset
        else -> words.landingOffsetOf(page.span.first)
    }

    /**
     * Si se puede entrenar desde [page] (G627): una página del cuerpo con alguna palabra. En las de fin, el RSVP
     * empezaría en la palabra de fin.
     */
    fun canTrain(page: ShownPage?): Boolean = page is ShownPage.Text && page.span.first < words.totalWords

    /** La página que sigue a [from]: la siguiente del cuerpo, «Fin del capítulo» o [end]; null desde «Fin». */
    suspend fun next(
        from: ShownPage,
        quizzes: Map<String, Int>,
        end: ShownPage.BookEnd,
    ): ShownPage? = when (from) {
        is ShownPage.Text -> {
            val next = source.next(from.page)
            if (next != null && next.section.chapter == from.chapter) {
                textOf(next)
            } else {
                chapterEnd(from.chapter, quizzes) ?: next?.let(::textOf) ?: end
            }
        }
        is ShownPage.ChapterEnd -> chapterAfter(from.chapter)?.let { textAt(it.bodyStart) } ?: end
        is ShownPage.BookEnd -> null
    }

    /** La página que precede a [from]: la anterior del cuerpo o «Fin del capítulo»; null antes de la primera. */
    suspend fun previous(
        from: ShownPage,
        quizzes: Map<String, Int>,
    ): ShownPage? = when (from) {
        is ShownPage.Text -> source.previous(from.page)?.let { previous ->
            val other = previous.section.chapter != from.chapter
            (if (other) chapterEnd(previous.section.chapter, quizzes) else null) ?: textOf(previous)
        }
        is ShownPage.ChapterEnd -> lastPageOf(from.chapter)
        is ShownPage.BookEnd -> ordered.lastOrNull()?.let { chapterEnd(it.index, quizzes) } ?: lastPageOf(null)
    }

    /** X de «Página X de Y»: la posición de la página en su capítulo, desde 1; null si no es de verdad. */
    fun pageInChapter(shown: ShownPage): Int? = (shown as? ShownPage.Text)?.page?.index?.plus(1)

    /** Y de «Página X de Y»: las páginas del capítulo, si [counts] ya lo tiene cortado entero. */
    fun pagesInChapter(
        shown: ShownPage,
        counts: Map<Int, Int>,
    ): Int? = (shown as? ShownPage.Text)?.takeIf { !it.page.provisional }?.let { counts[it.chapter] }

    /** El `index` del capítulo de [shown]; «Fin» es del último. */
    fun chapterIndexOf(shown: ShownPage): Int = when (shown) {
        is ShownPage.Text -> shown.chapter
        is ShownPage.ChapterEnd -> shown.chapter
        is ShownPage.BookEnd -> ordered.lastOrNull()?.index ?: 0
    }

    /** El capítulo de [shown]. */
    fun chapterOf(shown: ShownPage): BookChapter? = byIndex[chapterIndexOf(shown)]

    /** El capítulo que sigue a [chapter], o null tras el último. */
    private fun chapterAfter(chapter: Int): BookChapter? = ordered.firstOrNull { it.index > chapter }

    /**
     * La última página del capítulo [chapter] —la que precede a la primera del siguiente—, o la última del libro
     * con null o tras el último capítulo.
     */
    private suspend fun lastPageOf(chapter: Int?): ShownPage.Text? {
        val following = chapter?.let(::chapterAfter)
        val page = if (following == null) {
            source.pageAt(bodyLength)
        } else {
            source.previous(source.pageAt(following.bodyStart))
        }
        return page?.let(::textOf)
    }
}

/** Dónde aterrizar: la página, el ancla y el offset con que se pidió, que es el que la vuelve a dar. */
internal class Landing(
    val shown: ShownPage,
    val anchor: Int,
    val request: Int,
)

/**
 * Dónde aterriza el lector cómodo en [book] (capas-cd §3 «Quién da el ancla» y «Muerte del proceso»; ajustes 2 y
 * 14). El ancla es **exacta** —la palabra misma— en el marcador, en el regreso del RSVP y en «Ir al primero sin
 * leer»; tras un salto (el índice, el deslizador, la búsqueda, una marca, el `bodyOffset` de la ruta) es la primera
 * palabra de la página. [pages] da las páginas vigentes, que cambian al repaginar, y [bookEnd], «Fin» con lo que
 * dice la ficha ahora.
 */
internal class Landings(
    private val book: ComfortBook,
    private val use: BookReaderUseCases,
    private val memory: ReaderMemory,
    private val pages: () -> BookPages,
    private val bookEnd: () -> ShownPage.BookEnd,
) {
    private val words: BodyWordMap get() = book.words

    /**
     * El primer aterrizaje de una entrada, por este orden: el regreso del RSVP que llegó antes ([pendingReturn],
     * [returned]); tras entrenar sin regreso, el marcador si el RSVP leyó algo ([trained]); la página de antes de que
     * muriera el proceso ([saved]); el [bodyOffset] de la ruta, si esta entrada no había aterrizado ya; y el marcador
     * ([marker]).
     */
    suspend fun first(
        pendingReturn: ReturnedPlace?,
        bodyOffset: Int?,
    ): Landing = pendingReturn?.let { returned(it) }
        ?: trained()
        ?: saved()
        ?: bodyOffset?.takeUnless { memory.landed }?.let { offset(it) }
        ?: marker()

    /** El regreso del RSVP (G628), con el ancla exacta; al final de un trozo sin nada sin leer detrás, «Fin». */
    suspend fun returned(place: ReturnedPlace): Landing? {
        memory.train = null
        val global = words.globalOf(place.segmentId, place.word) ?: return null
        val chunk = book.chunks.indexOfFirst { it.id == place.segmentId }
        // ajuste 14: `endAt()` es el final del trozo; si detrás no queda nada sin leer, es el final del libro
        val atChunkEnd = global >= words.bounds.endOf(chunk)
        val nothingAfter = atChunkEnd && use.overview(book.text.id).first()?.nextToReadAfter(place.segmentId) == null
        return if (global >= words.totalWords || nothingAfter) end() else atWord(global, exact = true)
    }

    /**
     * Tras «Entrenar desde aquí» sin regreso (ajuste 2): si la sesión más reciente del texto ya no es la de antes de
     * entrenar ni del lector cómodo, el RSVP leyó algo y el marcador está más adelante. Sin esto, la primera página
     * pasada escribiría un fragmento más reciente que haría retroceder el marcador. Se mira una vez.
     */
    suspend fun trained(): Landing? {
        val before = memory.train ?: return null
        memory.train = null
        val last = use.overview(book.text.id).first()?.lastSession
        val rsvp = last != null && last.mode != ReadingMode.COMFORT && last.id != before
        return if (rsvp) marker() else null
    }

    /** La página que se veía antes de que muriera el proceso, con su ancla si cae en ella. */
    suspend fun saved(): Landing? {
        val visible = memory.visible ?: return null
        val before = if (memory.atEnd) bookEnd() else pages().textAt(visible)
        val anchor = memory.anchor?.let(words::wordAt)?.takeIf { it in before.span.first..before.span.end }
        return Landing(before, anchor ?: before.span.first, visible)
    }

    /** El marcador del libro (G582), con el ancla exacta; un libro terminado, en «Fin» (G630). */
    suspend fun marker(): Landing {
        val progress = use.progress(book.text.id).first()
        val marker = progress?.position?.let { words.globalOf(it.chunk.segment.id, it.word) }
        return when {
            marker != null -> atWord(marker, exact = true)
            progress?.place?.finished == true -> end()
            else -> atWord(0, exact = true)
        }
    }

    /** «Ir al primero sin leer» (G583), con el ancla exacta; null si no queda nada sin leer. */
    suspend fun firstUnread(): Landing? {
        val (segmentId, word) = use.firstUnread(book.text.id) ?: return null
        return words.globalOf(segmentId, word)?.let { atWord(it, exact = true) }
    }

    /** Un salto al offset [bodyOffset] del cuerpo: la página de su palabra, con el ancla en su primera palabra. */
    suspend fun offset(bodyOffset: Int): Landing = atWord(words.wordAt(bodyOffset), exact = false)

    /** La página de la palabra [word] (su último carácter); el ancla, la palabra si es [exact], si no la primera. */
    suspend fun atWord(
        word: Int,
        exact: Boolean,
    ): Landing {
        val request = words.landingOffsetOf(word)
        val text = pages().textAt(request)
        return Landing(text, if (exact) word else text.span.first, request)
    }

    /** «Fin», con el ancla en el total. */
    fun end(): Landing {
        val shown = bookEnd()
        return Landing(shown, shown.span.first, book.body.length)
    }
}

/**
 * Lo que la página rica necesita de un libro abierto, y nada más: el cuerpo, sus estilos, sus capítulos —con el
 * mismo `index` que [BookChapter], así que el capítulo de una página ([LaidOutPage.section]) es el de su
 * `BookChapter`— y sus trozos, con sus palabras.
 */
internal fun layoutInputOf(book: ComfortBook): BookLayoutInput = BookLayoutInput(
    body = book.body,
    styles = book.styles,
    chapters = book.chapters.map { ChapterRange(it.index, it.segmentId, it.label, it.bodyStart, it.bodyEnd) },
    chunks = book.chunks.map { ChunkRange(it.charStart, it.wordCount) },
    language = book.text.language,
)

/** Dónde empieza cada capítulo desde el segundo, en fracción de las palabras del libro: las marcas del deslizador. */
internal fun ticksOf(book: ComfortBook): List<Float> {
    val total = book.words.totalWords
    return if (total <= 0) {
        emptyList()
    } else {
        book.chapters.sortedBy { it.index }.drop(1).map { it.firstWord.toFloat() / total }
    }
}

/**
 * Los capítulos leídos enteros, por su `index`: los que tienen trozos y todos leídos en la ficha [view]. Un texto
 * sin capítulos es uno solo, sin segmento, como en la ficha.
 */
internal fun readChaptersOf(
    book: ComfortBook,
    view: TextOverview?,
): Set<Int> {
    val entries = view?.chapters.orEmpty()
    val read = entries.filter { e -> e.chunks.isNotEmpty() && e.chunks.all { it.read } }.map { it.chapter?.id }
    return book.chapters.filter { it.segmentId in read }.map { it.index }.toSet()
}
