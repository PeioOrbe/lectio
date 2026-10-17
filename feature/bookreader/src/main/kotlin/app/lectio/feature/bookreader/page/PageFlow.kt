package app.lectio.feature.bookreader.page

/**
 * De dónde saca una [PageFlow] sus bloques medidos: cuántos tiene cada capítulo y las métricas de cada uno,
 * ya colocado ([BlockPlacement]). En la app es [PageAssembler], que mide; en los tests, bloques de mentira.
 */
internal interface FlowSource {
    /** El alto de la página: lo que reparte [PageBreaker]. */
    val pageHeight: Float

    /** Cuántos bloques tiene el flujo del capítulo en [chapter] (su posición). */
    fun blockCount(chapter: Int): Int

    /** Las métricas del bloque [block] del capítulo en [chapter], con su colocación. */
    fun metrics(
        chapter: Int,
        block: Int,
    ): BlockMetrics
}

/**
 * Una corrida del corte de un capítulo (ajuste 13): un [PageBreaker] al que se le dan los bloques de uno en
 * uno ([step]) desde el bloque [from], guardando solo las páginas cortadas —sus fronteras y sus trozos, no
 * sus maquetas—. La corrida **de verdad** ([run] = [REAL_RUN]) empieza en el primer bloque del capítulo y
 * sus páginas son las del capítulo, numeradas desde 0; una **provisional** empieza en el párrafo de un ancla
 * lejana y sus páginas no tienen número en el capítulo.
 *
 * Se cierra sola tras el último bloque: entonces su última página acaba en [endOffset], el final del
 * capítulo. Un capítulo sin un solo renglón tiene igualmente una página, vacía, que va de [startOffset] a
 * [endOffset]: así toda corrida cerrada tiene al menos una página y pasar de capítulo nunca se queda sin
 * destino.
 *
 * Sin cerrojo: la usa solo el hilo del paginador.
 */
internal class PageFlow(
    /** La posición del capítulo en el libro ([BookIndex]). */
    val chapter: Int,
    val run: Int,
    private val from: Int,
    private val startOffset: Int,
    private val endOffset: Int,
    private val source: FlowSource,
) {
    private val breaker = PageBreaker(source.pageHeight, firstBlock = from)
    private val cut = ArrayList<PageModel>()
    private var next = from

    /** Las páginas ya cortadas, en orden: la de la posición `i` es la `i` de la corrida. */
    val pages: List<PageModel> get() = cut

    /** Si ya no queda bloque por dar: sus páginas son todas las del capítulo desde [from]. */
    var complete: Boolean = false
        private set

    val isReal: Boolean get() = run == REAL_RUN

    /** Hasta dónde llegan sus fronteras: el final de la última página cortada, o [startOffset] sin ninguna. */
    val upTo: Int get() = cut.lastOrNull()?.endOffset ?: startOffset

    /** Da el bloque siguiente al corte o, si no queda ninguno, lo cierra. En una corrida cerrada no hace nada. */
    fun step() {
        if (complete) return
        if (next < source.blockCount(chapter)) {
            cut += breaker.feed(listOf(source.metrics(chapter, next)))
            next++
        } else {
            cut += breaker.finish(endOffset)
            if (cut.isEmpty()) cut += PageModel(0, startOffset, maxOf(endOffset, startOffset), emptyList())
            complete = true
        }
    }

    /** Si ya se sabe qué página lleva [offset]: la corrida está cerrada o su última página acaba después. */
    fun covers(offset: Int): Boolean = complete || (cut.isNotEmpty() && cut.last().endOffset > offset)

    /**
     * La posición de la página que lleva [offset]: la última que empieza en él o antes, o la primera si
     * [offset] va antes de todas (un blanco del arranque del capítulo). Solo con alguna página cortada.
     */
    fun indexOf(offset: Int): Int {
        var low = 0
        var high = cut.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (cut[mid].startOffset <= offset) low = mid + 1 else high = mid
        }
        return (low - 1).coerceAtLeast(0)
    }

    /** La posición de [page] en esta corrida, por sus fronteras; -1 si no es de ella. */
    fun positionOf(page: LaidOutPage): Int =
        cut.indexOfFirst { it.startOffset == page.startOffset && it.endOffset == page.endOffset }

    companion object {
        /** El número de la corrida de verdad de cada capítulo; las provisionales cuentan desde 1. */
        const val REAL_RUN: Int = 0
    }
}
