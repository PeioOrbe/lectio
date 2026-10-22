package app.lectio.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.TextRecord
import app.lectio.core.model.coherent
import app.lectio.core.ui.marks.MarkKey
import app.lectio.domain.BookProgress
import app.lectio.domain.BookQuizOffer
import app.lectio.domain.ChangeGenre
import app.lectio.domain.CoverLookup
import app.lectio.domain.EnsureSegments
import app.lectio.domain.FindFreshChunk
import app.lectio.domain.MarkActions
import app.lectio.domain.MeasureChoice
import app.lectio.domain.ObserveBookProgress
import app.lectio.domain.ObserveBookQuizOffer
import app.lectio.domain.ObserveTextMarks
import app.lectio.domain.ObserveTextReadings
import app.lectio.domain.ObserveTimeReadInPages
import app.lectio.domain.OpenComfortBook
import app.lectio.domain.RemoveText
import app.lectio.domain.SettingsRepository
import app.lectio.domain.TextMarks
import app.lectio.domain.TextOverview
import app.lectio.domain.TextReading
import app.lectio.domain.TextRepository
import app.lectio.domain.readingReservation
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Duration
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * La ficha de un texto (docs/05 §6, capa E de la fase 11): la cabecera con su portada, dónde va la lectura del libro
 * ([ObserveBookProgress]), el trozo que se puede medir ([FindFreshChunk], G669), sus capítulos, sus marcas
 * ([ObserveTextMarks], G655), la tarjeta de las preguntas del libro ([ObserveBookQuizOffer], G670), el tiempo leído
 * en páginas ([ObserveTimeReadInPages], G656) y sus lecturas con su comprensión ([ObserveTextReadings]); el género
 * que se confirma o se cambia (§71b), las notas al pie y la bibliografía (§63b, §64b) y quitarlo de la biblioteca.
 *
 * Todo lo que sale de aquí puede fallar —la base de datos, el fichero del texto, el troceo— y ninguna de esas
 * llamadas va suelta: un hijo de `viewModelScope` que lanza una excepción no lo absorbe el `SupervisorJob`, sube al
 * manejador por defecto y se lleva el proceso por delante. Un fallo de lo que la ficha solo enseña —las lecturas, la
 * tarjeta, las marcas, el tiempo en páginas, el trozo que se mide, la portada— no tumba la ficha: esa parte no sale o
 * dice que no se pudo leer. Un fallo de una acción se cuenta en el estado ([TextDetailUiState.error]).
 *
 * En la tableta, la ficha al lado de la biblioteca es este mismo ViewModel con otro libro cada vez: [open] con otro id
 * vuelve a empezar todo lo que la pantalla tenía abierto, la pestaña incluida (G653). Todo lo que enseña un estado sale
 * de una misma suscripción por id, y el estado dice de qué libro es ([TextDetailUiState.textId]): así ninguna parte del
 * libro anterior se mezcla con las del nuevo, y la pantalla puede no pintar ni mandar lo que no es del libro que se
 * eligió (`TextDetailHost`). Lo que una acción deja al terminar se escribe solo si la ficha sigue en el libro con el
 * que empezó ([updatePanelOf]).
 */
// una función por acción de la ficha, y un caso de uso por cosa que enseña: juntarlos no los haría más claros
@Suppress("TooManyFunctions", "LongParameterList")
@HiltViewModel
class TextDetailViewModel @Inject constructor(
    /** La ficha con el marcador de «Seguir leyendo» y su lugar en el libro. */
    private val observeProgress: ObserveBookProgress,
    private val observeReadings: ObserveTextReadings,
    /** Solo lee: la ficha nunca despierta la cola del modelo del PC ni crea un cuestionario. */
    private val observeBookQuizOffer: ObserveBookQuizOffer,
    private val ensureSegments: EnsureSegments,
    private val changeGenre: ChangeGenre,
    private val removeText: RemoveText,
    /** Solo para leer lo que se apartó al importar: notas (docs/10 §63b) y bibliografía (§64b). */
    private val texts: TextRepository,
    /**
     * Solo para el nombre del modelo que la tarjeta dice que falta en tu PC (R1): el de Ajustes, que es el que
     * envía la cola. Todo lo demás de la tarjeta sale de la oferta.
     */
    private val settings: SettingsRepository,
    private val observeMarks: ObserveTextMarks,
    /** Solo para quitar una marca: la nota se edita en el lector, no aquí (G655). */
    private val markActions: MarkActions,
    /** El libro entero, para situar cada marca; se abre al abrir «Marcas» y una vez por libro (G655). */
    openComfortBook: OpenComfortBook,
    private val observeTimeReadInPages: ObserveTimeReadInPages,
    private val findFreshChunk: FindFreshChunk,
    private val covers: CoverLookup,
) : ViewModel() {
    private val textId = MutableStateFlow<String?>(null)
    private val panel = MutableStateFlow(Panel())
    private val markRows = MarkRowsSource(openComfortBook)

    /** `contentHash` → ruta de su portada, o null sin ella: cada uno se pide una sola vez en la vida (G666). */
    private val coverPaths = HashMap<String, String?>()

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<TextDetailUiState> = textId
        .flatMapLatest { id -> if (id == null) flowOf(TextDetailUiState()) else stateOf(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), TextDetailUiState())

    /**
     * La ficha de [id], con todo lo suyo de una misma suscripción: lo cargado, las lecturas, las preguntas, las marcas
     * y el tiempo en páginas. Al cambiar de libro se cancela entera, así que ningún estado mezcla dos libros.
     */
    private fun stateOf(id: String): Flow<TextDetailUiState> = combine(
        loads(id),
        readings(id),
        quiz(id),
        extras(id),
        panel,
    ) { load, readings, quiz, extras, open ->
        val loaded = load as? Load.Loaded
        TextDetailUiState(
            textId = id,
            // con algo sabido de [id] ya no se carga: está, falta o no se pudo leer
            loading = false,
            missing = load is Load.Missing,
            failed = load is Load.Failed,
            content = loaded?.let {
                // la zona es la del dispositivo: el día de una lectura es el del usuario
                it.progress.toContent(it.measure, readings, it.coverPath, ZoneId.systemDefault())
            },
            removedMessage = open.removedMessage,
            removeAsked = open.removeAsked,
            genrePickerOpen = open.genrePickerOpen,
            notes = open.notes,
            bibliography = open.bibliography,
            preparing = open.preparing,
            openSegmentId = open.openSegmentId,
            error = open.error,
            // sin ficha no hay tarjeta: la de un texto que falta o que no se pudo leer no diría nada
            quiz = if (loaded != null) quiz else QuizTab.Loading,
            tab = open.tab,
            marks = extras.marks,
            timeInPages = extras.timeInPages,
        )
    }

    /**
     * Qué texto se mira. La navegación lo dice al entrar, como en el lector; en la tableta, cada vez que se elige
     * otro libro. Con otro libro, lo que la pantalla tenía abierto —la pestaña, los diálogos, las hojas, el aviso de
     * quitado— vuelve a empezar: «Marcas» abierta en un libro no se queda abierta en el siguiente.
     */
    fun open(id: String) {
        val current = textId.value
        if (current == id) return
        if (current != null) panel.value = Panel()
        textId.value = id
    }

    fun onIntent(intent: TextDetailIntent) {
        when (intent) {
            is TextDetailIntent.ChangeGenre -> setGenre(intent)
            is TextDetailIntent.SelectTab -> panel.update { it.copy(tab = intent.tab) }
            is TextDetailIntent.DeleteMark -> deleteMark(intent.key)
            TextDetailIntent.OpenNotes -> loadNotes()
            TextDetailIntent.OpenBibliography -> loadBibliography()
            TextDetailIntent.ConfirmRemove -> remove()
            TextDetailIntent.ReadWholeText -> prepareSegments()
            // Los resuelve la navegación.
            is TextDetailIntent.OpenChunk,
            is TextDetailIntent.ReadConventional,
            is TextDetailIntent.ReadGuided,
            is TextDetailIntent.ReadPaced,
            is TextDetailIntent.OpenChapter,
            is TextDetailIntent.OpenMark,
            TextDetailIntent.ReadContinuously,
            TextDetailIntent.ReadInPages,
            TextDetailIntent.OpenBookQuiz,
            is TextDetailIntent.ShowAuthor,
            is TextDetailIntent.ShowSeries,
            TextDetailIntent.Back,
            -> Unit
            // Lo demás solo abre o cierra algo, y va junto en [showOrHide]: son ocho ramas que no
            // consultan ni guardan nada, y mezcladas aquí no dejaban ver las que sí lo hacen.
            TextDetailIntent.OpenGenrePicker,
            TextDetailIntent.CloseGenrePicker,
            TextDetailIntent.CloseNotes,
            TextDetailIntent.CloseBibliography,
            TextDetailIntent.AskRemove,
            TextDetailIntent.CancelRemove,
            TextDetailIntent.ChunkOpened,
            TextDetailIntent.DismissError,
            -> showOrHide(intent)
        }
    }

    /** Lo que solo abre o cierra algo de la pantalla: ni consulta la base de datos ni guarda nada. */
    private fun showOrHide(intent: TextDetailIntent) {
        panel.update { open ->
            when (intent) {
                TextDetailIntent.OpenGenrePicker -> open.copy(genrePickerOpen = true)
                TextDetailIntent.CloseGenrePicker -> open.copy(genrePickerOpen = false)
                TextDetailIntent.CloseNotes -> open.copy(notes = null)
                TextDetailIntent.CloseBibliography -> open.copy(bibliography = null)
                TextDetailIntent.AskRemove -> open.copy(removeAsked = true)
                TextDetailIntent.CancelRemove -> open.copy(removeAsked = false)
                TextDetailIntent.ChunkOpened -> open.copy(openSegmentId = null)
                TextDetailIntent.DismissError -> open.copy(error = null)
                else -> open
            }
        }
    }

    /**
     * La ficha, o por qué no hay ficha. El `catch` es la diferencia entre decirlo y quedarse
     * cargando para siempre: si la consulta falla, el flujo muere y con él todo el estado.
     *
     * Sale de [ObserveBookProgress], que vuelve a emitir con cada fragmento guardado, así que el lugar no se queda
     * atrás. Con cada emisión se vuelve a mirar qué trozo se puede medir (`mapLatest`): lo leído en páginas mientras
     * tanto puede haber empezado el que se proponía. La consulta se pide al recoger el flujo (`flow`), para que un
     * fallo al pedirla también lo coja el `catch`.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun loads(id: String): Flow<Load> = flow { emitAll(observeProgress(id)) }
        .mapLatest { progress -> progress?.let { loaded(it) } ?: Load.Missing }
        .catch { emit(Load.Failed) }

    private suspend fun loaded(progress: BookProgress): Load.Loaded = Load.Loaded(
        progress = progress,
        measure = measureOf(progress.overview),
        coverPath = coverOf(progress.overview.text),
    )

    /**
     * G669: el trozo que «Medir» propone, o null si no se pudo mirar, que la pestaña dice. Un reservado no se mira:
     * no ofrece ninguna lectura (G668).
     */
    private suspend fun measureOf(overview: TextOverview): MeasureChoice? {
        if (overview.text.readingReservation != null) return NO_MEASURE
        return runCatching { findFreshChunk(overview) }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull()
    }

    /**
     * La portada real de [text], pedida una sola vez por `contentHash` en la vida del ViewModel, haya o no (G666):
     * la ficha vuelve a emitir con cada fragmento guardado. Una que no se pudo buscar es como una que no hay.
     */
    private suspend fun coverOf(text: TextRecord): String? {
        val hash = text.contentHash
        if (coverPaths.containsKey(hash)) return coverPaths[hash]
        val path = runCatching { covers.pathOf(text) }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull()
        coverPaths[hash] = path
        return path
    }

    /**
     * La pestaña «Preguntas» (G670), al día, con el modelo de Ajustes para decir cuál falta en tu PC. Que la oferta o
     * los ajustes no se puedan leer no tumba la ficha: la pestaña dice que no se pudo leer si hay preguntas, que no es
     * lo mismo que no haberlas.
     */
    private fun quiz(id: String): Flow<QuizTab> =
        combine(flow { emitAll(observeBookQuizOffer(id)) }, models()) { offer, model -> quizTabOf(offer, model) }
            .catch { emit(QuizTab.Unreadable) }

    /** El modelo de Ajustes tal como lo usa la cola: uno en blanco es el de fábrica (`coherent`). */
    private fun models(): Flow<String> =
        settings.preferences.map { it.coherent().remoteLlmModel }.distinctUntilChanged()

    /**
     * Las lecturas del texto. Que no se puedan leer no tumba la ficha —lo demás sigue sirviendo—: la
     * sección no sale, como la de un texto que nadie ha leído.
     */
    private fun readings(id: String): Flow<List<TextReading>> =
        flow { emitAll(observeReadings(id)) }.catch { emit(emptyList()) }

    /** Lo que la ficha enseña aparte y no la detiene: las marcas y el tiempo en páginas, con su valor de partida. */
    private fun extras(id: String): Flow<Extras> =
        combine(marks(id), timeInPages(id)) { marks, time -> Extras(marks, time) }

    /**
     * La pestaña «Marcas» (G655): la cuenta siempre, y las filas solo con la pestaña abierta, con el libro abierto una
     * vez ([MarkRowsSource]). Vuelve a emitir al poner o quitar una marca, también desde el lector.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun marks(id: String): Flow<DetailMarks> {
        val shown = panel.map { it.tab == DetailTab.MARKS }.distinctUntilChanged()
        return combine(marksOf(id), shown) { marks, open -> marks to open }
            .mapLatest { (marks, open) -> markRows.of(id, marks, open) }
            .onStart { emit(DetailMarks()) }
    }

    /** Las marcas de [id], o null si no se pudieron leer: la pestaña lo dice y la ficha sigue. */
    private fun marksOf(id: String): Flow<TextMarks?> =
        flow<TextMarks?> { emitAll(observeMarks(id)) }.catch { emit(null) }

    /**
     * El tiempo leído en páginas (G656). Un fallo lo deja en cero, que no se enseña: la tarjeta no sale, y no dice
     * nada falso.
     */
    private fun timeInPages(id: String): Flow<Duration> = flow { emitAll(observeTimeReadInPages(id)) }
        .catch { emit(Duration.ZERO) }
        .onStart { emit(Duration.ZERO) }

    /** Un género elegido a mano se guarda como del usuario, aunque sea el que ya había (docs/10 §71b). */
    private fun setGenre(intent: TextDetailIntent.ChangeGenre) {
        val id = textId.value ?: return
        panel.update { it.copy(genrePickerOpen = false, error = null) }
        launchCatching(id, TextDetailError.GENRE) { changeGenre(id, intent.genre) }
    }

    /** Quitar una marca (G655): la lista se pone al día sola, porque las marcas se observan. */
    private fun deleteMark(key: MarkKey) {
        val id = textId.value ?: return
        launchCatching(id, TextDetailError.MARK) {
            when (key) {
                is MarkKey.Bookmark -> markActions.removeBookmark(key.id)
                is MarkKey.Highlight -> markActions.removeHighlight(key.id)
            }
        }
    }

    private fun loadNotes() {
        val id = textId.value ?: return
        launchCatching(id, TextDetailError.NOTES) {
            val notes = texts.notes(id)
            updatePanelOf(id) { it.copy(notes = notes) }
        }
    }

    /** Como las notas: se lee del fichero al abrir la hoja, no con cada cambio de la ficha. */
    private fun loadBibliography() {
        val id = textId.value ?: return
        launchCatching(id, TextDetailError.BIBLIOGRAPHY) {
            val entries = texts.bibliography(id)
            updatePanelOf(id) { it.copy(bibliography = entries) }
        }
    }

    private fun remove() {
        val id = textId.value ?: return
        launchCatching(id, TextDetailError.REMOVE, onFailure = { it.copy(removeAsked = false) }) {
            val removal = removeText(id)
            updatePanelOf(id) { it.copy(removeAsked = false, removedMessage = removalMessage(removal)) }
        }
    }

    /**
     * Los textos de la fase 1 se guardaron sin trozos: se trocean con los ajustes vigentes y se
     * abre el primero (`EnsureSegments`). Si falla, `preparing` vuelve a false pase lo que pase:
     * si no, el único botón de la ficha se quedaría desactivado para siempre.
     */
    private fun prepareSegments() {
        val id = textId.value ?: return
        panel.update { it.copy(preparing = true, error = null) }
        launchCatching(id, TextDetailError.PREPARE, onFailure = { it.copy(preparing = false) }) {
            val segments = ensureSegments(id)
            updatePanelOf(id) { it.copy(preparing = false, openSegmentId = segments.firstOrNull()?.id) }
        }
    }

    /**
     * Una acción de la ficha de [id], con su fallo contado en el estado. [onFailure] deshace además lo que
     * la acción había dejado a medias. Lo que deja al terminar, bien o mal, solo se escribe si la ficha sigue en [id]
     * ([updatePanelOf]): en la tableta se puede elegir otro libro mientras tanto.
     */
    private fun launchCatching(
        id: String,
        error: TextDetailError,
        onFailure: (Panel) -> Panel = { it },
        block: suspend () -> Unit,
    ) {
        viewModelScope.launch {
            runCatching { block() }.onFailure { failure ->
                // Cancelar no es fallar: si se cancela el ámbito, la pantalla ya no está.
                if (failure is CancellationException) throw failure
                updatePanelOf(id) { open -> onFailure(open).copy(error = error) }
            }
        }
    }

    /**
     * Cambia lo abierto en la pantalla solo si la ficha sigue mirando [id]. Lo que termina tarde —el troceo, quitar el
     * texto, las notas— no escribe en la ficha de otro libro: con otro elegido, el panel ya es suyo ([open]), y un
     * trozo que abrir o un aviso del libro anterior saldrían en él con el id del nuevo.
     */
    private fun updatePanelOf(
        id: String,
        change: (Panel) -> Panel,
    ) {
        panel.update { open -> if (textId.value == id) change(open) else open }
    }

    /** Lo que está abierto o en marcha en la pantalla, y que no sale de la base de datos. */
    private data class Panel(
        val genrePickerOpen: Boolean = false,
        val notes: List<String>? = null,
        val bibliography: List<String>? = null,
        val removeAsked: Boolean = false,
        val removedMessage: Int? = null,
        val preparing: Boolean = false,
        val openSegmentId: String? = null,
        val error: TextDetailError? = null,
        val tab: DetailTab = DetailTab.CHAPTERS,
    )

    /** Lo que la ficha enseña aparte: las marcas y el tiempo en páginas. */
    private data class Extras(
        val marks: DetailMarks,
        val timeInPages: Duration,
    )

    /**
     * Lo que se sabe del texto mirado: son tres cosas distintas. Mientras no se sabe nada, el estado es el de partida,
     * «cargando».
     */
    private sealed interface Load {
        data object Missing : Load

        /** La consulta falló: ni está ni deja de estar, no se pudo mirar. */
        data object Failed : Load

        /** La ficha con el trozo que «Medir» propone (null: no se pudo mirar) y la ruta de su portada. */
        data class Loaded(
            val progress: BookProgress,
            val measure: MeasureChoice?,
            val coverPath: String?,
        ) : Load
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

/**
 * La pestaña «Preguntas» de una oferta leída: la tarjeta, o por qué no hay nada que enseñar (G670). Sin tarjeta, un
 * texto que puede ir al modelo la tiene apagada —encendida la enseñaría siempre (`BookQuizOffer.visible`)—; uno que
 * no puede ir, o que ya no está, no la tiene por la función, y no se dice que esté apagada.
 */
private fun quizTabOf(
    offer: BookQuizOffer?,
    model: String,
): QuizTab {
    offer?.toCard(model)?.let { return QuizTab.Card(it) }
    return if (offer?.textEligible == true) QuizTab.Off else QuizTab.NotEligible
}
