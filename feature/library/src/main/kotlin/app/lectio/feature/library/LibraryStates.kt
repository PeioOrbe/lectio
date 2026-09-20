package app.lectio.feature.library

import app.lectio.domain.LibraryEntry
import app.lectio.domain.LibraryFilter
import java.time.Clock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

/**
 * El estado de la biblioteca, montado a partir de tres fuentes (docs/05 §6).
 *
 * Está aquí y no dentro del ViewModel para poder probarlo con un dominio de mentira: lo que se
 * comprueba es justo el desacoplo entre lo que se elige y lo que se consulta.
 *
 * - **Lo elegido** ([chosen]) va directo al estado. La búsqueda y los chips se pintan con lo que el
 *   usuario acaba de hacer, sin pasar por la base de datos. Cuando el campo de texto se pintaba con
 *   el valor que devolvía la consulta, cada tecla lo repintaba con el texto anterior: así se
 *   pierden y se reordenan letras al escribir deprisa, y se rompe la composición del teclado.
 * - **La lista** sale de [library], con el filtro retrasado [LibraryPresentation.searchDebounceMillis]
 *   mientras se escribe: una consulta por palabra en lugar de una por tecla. El retraso es cero
 *   cuando no hay búsqueda, para que la primera carga, los chips y «quitar los filtros» no esperen.
 * - Cada emisión lleva el filtro con el que se sacó ([LibraryUiState.appliedFilters]), que es con el
 *   que se decide si lo que falta es importar un texto o quitar filtros.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
internal fun libraryStates(
    chosen: Flow<LibraryFilters>,
    panels: Flow<LibraryPanels>,
    clock: Clock,
    presentation: LibraryPresentation = LibraryPresentation.DEFAULT,
    library: (LibraryFilter) -> Flow<List<LibraryEntry>>,
): Flow<LibraryUiState> {
    val listed = chosen
        .debounce { filters -> if (filters.query.isBlank()) 0L else presentation.searchDebounceMillis }
        .flatMapLatest { applied -> library(applied.toDomain(presentation)).map { applied to it } }
    return combine(chosen, listed, panels) { current, (applied, entries), panel ->
        val instant = clock.instant()
        LibraryUiState(
            loading = false,
            filters = current,
            appliedFilters = applied,
            items = entries.map { it.toItem(instant, clock.zone, presentation) },
            filtersExpanded = panel.filtersExpanded,
            addOptionsOpen = panel.addOptionsOpen,
        )
    }
}
