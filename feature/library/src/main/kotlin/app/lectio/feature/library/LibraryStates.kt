package app.lectio.feature.library

import app.lectio.domain.BookProgress
import app.lectio.domain.CorpusEntry
import app.lectio.domain.LibraryEntry
import app.lectio.domain.LibraryFilter
import app.lectio.domain.Shelf
import app.lectio.domain.Shelves
import app.lectio.domain.WatchedScan
import app.lectio.domain.shelf
import java.time.Clock
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn

/**
 * De dónde sale lo que la biblioteca enseña. En la app son los casos de uso, ya con su `catch`; en las pruebas, flujos
 * a mano. Todo lo que no es la lista tiene un valor por defecto vacío, para probar una parte sin montar las demás.
 *
 * - [library]: `ObserveLibrary` con el filtro del dominio.
 * - [corpus]: `ObserveCorpus` sobre la biblioteca ya filtrada (G647).
 * - [progress]: `ObserveBookProgress(id, countApart = false)` de un libro de «Leyendo» (G644).
 * - [covers]: las portadas reales encontradas, por `contentHash` (G666).
 * - [folder]: la última revisión de la carpeta y lo visto (G673).
 * - [onEntries]: cada emisión de la biblioteca, para que el ViewModel pida las portadas que no ha pedido nunca.
 */
internal class LibrarySources(
    val library: (LibraryFilter) -> Flow<List<LibraryEntry>>,
    val corpus: (List<LibraryEntry>) -> Flow<List<CorpusEntry>> = { flowOf(emptyList()) },
    val progress: (textId: String) -> Flow<BookProgress?> = { flowOf(null) },
    val covers: Flow<Map<String, String>> = flowOf(emptyMap()),
    val folder: Flow<FolderSnapshot> = flowOf(FolderSnapshot()),
    val onEntries: (List<LibraryEntry>) -> Unit = {},
)

/** La carpeta vigilada tal como la ve la lista: la última revisión (null sin ninguna) y lo visto. */
internal data class FolderSnapshot(
    val scan: WatchedScan? = null,
    val seen: Set<String> = emptySet(),
)

/** El reloj (con la zona del dispositivo: «hoy» es el día del usuario), el idioma de los nombres y los números. */
internal data class LibraryEnv(
    val clock: Clock,
    val locale: Locale,
    val presentation: LibraryPresentation = LibraryPresentation.DEFAULT,
)

/**
 * El estado de la biblioteca (docs/05 §6, capa E), montado a partir de lo elegido, lo abierto y [sources]. Está aquí
 * y no dentro del ViewModel para probarlo con un dominio de mentira.
 *
 * - **Lo elegido** ([chosen]) va directo al estado. La búsqueda y los filtros se pintan con lo que el usuario acaba de
 *   hacer, sin pasar por la base de datos: cuando el campo se pintaba con el valor que devolvía la consulta, cada
 *   tecla lo repintaba con el texto anterior y se perdían y reordenaban letras.
 * - **La lista** sale de `library`, con el filtro retrasado [LibraryPresentation.searchDebounceMillis] mientras se
 *   escribe: una consulta por palabra en lugar de una por tecla. Sin búsqueda el retraso es cero. Se comparte en
 *   [scope]: la miran el estado, el corpus y los lugares, y es una consulta, no tres.
 * - **El corpus** se vuelve a pedir solo cuando cambian los curados; **los lugares**, solo cuando cambia qué libros
 *   están en «Leyendo» (G644): la biblioteca emite con cada sesión guardada, y rehacer esos flujos en cada emisión
 *   serían cinco consultas por libro y por bloque leído. Los dos empiezan vacíos: la lista no espera por ellos, y un
 *   libro de «Leyendo» sin su lugar dice «Leyendo» sin número.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
internal fun libraryStates(
    chosen: Flow<LibraryFilters>,
    view: Flow<LibraryView>,
    sources: LibrarySources,
    env: LibraryEnv,
    scope: CoroutineScope,
): Flow<LibraryUiState> {
    val listed = chosen
        .debounce { filters -> if (filters.query.isBlank()) 0L else env.presentation.searchDebounceMillis }
        .flatMapLatest { applied ->
            sources.library(applied.toDomain(env.presentation)).map { Listed(applied, it) }
        }
        .onEach { sources.onEntries(it.entries) }
        .shareIn(scope, SharingStarted.WhileSubscribed(), replay = 1)
    val corpus = listed
        .map { listing -> listing.entries.filter { it.text.isCurated } }
        .distinctUntilChanged()
        .flatMapLatest { curated -> sources.corpus(curated) }
        .onStart { emit(emptyList()) }
    val places = listed
        .map { listing -> readingIds(listing.entries) }
        .distinctUntilChanged()
        .flatMapLatest { ids -> placesOf(ids, sources.progress) }
        .onStart { emit(emptyMap()) }
    val extras = combine(corpus, places, sources.covers, sources.folder) { found, at, paths, folder ->
        Extras(found, at, paths, folder)
    }
    return combine(chosen, listed, view, extras) { current, listing, shown, more ->
        val inputs = LibraryInputs(
            chosen = current,
            applied = listing.applied,
            entries = listing.entries,
            corpus = more.corpus,
            places = more.places,
            covers = more.covers,
            watched = more.folder.scan,
            seen = more.folder.seen,
            view = shown,
        )
        LibraryMapping.state(inputs, env.clock.instant(), env.clock.zone, env.locale, env.presentation)
    }.distinctUntilChanged() // el corpus y los lugares arrancan vacíos y vuelven a emitir lo mismo al llegar
}

/** Una emisión de la biblioteca con el filtro con que se sacó. */
private class Listed(
    val applied: LibraryFilters,
    val entries: List<LibraryEntry>,
)

private class Extras(
    val corpus: List<CorpusEntry>,
    val places: Map<String, BookProgress>,
    val covers: Map<String, String>,
    val folder: FolderSnapshot,
)

/** Los libros propios de «Leyendo», los únicos que dicen su lugar (G644). */
private fun readingIds(entries: List<LibraryEntry>): List<String> =
    Shelves.own(entries).filter { it.shelf == Shelf.READING }.map { it.text.id }

/** El lugar de cada uno de [ids], uno por libro; el que todavía no se sabe (o no se pudo leer), fuera. */
private fun placesOf(
    ids: List<String>,
    progress: (String) -> Flow<BookProgress?>,
): Flow<Map<String, BookProgress>> = if (ids.isEmpty()) {
    flowOf(emptyMap())
} else {
    combine(ids.map { id -> progress(id).map { id to it } }) { pairs ->
        pairs.mapNotNull { (id, place) -> place?.let { id to it } }.toMap()
    }
}
