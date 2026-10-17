package app.lectio.feature.bookreader.page

import app.lectio.core.model.TextStyles
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

/**
 * Cómo se va de un sitio a su página y de una página a sus vecinas (ajuste 13), sin medir nada: los libros
 * son de verdad —prosa sorteada, capítulos, títulos, citas, escenas ([ComfortBooks])— y sus bloques, los de
 * [RichBlocks], pero los renglones son de mentira ([FakeLines]), de [CHARS] caracteres y [LINE] px. Así se
 * prueba en la JVM, rápido y con muchos libros, lo que la app hace con los renglones medidos: el recorrido
 * entero en los dos sentidos, aterrizar en cualquier sitio, la página provisional de un ancla lejana y su
 * sustitución, y las vecinas que se montan por adelantado sin cortar nada.
 */
class PageWalkTest : StringSpec({

    "pasar página recorre el libro entero en orden, sin huecos, y hacia atrás vuelve por las mismas" {
        checkAll(PropTestConfig(seed = SEED, iterations = 25), Arb.long()) { seed ->
            val random = Random(seed)
            val input = ComfortBooks.book(seed, List(random.nextInt(1, 5)) { random.nextInt(150, 1_500) })
            val book = Walked(input)
            val pages = book.forward()
            withClue("semilla $seed") {
                pages.map { it.provisional }.distinct() shouldBe listOf(false)
                val chapters = book.index.chapters
                pages.groupBy { it.section.chapter }.keys.toList() shouldBe chapters.map { it.index }
                for (chapter in chapters) {
                    val own = pages.filter { it.section.chapter == chapter.index }
                    own.map { it.index } shouldBe own.indices.toList()
                    own.zipWithNext().forEach { (a, b) -> a.endOffset shouldBe b.startOffset }
                    own.last().endOffset shouldBe chapter.bodyEnd
                }
                book.backward(pages.last()).map { it.bounds() } shouldBe pages.reversed().map { it.bounds() }
                book.flows.counts.value shouldBe pages.groupingBy { it.section.chapter }.eachCount()
                book.flows.upTo.value shouldBe chapters.associate { it.index to it.bodyEnd }
            }
        }
    }

    "aterrizar en cualquier sitio da la página de verdad que lo lleva" {
        checkAll(PropTestConfig(seed = SEED, iterations = 25), Arb.long()) { seed ->
            val random = Random(seed)
            val input = ComfortBooks.book(seed, List(random.nextInt(1, 4)) { random.nextInt(200, 2_000) })
            val book = Walked(input)
            repeat(LANDINGS) {
                val offset = random.nextInt(0, input.body.length)
                val page = book.laid(book.walk.locate(offset))
                withClue("semilla $seed, offset $offset en [${page.startOffset}, ${page.endOffset})") {
                    page.provisional shouldBe false
                    val chapter = book.index.chapters[book.index.chapterAt(offset)]
                    page.section.chapter shouldBe chapter.index
                    val beforeText = page.index == 0 && offset < page.startOffset
                    (beforeText || (page.startOffset <= offset && offset < page.endOffset)) shouldBe true
                }
            }
            book.laid(book.walk.locate(input.body.length)).endOffset shouldBe input.body.length
        }
    }

    "lejos de lo cortado sale una provisional en el párrafo del ancla, y cuando las fronteras llegan, la de verdad" {
        val input = ComfortBooks.book(SEED, listOf(20_000), chapters = false, rich = false)
        val book = Walked(input)
        val anchor = ComfortBooks.paragraphs(input.body).first { it.start > input.body.length * 9 / 10 }.start

        val provisional = book.laid(book.walk.locate(anchor))
        provisional.provisional shouldBe true
        provisional.startOffset shouldBe anchor
        book.flows.upTo.value shouldBe emptyMap()

        // hacia delante, la siguiente de su corrida, y hacia atrás desde ella, la provisional otra vez
        val second = book.laid(book.walk.after(provisional).shouldNotBeNull())
        second.provisional shouldBe true
        second.startOffset shouldBe provisional.endOffset
        book.laid(book.walk.before(second).shouldNotBeNull()).bounds() shouldBe provisional.bounds()

        // las fronteras llegan: el mismo sitio da ya la página de verdad, y lo de después también
        val real = book.flows.real(0)
        book.flows.advance(real) { it.covers(second.endOffset) }
        (book.flows.upTo.value.getValue(0) > anchor) shouldBe true
        val landed = book.laid(book.walk.locate(anchor))
        landed.provisional shouldBe false
        (landed.startOffset <= anchor && anchor < landed.endOffset) shouldBe true
        val onwards = book.laid(book.walk.after(provisional).shouldNotBeNull())
        onwards.provisional shouldBe false
        (onwards.startOffset <= provisional.endOffset && provisional.endOffset < onwards.endOffset) shouldBe true

        // hacia atrás de la primera provisional, la de verdad que lleva lo de antes
        val before = book.laid(book.walk.before(provisional).shouldNotBeNull())
        before.provisional shouldBe false
        (before.startOffset <= anchor - 1 && anchor - 1 < before.endOffset) shouldBe true
    }

    "una provisional de una corrida ya sustituida sigue llevando a su sitio" {
        val input = ComfortBooks.book(SEED, listOf(20_000), chapters = false, rich = false)
        val book = Walked(input)
        val paragraphs = ComfortBooks.paragraphs(input.body)
        val first = book.laid(book.walk.locate(paragraphs[paragraphs.size * 8 / 10].start))
        // otro ancla lejano sustituye a la corrida de la primera
        book.walk.locate(paragraphs[paragraphs.size * 9 / 10].start)
        val next = book.laid(book.walk.after(first).shouldNotBeNull())
        (next.startOffset <= first.endOffset && first.endOffset < next.endOffset) shouldBe true
        val previous = book.laid(book.walk.before(first).shouldNotBeNull())
        (previous.startOffset <= first.startOffset - 1 && first.startOffset - 1 < previous.endOffset) shouldBe true
    }

    "se corta hasta el ancla si quedan como mucho una sección de palabras; si no, provisional" {
        val input = ComfortBooks.book(SEED, listOf(20_000), chapters = false, rich = false)
        val index = BookIndex(input)
        val starts = input.chunks.map { it.bodyStart }
        val near = starts.last { index.wordsBetween(0, it) <= CATCH_UP_WORDS }
        val far = starts.first { index.wordsBetween(0, it) > CATCH_UP_WORDS }
        Walked(input).let { it.laid(it.walk.locate(near)).provisional shouldBe false }
        Walked(input).let { it.laid(it.walk.locate(far)).provisional shouldBe true }
    }

    "las vecinas son las ya cortadas, y buscarlas no corta nada" {
        val input = ComfortBooks.book(SEED, listOf(900, 700))
        val book = Walked(input)
        val first = book.walk.locate(0)
        val flow = first.flow
        val cut = flow.pages.size
        val neighbours = book.walk.neighbours(first)
        flow.pages.size shouldBe cut
        neighbours.map { it.flow.chapter to it.position } shouldBe
            if (cut > 1) listOf(0 to 1) else emptyList()

        // la última del capítulo: la siguiente es la primera del otro solo si ya está cortada
        val opening = book.walk.after(book.laid(book.lastOf(0))).shouldNotBeNull()
        opening.flow.chapter shouldBe 1
        val closing = PageRef(flow, flow.pages.lastIndex)
        book.walk.neighbours(closing).map { it.flow.chapter to it.position } shouldBe
            listOf(1 to 0, 0 to flow.pages.lastIndex - 1)
        // y la primera del segundo tiene detrás la última del primero, que está entero
        book.walk.neighbours(opening).map { it.flow.chapter to it.position }.last() shouldBe
            (0 to flow.pages.lastIndex)

        // una provisional no mira fuera de su corrida
        val far = Walked(ComfortBooks.book(SEED, listOf(20_000), chapters = false, rich = false))
        val provisional = far.walk.locate(far.index.body.length * 9 / 10)
        provisional.flow.isReal shouldBe false
        far.walk.neighbours(provisional).filter { it.flow.isReal }.shouldBeEmpty()
    }

    "lo de fondo adelanta una provisional hasta cortar su siguiente, mientras la de verdad no llega a ella" {
        val input = ComfortBooks.book(SEED, listOf(20_000), chapters = false, rich = false)
        val book = Walked(input)
        val anchor = ComfortBooks.paragraphs(input.body).first { it.start > input.body.length * 9 / 10 }.start

        // la primera de la corrida puede traer cortada ya la siguiente: se va a la última cortada, que no
        suspend fun Walked.lastCut(): PageRef {
            var ref = walk.locate(anchor)
            while (ref.flow.pages.size > ref.position + 1) ref = PageRef(ref.flow, ref.position + 1)
            return ref
        }
        val ref = book.lastCut()
        ref.flow.isReal shouldBe false
        book.walk.neighbours(ref).filter { it.position > ref.position }.shouldBeEmpty()

        var steps = 0
        while (true) {
            val flow = book.walk.provisionalToCut(ref) ?: break
            flow shouldBeSameInstanceAs ref.flow
            book.flows.step(flow)
            steps++
        }
        withClue("tras $steps pasos") {
            (steps > 0) shouldBe true
            book.walk.neighbours(ref).map { it.position } shouldBe listOf(ref.position + 1, ref.position - 1)
                .filter { it >= 0 }
        }
        // la de verdad no se adelanta así: la corta lo de fondo después, por su cuenta
        book.walk.provisionalToCut(book.walk.locate(0)).shouldBeNull()

        // cuando la de verdad ya llega al final de la provisional, pasar página va a ella: nada que adelantar
        val again = Walked(input)
        val last = again.lastCut()
        again.walk.provisionalToCut(last).shouldNotBeNull()
        again.flows.advance(again.flows.real(0)) { it.covers(last.flow.pages[last.position].endOffset) }
        again.walk.provisionalToCut(last).shouldBeNull()
    }

    "un capítulo en blanco y sin título es una página vacía que se pasa como cualquier otra" {
        val body = "Primera frase del libro.\n   \nÚltima frase del libro."
        val blank = body.indexOf("   ")
        val last = body.indexOf("Última")
        val input = BookLayoutInput(
            body = body,
            styles = TextStyles.EMPTY,
            chapters = listOf(
                ChapterRange(0, "c1", "Uno", 0, blank),
                ChapterRange(1, null, "", blank, last),
                ChapterRange(2, "c3", "Tres", last, body.length),
            ),
            chunks = listOf(ChunkRange(0, 4), ChunkRange(blank, 0), ChunkRange(last, 4)),
            language = "es",
        )
        val book = Walked(input)
        val pages = book.forward()
        pages.map { it.section.chapter } shouldBe listOf(0, 1, 2)
        pages[1].bounds() shouldBe Triple(1, blank, last)
        book.backward(pages.last()).map { it.bounds() } shouldBe pages.reversed().map { it.bounds() }
        book.laid(book.walk.locate(blank + 1)).bounds() shouldBe pages[1].bounds()
    }

    "un texto vacío tiene una sola página, vacía" {
        val book = Walked(BookLayoutInput("", TextStyles.EMPTY, emptyList(), emptyList(), "es"))
        val pages = book.forward()
        pages.map { it.bounds() } shouldBe listOf(Triple(0, 0, 0))
        pages.single().index shouldBe 0
        book.walk.before(pages.single()).shouldBeNull()
    }

    "antes de la primera del libro y después de la última no hay nada" {
        val book = Walked(ComfortBooks.book(SEED, listOf(300, 300)))
        book.walk.before(book.laid(book.walk.locate(0))).shouldBeNull()
        book.walk.after(book.laid(book.walk.locate(book.index.body.length))).shouldBeNull()
    }
}) {
    /** Un libro con su índice, sus corridas sobre renglones de mentira y su recorrido. */
    private class Walked(input: BookLayoutInput) {
        val index = BookIndex(input)
        val flows = ChapterFlows(index, FakeLines(index))
        val walk = PageWalk(index, flows)

        /** La página de [ref] como la monta la app, sin maquetas: la sección, el número y las fronteras. */
        fun laid(ref: PageRef): LaidOutPage {
            val model = ref.flow.pages[ref.position]
            return LaidOutPage(
                section = index.sectionAt(ref.flow.chapter, model.startOffset),
                index = if (ref.flow.isReal) model.index else null,
                startOffset = model.startOffset,
                endOffset = model.endOffset,
                slices = emptyList(),
            )
        }

        suspend fun forward(): List<LaidOutPage> {
            val pages = mutableListOf(laid(walk.locate(0)))
            while (pages.size < MAX_PAGES) pages += laid(walk.after(pages.last()) ?: return pages)
            error("pasar página no se acaba")
        }

        suspend fun backward(from: LaidOutPage): List<LaidOutPage> {
            val pages = mutableListOf(from)
            while (pages.size < MAX_PAGES) pages += laid(walk.before(pages.last()) ?: return pages)
            error("pasar página hacia atrás no se acaba")
        }

        suspend fun lastOf(chapter: Int): PageRef {
            val flow = flows.real(chapter)
            flows.advance(flow) { false }
            return PageRef(flow, flow.pages.lastIndex)
        }
    }

    /**
     * Renglones de mentira para los bloques de verdad de un libro: un párrafo, un renglón por cada [CHARS]
     * caracteres, de [LINE] px; un título, uno de [HEADING] px; un cambio de escena, uno de dos renglones.
     * Colocados como en la app ([BlockPlacement]).
     */
    private class FakeLines(
        private val index: BookIndex,
    ) : FlowSource {
        override val pageHeight: Float get() = PAGE

        override fun blockCount(chapter: Int): Int = index.blocksOf(chapter).size

        override fun metrics(
            chapter: Int,
            block: Int,
        ): BlockMetrics {
            val blocks = index.blocksOf(chapter)
            val placement = BlockPlacement.of(blocks, block, LINE, PAGE)
            val (starts, height) = when (val rich = blocks[block]) {
                is RichBlock.Paragraph ->
                    List((rich.bodyEnd - rich.bodyStart + CHARS - 1) / CHARS) { rich.bodyStart + it * CHARS } to LINE
                is RichBlock.Heading -> listOf(rich.bodyOffset) to HEADING
                is RichBlock.SceneBreak -> listOf(rich.bodyOffset) to 2 * LINE
            }
            return BlockMetrics(
                lineTops = FloatArray(starts.size) { it * height },
                lineBottoms = FloatArray(starts.size) { (it + 1) * height },
                lineStarts = starts.toIntArray(),
                spaceBefore = placement.spaceBefore,
                keepWithNext = placement.keepWithNext,
                breakBefore = placement.breakBefore,
                isText = blocks[block] is RichBlock.Paragraph,
            )
        }
    }

    private companion object {
        /** Los módulos Android no fijan la semilla de kotest como los motores: va aquí. */
        const val SEED = 20_261_017L

        const val CHARS = 40
        const val LINE = 30f
        const val HEADING = 44f
        const val PAGE = 600f
        const val LANDINGS = 40
        const val MAX_PAGES = 5_000

        fun LaidOutPage.bounds(): Triple<Int, Int, Int> = Triple(section.chapter, startOffset, endOffset)
    }
}
