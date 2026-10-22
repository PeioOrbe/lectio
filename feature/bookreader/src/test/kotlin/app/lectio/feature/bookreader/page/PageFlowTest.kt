package app.lectio.feature.bookreader.page

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll

/**
 * Las corridas del corte (ajuste 13), sin medir nada: los bloques son los de [PageFlows]. Que dar los bloques
 * de uno en uno corta lo mismo que el capítulo de una vez; que lo que se sabe en cada paso —hasta dónde
 * llegan las fronteras, qué offsets tienen ya página, en qué página cae cada uno— es coherente; que una
 * corrida provisional desde un bloque corta lo mismo que el corte desde ese bloque; y que un capítulo sin
 * renglones tiene igualmente una página.
 */
class PageFlowTest : StringSpec({

    "dar los bloques de uno en uno corta lo mismo que el capítulo de una vez" {
        checkAll(PropTestConfig(seed = SEED, iterations = 300), Arb.long()) { seed ->
            val flow = PageFlows.random(seed)
            val run = realRun(flow)
            drain(run)
            val whole = PageBreaker.paginate(flow.blocks, flow.pageHeight, flow.endOffset)
            withClue("semilla $seed") {
                if (whole.isEmpty()) {
                    run.pages shouldBe listOf(PageModel(0, START, maxOf(flow.endOffset, START), emptyList()))
                } else {
                    run.pages shouldBe whole
                }
                run.complete shouldBe true
                run.upTo shouldBe run.pages.last().endOffset
            }
        }
    }

    "en cada paso, las fronteras, lo que tiene página y dónde cae cada offset cuadran" {
        checkAll(PropTestConfig(seed = SEED, iterations = 150), Arb.long()) { seed ->
            val flow = PageFlows.random(seed)
            val run = realRun(flow)
            var steps = 0
            while (!run.complete) {
                withClue("semilla $seed, paso $steps") { checkKnown(run) }
                run.step()
                steps++
            }
            checkKnown(run)
            // tras cerrarse, un paso más no cambia nada
            val pages = run.pages.toList()
            run.step()
            run.pages shouldBe pages
        }
    }

    "una corrida provisional desde un bloque corta lo mismo que el corte desde ese bloque" {
        checkAll(PropTestConfig(seed = SEED, iterations = 200), Arb.long()) { seed ->
            val flow = PageFlows.random(seed)
            val from = (seed and Long.MAX_VALUE).rem(flow.blocks.size).toInt()
            val run = PageFlow(0, 1, from, START, flow.endOffset, FakeSource(flow))
            drain(run)
            val breaker = PageBreaker(flow.pageHeight, firstBlock = from)
            val expected = breaker.feed(flow.blocks.drop(from)) + breaker.finish(flow.endOffset)
            withClue("semilla $seed, desde el bloque $from") {
                run.isReal shouldBe false
                run.pages shouldBe expected.ifEmpty {
                    listOf(PageModel(0, START, maxOf(flow.endOffset, START), emptyList()))
                }
            }
        }
    }

    "un capítulo sin un solo renglón tiene una página, vacía, de su principio a su final" {
        val empty = BlockMetrics(FloatArray(0), FloatArray(0), IntArray(0), 0f, false, true, true)
        listOf(emptyList(), listOf(empty, empty)).forEach { blocks ->
            val run = PageFlow(0, PageFlow.REAL_RUN, 0, 40, 90, FakeSource(PageFlows.Flow(500f, blocks, 90)))
            drain(run)
            run.pages shouldBe listOf(PageModel(0, 40, 90, emptyList()))
            run.covers(40) shouldBe true
            run.indexOf(85) shouldBe 0
        }
    }

    "una página se encuentra en su corrida por sus fronteras" {
        val run = realRun(PageFlows.random(SEED))
        drain(run)
        run.pages.forEachIndexed { i, page ->
            val found = run.positionOf(LaidOutPage(SectionKey(0, 0), i, page.startOffset, page.endOffset, emptyList()))
            (found in 0..i) shouldBe true
            run.pages[found].startOffset to run.pages[found].endOffset shouldBe (page.startOffset to page.endOffset)
        }
        run.positionOf(LaidOutPage(SectionKey(0, 0), null, -5, -1, emptyList())) shouldBe -1
    }
}) {
    /** Los bloques de un [PageFlows.Flow] como fuente de una corrida. */
    private class FakeSource(
        private val flow: PageFlows.Flow,
    ) : FlowSource {
        override val pageHeight: Float get() = flow.pageHeight

        override fun blockCount(chapter: Int): Int = flow.blocks.size

        override fun metrics(
            chapter: Int,
            block: Int,
        ): BlockMetrics = flow.blocks[block]
    }

    private companion object {
        /** Los módulos Android no fijan la semilla de kotest como los motores: va aquí. */
        const val SEED = 20_261_017L

        /** Donde empieza el capítulo de mentira. */
        const val START = 0

        fun realRun(flow: PageFlows.Flow): PageFlow =
            PageFlow(0, PageFlow.REAL_RUN, 0, START, flow.endOffset, FakeSource(flow))

        fun drain(run: PageFlow) {
            while (!run.complete) run.step()
        }

        /** Lo que una corrida dice saber en un momento cualquiera tiene que ser verdad. */
        fun checkKnown(run: PageFlow) {
            val pages = run.pages
            run.upTo shouldBe (pages.lastOrNull()?.endOffset ?: START)
            pages.map { it.index } shouldBe pages.indices.toList()
            // en cada página con algo dentro, su primer offset, el del medio y el último
            for (page in pages.filter { it.endOffset > it.startOffset }) {
                for (offset in listOf(page.startOffset, (page.startOffset + page.endOffset) / 2, page.endOffset - 1)) {
                    run.covers(offset) shouldBe true
                    val found = pages[run.indexOf(offset)]
                    (found.startOffset <= offset && offset < found.endOffset) shouldBe true
                }
            }
            pages.firstOrNull()?.let { run.indexOf(it.startOffset - 1) shouldBe 0 }
            if (!run.complete) run.covers(run.upTo) shouldBe false
        }
    }
}
