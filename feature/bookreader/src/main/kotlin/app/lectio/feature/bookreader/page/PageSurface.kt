package app.lectio.feature.bookreader.page

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.LocalReaderColors
import app.lectio.core.model.HighlightRecord
import app.lectio.core.model.PageTurnMode
import app.lectio.core.model.ReaderTheme
import app.lectio.core.ui.reading.ReaderDensity
import app.lectio.domain.PageSpan
import app.lectio.feature.bookreader.BookReaderIntent
import app.lectio.feature.bookreader.BookReaderUiState
import app.lectio.feature.bookreader.R
import app.lectio.feature.bookreader.ReaderSheet
import app.lectio.feature.bookreader.ShownPage
import app.lectio.feature.bookreader.TextSelection
import app.lectio.feature.bookreader.end.BookEndPage
import app.lectio.feature.bookreader.end.ChapterEndPage
import app.lectio.feature.bookreader.tools.SelectionToolbar
import app.lectio.feature.bookreader.tools.WebMeaning

// La página a la vista del lector cómodo (fase 11, capa D; capas-cd §5 «PageSurface»): el fondo del tema, la página
// —el lienzo de una página del cuerpo o una de las dos de fin—, los toques, el deslizar, la selección con sus asas y
// su barra, el paso de página animado y lo que TalkBack dice de ella. Lo que se escribe lo decide el ViewModel: aquí
// solo se traduce cada gesto en un `BookReaderIntent`.

/**
 * La superficie de la página, a pantalla completa debajo de las barras. Sin estado propio salvo el del paso de página
 * animado; [act] es por donde sale cada intent —la pantalla apunta en [turns] los pasos de página que pide, que son
 * los únicos que se animan—, [onCopy] copia un texto al portapapeles y [onSearch] abre la búsqueda con un texto.
 *
 * - **Toques** (§5): el 30 % izquierdo va a la página anterior, el 30 % derecho a la siguiente y el centro saca las
 *   barras. Con las barras a la vista cualquier toque las esconde, y con una selección la quita: un toque lateral no
 *   pasa página entonces (§4 «Selección y toque»). Un toque **en el centro** sobre un subrayado lo selecciona, con su
 *   id; en las franjas laterales manda pasar página, para que una página llena de subrayados se siga pasando.
 * - **Deslizar** más de 48 dp pasa página; con una selección, no. Con el desplazamiento continuo («Aa»), deslizar
 *   en vertical mueve la página con el dedo, con la de antes encima y la de después debajo ([PageScroll]); los
 *   toques y la selección leen la página donde está, desplazada.
 * - **Pulsación larga** sobre una palabra la selecciona y, sin levantar el dedo, arrastrar la amplía; las dos asas
 *   en gota mueven cada extremo. Nada sale de la página a la vista (G626).
 * - **El paso de página** dura 180 ms, la página que llega empujando a la que se va, o de golpe sin la animación
 *   («Aa»). La posición se lee al dibujar (`graphicsLayer`): la animación no recompone nada.
 * - **TalkBack**: una página del cuerpo es un nodo con su texto —títulos incluidos— que se anuncia al cambiar
 *   (`liveRegion` educado), y la superficie lleva las tres acciones propias: página siguiente, anterior y mostrar los
 *   controles. En «Fin del capítulo» y «Fin» las lleva además su rótulo, que es lo que TalkBack enfoca ([PageLayer]).
 *
 * El lienzo va dentro de `ReaderDensity`: la letra de la página no sigue la escala del sistema (docs/07 §10); la barra
 * de la selección y las páginas de fin, que son controles, sí.
 */
@Composable
internal fun PageSurface(
    state: BookReaderUiState.Reading,
    turns: PageTurns,
    act: (BookReaderIntent) -> Unit,
    onCopy: (String) -> Unit,
    onSearch: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalReaderColors.current
    val laidOut = (state.page as? ShownPage.Text)?.page
    val selection = state.selection
    val handles = remember(laidOut, selection) {
        if (laidOut != null && selection != null) SelectionHandles.of(laidOut, selection) else null
    }
    val spoken = remember(laidOut) { laidOut?.let(PageText::spokenOf) }
    val latest = rememberUpdatedState(SurfaceInput(state, handles))
    val send by rememberUpdatedState(act)
    val labels = PageActionLabels(
        next = stringResource(R.string.bookreader_a11y_next_page),
        previous = stringResource(R.string.bookreader_a11y_previous_page),
        controls = stringResource(R.string.bookreader_a11y_show_controls),
    )
    // las tres de TalkBack: leen el estado al usarlas, así que valen mientras no cambie el idioma
    val actions = remember(labels) { labels.actions({ send(it) }) { latest.value.state.bars } }
    val scrolling = state.comfort.pageTurn == PageTurnMode.SCROLL
    val scroll = if (scrolling) rememberPageScroll(state.page, turns) else null
    val slide = if (scrolling) null else rememberPageSlide(state.page, state.comfort.pageAnimation, turns)
    val swipes = selection == null
    // cuánto ha subido la página a la vista: lo que hay que sumar a un toque para tenerlo en sus coordenadas. Los
    // gestos lo leen al tocar, del último desplazamiento: escuchan desde antes de que se eligiera desplazar
    val scrolled by rememberUpdatedState(scroll)
    val shift = { Offset(0f, scrolled?.offset ?: 0f) }
    // los gestos, de fuera adentro: deslizar, tocar y seleccionar. La selección ve cada gesto la primera (y antes que
    // ella, los controles de dentro: la barra de la selección, los botones de las páginas de fin); si lo hace suyo, lo
    // consume y los otros dos lo sueltan
    Box(
        modifier
            .fillMaxSize()
            .background(colors.background)
            .testTag(PAGE_TAG)
            .semantics {
                customActions = actions
                if (spoken != null) {
                    text = AnnotatedString(spoken)
                    liveRegion = LiveRegionMode.Polite
                }
            }
            .pointerInput(swipes, scrolling) { if (swipes && !scrolling) pageSwipes { send(it) } }
            .then(if (scroll != null) Modifier.pageScrolling(scroll, state, swipes) { send(it) } else Modifier)
            .pointerInput(Unit) {
                detectTapGestures {
                    send(PageTouch.tapIntent(latest.value.state, it + shift(), size.width.toFloat()))
                }
            }
            .pointerInput(Unit) { selectionGestures({ latest.value }, shift) { send(it) } },
    ) {
        if (scroll != null) {
            ScrolledPages(state, scroll, act = { send(it) }, endActions = actions)
        } else if (slide != null) {
            SlidingPages(state, slide, act = { send(it) }, endActions = actions)
        }
        SelectionOverlay(state, handles, { shift().y }, { send(it) }, onCopy, onSearch)
    }
}

/** Las asas y la barra de la selección, que van con la página, desplazada o no ([offset], lo que ha subido). */
@Composable
private fun SelectionOverlay(
    state: BookReaderUiState.Reading,
    handles: SelectionHandles?,
    offset: () -> Float,
    act: (BookReaderIntent) -> Unit,
    onCopy: (String) -> Unit,
    onSearch: (String) -> Unit,
) {
    val laidOut = (state.page as? ShownPage.Text)?.page
    val selection = state.selection
    Box(Modifier.fillMaxSize().graphicsLayer { translationY = -offset() }) {
        if (handles != null) HandlesLayer(handles)
        if (laidOut != null && selection != null && state.sheet == null) {
            SelectionLayer(laidOut, selection, state, act, onCopy, onSearch)
        }
    }
}

/** Pasando página: la que se ve y, durante el paso animado, la que se va ([rememberPageSlide]). */
@Composable
private fun SlidingPages(
    state: BookReaderUiState.Reading,
    slide: PageSlide,
    act: (BookReaderIntent) -> Unit,
    endActions: List<CustomAccessibilityAction>,
) {
    val leaving = slide.leaving
    if (leaving != null && !slide.done) {
        PageLayer(
            page = leaving,
            state = state,
            act = act,
            modifier = Modifier
                .graphicsLayer { translationX = slide.direction * (slide.offset.value - 1f) * size.width }
                .clearAndSetSemantics {},
        )
    }
    PageLayer(
        page = state.page,
        state = state,
        act = act,
        modifier = Modifier.graphicsLayer { translationX = slide.direction * slide.offset.value * size.width },
        selection = state.selection,
        endActions = endActions,
    )
}

/**
 * Con el desplazamiento continuo: la página a la vista, subida [PageScroll.offset] píxeles, con la de antes justo
 * encima y la de después justo debajo. Las de al lado solo se ven: TalkBack lee la de la vista.
 */
@Composable
private fun ScrolledPages(
    state: BookReaderUiState.Reading,
    scroll: PageScroll,
    act: (BookReaderIntent) -> Unit,
    endActions: List<CustomAccessibilityAction>,
) {
    state.before?.let { before ->
        PageLayer(
            page = before,
            state = state,
            act = act,
            modifier = Modifier
                .graphicsLayer { translationY = -size.height - scroll.offset }
                .clearAndSetSemantics {},
        )
    }
    PageLayer(
        page = state.page,
        state = state,
        act = act,
        modifier = Modifier
            .onSizeChanged { scroll.height = it.height.toFloat() }
            .graphicsLayer { translationY = -scroll.offset },
        selection = state.selection,
        endActions = endActions,
    )
    state.after?.let { after ->
        PageLayer(
            page = after,
            state = state,
            act = act,
            modifier = Modifier
                .graphicsLayer { translationY = size.height - scroll.offset }
                .clearAndSetSemantics {},
        )
    }
}

/** La etiqueta que se busca en los tests para tocar la página. */
internal const val PAGE_TAG = "bookreader.page"

/** Lo que cada gesto lee de la última composición, y no de cuando empezó a escuchar. */
private class SurfaceInput(
    val state: BookReaderUiState.Reading,
    val handles: SelectionHandles?,
)

/** Los nombres de las tres acciones de TalkBack de la página (§5). */
private data class PageActionLabels(
    val next: String,
    val previous: String,
    val controls: String,
) {
    /** Las tres acciones; «Mostrar controles» no hace nada si ya están a la vista ([barsShown]). */
    fun actions(
        send: (BookReaderIntent) -> Unit,
        barsShown: () -> Boolean,
    ): List<CustomAccessibilityAction> = listOf(
        CustomAccessibilityAction(next) {
            send(BookReaderIntent.Next)
            true
        },
        CustomAccessibilityAction(previous) {
            send(BookReaderIntent.Previous)
            true
        },
        CustomAccessibilityAction(controls) {
            if (!barsShown()) send(BookReaderIntent.ToggleBars)
            true
        },
    )
}

/**
 * Una página, la que se ve o la que se va: el lienzo de una del cuerpo, con sus subrayados y [selection], o una de
 * las dos de fin. Lo de las de fin sale de su propia página y no de la que se ve: mientras se va, «Fin del capítulo»
 * sigue diciendo su capítulo.
 *
 * Una página de fin lleva también las tres acciones de TalkBack ([endActions]) en su rótulo, «Fin del capítulo» o
 * «Fin». La superficie las lleva, pero en esas páginas no tiene texto propio y sí controles dentro, y TalkBack no pone
 * el foco en un nodo así: solo ofrece las acciones del nodo enfocado, y no habría manera de volver a la página
 * anterior ni de sacar las barras. El rótulo es un nodo que habla y no tiene hijos, así que TalkBack sí lo enfoca.
 */
@Composable
private fun PageLayer(
    page: ShownPage,
    state: BookReaderUiState.Reading,
    act: (BookReaderIntent) -> Unit,
    modifier: Modifier,
    selection: TextSelection? = null,
    endActions: List<CustomAccessibilityAction> = emptyList(),
) {
    Box(modifier.fillMaxSize()) {
        when (page) {
            is ShownPage.Text -> TextPage(page.page, state.marks.highlights, state.comfort.theme, selection)
            is ShownPage.ChapterEnd -> ChapterEndPage(
                label = state.chapters.firstOrNull { it.index == page.chapter }?.label.orEmpty(),
                questions = state.chapterQuizzes[page.chapterSegmentId] ?: 0,
                onQuiz = { act(BookReaderIntent.OpenChapterQuiz(page.chapterSegmentId)) },
                onContinue = { act(BookReaderIntent.Next) },
                headingActions = endActions,
            )
            is ShownPage.BookEnd -> BookEndPage(
                title = state.title,
                finished = page.finished,
                chunksLeft = page.chunksLeft,
                bookQuiz = state.bookQuizVisible,
                onFirstUnread = { act(BookReaderIntent.FirstUnread) },
                onBookQuiz = { act(BookReaderIntent.OpenBookQuiz) },
                onClose = { act(BookReaderIntent.Leave) },
                headingActions = endActions,
            )
        }
    }
}

/**
 * El lienzo de una página del cuerpo (capa C): la maqueta con que se paginó, con los subrayados debajo en su orden
 * de prioridad y la selección. Los caminos se calculan una vez por página, marcas, tema y selección; el dibujo no
 * asigna nada.
 */
@Composable
private fun TextPage(
    page: LaidOutPage,
    highlights: List<HighlightRecord>,
    theme: ReaderTheme,
    selection: TextSelection?,
) {
    val text = LocalReaderColors.current.onBackground
    val paints = remember(page, highlights, theme) { paintsOf(page, highlights, theme) }
    val selected = remember(page, selection) { selection?.let { HighlightPaths.pathOf(page, it.start until it.end) } }
    ReaderDensity {
        Canvas(Modifier.fillMaxSize()) { drawComfortPage(page, text, decorationColor(text), paints, selected) }
    }
}

/**
 * Los subrayados de [page] listos para dibujar, en el orden de [PageTouch.HIGHLIGHT_PRIORITY]: el primero gana en el
 * solape, y es también el que se selecciona al tocar ahí. Solo los que tocan la página. Los que tienen nota llevan
 * dónde va su señal (G904).
 */
internal fun paintsOf(
    page: LaidOutPage,
    highlights: List<HighlightRecord>,
    theme: ReaderTheme,
): List<PagePaint> = highlights
    .filter { it.startOffset < page.endOffset && it.endOffset > page.startOffset }
    .sortedWith(PageTouch.HIGHLIGHT_PRIORITY)
    .mapNotNull { highlight ->
        val range = highlight.startOffset until highlight.endOffset
        HighlightPaths.pathOf(page, range)?.let { path ->
            val mark = if (highlight.note.isNullOrBlank()) null else HighlightPaths.noteMarkOf(page, range)
            PagePaint(path, highlightColor(highlight.color, theme), mark)
        }
    }

/** Las dos asas de la selección, en gota, en el acento del tema. Solo se dibujan: las coge la superficie. */
@Composable
private fun HandlesLayer(handles: SelectionHandles) {
    val color = LocalReaderColors.current.anchor
    Canvas(Modifier.fillMaxSize()) {
        val radius = HANDLE_RADIUS.toPx()
        drawHandle(handles.start, radius, color, towardsStart = true)
        drawHandle(handles.end, radius, color, towardsStart = false)
    }
}

/**
 * Un asa: un círculo de radio [radius] colgado de [tip] hacia fuera de la selección —a la izquierda la del
 * principio, a la derecha la del final— con la esquina en punta tocando el texto.
 */
private fun DrawScope.drawHandle(
    tip: Offset,
    radius: Float,
    color: Color,
    towardsStart: Boolean,
) {
    val centerX = if (towardsStart) tip.x - radius else tip.x + radius
    drawCircle(color, radius, Offset(centerX, tip.y + radius))
    drawRect(color, topLeft = Offset(minOf(centerX, tip.x), tip.y), size = Size(radius, radius))
}

/**
 * La barra de la selección (`SelectionToolbar`, D2-b) sobre lo seleccionado, en las coordenadas del lienzo: los
 * colores, borrar si es un subrayado, la nota, el diccionario, copiar, buscar y el significado en Google. Sin
 * rectángulo que la ancle —lo
 * seleccionado no se ve en esta página—, no sale.
 */
@Composable
private fun SelectionLayer(
    page: LaidOutPage,
    selection: TextSelection,
    state: BookReaderUiState.Reading,
    act: (BookReaderIntent) -> Unit,
    onCopy: (String) -> Unit,
    onSearch: (String) -> Unit,
) {
    val anchor = remember(page, selection) { PageHitTester.boundsOf(page, selection.start, selection.end) }
    val words = remember(page, selection) { PageText.between(page, selection.start, selection.end) }
    val existing = selection.highlightId?.let { id -> state.marks.highlights.firstOrNull { it.id == id } }
    val context = LocalContext.current
    if (anchor != null) {
        SelectionToolbar(
            anchor = anchor,
            existing = existing,
            theme = state.comfort.theme,
            onColor = { act(BookReaderIntent.Highlight(it)) },
            onDelete = { act(BookReaderIntent.DeleteHighlight) },
            onNote = {
                // el panel se lleva lo seleccionado y su cita: si la página cambia mientras se escribe, no se pierden
                val note = ReaderSheet.Note(selection.highlightId, existing?.note.orEmpty(), selection, words)
                act(BookReaderIntent.OpenSheet(note))
            },
            onDictionary = { act(BookReaderIntent.OpenSheet(ReaderSheet.Dictionary(words))) },
            onCopy = {
                onCopy(words)
                act(BookReaderIntent.ClearSelection)
            },
            onSearch = { onSearch(PageText.oneLine(words)) },
            onWebMeaning = {
                // ir al navegador pone el lector en segundo plano, y eso ya guarda lo leído (`Background`)
                WebMeaning.open(context, words)
                act(BookReaderIntent.ClearSelection)
            },
        )
    }
}

// ---- el paso de página ----

/**
 * De dónde salió el último paso de página que se pidió y hacia dónde: lo que dice si la página que llega se anima
 * —un paso— o cambia de golpe —un salto, el regreso del RSVP, «Ir al primero sin leer», una página que cambia sola—.
 * La pantalla lo apunta al mandar cada intent ([note]) y la superficie lo recoge cuando cambia la página ([take]).
 * No es estado de Compose: no repinta nada.
 */
internal class PageTurns {
    private var from: PageSpan? = null
    private var forward = true

    /** Apunta [intent], mandado con la página [current] a la vista: un paso, o cualquier otra cosa, que lo olvida. */
    fun note(
        intent: BookReaderIntent,
        current: PageSpan,
    ) {
        when (intent) {
            BookReaderIntent.Next, BookReaderIntent.Previous -> {
                from = current
                forward = intent == BookReaderIntent.Next
            }
            // un toque no es un paso, pero tampoco lo deshace: llega antes del paso que pide
            BookReaderIntent.Touched -> Unit
            else -> from = null
        }
    }

    /**
     * Si la página que llega, tras [before], es la del último paso que se pidió desde [before]: true hacia delante,
     * false hacia atrás, null si no es un paso. Lo olvida en cualquier caso.
     */
    fun take(before: PageSpan?): Boolean? {
        val turned = if (from != null && from == before) forward else null
        from = null
        return turned
    }
}

/**
 * El paso de página a la vista: la página que se va ([leaving], null si la nueva llega de golpe) y cuánto le falta
 * a la nueva para llegar a su sitio ([offset], de 1 a 0, en anchos de página) desde el lado de [direction] (1, la
 * siguiente, que entra por la derecha; −1, la anterior). [offset] se lee al dibujar.
 */
@Stable
private class PageSlide(
    val leaving: ShownPage?,
    val direction: Float,
) {
    val offset = Animatable(if (leaving != null) 1f else 0f)
    var done by mutableStateOf(leaving == null)
}

/** La última página que se enseñó: con la que se compara la que llega. */
internal class LastShown {
    var page: ShownPage? = null
}

/**
 * El paso a [page]: animado si es un paso de página ([PageTurns.take]) y la animación está encendida ([animated],
 * G588); si no, de golpe. Se decide al componer la página nueva, así que su primer fotograma ya sale en su sitio de
 * partida. La animación es de Compose y no temporiza ninguna presentación: la regla 4 no la toca (G613).
 */
@Composable
private fun rememberPageSlide(
    page: ShownPage,
    animated: Boolean,
    turns: PageTurns,
): PageSlide {
    val last = remember { LastShown() }
    val slide = remember(page) {
        val before = last.page
        last.page = page
        val forward = turns.take(before?.span)
        if (before != null && forward != null && animated) {
            PageSlide(before, if (forward) 1f else -1f)
        } else {
            PageSlide(null, 1f)
        }
    }
    LaunchedEffect(slide) {
        if (!slide.done) {
            slide.offset.animateTo(0f, tween(TURN_MILLIS, easing = FastOutSlowInEasing))
            slide.done = true
        }
    }
    return slide
}

// ---- los gestos ----

/** Deslizar más de [SWIPE_THRESHOLD] a la izquierda pasa a la siguiente; a la derecha, a la anterior. */
private suspend fun PointerInputScope.pageSwipes(act: (BookReaderIntent) -> Unit) {
    val threshold = SWIPE_THRESHOLD.toPx()
    var dragged = 0f
    detectHorizontalDragGestures(
        onDragStart = { dragged = 0f },
        onDragEnd = { PageTouch.swipeIntent(dragged, threshold)?.let(act) },
    ) { _, amount -> dragged += amount }
}

/**
 * La selección con el dedo: un toque que cae en un asa la coge y la arrastra; si no, una pulsación larga selecciona
 * la palabra y, sin levantar el dedo, arrastrar la amplía. Lo que hace suyo lo consume hasta levantar el dedo, así
 * que ni el toque ni el deslizar lo ven. Solo en una página del cuerpo y con lo que ya ha cogido otro control (la
 * barra de la selección) sin tocar.
 */
private suspend fun PointerInputScope.selectionGestures(
    input: () -> SurfaceInput,
    shift: () -> Offset,
    act: (BookReaderIntent) -> Unit,
) {
    val radius = HANDLE_RADIUS.toPx()
    val reach = HANDLE_REACH.toPx()
    awaitEachGesture {
        val down = awaitFirstDown()
        val now = input()
        val page = (now.state.page as? ShownPage.Text)?.page ?: return@awaitEachGesture
        val origin = now.state.selection
        val grab = now.handles?.grab(down.position + shift(), radius, reach)
        if (grab != null && origin != null) {
            down.consume()
            follow(down.id, first = null, act = act) { at ->
                val target = at + shift() + grab.offset
                PageHitTester.offsetAt(page, target.x, target.y)?.let { grab.moved(origin, it) }
            }
        } else {
            awaitLongPressOrCancellation(down.id)?.let { press -> selectWordAt(press, page, shift, act) }
        }
    }
}

/**
 * Tras una pulsación larga ([press]): selecciona la palabra que hay debajo, si la hay, y la amplía mientras el dedo
 * se arrastra, hasta levantarlo. Sin palabra (un margen, un título) no selecciona nada, pero el gesto sigue siendo
 * suyo: levantar el dedo no es un toque.
 */
private suspend fun AwaitPointerEventScope.selectWordAt(
    press: PointerInputChange,
    page: LaidOutPage,
    shift: () -> Offset,
    act: (BookReaderIntent) -> Unit,
) {
    val at = press.position + shift()
    val word = PageHitTester.wordAt(page, at.x, at.y)
    val first = word?.let { BookReaderIntent.Select(it.first, it.last + 1) }
    follow(press.id, first, act) { at ->
        val on = at + shift()
        word?.let { w -> PageHitTester.offsetAt(page, on.x, on.y)?.let { PageTouch.extended(w, it) } }
    }
}

/**
 * Sigue al dedo [pointer] hasta que se levanta: manda [first] y, en cada movimiento, la selección de [intentAt] si
 * cambia; lo consume todo, también el levantar, para que nadie más lo tome por un toque.
 */
private suspend fun AwaitPointerEventScope.follow(
    pointer: PointerId,
    first: BookReaderIntent.Select?,
    act: (BookReaderIntent) -> Unit,
    intentAt: (Offset) -> BookReaderIntent.Select?,
) {
    var last = first
    first?.let(act)
    drag(pointer) { change ->
        val next = intentAt(change.position)
        if (next != null && next != last) {
            last = next
            act(next)
        }
        change.consume()
    }
    currentEvent.changes.forEach { if (it.changedToUpIgnoreConsumed()) it.consume() }
}

/**
 * Qué hace cada toque y cada deslizar, sin Compose: puro, para probarlo con cualquier punto (capas-cd §5 y §4
 * «Selección y toque»).
 */
internal object PageTouch {
    /**
     * El orden de prioridad de los subrayados: **el más nuevo encima** 🟦 —el último que se hizo es el que se ve en
     * el solape y el que se coge al tocar ahí—; a igual fecha, por id, para que el orden no dependa de la lista.
     * Cambiar el color o la nota no lo sube: la fecha es la de cuando se subrayó.
     */
    val HIGHLIGHT_PRIORITY: Comparator<HighlightRecord> =
        compareByDescending<HighlightRecord> { it.createdAt }.thenBy { it.id }

    /** La franja de un toque en [x] sobre una página de ancho [width]: 30 % · 40 % · 30 % (§5). */
    fun zoneOf(
        x: Float,
        width: Float,
    ): TapZone = when {
        width <= 0f -> TapZone.MIDDLE
        x < width * SIDE_ZONE -> TapZone.PREVIOUS
        x > width * (1f - SIDE_ZONE) -> TapZone.NEXT
        else -> TapZone.MIDDLE
    }

    /**
     * Lo que pide un toque en [position] sobre la página de [state], de ancho [width]: quitar la selección si la hay;
     * si no, esconder las barras si se ven; si no, según la franja —la anterior, la siguiente, o en el centro el
     * subrayado tocado o las barras—.
     */
    fun tapIntent(
        state: BookReaderUiState.Reading,
        position: Offset,
        width: Float,
    ): BookReaderIntent = when {
        state.selection != null -> BookReaderIntent.ClearSelection
        state.bars -> BookReaderIntent.ToggleBars
        else -> when (zoneOf(position.x, width)) {
            TapZone.PREVIOUS -> BookReaderIntent.Previous
            TapZone.NEXT -> BookReaderIntent.Next
            TapZone.MIDDLE -> (state.page as? ShownPage.Text)
                ?.let { highlightAt(it.page, state.marks.highlights, position) }
                ?.let { BookReaderIntent.Select(it.startOffset, it.endOffset) }
                ?: BookReaderIntent.ToggleBars
        }
    }

    /** El paso que pide un deslizar de [dragged] píxeles (negativo, a la izquierda), si pasa de [threshold]. */
    fun swipeIntent(
        dragged: Float,
        threshold: Float,
    ): BookReaderIntent? = when {
        dragged < -threshold -> BookReaderIntent.Next
        dragged > threshold -> BookReaderIntent.Previous
        else -> null
    }

    /** La selección de la palabra [word] ampliada hasta el carácter [char], hacia delante o hacia atrás. */
    fun extended(
        word: IntRange,
        char: Int,
    ): BookReaderIntent.Select = if (char < word.first) {
        BookReaderIntent.Select(char, word.last + 1)
    } else {
        BookReaderIntent.Select(word.first, maxOf(word.last + 1, char + 1))
    }

    /**
     * El subrayado que hay bajo [position] en [page], el de más prioridad si se solapan: el de la palabra tocada, que
     * tiene que caer **sobre** el texto. Null fuera del texto o sin subrayado.
     */
    fun highlightAt(
        page: LaidOutPage,
        highlights: List<HighlightRecord>,
        position: Offset,
    ): HighlightRecord? {
        val word = PageHitTester.wordAt(page, position.x, position.y) ?: return null
        return highlights.sortedWith(HIGHLIGHT_PRIORITY).firstOrNull { word.first in it.startOffset until it.endOffset }
    }
}

/** Las tres franjas de un toque: la página anterior, las barras (o un subrayado) y la siguiente. */
internal enum class TapZone {
    PREVIOUS,
    MIDDLE,
    NEXT,
}

/**
 * Las dos asas de una selección, en las coordenadas del lienzo: dónde se dibujan ([start] y [end], la punta, abajo de
 * la primera letra y de la última) y a qué punto del texto apuntan ([startText] y [endText], dentro de esa letra y a
 * media altura de su renglón), que es lo que siguen al arrastrarlas.
 */
internal class SelectionHandles(
    val start: Offset,
    val end: Offset,
    val startText: Offset,
    val endText: Offset,
) {
    /**
     * El asa que coge un dedo en [at], si cae a menos de [reach] del centro de su gota de radio [radius]; si las dos,
     * la más cercana. Lo que se guarda es el vector del dedo al punto del texto del asa: así el asa no salta al dedo.
     */
    fun grab(
        at: Offset,
        radius: Float,
        reach: Float,
    ): HandleGrab? {
        val toStart = (at - Offset(start.x - radius, start.y + radius)).getDistance()
        val toEnd = (at - Offset(end.x + radius, end.y + radius)).getDistance()
        return when {
            toStart <= reach && toStart <= toEnd -> HandleGrab(SelectionEnd.START, startText - at)
            toEnd <= reach -> HandleGrab(SelectionEnd.END, endText - at)
            else -> null
        }
    }

    companion object {
        /**
         * Las asas de [selection] en [page]: la primera y la última letra **que se ven** de lo seleccionado en esta
         * página —un subrayado tocado puede venir de la anterior— mirando como mucho [HANDLE_SCAN] desde cada
         * extremo, porque un blanco al final de un renglón no mide nada. Null si no se ve ninguna.
         */
        fun of(
            page: LaidOutPage,
            selection: TextSelection,
        ): SelectionHandles? {
            val chars = maxOf(selection.start, page.startOffset) until minOf(selection.end, page.endOffset)
            val first = chars.asSequence().take(HANDLE_SCAN).firstNotNullOfOrNull { charBounds(page, it) }
            val last = chars.reversed().asSequence().take(HANDLE_SCAN).firstNotNullOfOrNull { charBounds(page, it) }
            return if (first != null && last != null) {
                SelectionHandles(
                    start = Offset(first.left, first.bottom),
                    end = Offset(last.right, last.bottom),
                    startText = Offset(first.left + INSIDE_PX, first.center.y),
                    endText = Offset(last.right - INSIDE_PX, last.center.y),
                )
            } else {
                null
            }
        }

        private fun charBounds(
            page: LaidOutPage,
            char: Int,
        ) = PageHitTester.boundsOf(page, char, char + 1)
    }
}

/** Qué extremo de la selección mueve un asa. */
internal enum class SelectionEnd {
    START,
    END,
}

/** Un asa cogida: cuál, y el vector del dedo al punto del texto al que apunta. */
internal class HandleGrab(
    val end: SelectionEnd,
    val offset: Offset,
) {
    /**
     * La selección con el extremo de esta asa en el carácter [char] y el otro donde estaba en [origin]: nunca vacía
     * ni del revés, que un asa no pasa por encima de la otra.
     */
    fun moved(
        origin: TextSelection,
        char: Int,
    ): BookReaderIntent.Select = when (end) {
        SelectionEnd.START -> BookReaderIntent.Select(minOf(char, origin.end - 1), origin.end)
        SelectionEnd.END -> BookReaderIntent.Select(origin.start, maxOf(char + 1, origin.start + 1))
    }
}

/**
 * El texto de una página tal como se maquetó: lo que TalkBack lee de ella y lo que se copia, se busca o se manda al
 * diccionario de una selección. Sale de las maquetas, que hoy son la subcadena exacta del cuerpo (la costura de los
 * guiones, ajuste 5): si entran guiones blandos (D5), habrá que quitarlos aquí.
 */
internal object PageText {
    /** El texto de [page], trozo a trozo y en orden, títulos incluidos y sin los adornos; un renglón por trozo. */
    fun spokenOf(page: LaidOutPage): String = page.slices
        .mapNotNull { slice ->
            slice.layout?.takeIf { slice.decoration == null }?.let { layout ->
                val all = layout.layoutInput.text.text
                all.substring(layout.getLineStart(slice.firstLine), layout.getLineEnd(slice.lastLine)).trim()
            }
        }
        .filter { it.isNotEmpty() }
        .joinToString("\n")

    /**
     * El texto del tramo del cuerpo `[start, end)` que se ve en [page], trozo a trozo y con un salto de renglón entre
     * dos párrafos. Un título no está en el cuerpo y no aporta nada.
     */
    fun between(
        page: LaidOutPage,
        start: Int,
        end: Int,
    ): String = page.slices
        .mapNotNull { slice -> slice.layout?.takeIf { slice.decoration == null }?.let { slice.textIn(it, start, end) } }
        .filter { it.isNotEmpty() }
        .joinToString("\n")

    /** [text] en un renglón, para el campo de la búsqueda: los saltos como espacios, sin blancos en los extremos. */
    fun oneLine(text: String): String = text.replace('\n', ' ').trim()

    private fun LaidOutSlice.textIn(
        layout: TextLayoutResult,
        start: Int,
        end: Int,
    ): String {
        val lines = layout.getLineStart(firstLine)..layout.getLineEnd(lastLine)
        val from = maxOf(start, offsets.toBody(lines.first))
        val to = minOf(end, offsets.toBody(lines.last))
        return if (from < to) {
            layout.layoutInput.text.text.substring(
                offsets.toLayout(from).coerceIn(lines),
                offsets.toLayout(to).coerceIn(lines),
            )
        } else {
            ""
        }
    }
}

/** El ancho de cada franja lateral de toque, en fracción de la página (§5). */
private const val SIDE_ZONE = 0.3f

/** Lo que hay que deslizar para pasar página (§5). */
private val SWIPE_THRESHOLD = 48.dp

/** Lo que dura el paso de página animado (§5). */
private const val TURN_MILLIS = 180

/** El radio de la gota de cada asa 🟦. */
private val HANDLE_RADIUS = 10.dp

/** Hasta dónde llega un dedo para coger un asa, desde el centro de su gota: el objetivo de 48 dp (docs/07 §10). */
private val HANDLE_REACH = 24.dp

/** Cuántas letras se miran desde cada extremo de una selección para poner su asa. */
private const val HANDLE_SCAN = 64

/** Cuánto se mete en su letra el punto al que apunta un asa: medio píxel no basta en un borde exacto. */
private const val INSIDE_PX = 1f
