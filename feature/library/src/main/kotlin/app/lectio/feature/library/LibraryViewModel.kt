package app.lectio.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.domain.ObserveLibrary
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/**
 * La lista de la biblioteca (docs/05 §6): los filtros los aplica el dominio —es él quien sabe qué
 * es «sin terminar»— y aquí solo se elige y se traduce a valores de presentación.
 *
 * El montaje del estado está en [libraryStates], que es donde se explica por qué lo elegido y lo
 * consultado viajan por separado.
 */
@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val observeLibrary: ObserveLibrary,
    /** Para decir «hace 3 días». */
    private val clock: Clock,
) : ViewModel() {
    private val presentation = LibraryPresentation.DEFAULT
    private val filters = MutableStateFlow(LibraryFilters())
    private val panels = MutableStateFlow(LibraryPanels())

    val uiState: StateFlow<LibraryUiState> = libraryStates(
        chosen = filters,
        panels = panels,
        // La zona es la del dispositivo y no la del reloj inyectado: «hoy» es el día del usuario.
        clock = clock.withZone(ZoneId.systemDefault()),
        presentation = presentation,
        library = { filter -> observeLibrary(filter) },
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), LibraryUiState())

    fun onIntent(intent: LibraryIntent) {
        when (intent) {
            is LibraryIntent.QueryChanged -> filters.update { it.copy(query = intent.query) }
            is LibraryIntent.ToggleGenre -> filters.update { current ->
                val genres = current.genres
                current.copy(genres = if (intent.genre in genres) genres - intent.genre else genres + intent.genre)
            }
            // El mismo tramo otra vez lo quita: el dominio guarda un solo intervalo de dificultad.
            is LibraryIntent.SelectDifficulty -> filters.update { current ->
                current.copy(difficulty = if (current.difficulty == intent.band) null else intent.band)
            }
            LibraryIntent.ToggleUnfinished -> filters.update { it.copy(unfinishedOnly = !it.unfinishedOnly) }
            LibraryIntent.ClearFilters -> filters.value = LibraryFilters()
            LibraryIntent.ToggleFilters -> panels.update { it.copy(filtersExpanded = !it.filtersExpanded) }
            LibraryIntent.ShowAddOptions -> panels.update { it.copy(addOptionsOpen = true) }
            // Al elegir una de las dos entradas, la hoja se cierra: al volver no estorba.
            LibraryIntent.HideAddOptions, LibraryIntent.ImportFile, LibraryIntent.PasteText ->
                panels.update { it.copy(addOptionsOpen = false) }
            // Los resuelve la navegación, no el estado.
            is LibraryIntent.OpenText, LibraryIntent.Back -> Unit
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
