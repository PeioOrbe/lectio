package app.lectio.feature.bookreader

import android.content.ClipData
import android.content.Context
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lectio.core.designsystem.theme.LectioReaderTheme
import app.lectio.core.designsystem.theme.LiterataFontFamily
import app.lectio.core.designsystem.theme.LocalReaderColors
import app.lectio.core.model.ComfortPreferences
import app.lectio.domain.ComfortUnavailable
import app.lectio.feature.bookreader.bars.BottomBar
import app.lectio.feature.bookreader.bars.TOUCH_TARGET
import app.lectio.feature.bookreader.bars.TopBar
import app.lectio.feature.bookreader.bars.comfortChrome
import app.lectio.feature.bookreader.page.PageSurface
import app.lectio.feature.bookreader.page.PageTurns
import app.lectio.feature.bookreader.sheets.AaSheet
import app.lectio.feature.bookreader.sheets.TocSheet
import app.lectio.feature.bookreader.tools.DictionarySheet
import app.lectio.feature.bookreader.tools.MarksSheet
import app.lectio.feature.bookreader.tools.NoteEditorSheet
import app.lectio.feature.bookreader.tools.ProcessTextApps
import app.lectio.feature.bookreader.tools.SearchSheet
import app.lectio.feature.bookreader.tools.WebMeaning
import app.lectio.feature.bookreader.tools.rememberProcessTextApps
import kotlinx.coroutines.launch

/**
 * La pantalla del lector cómodo (fase 11, capa D; capas-cd §5): un libro propio leído en páginas, a gusto y **fuera
 * de la medida**. Sin estado de lectura: pinta [state] y devuelve cada gesto por [onIntent], así que se puede
 * previsualizar y capturar sin el ViewModel. **Nunca enseña un WPM** (regla 2, G608).
 *
 * - **Cargando** no pinta nada: se ve el fondo de la ventana hasta tener la página, sin adivinar el tema de los
 *   ajustes, que todavía no se conocen (un fogonazo sepia sobre un tema oscuro sería peor que esperar).
 * - **No disponible** dice el motivo con su frase y ofrece «Volver» ([BookReaderIntent.Leave]), sin escribir nada.
 *   Sin ajustes a la vista, va en el tema de fábrica del lector cómodo (sepia). **No se pudo abrir** es igual, para
 *   cuando abrir el libro o cortar su primera página falló: sin ella, «Cargando» se quedaba en blanco para siempre.
 * - **Leyendo**, todo en `LectioReaderTheme(comfort.theme)`: la página ([PageSurface]), las barras encima cuando se
 *   piden —que siguen la escala de letra del sistema: solo la página va en `ReaderDensity`— y los paneles («Aa», el
 *   índice, las marcas, la búsqueda, la nota y el diccionario), que son hojas en su propia ventana.
 *
 * Lo que solo sabe la interfaz también va aquí: copiar al portapapeles, mandar la palabra a una app de diccionario y
 * las **teclas de volumen** (G636), que pasan página solo con la opción y sin panel ni selección, y entonces se comen
 * la pulsación y la suelta para no tocar el volumen. Cualquier toque, en la página o en las barras, manda
 * [BookReaderIntent.Touched], que reinicia el plazo de la pantalla encendida (G620).
 */
@Composable
fun BookReaderScreen(
    state: BookReaderUiState,
    onIntent: (BookReaderIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    when (state) {
        BookReaderUiState.Loading -> Box(modifier.fillMaxSize())
        is BookReaderUiState.Unavailable -> LectioReaderTheme(UNAVAILABLE_THEME.theme) {
            NoPage(R.string.bookreader_unavailable_title, reasonOf(state.reason), onIntent, modifier)
        }
        BookReaderUiState.Failed -> LectioReaderTheme(UNAVAILABLE_THEME.theme) {
            NoPage(R.string.bookreader_failed_title, R.string.bookreader_failed_reason, onIntent, modifier)
        }
        is BookReaderUiState.Reading -> LectioReaderTheme(state.comfort.theme) {
            ReadingScreen(state, onIntent, modifier)
        }
    }
}

/** Las etiquetas que buscan los tests. */
internal object BookReaderTags {
    /** La pantalla de lectura entera: la que tiene el foco y recibe las teclas. */
    const val SCREEN = "bookreader.screen"
}

/** La página, las barras y los paneles, con lo que la interfaz hace por su cuenta. */
@Composable
private fun ReadingScreen(
    state: BookReaderUiState.Reading,
    onIntent: (BookReaderIntent) -> Unit,
    modifier: Modifier,
) {
    val turns = remember { PageTurns() }
    val page by rememberUpdatedState(state.page.span)
    val send by rememberUpdatedState(onIntent)
    // cada intent pasa por aquí: así la superficie sabe qué cambio de página es un paso, que se anima, y cuál no
    val act: (BookReaderIntent) -> Unit = remember(turns) {
        { intent ->
            turns.note(intent, page)
            send(intent)
        }
    }
    // lo último que se buscó: la búsqueda se vuelve a abrir con ello y con sus resultados
    var lastQuery by rememberSaveable { mutableStateOf("") }
    val search: (String) -> Unit = { text ->
        lastQuery = text
        act(BookReaderIntent.OpenSheet(ReaderSheet.Search(text)))
    }
    val query: (String) -> Unit = { text ->
        lastQuery = text
        act(BookReaderIntent.Query(text))
    }
    val copy = rememberCopy(state.title)
    val requester = remember { FocusRequester() }
    // las teclas llegan a lo que tiene el foco: se pide al entrar y cada vez que vuelven a pasar página
    LaunchedEffect(state.volumeKeysTurnPages) { requester.requestFocus() }
    val turnPages = state.volumeKeysTurnPages
    Box(
        modifier
            .fillMaxSize()
            .testTag(BookReaderTags.SCREEN)
            .pointerInput(Unit) {
                // en la primera pasada y sin consumir nada: lo ve antes que nadie, también en las barras
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    act(BookReaderIntent.Touched)
                }
            }
            .focusRequester(requester)
            .focusable()
            .onPreviewKeyEvent { volumeKey(it, turnPages, act) },
    ) {
        PageSurface(state, turns, act, onCopy = copy, onSearch = search)
        if (state.bars) Bars(state, act, onSearch = { search(lastQuery) })
        ReaderSheets(state, act, onQuery = query)
    }
}

/** Copiar al portapapeles, con el título del libro como nombre de lo copiado. */
@Composable
private fun rememberCopy(title: String): (String) -> Unit {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val label by rememberUpdatedState(title)
    return remember(clipboard, scope) {
        { text -> scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, text))) } }
    }
}

/**
 * Lo que hace una tecla con las teclas de volumen pasando página ([turnPages], G636): bajar el volumen, la página
 * siguiente; subirlo, la anterior. Se come la pulsación, sus repeticiones y la suelta —una pulsación larga no pasa
 * más de una página—; sin la opción, o con otra tecla, no se queda nada y el volumen cambia como siempre.
 */
private fun volumeKey(
    event: KeyEvent,
    turnPages: Boolean,
    act: (BookReaderIntent) -> Unit,
): Boolean {
    val intent = volumeIntentOf(event.key)?.takeIf { turnPages } ?: return false
    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) act(intent)
    return true
}

/** El paso de página de cada tecla de volumen; null si no es una de ellas. */
private fun volumeIntentOf(key: Key): BookReaderIntent? = when (key) {
    Key.VolumeDown -> BookReaderIntent.Next
    Key.VolumeUp -> BookReaderIntent.Previous
    else -> null
}

/**
 * Las dos barras sobre la página, arriba y abajo. Lo que cae en ellas fuera de un botón se queda en ellas: tocar su
 * fondo no esconde las barras ni pasa la página de debajo.
 */
@Composable
private fun BoxScope.Bars(
    state: BookReaderUiState.Reading,
    act: (BookReaderIntent) -> Unit,
    onSearch: () -> Unit,
) {
    TopBar(
        title = state.title,
        chapter = state.chapterLabel,
        bookmarked = state.bookmarked,
        tablet = state.tablet,
        canTrain = state.canTrain,
        canBookmark = state.canBookmark,
        onBack = { act(BookReaderIntent.Leave) },
        onBookmark = { act(BookReaderIntent.ToggleBookmark) },
        onToc = { act(BookReaderIntent.OpenSheet(ReaderSheet.Toc)) },
        onMarks = { act(BookReaderIntent.OpenSheet(ReaderSheet.Marks)) },
        onSearch = onSearch,
        onAa = { act(BookReaderIntent.OpenSheet(ReaderSheet.Aa)) },
        onTrain = { act(BookReaderIntent.TrainFromHere) },
        modifier = Modifier
            .align(Alignment.TopCenter)
            .keepTouches(),
    )
    BottomBar(
        pagesLeft = state.pagesLeftInChapter,
        minutesLeft = state.minutesLeft,
        pageInChapter = state.pageInChapter,
        pagesInChapter = state.pagesInChapter,
        percent = state.bookPercent,
        word = state.sliderWord,
        total = state.totalWords,
        ticks = state.chapterTicks,
        chapters = state.chapters,
        onSeek = { act(BookReaderIntent.Seek(it)) },
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .keepTouches(),
    )
}

/**
 * Que lo que cae en este elemento no llegue a lo que hay debajo: con un detector de gestos, Compose no busca más
 * hermanos bajo el punto. No consume nada, así que sus botones siguen funcionando.
 */
private fun Modifier.keepTouches(): Modifier = pointerInput(Unit) {
    awaitEachGesture { awaitFirstDown(requireUnconsumed = false) }
}

/**
 * El panel abierto, si hay uno. Cada hoja se cierra con [BookReaderIntent.CloseSheet]; lo que salta a otro sitio
 * (un capítulo, una marca, un resultado) cierra antes la hoja y después salta, que es un salto (G581). [onQuery] es
 * cada cambio del campo de la búsqueda.
 */
@Composable
private fun ReaderSheets(
    state: BookReaderUiState.Reading,
    act: (BookReaderIntent) -> Unit,
    onQuery: (String) -> Unit,
) {
    val close = { act(BookReaderIntent.CloseSheet) }
    // un toque dentro de la hoja, que es otra ventana, reinicia el plazo de la pantalla encendida (G907)
    val touched = { act(BookReaderIntent.Touched) }
    val jump = { bodyOffset: Int ->
        act(BookReaderIntent.CloseSheet)
        act(BookReaderIntent.JumpToOffset(bodyOffset))
    }
    when (val sheet = state.sheet) {
        null -> Unit
        ReaderSheet.Aa -> AaSheet(
            comfort = state.comfort,
            onChange = { change -> act(BookReaderIntent.ChangeComfort(change)) },
            onDismiss = close,
            onTouched = touched,
        )
        ReaderSheet.Toc -> TocSheet(
            chapters = state.chapters,
            current = state.chapterIndex,
            read = state.readChapters,
            quizzes = state.chapterQuizzes,
            onPick = { jump(it.bodyStart) },
            onQuiz = { chapter ->
                chapter.segmentId?.let {
                    act(BookReaderIntent.CloseSheet)
                    act(BookReaderIntent.OpenChapterQuiz(it))
                }
            },
            onDismiss = close,
            cover = state.cover,
            title = state.title,
            author = state.author,
            onTouched = touched,
        )
        ReaderSheet.Marks -> MarksSheet(
            marks = state.marks,
            chapters = state.chapters,
            percentAt = state.percentAt,
            theme = state.comfort.theme,
            onOpen = jump,
            onDelete = { act(BookReaderIntent.DeleteMark(it)) },
            onEditNote = { id ->
                val note = state.marks.highlights.firstOrNull { it.id == id }?.note
                act(BookReaderIntent.OpenSheet(ReaderSheet.Note(id, note.orEmpty())))
            },
            onDismiss = close,
            bookTitle = state.title,
            onTouched = touched,
        )
        is ReaderSheet.Search -> SearchSheet(
            query = sheet.query,
            hits = state.searchHits,
            searchedFor = state.searchedFor,
            chapters = state.chapters,
            onQuery = onQuery,
            onPick = {
                act(BookReaderIntent.CloseSheet)
                act(BookReaderIntent.JumpToHit(it.start, it.end))
            },
            onDismiss = close,
            onTouched = touched,
        )
        is ReaderSheet.Dictionary -> DictionaryFor(sheet.word, close, touched)
        is ReaderSheet.Note -> NoteFor(sheet, state, act, close)
    }
}

/**
 * El diccionario (G610): las apps del móvil que aceptan un texto. Tocar una le manda [word] y cierra la hoja; ir a
 * otra app pone el lector en segundo plano, y eso ya guarda lo leído (`Background`). Si la app no se deja abrir, la
 * hoja se queda y un aviso lo dice: antes se cerraba sin más, y parecía que el diccionario no hacía nada.
 */
@Composable
private fun DictionaryFor(
    word: String,
    onClose: () -> Unit,
    onTouched: () -> Unit,
) {
    val context = LocalContext.current
    DictionarySheet(
        word = word,
        apps = rememberProcessTextApps(),
        onTouched = onTouched,
        onWeb = {
            if (WebMeaning.open(context, word)) onClose() else toast(context, R.string.tools_web_failed)
        },
        onPick = { app ->
            if (ProcessTextApps.launch(context, app, word)) {
                onClose()
            } else {
                toast(context, R.string.tools_dictionary_failed)
            }
        },
        onDismiss = onClose,
    )
}

/**
 * La nota de [sheet]: la de su subrayado —con su cita y la nota que tenga— o, sin él, la de lo seleccionado, que se
 * subraya al guardarla. La cita de lo seleccionado la lleva el panel, que la tomó de la página al abrirse (G626): si
 * la página cambia mientras se escribe, la cita no se va con ella.
 */
@Composable
private fun NoteFor(
    sheet: ReaderSheet.Note,
    state: BookReaderUiState.Reading,
    act: (BookReaderIntent) -> Unit,
    onClose: () -> Unit,
) {
    val existing = sheet.highlightId?.let { id -> state.marks.highlights.firstOrNull { it.id == id } }
    NoteEditorSheet(
        quote = existing?.quote ?: sheet.quote,
        note = existing?.note,
        onSave = { act(BookReaderIntent.SaveNote(it)) },
        onDismiss = onClose,
        onTouched = { act(BookReaderIntent.Touched) },
    )
}

/**
 * Una pantalla sin página, con su titular [title], su explicación [message] y «Volver» ([BookReaderIntent.Leave]):
 *
 * - **«No disponible»** (§5 y ajuste 7): el libro no se abre en páginas, con la frase de cada motivo —cada uno se
 *   arregla en un sitio distinto (P1)—. No escribe nada.
 * - **«No se pudo abrir»** ([BookReaderUiState.Failed]): abrir el libro o cortar su primera página falló. Lo dice, en
 *   vez de dejar la pantalla en blanco, sin prometer que otra vez saldrá bien ni decir por qué, que no se sabe.
 */
@Composable
private fun NoPage(
    @StringRes title: Int,
    @StringRes message: Int,
    onIntent: (BookReaderIntent) -> Unit,
    modifier: Modifier,
) {
    val chrome = comfortChrome()
    Box(
        modifier
            .fillMaxSize()
            .background(LocalReaderColors.current.background)
            .safeDrawingPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier
                .widthIn(max = UNAVAILABLE_MAX_WIDTH)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp, vertical = 24.dp),
        ) {
            Text(
                stringResource(title),
                color = chrome.content,
                fontFamily = LiterataFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 24.sp,
                lineHeight = 30.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                stringResource(message),
                color = chrome.muted,
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
            Button(
                onClick = { onIntent(BookReaderIntent.Leave) },
                colors = ButtonDefaults.buttonColors(containerColor = chrome.accent, contentColor = chrome.onAccent),
                modifier = Modifier.heightIn(min = TOUCH_TARGET),
            ) {
                Text(stringResource(R.string.bookreader_unavailable_back), fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** La frase de cada motivo por el que un texto no se abre en páginas: un motivo nuevo no compila sin la suya. */
@StringRes
internal fun reasonOf(reason: ComfortUnavailable): Int = when (reason) {
    ComfortUnavailable.NOT_FOUND -> R.string.bookreader_unavailable_not_found
    ComfortUnavailable.CURATED -> R.string.bookreader_unavailable_curated
    ComfortUnavailable.REMOVED -> R.string.bookreader_unavailable_removed
    ComfortUnavailable.BODY_MISSING -> R.string.bookreader_unavailable_body_missing
    ComfortUnavailable.NO_CHUNKS -> R.string.bookreader_unavailable_no_chunks
}

/**
 * Los ajustes de fábrica del lector cómodo: el tema de «No disponible» y de «No se pudo abrir», que no tienen los del
 * lector a la vista.
 */
private val UNAVAILABLE_THEME = ComfortPreferences()

/** Lo más ancho que se pone una pantalla sin página, en la tableta. */
private val UNAVAILABLE_MAX_WIDTH = 520.dp

/** Un aviso corto de que algo no se pudo abrir; la hoja se queda donde estaba. */
private fun toast(
    context: Context,
    @StringRes message: Int,
) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}
