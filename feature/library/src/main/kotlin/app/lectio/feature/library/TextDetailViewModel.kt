package app.lectio.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.coherent
import app.lectio.domain.BookProgress
import app.lectio.domain.ChangeGenre
import app.lectio.domain.EnsureSegments
import app.lectio.domain.ObserveBookProgress
import app.lectio.domain.ObserveBookQuizOffer
import app.lectio.domain.ObserveTextReadings
import app.lectio.domain.RemoveText
import app.lectio.domain.SettingsRepository
import app.lectio.domain.TextReading
import app.lectio.domain.TextRepository
import dagger.hilt.android.lifecycle.HiltViewModel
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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * La ficha de un texto (docs/05 §6): qué toca leer (docs/10 §70d) y, en un texto propio, por dónde
 * sigue la lectura de corrido con su capítulo, su página y su porcentaje ([ObserveBookProgress], fase 9);
 * el género que se confirma o se cambia (§71b), las notas al pie que se consultan y no se leen (§63b),
 * sus lecturas con su comprensión —las libres y los pasos de las sesiones con plan que lo leyeron
 * ([ObserveTextReadings])—, la tarjeta de las preguntas del libro ([ObserveBookQuizOffer]) y quitarlo
 * de la biblioteca, que según tenga sesiones o no lo saca o lo borra (docs/03 §2.1).
 *
 * Todo lo que sale de aquí puede fallar —la base de datos, el fichero del texto, el troceo— y
 * ninguna de esas llamadas va suelta: un hijo de `viewModelScope` que lanza una excepción no lo
 * absorbe el `SupervisorJob`, sube al manejador por defecto y se lleva el proceso por delante. Un
 * fallo se cuenta en el estado ([TextDetailUiState.error]) y deja la pantalla utilizable.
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
) : ViewModel() {
    private val textId = MutableStateFlow<String?>(null)
    private val panel = MutableStateFlow(Panel())

    val uiState: StateFlow<TextDetailUiState> = combine(
        loads(),
        readings(),
        bookQuiz(),
        panel,
    ) { load, readings, bookQuiz, open ->
        val loaded = load as? Load.Loaded
        TextDetailUiState(
            loading = load is Load.Loading,
            missing = load is Load.Missing,
            failed = load is Load.Failed,
            // la zona es la del dispositivo: el día de una lectura es el del usuario
            content = loaded?.progress
                ?.toContent(open.expanded, readings = readings, zone = ZoneId.systemDefault()),
            removedMessage = open.removedMessage,
            removeAsked = open.removeAsked,
            genrePickerOpen = open.genrePickerOpen,
            notes = open.notes,
            bibliography = open.bibliography,
            preparing = open.preparing,
            openSegmentId = open.openSegmentId,
            error = open.error,
            // sin ficha no hay tarjeta: la de un texto que falta o que no se pudo leer no diría nada
            bookQuiz = bookQuiz.takeIf { loaded != null },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), TextDetailUiState())

    /** Qué texto se mira. La navegación lo dice al entrar, como en el lector. */
    fun open(id: String) {
        textId.value = id
    }

    fun onIntent(intent: TextDetailIntent) {
        when (intent) {
            is TextDetailIntent.ToggleChapter -> toggleChapter(intent.chapterId)
            is TextDetailIntent.ChangeGenre -> setGenre(intent)
            TextDetailIntent.OpenNotes -> loadNotes()
            TextDetailIntent.OpenBibliography -> loadBibliography()
            TextDetailIntent.ConfirmRemove -> remove()
            TextDetailIntent.ReadWholeText -> prepareSegments()
            // Los resuelve la navegación.
            is TextDetailIntent.OpenChunk,
            is TextDetailIntent.ReadConventional,
            is TextDetailIntent.ReadGuided,
            is TextDetailIntent.ReadPaced,
            TextDetailIntent.ReadContinuously,
            TextDetailIntent.ReadInPages,
            TextDetailIntent.OpenBookQuiz,
            TextDetailIntent.Back,
            -> Unit
            // Lo demás solo abre o cierra algo, y va junto en [showOrHide]: son ocho ramas que no
            // consultan ni guardan nada, y mezcladas aquí no dejaban ver las seis que sí lo hacen.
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
     * Sale de [ObserveBookProgress], que es la de [app.lectio.domain.ObserveTextOverview] con el
     * marcador: vuelve a emitir con cada fragmento guardado, así que el lugar no se queda atrás.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun loads(): Flow<Load> = textId.flatMapLatest { id ->
        if (id == null) {
            flowOf(Load.Loading)
        } else {
            observeProgress(id).map { progress -> progress?.let(Load::Loaded) ?: Load.Missing }
        }
    }.catch { emit(Load.Failed) }

    /**
     * La tarjeta de las preguntas del libro, al día, con el modelo de Ajustes para decir cuál falta en tu PC.
     * Que la oferta o los ajustes no se puedan leer no tumba la ficha, como las lecturas: la tarjeta no sale, y
     * leer sigue a un toque.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun bookQuiz(): Flow<BookQuizCardUi?> = textId.flatMapLatest { id ->
        if (id == null) {
            flowOf(null)
        } else {
            combine(observeBookQuizOffer(id), models()) { offer, model -> offer?.toCard(model) }
                .catch { emit(null) }
        }
    }

    /** El modelo de Ajustes tal como lo usa la cola: uno en blanco es el de fábrica (`coherent`). */
    private fun models(): Flow<String> =
        settings.preferences.map { it.coherent().remoteLlmModel }.distinctUntilChanged()

    /**
     * Las lecturas del texto. Que no se puedan leer no tumba la ficha —lo demás sigue sirviendo—: la
     * sección no sale, como la de un texto que nadie ha leído.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun readings(): Flow<List<TextReading>> = textId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else observeReadings(id).catch { emit(emptyList()) }
    }

    /**
     * El capítulo que se abre o se cierra. Lo que hay desplegado ahora puede venir del estado o
     * ser el que la ficha abrió sola: se lee de lo que se está pintando, que es lo que el usuario ve.
     *
     * Solo cuentan los capítulos que se pliegan: los demás están siempre abiertos y meterlos en el
     * conjunto no querría decir que el usuario los hubiera tocado.
     */
    private fun toggleChapter(chapterId: String) {
        panel.update { open ->
            val current = open.expanded
                ?: uiState.value.content?.chapters.orEmpty()
                    .filter { it.collapsible && it.expanded }
                    .map { it.id }
                    .toSet()
            open.copy(expanded = if (chapterId in current) current - chapterId else current + chapterId)
        }
    }

    /** Un género elegido a mano se guarda como del usuario, aunque sea el que ya había (docs/10 §71b). */
    private fun setGenre(intent: TextDetailIntent.ChangeGenre) {
        val id = textId.value ?: return
        panel.update { it.copy(genrePickerOpen = false, error = null) }
        launchCatching(TextDetailError.GENRE) { changeGenre(id, intent.genre) }
    }

    private fun loadNotes() {
        val id = textId.value ?: return
        launchCatching(TextDetailError.NOTES) {
            val notes = texts.notes(id)
            panel.update { it.copy(notes = notes) }
        }
    }

    /** Como las notas: se lee del fichero al abrir la hoja, no con cada cambio de la ficha. */
    private fun loadBibliography() {
        val id = textId.value ?: return
        launchCatching(TextDetailError.BIBLIOGRAPHY) {
            val entries = texts.bibliography(id)
            panel.update { it.copy(bibliography = entries) }
        }
    }

    private fun remove() {
        val id = textId.value ?: return
        launchCatching(TextDetailError.REMOVE, onFailure = { it.copy(removeAsked = false) }) {
            val removal = removeText(id)
            panel.update { it.copy(removeAsked = false, removedMessage = removalMessage(removal)) }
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
        launchCatching(TextDetailError.PREPARE, onFailure = { it.copy(preparing = false) }) {
            val segments = ensureSegments(id)
            panel.update { it.copy(preparing = false, openSegmentId = segments.firstOrNull()?.id) }
        }
    }

    /**
     * Una acción de la ficha, con su fallo contado en el estado. [onFailure] deshace además lo que
     * la acción había dejado a medias.
     */
    private fun launchCatching(
        error: TextDetailError,
        onFailure: (Panel) -> Panel = { it },
        block: suspend () -> Unit,
    ) {
        viewModelScope.launch {
            runCatching { block() }.onFailure { failure ->
                // Cancelar no es fallar: si se cancela el ámbito, la pantalla ya no está.
                if (failure is CancellationException) throw failure
                panel.update { open -> onFailure(open).copy(error = error) }
            }
        }
    }

    /** Lo que está abierto o en marcha en la pantalla, y que no sale de la base de datos. */
    private data class Panel(
        val expanded: Set<String>? = null,
        val genrePickerOpen: Boolean = false,
        val notes: List<String>? = null,
        val bibliography: List<String>? = null,
        val removeAsked: Boolean = false,
        val removedMessage: Int? = null,
        val preparing: Boolean = false,
        val openSegmentId: String? = null,
        val error: TextDetailError? = null,
    )

    /** Mientras no hay texto que mirar no se sabe si falta: son cuatro cosas distintas. */
    private sealed interface Load {
        data object Loading : Load

        data object Missing : Load

        /** La consulta falló: ni está ni deja de estar, no se pudo mirar. */
        data object Failed : Load

        data class Loaded(val progress: BookProgress) : Load
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
