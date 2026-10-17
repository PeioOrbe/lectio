package app.lectio.feature.bookreader.page

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/**
 * Las páginas de un libro para unas medidas y unos ajustes (G602 y el ajuste 13): la [PageSource] de la app,
 * que crea [PaginatorFactory].
 *
 * **El corte fluye por el capítulo entero**: solo el principio de un capítulo empieza página, y las
 * secciones ([Sections]) son unidad de cálculo, no de página. Cada capítulo se corta desde su principio con
 * un [PageBreaker] incremental al que se le dan los bloques de uno en uno ([ChapterFlows]), y de lo cortado
 * se guardan **solo las fronteras** de cada página; las maquetas de los bloques, en una caché pequeña
 * ([PageAssembler]), y las de las páginas montadas, en otra de [PAGE_CACHE] 🟦.
 *
 * - **Pedir una página** ([pageAt], [next], [previous]) corta lo que falte hasta ella —como mucho una sección,
 *   [CATCH_UP_WORDS] palabras— y la monta. Si se aterriza más lejos de lo ya cortado, sale una página
 *   **provisional**, que empieza en el párrafo del ancla y no tiene número en el capítulo; cuando las fronteras
 *   llegan a ella ([paginatedUpTo]), pedir otra vez el mismo sitio da la de verdad, que lleva la misma palabra
 *   ([PageWalk]). El sitio de una palabra es su `BodyWordMap.landingOffsetOf`, el último carácter de su núcleo:
 *   con el primero, una palabra partida entre dos páginas daría la anterior.
 * - **En segundo plano**, tras cada página pedida, se montan sus dos vecinas en cuanto están cortadas —así
 *   pasar página no mide nada—. Si la página es provisional, antes se sigue cortando su corrida hasta tener su
 *   siguiente, que también se monta. Después se sigue cortando su capítulo de verdad, el siguiente y el
 *   anterior. Cuando un capítulo queda cortado entero, su número de páginas sale en [chapterPageCounts] (G607).
 *   No se corta el libro entero: solo lo que está alrededor de lo que se lee.
 * - **Un solo hilo**: todo, lo que se pide y lo de fondo, corre en [work], de paralelismo 1, porque un
 *   `TextMeasurer` no se comparte entre hilos. Lo de fondo suelta el hilo tras cada paso —medir un bloque o
 *   montar una vecina—, así que lo pedido espera como mucho uno de esos pasos.
 * - **El tema no está aquí**: el color se aplica al dibujar, así que cambiar de tema no pide otra fuente
 *   ([paginatesLike]). Cualquier otro cambio de «Aa» o de pantalla, sí; quien la usa cierra esta ([close]).
 *
 * Nada aquí espera a un reloj: lo de fondo se despierta con cada página pedida (regla 4).
 */
internal class BookPaginator(
    input: BookLayoutInput,
    override val geometry: ComfortGeometry,
    private val paragraphs: ParagraphMeasurer,
    private val work: CoroutineDispatcher,
    private val scope: CoroutineScope,
) : PageSource {
    private val index = BookIndex(input)
    private val assembler = PageAssembler(index, paragraphs, geometry)
    private val flows = ChapterFlows(index, assembler)
    private val walk = PageWalk(index, flows)
    private val pages = Lru<PageKey, LaidOutPage>(PAGE_CACHE)

    /** La última página pedida: alrededor de ella trabaja lo de fondo. */
    private var focus: PageRef? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val quiet = MutableStateFlow(true)
    private val ahead = MutableStateFlow(0)

    /**
     * Lo de fondo, que arranca con la primera página pedida y que [close] cancela: sin eso seguiría cortando y
     * llenando las cachés de una fuente cerrada, y se quedaría esperando otra página dentro del ámbito de quien
     * la creó, con la fuente entera retenida. Para los tests.
     */
    val background: Job = scope.launch(work, start = CoroutineStart.LAZY) { inBackground() }

    override val sections: List<SectionRange> get() = index.sections

    override val chapterPageCounts: StateFlow<Map<Int, Int>> = flows.counts.asStateFlow()

    override val paginatedUpTo: StateFlow<Map<Int, Int>> = flows.upTo.asStateFlow()

    @Volatile
    private var closed = false

    @Volatile
    private var lastRequestMeasured = 0

    /**
     * Si lo de fondo no tiene nada que hacer alrededor de la última página pedida, o ya no trabaja porque la
     * fuente se cerró (para los tests).
     */
    val idle: StateFlow<Boolean> = quiet.asStateFlow()

    /**
     * Cuántos bloques midió la última página pedida —solo ella, no lo de fondo—: con sus vecinas ya montadas,
     * pasar página no mide nada (§4 «Presupuestos»). Para los tests.
     */
    val measuredByLastRequest: Int get() = lastRequestMeasured

    /**
     * Cuántas páginas ha montado lo de fondo desde la última página pedida: sus vecinas, también la siguiente de
     * una provisional. Para los tests, que esperan a que una vecina esté montada sin esperar a que todo esté
     * cortado ([idle]). Vuelve a 0 con cada página pedida, en el mismo hilo que lo de fondo, así que lo que cuenta
     * después es de esa página.
     */
    val laidOutSinceRequest: StateFlow<Int> = ahead.asStateFlow()

    override suspend fun pageAt(bodyOffset: Int): LaidOutPage = checkNotNull(request { walk.locate(bodyOffset) })

    override suspend fun next(page: LaidOutPage): LaidOutPage? = request { walk.after(page) }

    override suspend fun previous(page: LaidOutPage): LaidOutPage? = request { walk.before(page) }

    override fun close() {
        closed = true
        background.cancel()
        quiet.value = true
        scope.launch(work) {
            pages.clear()
            assembler.release()
        }
    }

    /**
     * Una página pedida: en el hilo del paginador, donde lo de fondo no corre a la vez —entre dos pasos suyos—,
     * así que lo que se mide aquí lo mide la petición.
     */
    private suspend fun request(find: suspend () -> PageRef?): LaidOutPage? = withContext(work) {
        val before = paragraphs.measured
        val page = find()?.let(::show)
        lastRequestMeasured = paragraphs.measured - before
        ahead.value = 0
        page
    }

    /** Monta [ref], la deja como la página a la vista y despierta lo de fondo, si la fuente sigue abierta. */
    private fun show(ref: PageRef): LaidOutPage {
        val page = laidOut(ref)
        focus = ref
        if (!closed) {
            quiet.value = false
            background.start()
            wake.trySend(Unit)
        }
        return page
    }

    private fun laidOut(ref: PageRef): LaidOutPage =
        pages.getOrPut(ref.key) { assembler.layOut(ref.flow, ref.position) }

    /** Lo de fondo: un paso cada vez, soltando el hilo entre uno y otro; sin nada que hacer, espera otra página. */
    private suspend fun inBackground() {
        while (true) {
            if (stepInBackground()) {
                yield()
            } else {
                quiet.value = true
                wake.receive()
            }
        }
    }

    /**
     * Un paso de lo de fondo, por orden: montar una vecina ya cortada de la página a la vista; si es provisional y
     * aún no tiene cortada la siguiente, cortar un bloque más de su corrida ([PageWalk.provisionalToCut]); y si no,
     * un bloque más de su capítulo de verdad, del siguiente o del anterior. Devuelve si había algo que hacer.
     */
    private fun stepInBackground(): Boolean {
        val ref = focus ?: return false
        val neighbour = walk.neighbours(ref).firstOrNull { it.key !in pages }
        val flow = if (neighbour == null) walk.provisionalToCut(ref) ?: unfinishedAround(ref.flow.chapter) else null
        neighbour?.let {
            laidOut(it)
            ahead.value++
        }
        flow?.let { flows.step(it) }
        return neighbour != null || flow != null
    }

    /** La corrida de verdad sin cerrar del capítulo en [chapter], del siguiente o del anterior, por ese orden. */
    private fun unfinishedAround(chapter: Int): PageFlow? = listOf(chapter, chapter + 1, chapter - 1)
        .filter { it in index.chapters.indices }
        .map { flows.real(it) }
        .firstOrNull { !it.complete }
}

/** Cuántas páginas montadas se guardan 🟦: la que se ve, sus vecinas y las de unas cuantas vueltas atrás. */
internal const val PAGE_CACHE: Int = 16
