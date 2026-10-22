package app.lectio.feature.bookreader

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.HighlightColor
import app.lectio.core.model.PageTurnMode
import app.lectio.core.model.coherent
import app.lectio.core.ui.cover.CoverUi
import app.lectio.core.ui.marks.MarkKey
import app.lectio.core.ui.reading.ReadingStopwatch
import app.lectio.domain.BookSearch
import app.lectio.domain.ComfortBook
import app.lectio.domain.ComfortEvent
import app.lectio.domain.ComfortHistory
import app.lectio.domain.ComfortOpening
import app.lectio.domain.ComfortPace
import app.lectio.domain.ComfortPaceSample
import app.lectio.domain.ComfortPresentation
import app.lectio.domain.ComfortSessions
import app.lectio.domain.ComfortStep
import app.lectio.domain.CoverLookup
import app.lectio.domain.DeviceContext
import app.lectio.domain.FindFirstUnread
import app.lectio.domain.MarkActions
import app.lectio.domain.ObserveBookProgress
import app.lectio.domain.ObserveBookQuizOffer
import app.lectio.domain.ObserveTextMarks
import app.lectio.domain.ObserveTextOverview
import app.lectio.domain.OpenComfortBook
import app.lectio.domain.SearchHit
import app.lectio.domain.SettingsRepository
import app.lectio.domain.TextMarks
import app.lectio.domain.TextOverview
import app.lectio.engine.tokenizer.LanguageProfile
import app.lectio.feature.bookreader.page.BookLayoutInput
import app.lectio.feature.bookreader.page.LayoutSpec
import app.lectio.feature.bookreader.page.PageSource
import app.lectio.feature.bookreader.page.PaginatorFactory
import app.lectio.feature.bookreader.page.paginatesLike
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * El lector cómodo (fase 11, capa D; capas-cd §2.3, §3 y §5): un libro propio leído en páginas, a gusto y **fuera
 * de la medida**: no pide la sugerencia de partida del adaptativo, no pasa por su cierre ni toma la puerta de la
 * presentación (G578, G587), y **nunca enseña un WPM** (regla 2, G608): «aprox. N min» sale de [ComfortPace].
 *
 * **La sesión.** Lo que se escribe lo decide la máquina (`ComfortTracker`, a través de [ComfortDriver]) y lo
 * escribe el ejecutor ([ComfortRunner]), de uno en uno y en orden. Nada se escribe hasta el primer paso de página
 * que cuenta (G580); «Entrenar desde aquí» y «Atrás» esperan a que todo esté escrito antes de navegar.
 *
 * **Las páginas.** Las corta y maqueta una [PageSource] por medidas y ajustes; [BookPages] decide qué va detrás de
 * qué, y [Landings], dónde se aterriza y con qué ancla. Para aterrizar en una **palabra** se pide siempre la página
 * de su último carácter (`landingOffsetOf`, capa C). Un cambio de «Aa» o de pantalla que mueve renglones crea otra
 * fuente y aterriza en la página de la primera palabra de la que se veía (`Repaginated`); una página provisional
 * (ajuste 13) se cambia una vez por la de verdad cuando las fronteras llegan a ella.
 *
 * **Al abrir** se aterriza como dice [Landings.first]; antes, se cierra la sesión que un proceso muerto dejó
 * abierta (G634), y se busca una vez la portada de la cabecera del índice ([BookReaderUseCases.coverOf], G671).
 * **Regla 6 con la geometría** (ajuste 1): la presentación congelada es `ComfortPresentation(ajustes, margen
 * resuelto)`; se recalcula con cada cambio de pantalla y de «Aa» y, si ya no es la de la sesión abierta, la cierra
 * —con «Aa» abierto, al cerrarlo—.
 *
 * Todo lo que toca el estado corre en el hilo principal; lo que cambia la página a la vista, además, de uno en uno
 * ([nav]). Lo que falla al leer o escribir fuera del ejecutor se registra ([warn]) y no se lleva el proceso; si lo que
 * falla es abrir el libro o su primer aterrizaje, además se dice ([BookReaderUiState.Failed]), con «Volver».
 */
// una función por transición y una costura por parámetro; el estado de la página, las barras, la selección y las
// hojas se lee junto, y partirlo en dos clases obligaría a sincronizarlas
@Suppress("TooManyFunctions", "LongParameterList", "LargeClass")
@HiltViewModel
class BookReaderViewModel internal constructor(
    private val use: BookReaderUseCases,
    private val settings: SettingsRepository,
    /** Las páginas de un libro para unas medidas: `PaginatorFactory::create` en la app. */
    private val paginate: (BookLayoutInput, LayoutSpec, CoroutineScope) -> PageSource,
    savedState: SavedStateHandle,
    /** Donde se abre el libro, se busca y se lee la historia: [Dispatchers.Default] en la app. */
    private val work: CoroutineDispatcher,
    /** El reloj del cronómetro (G585): `System.nanoTime`, nunca el de pared (regla 4). */
    nanoTime: () -> Long,
    /** Dónde va lo que falla: `Log.w` en la app; los tests lo recogen. */
    private val warn: (String, Throwable) -> Unit = { message, error -> Log.w(TAG, message, error) },
) : ViewModel() {
    @Inject
    @Suppress("LongParameterList") // un caso de uso por dependencia, como los inyecta Hilt
    constructor(
        opener: OpenComfortBook,
        comfort: ComfortSessions,
        progress: ObserveBookProgress,
        overview: ObserveTextOverview,
        offers: ObserveBookQuizOffer,
        marks: ObserveTextMarks,
        actions: MarkActions,
        unread: FindFirstUnread,
        history: ComfortHistory,
        lang: LanguageProfile,
        covers: CoverLookup,
        settings: SettingsRepository,
        paginator: PaginatorFactory,
        savedState: SavedStateHandle,
    ) : this(
        BookReaderUseCases(opener, comfort, progress, overview, offers, marks, actions, unread, history, lang, covers),
        settings,
        paginator::create,
        savedState,
        Dispatchers.Default,
        System::nanoTime,
    )

    private val _uiState = MutableStateFlow<BookReaderUiState>(BookReaderUiState.Loading)
    val uiState: StateFlow<BookReaderUiState> = _uiState.asStateFlow()

    /** Por un canal: lo que llega sin nadie escuchando espera a que la ruta vuelva a escuchar (docs/02 §1.1). */
    private val _events = Channel<BookReaderEvent>(Channel.BUFFERED)
    val events: Flow<BookReaderEvent> = _events.receiveAsFlow()

    private val memory = ReaderMemory(savedState)
    private val clock = ReadingClock(ReadingStopwatch(nanoTime))
    private val handler = CoroutineExceptionHandler { _, error -> warn("el lector en páginas no pudo seguir", error) }

    /** Lo que cambia la página a la vista va de uno en uno, en el orden en que se pidió. */
    private val nav = Mutex()
    private val sources = MutableStateFlow<PageSource?>(null)
    private val query = MutableStateFlow("")

    /** Cada toque la mueve; sin moverse en [SCREEN_HOLD_MILLIS], la pantalla se suelta (G620). */
    private val touches = MutableStateFlow(0L)

    private var textId: String? = null
    private var bodyOffset: Int? = null
    private var book: ComfortBook? = null
    private var cover: CoverUi? = null
    private var landings: Landings? = null
    private var marksWriter: ReaderMarks? = null
    private var input: BookLayoutInput? = null
    private var screen: LayoutSpec? = null
    private var device: DeviceContext? = null
    private var comfort: ComfortPreferences? = null

    /** Las medidas y los ajustes de la fuente vigente. */
    private var spec: LayoutSpec? = null
    private var pages: BookPages? = null
    private var driver: ComfortDriver? = null
    private var runner: ComfortRunner? = null
    private var search: BookSearch? = null
    private var landing = false
    private var pendingReturn: ReturnedPlace? = null
    private var chapterTicks: List<Float> = emptyList()

    private var shown: ShownPage? = null

    /** El offset con que se pidió la página a la vista: el que se vuelve a pedir para cambiar una provisional. */
    private var shownRequest = 0
    private var bars = false
    private var sheet: ReaderSheet? = null
    private var selection: TextSelection? = null
    private var marks = TextMarks.EMPTY
    private var markPercents: MarkPercents? = null
    private var hits: List<SearchHit> = emptyList()
    private var searchedFor: String? = null
    private var quizzes: Map<String, Int> = emptyMap()
    private var overview: TextOverview? = null
    private var bookQuizVisible = false
    private var counts: Map<Int, Int> = emptyMap()
    private var pace: List<ComfortPaceSample> = emptyList()
    private var screenHeld = true
    private var pageVersion = 0
    private var around = PageNeighbours.NONE

    /** El porcentaje del libro en el offset de una marca, ya calculado; una sola función, para la igualdad. */
    private val percentOf: (Int) -> Int = { offset -> markPercents?.percentAt(offset) ?: 0 }

    init {
        collect(touches.screenTimeout()) { release() }
    }

    /** Abre [textId] —una vez por entrada de la navegación— con el `bodyOffset` de la ruta, si lo trae. */
    fun start(
        textId: String,
        bodyOffset: Int?,
    ) {
        if (this.textId != null) return
        this.textId = textId
        this.bodyOffset = bodyOffset
        launchSafely { orFailed(::failed) { open(textId) } }
    }

    @Suppress("CyclomaticComplexMethod") // un caso por intent, sin lógica anidada
    fun onIntent(intent: BookReaderIntent) {
        // todo lo que hace el lector cuenta como tocar, también dentro de un panel (G907); lo que llega del sistema, no
        if (intent.resetsScreenHold()) hold()
        when (intent) {
            BookReaderIntent.Next -> turn(forward = true)
            BookReaderIntent.Previous -> turn(forward = false)
            BookReaderIntent.ToggleBars -> setBars(!bars)
            is BookReaderIntent.Seek -> jump { it.atWord(intent.word.coerceAtLeast(0), exact = false) }
            is BookReaderIntent.JumpToOffset -> jump { it.offset(intent.bodyOffset) }
            is BookReaderIntent.JumpToHit -> jump(then = { showHit(intent) }) { it.offset(intent.start) }
            BookReaderIntent.FirstUnread -> jump { it.firstUnread() }
            BookReaderIntent.TrainFromHere -> trainFromHere()
            is BookReaderIntent.OpenChapterQuiz -> openQuiz(intent.chapterSegmentId)
            BookReaderIntent.OpenBookQuiz -> openQuiz(null)
            BookReaderIntent.ToggleBookmark -> toggleBookmark()
            is BookReaderIntent.Select -> select(intent.start, intent.end)
            BookReaderIntent.ClearSelection -> setSelection(null)
            is BookReaderIntent.Highlight -> highlight(intent.color)
            BookReaderIntent.DeleteHighlight -> deleteHighlight()
            is BookReaderIntent.DeleteMark -> deleteMark(intent.key)
            is BookReaderIntent.SaveNote -> saveNote(intent.text)
            is BookReaderIntent.OpenSheet -> openSheet(intent.sheet)
            BookReaderIntent.CloseSheet -> closeSheet()
            is BookReaderIntent.Query -> search(intent.text)
            is BookReaderIntent.ChangeComfort -> launchSafely { settings.changeComfort(intent.change) }
            is BookReaderIntent.Layout -> onScreen(intent.spec)
            is BookReaderIntent.Device -> onDevice(intent.device)
            is BookReaderIntent.Returned -> onReturned(intent.place)
            BookReaderIntent.Background -> onBackground()
            BookReaderIntent.Foreground -> onForeground()
            is BookReaderIntent.Focus -> onFocus(intent.focused)
            BookReaderIntent.Touched -> hold()
            BookReaderIntent.Back -> back()
            BookReaderIntent.Leave -> exit()
        }
    }

    // ---- abrir y aterrizar ----

    private suspend fun open(textId: String) {
        when (val opening = withContext(work) { use.openBook(textId) }) {
            is ComfortOpening.Unavailable -> _uiState.value = BookReaderUiState.Unavailable(opening.reason)
            is ComfortOpening.Ready -> {
                val b = opening.book
                search = withContext(work) { BookSearch(b.body) }
                markPercents = MarkPercents.of(b, use.profile)
                input = layoutInputOf(b)
                chapterTicks = ticksOf(b)
                cover = use.coverOf(b) { warn("el lector en páginas no pudo buscar la portada", it) }
                landings = Landings(b, use, memory, { checkNotNull(pages) }, ::bookEndNow)
                marksWriter = ReaderMarks(use, b)
                book = b
                observe(textId, b)
                tryLand()
            }
        }
    }

    /** El primer aterrizaje, en cuanto están el libro, las medidas, los ajustes y el dispositivo. */
    private fun tryLand() {
        val ready = book != null && wantedSpec() != null && device != null
        if (ready && !landing && pages == null) {
            landing = true
            launchNav { orFailed(::failed) { firstLanding(checkNotNull(book)) } }
        }
    }

    /** Abrir o el primer aterrizaje fallaron: se dice, con «Volver», en vez de quedarse en blanco para siempre. */
    private fun failed(error: Exception) {
        warn("el lector en páginas no pudo abrir el libro", error)
        _uiState.value = BookReaderUiState.Failed
    }

    private suspend fun firstLanding(b: ComfortBook) {
        val wanted = checkNotNull(wantedSpec())
        install(paginate(checkNotNull(input), wanted, viewModelScope), wanted, b)
        val sitting = use.comfort.sittingFor(b.text.id, b.words, memory.sitting)
        val r = ComfortRunner(sitting, work) { report -> viewModelScope.launch(handler) { onReport(report) } }
        runner = r
        val d = ComfortDriver(b.words.bounds, r, clock)
        driver = d
        memory.session?.let(r::closeOrphan)
        memory.session = null
        val target = checkNotNull(landings).first(pendingReturn.also { pendingReturn = null }, bodyOffset)
        d.start(target.anchor, target.shown.span, presentation())
        memory.landed = true
        show(target.shown, target.request)
        refreshPace()
    }

    /** Un aterrizaje después del primero: un salto, el regreso del RSVP, «Ir al primero sin leer». */
    private fun jump(
        then: () -> Unit = {},
        target: suspend (Landings) -> Landing?,
    ) {
        val at = clock.now()
        launchNav {
            val l = landings
            val landingAt = if (l != null && driver != null) target(l) else null
            if (landingAt != null) {
                landAt(landingAt, at)
                then()
            }
        }
    }

    /** Tras saltar a un resultado: sin barras y con lo encontrado seleccionado, si cae entero en la página. */
    private fun showHit(hit: BookReaderIntent.JumpToHit) {
        bars = false
        shown.selectionOf(hit)?.let(::setSelection) ?: render()
    }

    private fun landAt(
        target: Landing,
        at: Long,
    ) {
        step(ComfortEvent.Landed(target.anchor, target.shown.span, at))
        show(target.shown, target.request)
    }

    // ---- pasar página ----

    private fun turn(forward: Boolean) {
        hold()
        if (selection != null) return
        val at = clock.now()
        launchNav {
            val from = shown
            val p = pages
            val to = when {
                from == null || p == null -> null
                forward -> p.next(from, quizzes, bookEndNow())
                else -> p.previous(from, quizzes)
            }
            if (to != null) {
                step(if (forward) ComfortEvent.TurnedForward(to.span, at) else ComfortEvent.TurnedBackward(to.span, at))
                show(to, requestOf(to), PageNeighbours.cameFrom(from, forward))
            }
        }
    }

    private fun show(
        page: ShownPage,
        request: Int,
        came: PageNeighbours = PageNeighbours.NONE,
    ) {
        shown = page
        shownRequest = request
        selection = null
        pageVersion++
        remember()
        render()
        lookAround(page, came)
    }

    /**
     * Con el desplazamiento continuo, busca las páginas de al lado de [page] —las mismas que darían pasar
     * página— y las enseña en cuanto están; [known] trae la que ya se sabe, la que se acaba de dejar.
     */
    private fun lookAround(
        page: ShownPage,
        known: PageNeighbours = PageNeighbours.NONE,
    ) {
        around = known
        if (comfort?.pageTurn != PageTurnMode.SCROLL) return
        launchNav {
            val p = pages
            if (p != null && shown === page) {
                val before = known.before ?: p.previous(page, quizzes)
                val after = known.after ?: p.next(page, quizzes, bookEndNow())
                if (shown === page) {
                    around = PageNeighbours(before, after)
                    render()
                }
            }
        }
    }

    private fun requestOf(page: ShownPage): Int = checkNotNull(pages).requestOf(page)

    // ---- entrenar, cuestionarios y salir ----

    /** G605 y G627: guarda y cierra la sesión, espera a que esté escrito y pide el RSVP en la primera palabra. */
    private fun trainFromHere() {
        if (!canTrain()) return
        val at = clock.now()
        launchNav {
            val b = checkNotNull(book)
            val from = step(ComfortEvent.TrainFromHere(at))?.trainFrom
            if (from != null) {
                runner?.drain()
                // ajuste 2: la sesión más reciente antes de ir al RSVP, para saber al volver si el RSVP leyó algo
                memory.train = use.overview(b.text.id).first()?.lastSession?.id ?: NO_SESSION
                val place = b.words.locate(from)
                _events.send(BookReaderEvent.Train(b.text.id, place.segmentId, place.word))
            }
        }
    }

    private fun canTrain(): Boolean = pages?.canTrain(shown) == true

    private fun openQuiz(chapterSegmentId: String?) {
        textId?.let { _events.trySend(BookReaderEvent.OpenQuiz(it, chapterSegmentId)) }
    }

    /** «Atrás» (capas-cd §5): la selección, el panel, las barras y, si no queda nada, salir. */
    private fun back() {
        when {
            selection != null -> setSelection(null)
            sheet != null -> closeSheet()
            bars -> setBars(false)
            else -> exit()
        }
    }

    /** Guarda y cierra la sesión, espera a que esté escrito y sale. Sin libro abierto, sale sin más. */
    private fun exit() {
        if (driver == null) {
            _events.trySend(BookReaderEvent.Exit)
            return
        }
        val at = clock.now()
        launchNav {
            step(ComfortEvent.Exited(at))
            runner?.drain()
            _events.send(BookReaderEvent.Exit)
        }
    }

    // ---- ciclo de vida ----

    /** El regreso del RSVP: antes del primer aterrizaje manda sobre lo demás; después, aterriza en él. */
    private fun onReturned(place: ReturnedPlace) {
        launchNav {
            val l = landings
            if (driver == null || l == null) {
                pendingReturn = place
            } else {
                l.returned(place)?.let { landAt(it, clock.now()) }
            }
        }
    }

    private fun onBackground() {
        clock.away(Absence.BACKGROUND)
        step(ComfortEvent.Backgrounded(clock.now()))
    }

    /** Vuelve a contar, pasa el barrido de los 30 min (G629) y, tras entrenar sin regreso, va al marcador. */
    private fun onForeground() {
        clock.back(Absence.BACKGROUND)
        hold()
        runner?.checkStillOpen()
        if (memory.train != null && driver != null) {
            launchNav { landings?.trained()?.let { landAt(it, clock.now()) } }
        }
    }

    private fun onFocus(focused: Boolean) {
        if (focused) clock.back(Absence.UNFOCUSED) else clock.away(Absence.UNFOCUSED)
    }

    private fun onReport(report: RunnerReport) {
        report.lapsed.forEach { step(ComfortEvent.Lapsed(it, clock.now())) }
        memory.session = report.openSessionId
        memory.sitting = report.sittingId
        remember()
        if (report.saved) refreshPace()
    }

    override fun onCleared() {
        // lo que quedaba sin guardar, por el ejecutor, que vive más que este ViewModel
        step(ComfortEvent.Exited(clock.now()))
        runner?.close()
        sources.value?.close()
    }

    // ---- medidas, «Aa» y la regla 6 ----

    private fun onScreen(new: LayoutSpec) {
        screen = new
        if (pages == null) tryLand() else relayout()
    }

    private fun onDevice(new: DeviceContext) {
        device = new
        tryLand()
    }

    private fun onComfort(new: ComfortPreferences) {
        comfort = new
        if (pages == null) tryLand() else relayout()
    }

    /** Las medidas de la pantalla con los ajustes vigentes; null sin alguna de las dos. */
    private fun wantedSpec(): LayoutSpec? = screen?.let { s -> comfort?.let { s.copy(comfort = it) } }

    /** El tema no mueve un renglón: se pinta en las mismas páginas. Lo demás pide otra fuente. */
    private fun relayout() {
        val wanted = wantedSpec()
        val current = spec
        when {
            wanted == null || current == null -> Unit
            wanted.paginatesLike(current) -> {
                spec = wanted
                checkPresentation()
                render()
                // pasar a desplazar, o volver, no corta otras páginas: solo pide o suelta las de al lado
                shown?.let { lookAround(it) }
            }
            else -> {
                // el panel «Aa» dice ya los ajustes nuevos; la página vieja sigue a la vista hasta tener la nueva
                render()
                launchNav { repaginate() }
            }
        }
    }

    /**
     * Otra fuente para las medidas y los ajustes de ahora; se sigue enseñando la página vieja hasta tener la nueva,
     * que es la de la primera palabra de la que se veía (`Repaginated`, capa C).
     */
    private suspend fun repaginate() {
        val wanted = wantedSpec()
        val current = spec
        // otra cosa cambió mientras esperaba: lo que haya que hacer ahora lo decide relayout
        if (wanted == null || current == null || wanted.paginatesLike(current)) return relayout()
        val b = checkNotNull(book)
        val old = checkNotNull(sources.value)
        val fresh = paginate(checkNotNull(input), wanted, viewModelScope)
        val freshPages = BookPages(fresh, b.words, b.chapters, b.body.length)
        val moved = (shown as? ShownPage.Text)?.let { freshPages.pageOfWord(it.span.first) }
        install(fresh, wanted, b, freshPages)
        old.close()
        if (moved != null) {
            step(ComfortEvent.Repaginated(moved.span, clock.now()))
            show(moved, requestOf(moved))
        } else {
            render()
        }
        checkPresentation()
    }

    private fun install(
        source: PageSource,
        wanted: LayoutSpec,
        b: ComfortBook,
        bookPages: BookPages = BookPages(source, b.words, b.chapters, b.body.length),
    ) {
        sources.value = source
        spec = wanted
        pages = bookPages
    }

    /**
     * La presentación de ahora: los ajustes vigentes y el margen resuelto por la geometría de la fuente (G588). Es
     * la que congela una sesión nueva.
     */
    private fun presentation(): ComfortPresentation? {
        val c = comfort
        val source = sources.value
        return if (c != null && source != null) ComfortPresentation(c, source.geometry.marginDp) else null
    }

    /** Regla 6 con la geometría (ajuste 1): con «Aa» abierto se espera a cerrarlo. */
    private fun checkPresentation() {
        val p = presentation()
        val d = device
        if (sheet != ReaderSheet.Aa && p != null && d != null) driver?.presentationChanged(p, d)
    }

    /** Un evento de la máquina, con la presentación y el dispositivo de ahora; null antes de aterrizar. */
    private fun step(event: ComfortEvent): ComfortStep? {
        val p = presentation()
        val d = device
        return if (p != null && d != null) driver?.step(event, p, d) else null
    }

    /** Una provisional cuya página de verdad ya está cortada se cambia por ella, una vez (ajuste 13). */
    private fun onPaginated(upTo: Map<Int, Int>) {
        val text = shown as? ShownPage.Text ?: return
        val cut = upTo[text.page.section.chapter] ?: return
        if (text.page.provisional && cut > text.page.startOffset) launchNav { replaceProvisional(text) }
    }

    private suspend fun replaceProvisional(old: ShownPage.Text) {
        val real = if (shown === old) checkNotNull(pages).textAt(shownRequest) else null
        if (real == null || real.page.provisional) return
        val first = old.span.first
        val holds = real.span.first == first || first in real.span.first until real.span.end
        val at = clock.now()
        // la de verdad lleva la primera palabra de la provisional; si no, la del ancla con que se aterrizó en ella
        val anchor = driver?.anchor ?: real.span.first
        step(if (holds) ComfortEvent.Repaginated(real.span, at) else ComfortEvent.Landed(anchor, real.span, at))
        show(real, shownRequest)
    }

    // ---- paneles, selección y marcas ----

    /**
     * Las barras y la selección no se ven a la vez: la barra de la selección se coloca sobre la página entera y la de
     * arriba la taparía, con los toques. Sacar las barras («Mostrar controles» de TalkBack) quita la selección.
     */
    private fun setBars(visible: Boolean) {
        bars = visible
        if (visible && selection != null) {
            selection = null
            pageVersion++
        }
        render()
    }

    private fun openSheet(new: ReaderSheet) {
        sheet = new
        clock.away(Absence.SHEET)
        if (new is ReaderSheet.Search) query.value = new.query
        render()
    }

    private fun closeSheet() {
        val was = sheet ?: return
        sheet = null
        clock.back(Absence.SHEET)
        if (was == ReaderSheet.Aa) checkPresentation()
        render()
    }

    private fun search(text: String) {
        query.value = text
        if (sheet is ReaderSheet.Search) sheet = ReaderSheet.Search(text)
        render()
    }

    private fun setSelection(new: TextSelection?) {
        selection = new
        pageVersion++
        render()
    }

    /**
     * Selecciona dentro de la página (G626); tocar un subrayado lo selecciona entero, con su id. Seleccionar esconde
     * las barras, que taparían la barra de la selección ([setBars]).
     */
    private fun select(
        start: Int,
        end: Int,
    ) {
        val page = (shown as? ShownPage.Text)?.page ?: return
        val existing = marks.highlights.firstOrNull { it.startOffset == start && it.endOffset == end }
        val from = start.coerceIn(page.startOffset, page.endOffset)
        val to = end.coerceIn(from, page.endOffset)
        if (existing != null || from < to) bars = false
        when {
            existing != null -> setSelection(TextSelection(start, end, existing.id))
            from < to -> setSelection(TextSelection(from, to, null))
        }
    }

    private fun toggleBookmark() {
        val writer = marksWriter
        val page = (shown as? ShownPage.Text)?.page?.takeIf { it.startOffset < it.endOffset }
        val existing = marks.bookmarks
        if (writer != null && page != null) launchSafely { writer.toggleBookmark(page, existing) }
    }

    private fun highlight(color: HighlightColor) {
        val writer = marksWriter ?: return
        val sel = selection ?: return
        val existing = sel.highlightId?.let { id -> marks.highlights.firstOrNull { it.id == id } }
        setSelection(null)
        launchSafely { writer.highlight(sel, existing, color) }
    }

    private fun deleteHighlight() {
        val writer = marksWriter ?: return
        val id = selection?.highlightId ?: return
        setSelection(null)
        launchSafely { writer.remove(id) }
    }

    /** Quita una marca de «Marcadores y subrayados» (G612); si era el subrayado seleccionado, se va con él. */
    private fun deleteMark(key: MarkKey) {
        if (key is MarkKey.Highlight && selection?.highlightId == key.id) setSelection(null)
        launchSafely { use.removeMark(key) }
    }

    /**
     * La nota del panel: la de su subrayado o la de lo seleccionado **cuando se abrió el panel**, que se subraya al
     * guardarla. Lo lleva el panel: si la página cambió mientras se escribía, la selección ya no está.
     */
    private fun saveNote(text: String?) {
        val writer = marksWriter ?: return
        val note = sheet as? ReaderSheet.Note ?: return
        val sel = note.selected ?: selection
        closeSheet()
        setSelection(null)
        launchSafely { writer.note(note.highlightId, sel, text) }
    }

    // ---- la pantalla encendida (G620) ----

    private fun hold() {
        touches.value++
        if (!screenHeld) {
            screenHeld = true
            render()
        }
    }

    private fun release() {
        if (screenHeld) {
            screenHeld = false
            render()
        }
    }

    /**
     * Si [this] es algo que hizo el lector —y no lo que le llega al ViewModel del sistema: la ventana, el dispositivo,
     * el primer o el segundo plano, el foco— y por tanto reinicia el plazo de la pantalla encendida (G620, G907).
     * El toque de la página ya lo reinicia por su cuenta, en su caso del `when`.
     */
    private fun BookReaderIntent.resetsScreenHold(): Boolean = when (this) {
        is BookReaderIntent.Layout,
        is BookReaderIntent.Device,
        is BookReaderIntent.Returned,
        is BookReaderIntent.Focus,
        BookReaderIntent.Background,
        BookReaderIntent.Foreground,
        BookReaderIntent.Touched,
        -> false

        else -> true
    }

    // ---- lo que se observa ----

    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    private fun observe(
        textId: String,
        b: ComfortBook,
    ) {
        collect(settings.preferences.map { it.coherent().comfort }.distinctUntilChanged(), ::onComfort)
        // el porcentaje de cada marca, antes de publicarla: fuera del hilo principal y con su propio mapa de palabras
        collect(use.marks(textId).onEach { m -> withContext(work) { markPercents?.include(m) } }) {
            marks = it
            pageVersion++
            render()
        }
        collect(use.overview(textId), ::onOverview)
        collect(use.offers(textId)) {
            bookQuizVisible = it?.visible == true
            render()
        }
        collect(use.chapterQuizzes(textId), ::onQuizzes)
        collect(sources.filterNotNull().flatMapLatest { it.chapterPageCounts }) {
            counts = it
            render()
        }
        collect(sources.filterNotNull().flatMapLatest { it.paginatedUpTo }, ::onPaginated)
        // los aciertos, con la consulta que los dio: hasta que llegan, la búsqueda no sabe nada de la nueva
        collect(query.debounce(SEARCH_DEBOUNCE_MILLIS).mapLatest { q -> q to find(q, b) }) { (q, found) ->
            hits = found
            searchedFor = q
            render()
        }
    }

    private suspend fun find(
        q: String,
        b: ComfortBook,
    ): List<SearchHit> = search?.let { s -> withContext(work) { s.find(q, b.chapters) } }.orEmpty()

    private fun onOverview(view: TextOverview?) {
        overview = view
        if (shown is ShownPage.BookEnd && pages != null) shown = bookEndNow()
        render()
    }

    /** Si «Fin del capítulo» a la vista deja de tener preguntas listas, se pasa a lo que va detrás (G632). */
    private fun onQuizzes(map: Map<String, Int>) {
        quizzes = map
        val end = shown as? ShownPage.ChapterEnd
        if (end != null && end.chapterSegmentId !in map) {
            launchNav {
                val next = if (shown === end) checkNotNull(pages).next(end, quizzes, bookEndNow()) else null
                if (next != null) {
                    step(ComfortEvent.Repaginated(next.span, clock.now()))
                    show(next, requestOf(next))
                }
            }
        }
        render()
    }

    private fun refreshPace() {
        val id = textId ?: return
        launchSafely {
            pace = withContext(work) { use.history.recent(id, PACE_FRAGMENTS) }
            render()
        }
    }

    // ---- lo que se enseña y lo que se guarda ----

    private fun bookEndNow(): ShownPage.BookEnd = checkNotNull(pages).bookEnd(overview)

    /** Lo que sobrevive a la muerte del proceso (G634): la página, su ancla, la sesión y la tanda. */
    private fun remember() {
        val page = shown ?: return
        memory.visible = shownRequest
        memory.atEnd = page is ShownPage.BookEnd
        memory.anchor = driver?.anchor?.let { checkNotNull(book).words.landingOffsetOf(it) }
    }

    private fun render() {
        val b = book
        val page = shown
        if (b == null || page == null) return
        val p = pages
        val c = comfort
        val s = spec
        if (p == null || c == null || s == null) return
        val chapter = p.chapterOf(page)
        val anchor = driver?.anchor ?: page.span.first
        val word = if (anchor in page.span.first until page.span.end) anchor else page.span.first
        _uiState.value = BookReaderUiState.Reading(
            title = b.text.title,
            chapterLabel = chapter?.label.orEmpty(),
            page = page,
            pageInChapter = p.pageInChapter(page),
            pagesInChapter = p.pagesInChapter(page, counts),
            minutesLeft = minutesLeftOf(pace, page, chapter?.endWord, word),
            bookPercent = b.words.percentAt(word),
            sliderWord = word,
            totalWords = b.words.totalWords,
            chapterTicks = chapterTicks,
            comfort = c,
            tablet = s.tablet,
            bars = bars,
            sheet = sheet,
            selection = selection,
            bookmarked = marks.bookmarkedOn(page),
            canTrain = canTrain(),
            screenHeld = screenHeld,
            marks = marks,
            searchHits = hits,
            searchedFor = searchedFor,
            chapters = b.chapters,
            chapterIndex = p.chapterIndexOf(page),
            chapterQuiz = chapter?.segmentId?.let { quizzes[it] },
            chapterQuizzes = quizzes,
            readChapters = readChaptersOf(b, overview),
            bookQuizVisible = bookQuizVisible,
            pageVersion = pageVersion,
            percentAt = percentOf,
            author = b.text.author,
            cover = cover,
            before = around.before,
            after = around.after,
        )
    }

    // ---- corrutinas ----

    private fun <T> collect(
        flow: Flow<T>,
        action: (T) -> Unit,
    ) {
        viewModelScope.launch(handler) { flow.collect { action(it) } }
    }

    private fun launchSafely(block: suspend CoroutineScope.() -> Unit) {
        viewModelScope.launch(handler, block = block)
    }

    private fun launchNav(block: suspend () -> Unit) {
        viewModelScope.launch(handler) { nav.withLock { block() } }
    }
}

// Las constantes del ViewModel, fuera de la clase para que no pase del tope de detekt (600 líneas).

private const val TAG = "BookReader"

/** Lo que dura la pantalla encendida sin tocar nada (G620) 🟦: 10 minutos. */
private const val SCREEN_HOLD_MILLIS = 600_000L

/** La búsqueda espera a que se deje de escribir 🟦 (capas-cd §5). */
private const val SEARCH_DEBOUNCE_MILLIS = 250L

/** Los fragmentos cómodos más recientes que dan el ritmo de G608 🟦. */
private const val PACE_FRAGMENTS = 20

/** La marca de «Entrenar desde aquí» cuando el texto aún no tenía ninguna sesión (ajuste 2). */
private const val NO_SESSION = ""

@OptIn(FlowPreview::class)
private fun Flow<Long>.screenTimeout(): Flow<Long> = debounce(SCREEN_HOLD_MILLIS)

/** Quita la marca [key]: el marcador o el subrayado, con su nota. No toca ninguna sesión: no es una medida. */
private suspend fun BookReaderUseCases.removeMark(key: MarkKey) = when (key) {
    is MarkKey.Bookmark -> markActions.removeBookmark(key.id)
    is MarkKey.Highlight -> markActions.removeHighlight(key.id)
}

/**
 * Lo que el lector cómodo guarda en el `SavedStateHandle` de su entrada por si muere el proceso (capas-cd §3,
 * G634): la página a la vista ([visible], el offset con que se pide; [atEnd] si era «Fin»), su ancla ([anchor],
 * el offset de aterrizaje de la palabra), la sesión abierta ([session], para cerrarla) y la tanda ([sitting], para
 * continuarla), si ya se aterrizó ([landed]) y la marca de «Entrenar desde aquí» ([train], ajuste 2): la última
 * sesión del texto antes de ir al RSVP.
 */
internal class ReaderMemory(private val handle: SavedStateHandle) {
    var visible: Int?
        get() = handle[VISIBLE]
        set(value) {
            handle[VISIBLE] = value
        }

    var atEnd: Boolean
        get() = handle[AT_END] ?: false
        set(value) {
            handle[AT_END] = value
        }

    var anchor: Int?
        get() = handle[ANCHOR]
        set(value) {
            handle[ANCHOR] = value
        }

    var session: String?
        get() = handle[SESSION]
        set(value) {
            handle[SESSION] = value
        }

    var sitting: String?
        get() = handle[SITTING]
        set(value) {
            handle[SITTING] = value
        }

    var landed: Boolean
        get() = handle[LANDED] ?: false
        set(value) {
            handle[LANDED] = value
        }

    var train: String?
        get() = handle[TRAIN]
        set(value) {
            handle[TRAIN] = value
        }

    companion object {
        const val VISIBLE = "bookreader.visible"
        const val AT_END = "bookreader.atEnd"
        const val ANCHOR = "bookreader.anchor"
        const val SESSION = "bookreader.session"
        const val SITTING = "bookreader.sitting"
        const val LANDED = "bookreader.landed"
        const val TRAIN = "bookreader.train"
    }
}
