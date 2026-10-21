package app.lectio.feature.bookreader.page

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Las corridas de corte de un libro: la de verdad de cada capítulo, que se crea al primer uso y no se tira
 * nunca —solo guarda fronteras—, y como mucho una provisional por capítulo, la del último ancla lejana
 * (ajuste 13). Publica lo que avanzan las de verdad en [upTo] y, cuando una se cierra, cuántas páginas tiene
 * su capítulo en [counts] (G607), los dos por [ChapterRange.index].
 *
 * Sin cerrojo: la usa solo el hilo del paginador; los dos `StateFlow` sí se leen desde cualquiera.
 */
internal class ChapterFlows(
    private val index: BookIndex,
    private val source: FlowSource,
) {
    private val realFlows = arrayOfNulls<PageFlow>(index.chapters.size)
    private val provisionalFlows = arrayOfNulls<PageFlow>(index.chapters.size)
    private var runs = PageFlow.REAL_RUN

    /** Cuántas páginas tiene cada capítulo ya cortado entero. */
    val counts = MutableStateFlow<Map<Int, Int>>(emptyMap())

    /** Hasta dónde llegan las fronteras de cada capítulo que se ha empezado a cortar. */
    val upTo = MutableStateFlow<Map<Int, Int>>(emptyMap())

    /** La corrida de verdad del capítulo en [chapter], desde su primer bloque. */
    fun real(chapter: Int): PageFlow = realFlows[chapter] ?: index.chapters[chapter].let { range ->
        PageFlow(chapter, PageFlow.REAL_RUN, 0, range.bodyStart, range.bodyEnd, source).also { realFlows[chapter] = it }
    }

    /** La provisional vigente del capítulo en [chapter], si hay. */
    fun provisionalOf(chapter: Int): PageFlow? = provisionalFlows[chapter]

    /**
     * Una provisional nueva del capítulo en [chapter] que empieza en el párrafo de [offset] ([provisionalStartOf]);
     * sustituye a la que hubiera.
     */
    fun startProvisional(
        chapter: Int,
        offset: Int,
    ): PageFlow {
        val blocks = index.blocksOf(chapter)
        val range = index.chapters[chapter]
        val from = provisionalStartOf(blocks, offset)
        val start = blocks.getOrNull(from)?.bodyOffset ?: range.bodyStart
        runs++
        return PageFlow(chapter, runs, from, start, range.bodyEnd, source).also { provisionalFlows[chapter] = it }
    }

    /** Un paso de [flow]; si es de verdad y ha cambiado lo que se sabe de su capítulo, lo publica. */
    fun step(flow: PageFlow) {
        val pages = flow.pages.size
        val complete = flow.complete
        flow.step()
        if (flow.isReal && (flow.pages.size != pages || flow.complete != complete)) publish(flow)
    }

    /**
     * Da pasos a [flow] hasta que [until] se cumpla o se cierre, sin soltar el hilo: es lo que espera quien
     * ha pedido una página. Si a quien la pidió lo cancelan, para.
     */
    suspend fun advance(
        flow: PageFlow,
        until: (PageFlow) -> Boolean,
    ) {
        while (!flow.complete && !until(flow)) {
            currentCoroutineContext().ensureActive()
            step(flow)
        }
    }

    private fun publish(flow: PageFlow) {
        val key = index.keyOf(flow.chapter)
        upTo.update { it + (key to flow.upTo) }
        if (flow.complete) counts.update { it + (key to flow.pages.size) }
    }
}
