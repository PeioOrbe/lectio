package app.lectio.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.domain.ObserveLibrary
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/**
 * La lista de la biblioteca (docs/05 §6): los filtros los aplica el dominio —es él quien sabe qué
 * es «sin terminar»— y aquí solo se elige y se traduce a valores de presentación.
 *
 * El filtro y la lista viajan juntos por el mismo flujo: si fueran dos, un cambio de filtro podría
 * pintarse un instante con los textos del filtro anterior.
 */
@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val observeLibrary: ObserveLibrary,
    /** Para decir «hace 3 días»; la zona es la del dispositivo, porque «hoy» es el día del usuario. */
    private val clock: Clock,
) : ViewModel() {
    private val presentation = LibraryPresentation.DEFAULT
    private val filters = MutableStateFlow(LibraryFilters())
    private val panels = MutableStateFlow(Panels())

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<LibraryUiState> = combine(
        filters.flatMapLatest { chosen ->
            observeLibrary(chosen.toDomain(presentation)).map { chosen to it }
        },
        panels,
    ) { (chosen, entries), panel ->
        val zone = ZoneId.systemDefault()
        val now = clock.instant()
        LibraryUiState(
            loading = false,
            filters = chosen,
            items = entries.map { it.toItem(now, zone, presentation) },
            filtersExpanded = panel.filtersExpanded,
            addOptionsOpen = panel.addOptionsOpen,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), LibraryUiState())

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

    /** Lo que está abierto en la pantalla y no filtra nada. */
    private data class Panels(
        val filtersExpanded: Boolean = false,
        val addOptionsOpen: Boolean = false,
    )

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
