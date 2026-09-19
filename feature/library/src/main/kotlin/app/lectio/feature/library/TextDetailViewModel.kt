package app.lectio.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.domain.ChangeGenre
import app.lectio.domain.EnsureSegments
import app.lectio.domain.ObserveTextOverview
import app.lectio.domain.RemoveText
import app.lectio.domain.TextOverview
import app.lectio.domain.TextRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * La ficha de un texto (docs/05 §6): qué toca leer (docs/10 §70d), el género que se confirma o se
 * cambia (§71b), las notas al pie que se consultan y no se leen (§63b) y quitarlo de la biblioteca,
 * que según tenga sesiones o no lo saca o lo borra (docs/03 §2.1).
 *
 * Trocear un texto de la fase 1 (`EnsureSegments`) es lo único que no se ve en el estado hasta que
 * acaba: por eso el trozo que hay que abrir sale por [opened], no por el estado.
 */
@Suppress("TooManyFunctions") // una función por acción de la ficha; juntarlas no las haría más claras
@HiltViewModel
class TextDetailViewModel @Inject constructor(
    private val observeOverview: ObserveTextOverview,
    private val ensureSegments: EnsureSegments,
    private val changeGenre: ChangeGenre,
    private val removeText: RemoveText,
    /** Solo para leer las notas apartadas al importar (docs/10 §63b). */
    private val texts: TextRepository,
) : ViewModel() {
    private val textId = MutableStateFlow<String?>(null)
    private val panel = MutableStateFlow(Panel())

    private val _opened = MutableSharedFlow<String>()

    /** El trozo que la navegación tiene que abrir después de trocear un texto sin trozos. */
    val opened: SharedFlow<String> = _opened.asSharedFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<TextDetailUiState> = combine(loads(), panel) { load, open ->
        TextDetailUiState(
            loading = load is Load.Loading,
            missing = load is Load.Missing,
            content = (load as? Load.Loaded)?.overview?.toContent(open.expanded),
            removedMessage = open.removedMessage,
            removeAsked = open.removeAsked,
            genrePickerOpen = open.genrePickerOpen,
            notes = open.notes,
            preparing = open.preparing,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), TextDetailUiState())

    /** Qué texto se mira. La navegación lo dice al entrar, como en el lector. */
    fun open(id: String) {
        textId.value = id
    }

    fun onIntent(intent: TextDetailIntent) {
        when (intent) {
            is TextDetailIntent.ToggleChapter -> toggleChapter(intent.chapterId)
            TextDetailIntent.OpenGenrePicker -> panel.update { it.copy(genrePickerOpen = true) }
            TextDetailIntent.CloseGenrePicker -> panel.update { it.copy(genrePickerOpen = false) }
            is TextDetailIntent.ChangeGenre -> setGenre(intent)
            TextDetailIntent.OpenNotes -> loadNotes()
            TextDetailIntent.CloseNotes -> panel.update { it.copy(notes = null) }
            TextDetailIntent.AskRemove -> panel.update { it.copy(removeAsked = true) }
            TextDetailIntent.CancelRemove -> panel.update { it.copy(removeAsked = false) }
            TextDetailIntent.ConfirmRemove -> remove()
            TextDetailIntent.ReadWholeText -> prepareSegments()
            // Los resuelve la navegación.
            is TextDetailIntent.OpenChunk, TextDetailIntent.Back -> Unit
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun loads(): Flow<Load> = textId.flatMapLatest { id ->
        if (id == null) {
            flowOf(Load.Loading)
        } else {
            observeOverview(id).map { overview -> overview?.let(Load::Loaded) ?: Load.Missing }
        }
    }

    /**
     * El capítulo que se abre o se cierra. Lo que hay desplegado ahora puede venir del estado o
     * ser el que la ficha abrió sola: se lee de lo que se está pintando, que es lo que el usuario ve.
     */
    private fun toggleChapter(chapterId: String) {
        panel.update { open ->
            val current = open.expanded
                ?: uiState.value.content?.chapters.orEmpty().filter { it.expanded }.map { it.id }.toSet()
            open.copy(expanded = if (chapterId in current) current - chapterId else current + chapterId)
        }
    }

    /** Un género elegido a mano se guarda como del usuario, aunque sea el que ya había (docs/10 §71b). */
    private fun setGenre(intent: TextDetailIntent.ChangeGenre) {
        val id = textId.value ?: return
        panel.update { it.copy(genrePickerOpen = false) }
        viewModelScope.launch { changeGenre(id, intent.genre) }
    }

    private fun loadNotes() {
        val id = textId.value ?: return
        viewModelScope.launch {
            val notes = texts.notes(id)
            panel.update { it.copy(notes = notes) }
        }
    }

    private fun remove() {
        val id = textId.value ?: return
        viewModelScope.launch {
            val removal = removeText(id)
            panel.update { it.copy(removeAsked = false, removedMessage = removalMessage(removal)) }
        }
    }

    /**
     * Los textos de la fase 1 se guardaron sin trozos: se trocean con los ajustes vigentes y se
     * abre el primero (`EnsureSegments`).
     */
    private fun prepareSegments() {
        val id = textId.value ?: return
        panel.update { it.copy(preparing = true) }
        viewModelScope.launch {
            val segments = ensureSegments(id)
            panel.update { it.copy(preparing = false) }
            segments.firstOrNull()?.let { _opened.emit(it.id) }
        }
    }

    /** Lo que está abierto o en marcha en la pantalla, y que no sale de la base de datos. */
    private data class Panel(
        val expanded: Set<String>? = null,
        val genrePickerOpen: Boolean = false,
        val notes: List<String>? = null,
        val removeAsked: Boolean = false,
        val removedMessage: Int? = null,
        val preparing: Boolean = false,
    )

    /** Mientras no hay texto que mirar no se sabe si falta: son tres cosas distintas. */
    private sealed interface Load {
        data object Loading : Load

        data object Missing : Load

        data class Loaded(val overview: TextOverview) : Load
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
