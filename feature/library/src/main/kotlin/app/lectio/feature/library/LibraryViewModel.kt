package app.lectio.feature.library

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.TextRecord
import app.lectio.domain.CoverLookup
import app.lectio.domain.LibraryEntry
import app.lectio.domain.ObserveBookProgress
import app.lectio.domain.ObserveCorpus
import app.lectio.domain.ObserveLibrary
import app.lectio.domain.Shelves
import app.lectio.domain.WatchedFolder
import app.lectio.domain.WatchedScan
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * La biblioteca (docs/05 §6, capa E de la fase 11): junta la lista, el corpus, el lugar de cada libro que se está
 * leyendo, las portadas reales y la carpeta vigilada, y guarda lo que está abierto. Lo que se enseña lo decide
 * [LibraryMapping]; cómo se juntan los flujos, [libraryStates].
 *
 * - **Los argumentos de `Library`** ([author] y [series], G661) se leen una vez, al crearse: abren la pestaña de ese
 *   autor o esa serie con su grupo. Leerlos en la ruta volvería a abrir el grupo que el usuario cerró cada vez que la
 *   biblioteca se recompone al volver de una ficha.
 * - **La carpeta se revisa** al crearse, al elegir o dejar una carpeta y, al volver a primer plano ([onResumed]), solo
 *   si han pasado [RESCAN_AFTER] desde la última (G673): el Storage Access Framework no tiene consulta recursiva, una
 *   biblioteca de Calibre son cientos de consultas, y `ON_RESUME` llega al volver de cada ficha. Lo que se importa o se
 *   descarta sale del aviso sin recorrer otra vez: los nuevos se recalculan contra lo visto. Una revisión que falla se
 *   registra y deja la anterior; nunca sube a `viewModelScope`.
 * - **Las portadas reales** (G666) se piden para los libros propios, **una vez por `contentHash` en la vida del
 *   ViewModel**, haya o no; la búsqueda va fuera del hilo principal (`AssetCoverLookup`).
 * - Ningún fallo de lectura se lleva el proceso: cada flujo lleva su `catch`, que registra y deja la lista como
 *   estaba, el corpus vacío o el libro sin su lugar.
 */
@HiltViewModel
@Suppress("LongParameterList") // las fuentes de la lista y los dos argumentos de la ruta, cada uno con su nombre
class LibraryViewModel internal constructor(
    observeLibrary: ObserveLibrary,
    observeCorpus: ObserveCorpus,
    observeBookProgress: ObserveBookProgress,
    private val watched: WatchedFolder,
    private val covers: CoverLookup,
    private val clock: Clock,
    /** G661: `Library.author`, leído una vez. */
    author: String?,
    /** G661: `Library.series`, leído una vez. */
    series: String?,
) : ViewModel() {
    @Inject internal constructor(
        observeLibrary: ObserveLibrary,
        observeCorpus: ObserveCorpus,
        observeBookProgress: ObserveBookProgress,
        watched: WatchedFolder,
        covers: CoverLookup,
        clock: Clock,
        savedState: SavedStateHandle,
    ) : this(
        observeLibrary = observeLibrary,
        observeCorpus = observeCorpus,
        observeBookProgress = observeBookProgress,
        watched = watched,
        covers = covers,
        clock = clock,
        author = savedState.get<String>(AUTHOR),
        series = savedState.get<String>(SERIES),
    )

    private val filters = MutableStateFlow(LibraryFilters())
    private val view = MutableStateFlow(initialView(author, series))
    private val scan = MutableStateFlow<WatchedScan?>(null)
    private val coverPaths = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Los `contentHash` por los que ya se ha preguntado (G666). Solo lo toca el colector de [uiState]. */
    private val askedCovers = mutableSetOf<String>()

    private var lastScan: Instant? = null
    private var scanning: Job? = null

    val uiState: StateFlow<LibraryUiState> = libraryStates(
        chosen = filters,
        view = view,
        sources = LibrarySources(
            library = { filter ->
                observeLibrary(filter).catch { failure ->
                    warn("no se pudo leer la biblioteca; la lista se queda como estaba", failure)
                }
            },
            corpus = { curated ->
                observeCorpus(curated).catch {
                    warn("no se pudo leer el corpus", it)
                    emit(emptyList())
                }
            },
            progress = { textId ->
                observeBookProgress(textId, countApart = false).catch {
                    warn("no se pudo leer dónde va un libro; la fila dice «Leyendo» sin número", it)
                    emit(null)
                }
            },
            covers = coverPaths,
            folder = combine(scan, watched.seen.catch { emit(emptySet()) }) { last, seen ->
                FolderSnapshot(last, seen)
            },
            onEntries = ::lookUpCovers,
        ),
        // La zona es la del dispositivo y no la del reloj inyectado: «hoy» es el día del usuario.
        env = LibraryEnv(clock.withZone(ZoneId.systemDefault()), Locale.getDefault()),
        scope = viewModelScope,
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), LibraryUiState())

    init {
        scanFolder(force = true)
    }

    /** La biblioteca vuelve a primer plano: revisa la carpeta si hace [RESCAN_AFTER] de la última (G673). */
    fun onResumed() {
        scanFolder(force = false)
    }

    /**
     * La ruta dice si la ventana es ancha (G642, G659): en la tableta, cuatro chips sin cuenta con «Todos» por
     * defecto y la ficha al lado del libro elegido.
     */
    fun setWide(wide: Boolean) {
        view.update { it.copy(wide = wide) }
    }

    /**
     * La tableta elige [textId] para la ficha al lado (G659), sin navegar, y la elección se respeta aunque el libro
     * deje de estar en lo que se ve: tras «Quitar», el panel sigue con su aviso. null vuelve al primero de lo que se
     * ve, que es lo que hace «Volver a la biblioteca» desde ese aviso.
     */
    fun select(textId: String?) {
        view.update { it.copy(selectedId = textId) }
    }

    /**
     * Los enlaces de autor y serie de la ficha al lado, en la tableta (G661): la pestaña de ese autor o esa serie con
     * su grupo abierto, sin navegar. El libro de la ficha queda elegido: sin eso, el panel saltaría al primero del
     * grupo, que puede ser otro.
     */
    fun showGroup(
        author: String?,
        series: String?,
    ) {
        val target = initialView(author, series)
        val shown = uiState.value.selectedId
        view.update { it.copy(tab = target.tab, group = target.group, selectedId = it.selectedId ?: shown) }
    }

    @Suppress("CyclomaticComplexMethod") // un caso por intent, sin lógica anidada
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
            LibraryIntent.ClearFilters -> filters.value = LibraryFilters()
            LibraryIntent.OpenFilters -> view.update { it.copy(filtersOpen = true) }
            LibraryIntent.CloseFilters -> view.update { it.copy(filtersOpen = false) }
            // Al abrirla se ven todos los estantes (G642); al cerrarla se vacía (G662).
            LibraryIntent.ToggleSearch -> if (view.value.searchOpen) {
                filters.update { it.copy(query = "") }
                view.update { it.copy(searchOpen = false) }
            } else {
                view.update { it.copy(searchOpen = true, shelf = ShelfChoice.Default) }
            }
            is LibraryIntent.SelectTab -> view.update { it.copy(tab = intent.tab, group = null) }
            // El estante que ya se veía, otra vez, enseña todos (G642).
            is LibraryIntent.SelectShelf -> view.update {
                it.copy(shelf = ShelfChoice.Chosen(intent.shelf.takeIf { shelf -> shelf != uiState.value.shelf }))
            }
            is LibraryIntent.OpenGroup -> view.update { it.copy(group = intent.group) }
            LibraryIntent.CloseGroup -> view.update { it.copy(group = null) }
            LibraryIntent.ShowAddOptions -> view.update { it.copy(addOptionsOpen = true) }
            // Al elegir una entrada la hoja se cierra: al volver no estorba.
            LibraryIntent.HideAddOptions, LibraryIntent.ImportFile, LibraryIntent.PasteText,
            LibraryIntent.ChooseFolder,
            -> view.update { it.copy(addOptionsOpen = false) }
            LibraryIntent.ShowWatched -> view.update { it.copy(watchedOpen = true) }
            LibraryIntent.HideWatched, is LibraryIntent.ImportWatched -> view.update { it.copy(watchedOpen = false) }
            LibraryIntent.FolderPickerMissing -> view.update { it.copy(notice = LibraryNotice.NO_FOLDER_PICKER) }
            LibraryIntent.DismissNotice -> view.update { it.copy(notice = null) }
            is LibraryIntent.FolderChosen -> chooseFolder(intent.treeUri)
            LibraryIntent.ForgetFolder -> forgetFolder()
            is LibraryIntent.DismissWatched -> markSeen(listOf(intent.documentId))
            LibraryIntent.DismissAllWatched -> {
                view.update { it.copy(watchedOpen = false) }
                markSeen((scan.value as? WatchedScan.Found)?.readable.orEmpty().map { it.documentId })
            }
            // Los resuelve la ruta: la navegación en el móvil y, en la tableta, [select] (G659).
            is LibraryIntent.OpenText, LibraryIntent.Back -> Unit
        }
    }

    /**
     * Una revisión de la carpeta (lo caro), si no hay otra en marcha y, sin [force], si hace [RESCAN_AFTER] de la
     * última. Con [force] se cancela la que haya: tras elegir otra carpeta, la revisión de la anterior ya no vale.
     */
    private fun scanFolder(force: Boolean) {
        val last = lastScan
        val now = clock.instant()
        val due = last == null || Duration.between(last, now) >= RESCAN_AFTER
        if (!force && (!due || scanning?.isActive == true)) return
        scanning?.cancel()
        lastScan = now
        scanning = viewModelScope.launch {
            attempt("no se pudo revisar la carpeta vigilada; el aviso se queda como estaba") { watched.scan() }
                ?.let { scan.value = it }
        }
    }

    /** G650: vigila la carpeta elegida y la revisa; si el sistema no da el permiso, lo dice y no guarda nada. */
    private fun chooseFolder(treeUri: String) {
        viewModelScope.launch {
            when (attempt("no se pudo guardar la carpeta vigilada") { watched.choose(treeUri) }) {
                true -> scanFolder(force = true)
                false -> view.update { it.copy(notice = LibraryNotice.FOLDER_REFUSED) }
                null -> view.update { it.copy(notice = LibraryNotice.FOLDER_FAILED) }
            }
        }
    }

    /** «Dejar de vigilar» (G650): sin carpeta y sin vistos; la revisión siguiente ya no encuentra ninguna. */
    private fun forgetFolder() {
        view.update { it.copy(addOptionsOpen = false) }
        viewModelScope.launch {
            if (attempt("no se pudo dejar de vigilar la carpeta") { watched.forget() } == null) {
                view.update { it.copy(notice = LibraryNotice.FOLDER_FAILED) }
            }
            scanFolder(force = true)
        }
    }

    /** Descartados (G649, G651), en una escritura; si no se guarda, siguen en el aviso y se dice. */
    private fun markSeen(documentIds: List<String>) {
        if (documentIds.isEmpty()) return
        viewModelScope.launch {
            val saved = attempt("no se pudo dar por vistos documentos de la carpeta") { watched.markSeen(documentIds) }
            if (saved == null) view.update { it.copy(notice = LibraryNotice.WATCHED_NOT_SAVED) }
        }
    }

    /**
     * Pide la portada de los libros propios por los que todavía no se ha preguntado (G666), cada una en su corrutina,
     * sin frenar la emisión de la biblioteca. La que se encuentra entra en [coverPaths] y la lista se vuelve a pintar.
     */
    private fun lookUpCovers(entries: List<LibraryEntry>) {
        Shelves.own(entries).map(LibraryEntry::text)
            .filter { askedCovers.add(it.contentHash) }
            .forEach { text: TextRecord ->
                viewModelScope.launch {
                    attempt("no se pudo mirar la portada de un libro; se pinta la generada") { covers.pathOf(text) }
                        ?.let { path -> coverPaths.update { it + (text.contentHash to path) } }
                }
            }
    }

    internal companion object {
        /** Las claves de `Library(author, series)` en el `SavedStateHandle`: los nombres de sus campos en `:app`. */
        const val AUTHOR = "author"
        const val SERIES = "series"

        /** G673: cuánto tiene que pasar para que volver a primer plano revise otra vez la carpeta. 🟦 */
        val RESCAN_AFTER: Duration = Duration.ofMinutes(5)

        private const val STOP_TIMEOUT_MILLIS = 5_000L
        private const val TAG = "Lectio"

        /** La pestaña y el grupo con que abre `Library(author, series)` (G661); sin ninguno, «Libros». */
        fun initialView(
            author: String?,
            series: String?,
        ): LibraryView = when {
            !author.isNullOrBlank() -> LibraryView(
                tab = LibraryTab.AUTHORS,
                group = LibraryGroup.Author(Shelves.keyOf(author), author),
            )
            !series.isNullOrBlank() -> LibraryView(
                tab = LibraryTab.SERIES,
                group = LibraryGroup.Series(Shelves.keyOf(series), series),
            )
            else -> LibraryView()
        }

        /**
         * [block], sin dejar que un fallo suba a `viewModelScope`: se registra con [what] y da null. La cancelación sí
         * se relanza.
         */
        private suspend fun <T> attempt(
            what: String,
            block: suspend () -> T,
        ): T? = runCatching { block() }
            .onFailure { failure ->
                if (failure is CancellationException) throw failure
                warn(what, failure)
            }
            .getOrNull()

        private fun warn(
            what: String,
            failure: Throwable,
        ) {
            Log.w(TAG, what, failure)
        }
    }
}
