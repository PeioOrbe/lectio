package app.lectio.feature.bookreader.page

/**
 * El corte en páginas de la página rica (G602, §4 «Corte» y el ajuste 13): Kotlin puro, sin medir nada. Recibe
 * los bloques ya medidos ([BlockMetrics]) **en el orden del flujo** y los apila en páginas de [pageHeight]
 * píxeles cortando por renglones enteros. Es **incremental**: el flujo de un capítulo entero se le da por
 * tandas —una por sección, que es lo que se mide de una vez— con [feed], que devuelve las páginas que esa
 * tanda dejó cerradas, y se cierra con [finish]. Cómo se reparta en tandas no cambia el resultado: las
 * secciones no empiezan página (ajuste 13), y aquí no existen. Quien lo usa puede soltar los renglones de
 * una tanda en cuanto [feed] vuelve; solo se guardan los títulos que esperan a su párrafo.
 *
 * Las reglas, por orden de fuerza:
 *
 * 1. Cada página lleva al menos un renglón, y uno más alto que la página va **solo** en la suya.
 * 2. Un bloque con [BlockMetrics.breakBefore] empieza página (lo lleva lo que abre un capítulo).
 * 3. El aire de encima de un bloque ([BlockMetrics.spaceBefore]) se descarta arriba de una página, salvo en
 *    el bloque que la empieza a propósito: es el blanco de la página de título.
 * 4. Un título ([BlockMetrics.keepWithNext]) no se queda al pie de una página sin los [minLines] primeros
 *    renglones de lo que le sigue: si no caben, el título pasa a la siguiente con ellos. Varios seguidos
 *    —título y subtítulo— van juntos.
 * 5. Viudas y huérfanas: un párrafo de texto de al menos `2 × minLines` renglones no deja menos de
 *    [minLines] al pie de una página ni al principio de la siguiente; uno más corto se corta donde caiga.
 *
 * Las reglas 3 a 5 se rinden ante la 1: en una página vacía, si no hay forma de cumplirlas, va lo que quepa.
 *
 * [firstBlock] es el número del primer bloque que se dé: los [PageSlice.block] cuentan desde ahí, para que
 * una página provisional cortada desde el párrafo del ancla nombre sus bloques como el capítulo entero.
 */
class PageBreaker(
    private val pageHeight: Float,
    private val minLines: Int = DEFAULT_MIN_LINES,
    firstBlock: Int = 0,
) {
    private val pages = PageStack(pageHeight)

    /** Los títulos que esperan a su bloque siguiente para colocarse con él (regla 4). */
    private val waiting = ArrayList<Block>()
    private var nextBlock = firstBlock
    private var finished = false

    init {
        require(pageHeight > 0f) { "una página sin alto no lleva renglones: $pageHeight" }
        require(minLines >= 1) { "las viudas y las huérfanas se miden en renglones: $minLines" }
    }

    /** Los bloques siguientes del flujo, en orden. Devuelve las páginas que quedan cerradas con ellos, en orden. */
    fun feed(blocks: List<BlockMetrics>): List<PageModel> {
        check(!finished) { "el flujo ya se cerró" }
        blocks.forEach { accept(Block(nextBlock++, it)) }
        return pages.drain()
    }

    /**
     * Cierra el flujo y devuelve las páginas que faltaban; la última acaba en [endOffset], el final del
     * capítulo (nunca antes de donde empieza). Un flujo sin renglones no tiene páginas.
     */
    fun finish(endOffset: Int): List<PageModel> {
        check(!finished) { "el flujo ya se cerró" }
        finished = true
        placeWaiting(next = null)
        return pages.closeAll(endOffset)
    }

    private fun accept(block: Block) {
        val metrics = block.metrics
        // un bloque sin renglones no ocupa nada, tampoco corta página: solo gasta su número
        if (metrics.lineCount == 0) return
        if (metrics.breakBefore) {
            placeWaiting(next = null)
            pages.breakPage()
        }
        if (metrics.keepWithNext) waiting += block else placeWaiting(next = block)
    }

    /**
     * Coloca los títulos que esperan y, detrás, [next]. Los títulos solo se quedan en esta página si caben
     * enteros y, con [next], con sus primeros renglones detrás (regla 4); si no, empiezan la siguiente. Sin
     * [next] —el flujo se cierra o algo empieza página— al menos no se separan entre ellos.
     */
    private fun placeWaiting(next: Block?) {
        if (waiting.isNotEmpty() && !pages.isEmpty && !waitingFitsWith(next?.metrics)) pages.breakPage()
        waiting.forEach { place(it) }
        waiting.clear()
        next?.let { place(it) }
    }

    /** Si los títulos que esperan caben en esta página, que no está vacía, y con los primeros renglones de [next]. */
    private fun waitingFitsWith(next: BlockMetrics?): Boolean {
        val titles = waiting.fold(0f) { sum, title -> sum + title.metrics.spaceBefore + title.fullHeight }
        val left = pages.available - titles
        return if (next == null) {
            left + FIT_TOLERANCE_PX >= 0f
        } else {
            linesHere(next, from = 0, available = left - next.spaceBefore) >= minOf(minLines, next.lineCount)
        }
    }

    /** Los renglones de [block], de página en página. */
    private fun place(block: Block) {
        val metrics = block.metrics
        var from = 0
        while (from < metrics.lineCount) {
            val portion = portionHere(metrics, from)
            if (portion == null) {
                pages.breakPage()
            } else {
                pages.add(block.index, metrics, from, portion.lines, portion.space)
                from += portion.lines
                if (from < metrics.lineCount) pages.breakPage()
            }
        }
    }

    /**
     * Cuántos renglones de [metrics], desde [from], van en esta página y con cuánto aire encima; null si
     * ninguno y hay que pasar a la siguiente. En una página vacía nunca es null (regla 1): si las reglas no
     * dejan colocar nada, va lo que quepa sin el aire, y al menos un renglón.
     */
    private fun portionHere(
        metrics: BlockMetrics,
        from: Int,
    ): Portion? {
        val space = if (from == 0) spaceOf(metrics) else 0f
        val lines = linesHere(metrics, from, pages.available - space)
        return when {
            lines > 0 -> Portion(lines, space)
            pages.isEmpty -> Portion(maxOf(1, metrics.linesWithin(from, pageHeight)), 0f)
            else -> null
        }
    }

    /** El aire de encima del bloque: nada arriba de una página, salvo si la empieza a propósito (regla 3). */
    private fun spaceOf(metrics: BlockMetrics): Float =
        if (pages.isEmpty && !metrics.breakBefore) 0f else metrics.spaceBefore

    /**
     * Cuántos renglones de [metrics], desde [from], deja colocar la regla 5 en [available] píxeles: todos los
     * que quedan si caben; si no, en un párrafo vigilado, los que dejen al menos [minLines] para la página
     * siguiente y, si el párrafo empieza aquí, al menos [minLines] en esta. 0 si no puede ser ninguno.
     */
    private fun linesHere(
        metrics: BlockMetrics,
        from: Int,
        available: Float,
    ): Int {
        val remaining = metrics.lineCount - from
        val fit = metrics.linesWithin(from, available)
        val guarded = metrics.isText && metrics.lineCount >= 2 * minLines
        val count = if (guarded) minOf(fit, metrics.lineCount - minLines - from) else fit
        val least = if (guarded && from == 0) minLines else 1
        return when {
            fit >= remaining -> remaining
            count >= least -> count
            else -> 0
        }
    }

    companion object {
        /** Viudas, huérfanas y lo que un título lleva detrás: dos renglones 🟦 (§4 «Corte»). */
        const val DEFAULT_MIN_LINES: Int = 2

        /** El flujo entero de una vez: [feed] y [finish] seguidos. */
        fun paginate(
            blocks: List<BlockMetrics>,
            pageHeight: Float,
            endOffset: Int,
            minLines: Int = DEFAULT_MIN_LINES,
        ): List<PageModel> {
            val breaker = PageBreaker(pageHeight, minLines)
            return breaker.feed(blocks) + breaker.finish(endOffset)
        }
    }
}

/** Un bloque con su número en el flujo. */
private class Block(
    val index: Int,
    val metrics: BlockMetrics,
) {
    /** El alto de todos sus renglones. */
    val fullHeight: Float get() = metrics.heightOf(0, metrics.lineCount - 1)
}

/** Lo que va de un bloque en una página: cuántos renglones y con cuánto aire encima. */
private class Portion(
    val lines: Int,
    val space: Float,
)

/**
 * Las páginas del flujo: la que se está llenando y las ya cerradas que esperan a saber dónde acaban. Una
 * página acaba donde empieza la siguiente, y eso se sabe cuando la siguiente coloca su primer renglón de
 * texto o se cierra; por eso [drain] puede quedarse con alguna.
 */
private class PageStack(
    private val pageHeight: Float,
) {
    private val closed = ArrayDeque<ClosedPage>()
    private val slices = ArrayList<PageSlice>()
    private var index = 0
    private var used = 0f
    private var firstStart: Int? = null
    private var textStart: Int? = null

    val isEmpty: Boolean get() = slices.isEmpty()

    /** Lo que queda de alto en la página en curso; negativo tras un renglón más alto que la página. */
    val available: Float get() = pageHeight - used

    /** Los renglones [from] a `from + lines - 1` de [metrics], bloque [block], con [space] de aire encima. */
    fun add(
        block: Int,
        metrics: BlockMetrics,
        from: Int,
        lines: Int,
        space: Float,
    ) {
        val top = used + space
        val last = from + lines - 1
        slices += PageSlice(block, from, last, top)
        used = top + metrics.heightOf(from, last)
        if (firstStart == null) firstStart = metrics.lineStarts[from]
        if (textStart == null && metrics.isText) textStart = metrics.lineStarts[from]
    }

    /** Cierra la página en curso, si tiene algo, y abre otra. */
    fun breakPage() {
        val start = textStart ?: firstStart ?: return
        closed.addLast(ClosedPage(index, start, slices.toList()))
        slices.clear()
        index++
        used = 0f
        firstStart = null
        textStart = null
    }

    /** Las páginas cerradas cuyo final ya se sabe, en orden. */
    fun drain(): List<PageModel> {
        val done = ArrayList<PageModel>()
        while (closed.isNotEmpty()) {
            // empieza donde su primer renglón de texto; mientras la de después no lo tenga, no se sabe
            val end = if (closed.size > 1) closed[1].start else textStart
            if (end == null) break
            val page = closed.removeFirst()
            done += PageModel(page.index, page.start, end, page.slices)
        }
        return done
    }

    /** Cierra la página en curso y devuelve todas las que quedan; la última acaba en [endOffset]. */
    fun closeAll(endOffset: Int): List<PageModel> {
        breakPage()
        val done = drain()
        val last = closed.removeFirstOrNull() ?: return done
        return done + PageModel(last.index, last.start, maxOf(endOffset, last.start), last.slices)
    }
}

private class ClosedPage(
    val index: Int,
    val start: Int,
    val slices: List<PageSlice>,
)
