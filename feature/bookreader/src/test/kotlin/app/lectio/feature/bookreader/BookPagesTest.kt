package app.lectio.feature.bookreader

import app.lectio.domain.ComfortBook
import app.lectio.domain.PageKind
import app.lectio.domain.PageSpan
import app.lectio.feature.bookreader.page.ComfortGeometry
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.matchers.types.shouldBeSameInstanceAs

/**
 * De las páginas maquetadas a las que se leen ([BookPages], capas-cd §4 «De página a palabras»), sobre un libro de
 * dos capítulos importado de verdad y las páginas de [FakePageSource]:
 *
 * - las páginas del cuerpo se tocan sin hueco ni solape y la última acaba en el total;
 * - «Fin del capítulo» sale entre dos capítulos solo con sus preguntas listas (G632), en los dos sentidos, y no
 *   tiene palabras; «Fin» va detrás de todo (G583) y desde ella no se pasa;
 * - «Página X de Y» es del capítulo (G607): X desde 1, Y con el capítulo cortado entero, y ninguno en una página
 *   provisional (ajuste 13) ni en las de fin;
 * - en las de fin no se entrena (G627) y cada página se vuelve a pedir por su sitio.
 */
class BookPagesTest : StringSpec({
    "las páginas del cuerpo se tocan sin hueco y la última acaba en el total; detrás, «Fin» y nada más" {
        comfortReaderTest { rig ->
            val book = rig.book(rig.importBook().id)
            val pages = pagesOf(book)

            val walked = walk(pages, start = pages.textAt(0), quizzes = emptyMap())

            val texts = walked.filterIsInstance<ShownPage.Text>()
            texts.first().span.first shouldBe 0
            texts.zipWithNext().forEach { (a, b) -> b.span.first shouldBe a.span.end }
            texts.last().span.end shouldBe book.words.totalWords
            walked.filterIsInstance<ShownPage.ChapterEnd>() shouldHaveSize 0
            val end = walked.last().shouldBeInstanceOf<ShownPage.BookEnd>()
            end.span shouldBe PageSpan(book.words.totalWords, book.words.totalWords, PageKind.BOOK_END)
            pages.next(end, emptyMap(), end).shouldBeNull()
        }
    }

    "«Fin del capítulo» sale entre los dos capítulos solo con sus preguntas listas, en los dos sentidos (G632)" {
        comfortReaderTest { rig ->
            val book = rig.book(rig.importBook().id)
            val pages = pagesOf(book)
            val (first, second) = book.chapters
            val firstId = first.segmentId.shouldNotBeNull()
            val quizzes = mapOf(firstId to QUESTIONS)
            val lastOfFirst = pages.pageOfWord(first.endWord - 1)
            val end = pages.bookEnd(finished = false, chunksLeft = 1)

            val chapterEnd = pages.next(lastOfFirst, quizzes, end).shouldBeInstanceOf<ShownPage.ChapterEnd>()
            chapterEnd.chapter shouldBe first.index
            chapterEnd.chapterSegmentId shouldBe firstId
            chapterEnd.span shouldBe PageSpan(first.endWord, first.endWord, PageKind.CHAPTER_END)
            pages.canTrain(chapterEnd) shouldBe false

            val firstOfSecond = pages.next(chapterEnd, quizzes, end).shouldBeInstanceOf<ShownPage.Text>()
            firstOfSecond.chapter shouldBe second.index
            firstOfSecond.span.first shouldBe second.firstWord
            pages.pageInChapter(firstOfSecond) shouldBe 1

            withClue("hacia atrás, por el mismo sitio") {
                pages.previous(firstOfSecond, quizzes) shouldBe chapterEnd
                val back = pages.previous(chapterEnd, quizzes).shouldBeInstanceOf<ShownPage.Text>()
                back.page shouldBeSameInstanceAs lastOfFirst.page
            }
            withClue("sin preguntas listas, de una página a la otra") {
                val forward = pages.next(lastOfFirst, emptyMap(), end).shouldBeInstanceOf<ShownPage.Text>()
                forward.page shouldBeSameInstanceAs firstOfSecond.page
                val backward = pages.previous(firstOfSecond, emptyMap()).shouldBeInstanceOf<ShownPage.Text>()
                backward.page shouldBeSameInstanceAs lastOfFirst.page
            }
        }
    }

    "tras el último capítulo con preguntas, «Fin del capítulo» y después «Fin»; hacia atrás, al revés" {
        comfortReaderTest { rig ->
            val book = rig.book(rig.importBook().id)
            val pages = pagesOf(book)
            val last = book.chapters.last()
            val quizzes = mapOf(last.segmentId.shouldNotBeNull() to QUESTIONS)
            val lastPage = pages.pageOfWord(book.words.totalWords - 1)
            val end = pages.bookEnd(finished = true, chunksLeft = 0)

            val chapterEnd = pages.next(lastPage, quizzes, end).shouldBeInstanceOf<ShownPage.ChapterEnd>()
            pages.next(chapterEnd, quizzes, end) shouldBe end
            pages.previous(end, quizzes) shouldBe chapterEnd
            val back = pages.previous(end, emptyMap()).shouldBeInstanceOf<ShownPage.Text>()
            back.page shouldBeSameInstanceAs lastPage.page
            pages.chapterIndexOf(end) shouldBe last.index
        }
    }

    "«Página X de Y» es del capítulo: Y solo con el capítulo cortado, y ninguna en una provisional ni en las de fin" {
        comfortReaderTest { rig ->
            val book = rig.book(rig.importBook().id)
            val source = FakePageSource(layoutInputOf(book), GEOMETRY, CHARS, cutPages = mapOf(0 to 1, 1 to 0))
            val pages = BookPages(source, book.words, book.chapters, book.body.length)
            val first = pages.textAt(0)
            val far = pages.pageOfWord(book.chapters.first().endWord - 1)

            pages.pageInChapter(first) shouldBe 1
            pages.pagesInChapter(first, source.chapterPageCounts.value).shouldBeNull()
            far.page.provisional shouldBe true
            pages.pageInChapter(far).shouldBeNull()

            source.cutAll()
            val counts = source.chapterPageCounts.value
            val real = pages.pageOfWord(book.chapters.first().endWord - 1)
            pages.pageInChapter(real) shouldBe source.real.getValue(0).size
            pages.pagesInChapter(real, counts) shouldBe source.real.getValue(0).size
            pages.pagesInChapter(far, counts).shouldBeNull()
            val end = pages.bookEnd(finished = true, chunksLeft = 0)
            pages.pageInChapter(end).shouldBeNull()
            pages.pagesInChapter(end, counts).shouldBeNull()
        }
    }

    "en las de fin no se entrena, y cada página se vuelve a pedir por la primera palabra que lleva" {
        comfortReaderTest { rig ->
            val book = rig.book(rig.importBook().id)
            val pages = pagesOf(book)
            val second = pages.next(pages.textAt(0), emptyMap(), pages.bookEnd(false, 1)).shouldNotBeNull()
            val end = pages.bookEnd(finished = false, chunksLeft = 2)

            pages.canTrain(second) shouldBe true
            pages.canTrain(end) shouldBe false
            pages.requestOf(second) shouldBe book.words.landingOffsetOf(second.span.first)
            pages.textAt(pages.requestOf(second)) shouldBe second
            pages.requestOf(end) shouldBe book.body.length
            end.finished shouldBe false
            end.chunksLeft shouldBe 2
        }
    }

    "la página rica recibe los capítulos con su índice y las marcas del deslizador dónde empieza cada uno" {
        comfortReaderTest { rig ->
            val book = rig.book(rig.importBook().id)
            val input = layoutInputOf(book)

            input.body shouldBe book.body
            input.chapters.map { it.index } shouldContainExactly book.chapters.map { it.index }
            input.chapters.map { it.segmentId } shouldContainExactly book.chapters.map { it.segmentId }
            input.chunks.map { it.bodyStart } shouldContainExactly book.chunks.map { it.charStart }
            ticksOf(book) shouldContainExactly
                book.chapters.drop(1).map { it.firstWord.toFloat() / book.words.totalWords }
        }
    }
})

private fun pagesOf(book: ComfortBook): BookPages {
    val source = FakePageSource(layoutInputOf(book), GEOMETRY, CHARS)
    return BookPages(source, book.words, book.chapters, book.body.length)
}

/** Las páginas desde [start], pasando adelante hasta que no hay siguiente, con [start] incluida. */
private suspend fun walk(
    pages: BookPages,
    start: ShownPage,
    quizzes: Map<String, Int>,
): List<ShownPage> {
    val walked = mutableListOf(start)
    var at: ShownPage? = pages.next(start, quizzes, pages.bookEnd(finished = false, chunksLeft = 0))
    while (at != null && walked.size < MAX_PAGES) {
        walked += at
        at = pages.next(at, quizzes, pages.bookEnd(finished = false, chunksLeft = 0))
    }
    return walked
}

private const val CHARS = ComfortReaderRig.CHARS_PER_PAGE
private const val QUESTIONS = 5
private const val MAX_PAGES = 1_000

private val GEOMETRY = ComfortGeometry(
    columnPx = 1_000f,
    leftPx = 0f,
    topPx = 0f,
    bottomPx = 0f,
    pageHeightPx = 2_000f,
    marginDp = ComfortReaderRig.MARGIN_DP,
)
