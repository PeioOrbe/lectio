package app.lectio.feature.bookreader.page

/** Una página por su sitio: la corrida que la cortó y su posición en ella. */
internal class PageRef(
    val flow: PageFlow,
    val position: Int,
) {
    val key: PageKey get() = PageKey(flow.chapter, flow.run, position)
}

/** La clave de una página montada: capítulo (posición), corrida y posición en la corrida. */
internal data class PageKey(
    val chapter: Int,
    val run: Int,
    val position: Int,
)

/**
 * Cómo se va de un sitio a su página y de una página a sus vecinas (ajuste 13), cortando lo que haga falta
 * y nada más. Sin cerrojo: lo usa solo el hilo del paginador.
 *
 * - **Aterrizar** ([locate]): si las fronteras del capítulo ya llegan al sitio, o les faltan como mucho
 *   [CATCH_UP_WORDS] palabras, se corta hasta él y sale la página de verdad; si no, una provisional que
 *   empieza en su párrafo, mientras las de verdad se calculan en segundo plano.
 * - **Pasar página** ([after], [before]): en la misma corrida, cortando lo poco que falte; de la última de
 *   un capítulo a la primera del siguiente y al revés. Desde una provisional, hacia delante se sigue en su
 *   corrida —o en las de verdad, si ya llegan—, y hacia atrás de la primera se va a la de verdad que lleva lo
 *   anterior, cortando hasta ella: lo de antes de un ancla lejana no tiene página provisional.
 */
internal class PageWalk(
    private val index: BookIndex,
    private val flows: ChapterFlows,
) {
    /** La página que lleva [offset]: la de verdad o una provisional. */
    suspend fun locate(offset: Int): PageRef {
        val target = offset.coerceIn(0, index.body.length)
        val chapter = index.chapterAt(target)
        val real = flows.real(chapter)
        val near = real.covers(target) || index.wordsBetween(real.upTo, target) <= CATCH_UP_WORDS
        val flow = if (near) real else flows.startProvisional(chapter, target)
        flows.advance(flow) { it.covers(target) }
        return PageRef(flow, flow.indexOf(target))
    }

    /** La que sigue a [page], o null tras la última del libro. */
    suspend fun after(page: LaidOutPage): PageRef? {
        val chapter = index.positionOf(page.section.chapter)
        val real = flows.real(chapter)
        val own = page.index?.let { PageRef(real, it) } ?: provisionalRef(chapter, page)
        return when {
            own != null && (own.flow.isReal || !real.covers(page.endOffset)) -> following(own)
            page.endOffset >= index.chapters[chapter].bodyEnd -> firstOf(chapter + 1)
            else -> locate(page.endOffset)
        }
    }

    /** La que precede a [page], o null antes de la primera del libro. */
    suspend fun before(page: LaidOutPage): PageRef? {
        val chapter = index.positionOf(page.section.chapter)
        val own = page.index?.let { PageRef(flows.real(chapter), it) } ?: provisionalRef(chapter, page)
        val target = page.startOffset - 1
        return when {
            own != null && own.position > 0 -> PageRef(own.flow, own.position - 1)
            own != null && own.flow.isReal -> lastOf(chapter - 1)
            target < index.chapters[chapter].bodyStart -> lastOf(chapter - 1)
            else -> flows.real(chapter).let { real ->
                flows.advance(real) { it.covers(target) }
                PageRef(real, real.indexOf(target))
            }
        }
    }

    /**
     * Las vecinas de [ref] que ya están cortadas, sin cortar nada: la siguiente y la anterior, también la
     * primera del capítulo siguiente y la última del anterior. Es lo que el paginador monta por adelantado
     * para que pasar página no mida nada.
     */
    fun neighbours(ref: PageRef): List<PageRef> {
        val flow = ref.flow
        val chapter = flow.chapter
        val next = when {
            flow.pages.size > ref.position + 1 -> PageRef(flow, ref.position + 1)
            flow.isReal && flow.complete && chapter + 1 < index.chapters.size ->
                flows.real(chapter + 1).takeIf { it.pages.isNotEmpty() }?.let { PageRef(it, 0) }
            else -> null
        }
        val previous = when {
            ref.position > 0 -> PageRef(flow, ref.position - 1)
            flow.isReal && chapter > 0 ->
                flows.real(chapter - 1).takeIf { it.complete }?.let { PageRef(it, it.pages.size - 1) }
            else -> null
        }
        return listOfNotNull(next, previous)
    }

    /**
     * La corrida provisional de [ref] si todavía no tiene cortada la página que sigue a la suya y es por ella por
     * donde se pasará página ([after]): la de verdad aún no llega al final de [ref]. Lo de fondo la adelanta antes
     * que a las de verdad, hasta que [neighbours] da esa siguiente y se monta: así pasar página en una provisional
     * tampoco mide nada. null si [ref] es de verdad, si su corrida está cerrada o si ya tiene la siguiente.
     */
    fun provisionalToCut(ref: PageRef): PageFlow? {
        val flow = ref.flow
        val end = flow.pages.getOrNull(ref.position)?.endOffset
        val pending = !flow.isReal && !flow.complete && flow.pages.size == ref.position + 1
        return flow.takeIf { pending && end != null && !flows.real(flow.chapter).covers(end) }
    }

    /** La provisional de [page] en la corrida vigente de su capítulo; null si esa corrida ya es otra. */
    private fun provisionalRef(
        chapter: Int,
        page: LaidOutPage,
    ): PageRef? = flows.provisionalOf(chapter)?.let { run ->
        run.positionOf(page).takeIf { it >= 0 }?.let { PageRef(run, it) }
    }

    /** La que sigue a [ref] en su corrida, cortando hasta ella; tras la última, la primera del capítulo siguiente. */
    private suspend fun following(ref: PageRef): PageRef? {
        val flow = ref.flow
        flows.advance(flow) { it.pages.size > ref.position + 1 }
        return if (flow.pages.size > ref.position + 1) PageRef(flow, ref.position + 1) else firstOf(flow.chapter + 1)
    }

    /** La primera página del capítulo en [chapter], o null si no hay tal capítulo. */
    private suspend fun firstOf(chapter: Int): PageRef? {
        if (chapter >= index.chapters.size) return null
        val flow = flows.real(chapter)
        flows.advance(flow) { it.pages.isNotEmpty() }
        return PageRef(flow, 0)
    }

    /** La última página del capítulo en [chapter], cortándolo entero; null si no hay tal capítulo. */
    private suspend fun lastOf(chapter: Int): PageRef? {
        if (chapter < 0) return null
        val flow = flows.real(chapter)
        flows.advance(flow) { false }
        return PageRef(flow, flow.pages.size - 1)
    }
}

/**
 * Cuántas palabras se cortan como mucho para dar la página de verdad al aterrizar: las de una sección entera
 * ([Sections.SINGLE_SECTION_MAX_WORDS] 🟦), lo que el ajuste 13 cuenta como unos 300 ms. Más lejos, página
 * provisional.
 */
internal const val CATCH_UP_WORDS: Int = Sections.SINGLE_SECTION_MAX_WORDS
