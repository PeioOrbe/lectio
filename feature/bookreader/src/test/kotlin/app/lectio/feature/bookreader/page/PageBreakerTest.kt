package app.lectio.feature.bookreader.page

import app.lectio.feature.bookreader.page.PageFlows.Kind
import app.lectio.feature.bookreader.page.PageFlows.Line
import app.lectio.feature.bookreader.page.PageFlows.metrics
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.floats.shouldBeLessThanOrEqual
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

/**
 * El corte en páginas (§4 «Corte» y el ajuste 13): renglones enteros, el aire que se cae arriba de una
 * página, viudas y huérfanas, títulos pegados a lo que les sigue, el renglón gigante, el salto de capítulo y
 * las fronteras como offsets del cuerpo. Las propiedades corren sobre capítulos sorteados con semilla
 * ([PageFlows.random]); los ejemplos, sobre alturas que se cuentan a mano.
 */
class PageBreakerTest : StringSpec({

    "cada renglón sale una vez y en orden, y las páginas van numeradas desde 0" {
        forEachFlow { flow, pages ->
            PageFlows.placed(pages) shouldBe PageFlows.all(flow.blocks)
            pages.map { it.index } shouldBe pages.indices.toList()
        }
    }

    "las páginas son seguidas: cada una acaba donde empieza la siguiente, y cada renglón de texto cae en la suya" {
        forEachFlow { flow, pages ->
            pages.zipWithNext().forEach { (a, b) ->
                a.endOffset shouldBe b.startOffset
                (a.startOffset <= b.startOffset) shouldBe true
            }
            pages.lastOrNull()?.let { it.endOffset shouldBe maxOf(flow.endOffset, it.startOffset) }
            pages.forEach { page ->
                for (slice in page.slices.filter { flow.blocks[it.block].isText }) {
                    for (line in slice.firstLine..slice.lastLine) {
                        val start = flow.blocks[slice.block].lineStarts[line]
                        withClue("renglón $line del bloque ${slice.block} en la página ${page.index}") {
                            (start >= page.startOffset && start < page.endOffset) shouldBe true
                        }
                    }
                }
            }
        }
    }

    "una página empieza en su primer renglón de texto, o en el primero que lleve si no tiene ninguno" {
        forEachFlow { flow, pages ->
            pages.forEach { page ->
                val first = page.slices.firstOrNull { flow.blocks[it.block].isText } ?: page.slices.first()
                page.startOffset shouldBe flow.blocks[first.block].lineStarts[first.firstLine]
            }
        }
    }

    "lo de una página cabe en ella, salvo un renglón más alto que la página, que va solo" {
        forEachFlow(giants = true) { flow, pages ->
            pages.forEach { page ->
                val lines = PageFlows.lineCount(page)
                val giant = page.slices.any { s ->
                    (s.firstLine..s.lastLine).any { flow.blocks[s.block].heightOf(it, it) > flow.pageHeight }
                }
                withClue("página ${page.index} de ${flow.pageHeight} px con $lines renglones") {
                    if (giant) lines shouldBe 1
                    if (lines > 1) {
                        page.slices.forEach { s ->
                            (s.top + flow.blocks[s.block].heightOf(s.firstLine, s.lastLine)) shouldBeLessThanOrEqual
                                flow.pageHeight + FIT_TOLERANCE_PX
                        }
                    }
                }
            }
        }
    }

    "un título no se queda sin los dos primeros renglones de lo que le sigue" {
        forEachFlow { flow, pages ->
            val pageOf = PageFlows.pageOf(pages)
            val withLines = flow.blocks.indices.filter { flow.blocks[it].lineCount > 0 }
            withLines.zipWithNext().forEach { (i, j) ->
                val title = flow.blocks[i]
                val next = flow.blocks[j]
                if (title.keepWithNext && !next.breakBefore) {
                    val kept = minOf(PageBreaker.DEFAULT_MIN_LINES, next.lineCount) - 1
                    withClue("título $i y bloque $j") {
                        pageOf.getValue(Line(i, title.lineCount - 1)) shouldBe pageOf.getValue(Line(j, kept))
                    }
                }
            }
        }
    }

    "un párrafo de cuatro renglones o más no deja menos de dos al pie de una página ni al principio de otra" {
        forEachFlow { flow, pages ->
            val pageOf = PageFlows.pageOf(pages)
            flow.blocks.forEachIndexed { b, block ->
                if (block.isText && block.lineCount >= 2 * PageBreaker.DEFAULT_MIN_LINES) {
                    val runs = (0 until block.lineCount).groupBy { pageOf.getValue(Line(b, it)) }.values.map { it.size }
                    withClue("párrafo $b, repartido en $runs") {
                        if (runs.size > 1) {
                            runs.first() shouldBeGreaterThanOrEqual PageBreaker.DEFAULT_MIN_LINES
                            runs.last() shouldBeGreaterThanOrEqual PageBreaker.DEFAULT_MIN_LINES
                        }
                    }
                }
            }
        }
    }

    "lo que empieza página la empieza, y el aire de encima de un bloque solo queda arriba si es a propósito" {
        forEachFlow(giants = true) { flow, pages ->
            pages.forEach { page ->
                val top = page.slices.first()
                val block = flow.blocks[top.block]
                if (top.firstLine > 0 || !block.breakBefore) top.top shouldBe 0f
            }
            val firstSlices = pages.map { it.slices.first() }.toSet()
            flow.blocks.forEachIndexed { b, block ->
                if (block.breakBefore && block.lineCount > 0) {
                    withClue("bloque $b") {
                        firstSlices.any { it.block == b && it.firstLine == 0 } shouldBe true
                    }
                }
            }
        }
    }

    "dar el flujo en una tanda o en varias da las mismas páginas: las secciones no cortan" {
        checkAll(PropTestConfig(seed = SEED, iterations = 300), Arb.long()) { seed ->
            val flow = PageFlows.random(seed, giants = seed % 3 == 0L)
            val random = Random(seed xor BATCHES)
            val whole = PageBreaker.paginate(flow.blocks, flow.pageHeight, flow.endOffset)
            val breaker = PageBreaker(flow.pageHeight)
            val cuts = (1 until flow.blocks.size).filter { random.nextInt(3) == 0 }
            val bounds = listOf(0) + cuts + flow.blocks.size
            val fed = bounds.zipWithNext().flatMap { (from, to) -> breaker.feed(flow.blocks.subList(from, to)) }
            withClue("tandas en $cuts") {
                fed + breaker.finish(flow.endOffset) shouldBe whole
            }
        }
    }

    "los bloques cuentan desde el primero que se da" {
        checkAll(PropTestConfig(seed = SEED, iterations = 100), Arb.long()) { seed ->
            val flow = PageFlows.random(seed)
            val breaker = PageBreaker(flow.pageHeight, firstBlock = 40)
            val shifted = breaker.feed(flow.blocks) + breaker.finish(flow.endOffset)
            val plain = PageBreaker.paginate(flow.blocks, flow.pageHeight, flow.endOffset)
            val shift = { slice: PageSlice -> slice.copy(block = slice.block + 40) }
            shifted shouldBe plain.map { page -> page.copy(slices = page.slices.map(shift)) }
        }
    }

    "sin reglas que lo impidan, una página se llena antes de pasar a la siguiente" {
        // diez párrafos de un renglón de 30 px en páginas de 100: tres, tres, tres y uno
        val blocks = List(10) { metrics(listOf(30f), start = it * PageFlows.LINE_CHARS) }
        PageBreaker.paginate(blocks, 100f, endOffset = 100).map { PageFlows.lineCount(it) } shouldBe
            listOf(3, 3, 3, 1)
    }

    "una viuda: el párrafo cede un renglón para que la página siguiente no empiece con uno solo" {
        // un párrafo de diez renglones de 30 px en páginas de 100: 3 + 3 + 3 + 1 dejaría una viuda
        val block = metrics(List(10) { 30f }, start = 0)
        PageBreaker.paginate(listOf(block), 100f, endOffset = 100).map { PageFlows.lineCount(it) } shouldBe
            listOf(3, 3, 2, 2)
    }

    "una huérfana: un párrafo que solo cabría con un renglón al pie empieza en la página siguiente" {
        val before = metrics(List(4) { 20f }, start = 0)
        val paragraph = metrics(List(6) { 20f }, start = 40)
        val pages = PageBreaker.paginate(listOf(before, paragraph), 100f, endOffset = 100)
        pages.map { page -> page.slices.map { it.block } } shouldBe listOf(listOf(0), listOf(1), listOf(1))
        // con un renglón menos delante, caben dos al pie y se quedan
        val shorter = metrics(List(3) { 20f }, start = 0)
        PageBreaker.paginate(listOf(shorter, paragraph), 100f, endOffset = 100).first().slices.last() shouldBe
            PageSlice(block = 1, firstLine = 0, lastLine = 1, top = 60f)
    }

    "un título que no cabe con dos renglones de lo suyo pasa con ellos a la página siguiente" {
        val before = metrics(List(4) { 20f }, start = 0)
        val title = metrics(listOf(20f), start = 40, kind = Kind.HEADING)
        val after = metrics(List(3) { 20f }, start = 40)
        val pages = PageBreaker.paginate(listOf(before, title, after), 100f, endOffset = 70)
        pages.map { page -> page.slices.map { it.block } } shouldBe listOf(listOf(0), listOf(1, 2))
        pages[1].startOffset shouldBe 40
    }

    "título y subtítulo van juntos aunque el capítulo acabe detrás de ellos" {
        val before = metrics(List(4) { 20f }, start = 0)
        val title = metrics(listOf(20f), start = 40, kind = Kind.HEADING)
        val subtitle = metrics(listOf(20f), start = 40, kind = Kind.HEADING)
        val pages = PageBreaker.paginate(listOf(before, title, subtitle), 100f, endOffset = 40)
        pages.map { page -> page.slices.map { it.block } } shouldBe listOf(listOf(0), listOf(1, 2))
    }

    "si el blanco de un arranque no deja sitio ni para un renglón, el blanco se cae y el renglón se queda" {
        val opening = metrics(listOf(20f, 20f), start = 0, kind = Kind.BREAK_TEXT, space = 90f)
        PageBreaker.paginate(listOf(opening), 100f, endOffset = 20).first().slices.first() shouldBe
            PageSlice(block = 0, firstLine = 0, lastLine = 1, top = 0f)
    }

    "un renglón más alto que la página va solo en la suya" {
        val blocks = listOf(
            metrics(listOf(30f), start = 0),
            metrics(listOf(150f), start = 10),
            metrics(listOf(30f), start = 20),
        )
        val pages = PageBreaker.paginate(blocks, 100f, endOffset = 30)
        pages.map { page -> page.slices.map { it.block } } shouldBe listOf(listOf(0), listOf(1), listOf(2))
        pages[1].slices.single().top shouldBe 0f
    }

    "el aire de encima se cae arriba de una página, salvo en lo que la empieza a propósito" {
        val full = metrics(List(3) { 30f }, start = 0)
        val spaced = metrics(listOf(30f), start = 30, space = 20f)
        val chapter = metrics(listOf(30f), start = 40, kind = Kind.BREAK_TEXT, space = 18f)
        val pages = PageBreaker.paginate(listOf(full, spaced, chapter), 100f, endOffset = 50)
        pages.map { it.slices.single().top } shouldBe listOf(0f, 0f, 18f)
        // y dentro de una página, el aire se queda
        PageBreaker.paginate(listOf(spaced, spaced), 100f, endOffset = 50).single().slices.map { it.top } shouldBe
            listOf(0f, 50f)
    }

    "una página que aún no tiene texto no deja cerrar la anterior: no se sabe dónde acaba" {
        val first = metrics(List(5) { 20f }, start = 0)
        // el cambio de escena va en el hueco de antes del texto: su offset no es el de la página
        val scene = metrics(listOf(10f, 10f), start = 48, kind = Kind.DECORATION)
        val next = metrics(listOf(20f), start = 50)
        val breaker = PageBreaker(100f)
        breaker.feed(listOf(first, scene)).shouldBeEmpty()
        breaker.feed(listOf(next)) shouldBe listOf(
            PageModel(index = 0, startOffset = 0, endOffset = 50, slices = listOf(PageSlice(0, 0, 4, 0f))),
        )
        breaker.finish(endOffset = 60) shouldBe listOf(
            PageModel(
                index = 1,
                startOffset = 50,
                endOffset = 60,
                slices = listOf(PageSlice(1, 0, 1, 0f), PageSlice(2, 0, 0, 20f)),
            ),
        )
    }

    "un flujo sin renglones no tiene páginas, y la última nunca acaba antes de empezar" {
        PageBreaker(100f).finish(endOffset = 0).shouldBeEmpty()
        PageBreaker.paginate(listOf(metrics(emptyList(), start = 0)), 100f, endOffset = 0).shouldBeEmpty()
        PageBreaker.paginate(listOf(metrics(listOf(20f), start = 30)), 100f, endOffset = 10).single().endOffset shouldBe
            30
    }

    "una página sin alto, o viudas de menos de un renglón, no son un corte" {
        shouldThrow<IllegalArgumentException> { PageBreaker(0f) }
        shouldThrow<IllegalArgumentException> { PageBreaker(100f, minLines = 0) }
    }

    "un flujo cerrado no admite más" {
        val breaker = PageBreaker(100f)
        breaker.finish(endOffset = 0)
        shouldThrow<IllegalStateException> { breaker.feed(listOf(metrics(listOf(20f), start = 0))) }
        shouldThrow<IllegalStateException> { breaker.finish(endOffset = 0) }
    }
}) {
    private companion object {
        /** Los módulos Android no fijan la semilla de kotest como los motores: va aquí. */
        const val SEED = 20261016L

        /** Lo que distingue el sorteo de las tandas del del flujo, con la misma semilla. */
        const val BATCHES = 0x5EC7L

        /** Cada propiedad, sobre cuatrocientos capítulos sorteados y cortados de una vez. */
        suspend fun forEachFlow(
            giants: Boolean = false,
            verify: (PageFlows.Flow, List<PageModel>) -> Unit,
        ) {
            checkAll(PropTestConfig(seed = SEED, iterations = 400), Arb.long()) { seed ->
                val flow = PageFlows.random(seed, giants)
                withClue("semilla $seed, páginas de ${flow.pageHeight} px") {
                    verify(flow, PageBreaker.paginate(flow.blocks, flow.pageHeight, flow.endOffset))
                }
            }
        }
    }
}
