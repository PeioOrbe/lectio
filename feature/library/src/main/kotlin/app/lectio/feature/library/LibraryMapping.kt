package app.lectio.feature.library

import app.lectio.core.model.TextSource
import app.lectio.core.ui.cover.CoverArt
import app.lectio.core.ui.cover.CoverUi
import app.lectio.domain.AuthorGroup
import app.lectio.domain.BookProgress
import app.lectio.domain.CorpusEntry
import app.lectio.domain.CorpusState
import app.lectio.domain.LibraryEntry
import app.lectio.domain.SeriesGroup
import app.lectio.domain.Shelf
import app.lectio.domain.ShelfCounts
import app.lectio.domain.Shelves
import app.lectio.domain.WatchedScan
import app.lectio.domain.chapterNumber
import app.lectio.domain.fresh
import app.lectio.domain.readPastSuggestion
import app.lectio.domain.shelf
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** Qué estante se ve (G642): el de por defecto, o el que eligió el usuario (null = todos). */
internal sealed interface ShelfChoice {
    data object Default : ShelfChoice

    data class Chosen(val shelf: Shelf?) : ShelfChoice
}

/** Lo que está abierto o elegido en la pantalla y no sale de la base. Lo guarda el ViewModel. */
internal data class LibraryView(
    /** La tableta (G642): cuatro chips sin cuenta y «Todos» por defecto. Lo pone la ruta de la tableta (E4). */
    val wide: Boolean = false,
    val tab: LibraryTab = LibraryTab.BOOKS,
    val shelf: ShelfChoice = ShelfChoice.Default,
    /** El grupo pedido; se enseña si existe en la pestaña que se ve. */
    val group: LibraryGroup? = null,
    /**
     * La elección explícita de la tableta (G659): manda aunque el libro ya no esté en lo que se ve —tras «Quitar», el
     * panel enseña su aviso hasta «Volver a la biblioteca»—; null, el primero de lo que se ve.
     */
    val selectedId: String? = null,
    val searchOpen: Boolean = false,
    val filtersOpen: Boolean = false,
    val addOptionsOpen: Boolean = false,
    val watchedOpen: Boolean = false,
    val notice: LibraryNotice? = null,
)

/** Todo lo que entra al mapeo, junto (detekt `LongParameterList`). */
internal data class LibraryInputs(
    /** Lo que el usuario acaba de elegir. */
    val chosen: LibraryFilters,
    /** Con qué se sacó [entries]. */
    val applied: LibraryFilters,
    /** La biblioteca ya filtrada (`ObserveLibrary`), lo último leído o importado primero. */
    val entries: List<LibraryEntry>,
    /** Los curados de [entries], con su estado (`ObserveCorpus`). */
    val corpus: List<CorpusEntry>,
    /** El lugar de cada libro de «Leyendo», por `textId` (G644); el que falta, sin lugar todavía. */
    val places: Map<String, BookProgress>,
    /** `contentHash` → ruta de la portada real (G666). */
    val covers: Map<String, String>,
    /** La última revisión de la carpeta; null mientras no ha terminado ninguna. */
    val watched: WatchedScan?,
    /** Los documentos de la carpeta ya importados o descartados. */
    val seen: Set<String>,
    val view: LibraryView,
)

/**
 * Todo lo que decide la lista (§3.2–§3.4), puro: sin Compose, sin base y sin reloj propio, para probarlo entero en
 * `LibraryMappingTest`.
 *
 * - **«Libros»** son los propios ([Shelves.own]): los curados van a «Corpus». Las cuentas de los chips son las de lo
 *   filtrado. El estante por defecto, en el móvil, es «Leyendo» si hay alguno y no se busca; si no, todos (G642).
 * - **Cada fila** dice dónde va el libro con la misma fuente y la misma regla P1 que la ficha (G643, G644): con trozos
 *   leídos detrás del marcador, «N de M trozos» y sin barra; si no, el capítulo como ordinal, o el porcentaje.
 * - **«Autores»** y **«Series»** agrupan con la clave de [Shelves.keyOf]; uno abierto enseña sus libros de todos los
 *   estantes. **«Corpus»** dice de cada curado su estado y, leído, la comprensión de su primera lectura (G647).
 * - **El aviso de la carpeta** dice los nuevos contra lo visto, sin recorrer otra vez (G673).
 */
internal object LibraryMapping {
    fun state(
        inputs: LibraryInputs,
        now: Instant,
        zone: ZoneId,
        locale: Locale,
        presentation: LibraryPresentation = LibraryPresentation.DEFAULT,
    ): LibraryUiState {
        val view = inputs.view
        val own = Shelves.own(inputs.entries)
        val counts = Shelves.counts(own)
        val shelf = shownShelf(view, counts, searching = inputs.applied.query.isNotBlank())
        val authors = Shelves.authors(own, locale)
        val series = Shelves.series(own, locale)
        val open = openGroup(view, authors, series)
        val rows = RowMaker(inputs, now, zone, presentation)
        val books = when {
            open != null -> open.second.map(rows::of)
            view.tab == LibraryTab.BOOKS -> own.filter { shelf == null || it.shelf == shelf }.map(rows::of)
            else -> emptyList()
        }
        val corpus = inputs.corpus.map { it.toRow() }
        val filtering = inputs.applied.active
        val empty = when (view.tab) {
            LibraryTab.BOOKS -> booksEmpty(books, own, filtering)
            LibraryTab.AUTHORS -> groupsEmpty(open != null || authors.isNotEmpty(), filtering, LibraryEmpty.NO_AUTHORS)
            LibraryTab.SERIES -> groupsEmpty(open != null || series.isNotEmpty(), filtering, LibraryEmpty.NO_SERIES)
            LibraryTab.CORPUS -> LibraryEmpty.NO_MATCHES.takeIf { corpus.isEmpty() && filtering }
        }
        return LibraryUiState(
            loading = false,
            tab = view.tab,
            filters = inputs.chosen,
            appliedFilters = inputs.applied,
            chips = if (empty == LibraryEmpty.NO_BOOKS) emptyList() else chipsOf(view.wide, counts, shelf),
            shelf = shelf,
            books = books,
            group = open?.first,
            authors = authors.map { GroupRow(LibraryGroup.Author(it.key, it.name), it.books.size) },
            series = series.map { GroupRow(LibraryGroup.Series(it.key, it.name), it.books.size) },
            corpus = corpus,
            empty = empty,
            watched = bannerOf(inputs.watched, inputs.seen),
            watchedSheet = sheetOf(inputs.watched, inputs.seen).takeIf { view.watchedOpen },
            folder = folderOf(inputs.watched),
            searchOpen = view.searchOpen,
            filtersOpen = view.filtersOpen,
            addOptionsOpen = view.addOptionsOpen,
            notice = view.notice,
            selectedId = selectedOf(view, open != null, books, corpus),
        )
    }

    /**
     * G659, la ficha al lado: en la tableta, lo elegido a propósito, esté o no en lo que se ve; si no, el primero de lo
     * que se ve —un libro de «Libros» o del grupo abierto, o un texto del corpus—; en «Autores» y «Series» sin grupo,
     * ninguno. En el móvil no hay panel.
     */
    private fun selectedOf(
        view: LibraryView,
        groupOpen: Boolean,
        books: List<BookRow>,
        corpus: List<CorpusRow>,
    ): String? = when {
        !view.wide -> null
        view.selectedId != null -> view.selectedId
        groupOpen || view.tab == LibraryTab.BOOKS -> books.firstOrNull()?.id
        view.tab == LibraryTab.CORPUS -> corpus.firstOrNull()?.id
        else -> null
    }

    /** G642: lo elegido manda; por defecto, en el móvil, «Leyendo» si hay alguno y no se busca; si no, todos. */
    private fun shownShelf(
        view: LibraryView,
        counts: ShelfCounts,
        searching: Boolean,
    ): Shelf? = when (val choice = view.shelf) {
        is ShelfChoice.Chosen -> choice.shelf
        ShelfChoice.Default -> Shelf.READING.takeIf { !view.wide && !searching && counts.reading > 0 }
    }

    /** G642: en el móvil, los tres estantes con su cuenta; en la tableta, «Todos» y los tres, sin cuenta. */
    private fun chipsOf(
        wide: Boolean,
        counts: ShelfCounts,
        shown: Shelf?,
    ): List<ShelfChip> = if (wide) {
        listOf(null, Shelf.READING, Shelf.TO_READ, Shelf.READ).map { ShelfChip(it, count = null, it == shown) }
    } else {
        SHELVES.map { ShelfChip(it, counts.of(it), it == shown) }
    }

    /**
     * El grupo abierto, si es de la pestaña que se ve y todavía existe (G646): uno que ya no está —se quitó su último
     * libro, o la búsqueda lo deja fuera— vuelve a la lista de grupos, sin enseñar un grupo vacío.
     */
    private fun openGroup(
        view: LibraryView,
        authors: List<AuthorGroup>,
        series: List<SeriesGroup>,
    ): Pair<LibraryGroup, List<LibraryEntry>>? = when (val group = view.group) {
        is LibraryGroup.Author -> authors.takeIf { view.tab == LibraryTab.AUTHORS }
            ?.firstOrNull { it.key == group.key }
            ?.let { LibraryGroup.Author(it.key, it.name) to it.books }
        is LibraryGroup.Series -> series.takeIf { view.tab == LibraryTab.SERIES }
            ?.firstOrNull { it.key == group.key }
            ?.let { LibraryGroup.Series(it.key, it.name) to it.books }
        null -> null
    }

    private val SHELVES = listOf(Shelf.READING, Shelf.TO_READ, Shelf.READ)
}

/**
 * Las filas de «Libros» y de un grupo (§3.3): cada una con su portada, su lugar y, leyendo, cuándo. El lugar sale del
 * `BookProgress` del libro (G644), el mismo que leen la ficha y el inicio.
 */
private class RowMaker(
    private val inputs: LibraryInputs,
    private val now: Instant,
    private val zone: ZoneId,
    private val presentation: LibraryPresentation,
) {
    fun of(entry: LibraryEntry): BookRow {
        val text = entry.text
        val shelf = entry.shelf
        val progress = inputs.places[text.id].takeIf { shelf == Shelf.READING }
        val where = whereOf(entry, shelf, progress)
        val author = text.author?.trim()?.takeIf { it.isNotEmpty() }
        val series = text.series?.trim()?.takeIf { it.isNotEmpty() }
        return BookRow(
            id = text.id,
            cover = CoverUi(
                title = text.title,
                caption = author?.let(CoverArt::shortAuthor),
                imagePath = inputs.covers[text.contentHash],
            ),
            title = text.title,
            author = author,
            series = series?.let { SeriesLabel(it, text.seriesIndex) },
            noSeries = series == null && text.source == TextSource.EPUB,
            format = sourceLabel(text.source),
            shelf = shelf,
            where = where,
            percent = progress?.place?.percent?.takeIf { where is BookWhere.Chapter || where is BookWhere.Percent },
            lastRead = if (shelf == Shelf.READING) lastReadOf(entry.lastReadAt, now, zone, presentation) else null,
        )
    }

    private fun whereOf(
        entry: LibraryEntry,
        shelf: Shelf,
        progress: BookProgress?,
    ): BookWhere = when (shelf) {
        Shelf.TO_READ -> BookWhere.ToRead
        Shelf.READ -> finishedWhere(entry)
        Shelf.READING -> readingWhere(entry, progress)
    }

    /**
     * G643, en el orden de la ficha: leído entero antes de los trozos; sin lugar todavía, «Leyendo» y ningún número
     * sacado de otra cuenta; con trozos leídos detrás del marcador, «N de M trozos»; el capítulo como ordinal; y, sin
     * capítulos con título, el porcentaje.
     */
    private fun readingWhere(
        entry: LibraryEntry,
        progress: BookProgress?,
    ): BookWhere {
        val place = progress?.place
        return when {
            entry.readWholeBeforeChunks && entry.chunksRead == 0 -> BookWhere.ReadBeforeChunks
            progress == null -> BookWhere.Reading
            progress.overview.readPastSuggestion ->
                BookWhere.Chunks(read = progress.overview.chunksRead, of = progress.overview.chunkCount)
            place == null -> BookWhere.Reading
            else -> progress.chapterNumber()?.let { BookWhere.Chapter(it.number, it.of) }
                ?: BookWhere.Percent(place.percent)
        }
    }

    /**
     * «Última lectura en sept.» (G643): el mes del último comienzo de una lectura, que no es el día en que se terminó;
     * con el año si no es este.
     */
    private fun finishedWhere(entry: LibraryEntry): BookWhere {
        val day = entry.lastReadAt?.atZone(zone)?.toLocalDate()
        return BookWhere.Finished(
            epochDay = day?.toEpochDay(),
            sameYear = day == null || day.year == now.atZone(zone).year,
        )
    }
}

/** G647: un reservado dice para qué y no ofrece «Medir»; leído, la comprensión de su primera lectura. */
private fun CorpusEntry.toRow(): CorpusRow = CorpusRow(
    id = text.id,
    title = text.title,
    genre = text.genre,
    state = reservation?.let { CorpusRowState.Reserved(it) } ?: when (state) {
        CorpusState.READ -> CorpusRowState.Read(first?.score() ?: ReadingScore.NotMeasured)
        CorpusState.STARTED -> CorpusRowState.Started
        CorpusState.UNREAD -> CorpusRowState.Unread
    },
)

/** G674 en «Libros»: sin libros propios, importar o quitar los filtros; con libros, el estante vacío. */
private fun booksEmpty(
    books: List<BookRow>,
    own: List<LibraryEntry>,
    filtering: Boolean,
): LibraryEmpty? = when {
    books.isNotEmpty() -> null
    own.isNotEmpty() -> LibraryEmpty.EMPTY_SHELF
    filtering -> LibraryEmpty.NO_MATCHES
    else -> LibraryEmpty.NO_BOOKS
}

/** G674 en «Autores» y «Series»: con filtros, que no coincide ninguno; sin ellos, que ningún libro tiene [none]. */
private fun groupsEmpty(
    any: Boolean,
    filtering: Boolean,
    none: LibraryEmpty,
): LibraryEmpty? = when {
    any -> null
    filtering -> LibraryEmpty.NO_MATCHES
    else -> none
}

/**
 * El aviso de la carpeta (§3.4): con nuevos, cuántos y, si el recorrido se cortó, el tope; sin nuevos y cortado, solo
 * el tope; perdida, que ya no se puede leer; sin carpeta o sin nada que decir, ninguno.
 */
private fun bannerOf(
    scan: WatchedScan?,
    seen: Set<String>,
): WatchedBanner? = when (scan) {
    is WatchedScan.Found -> {
        val fresh = scan.fresh(seen)
        when {
            fresh.isNotEmpty() -> WatchedBanner.Fresh(scan.folderName, fresh.size, scan.truncated)
            scan.truncated -> WatchedBanner.Truncated(scan.folderName)
            else -> null
        }
    }
    WatchedScan.Lost -> WatchedBanner.Lost
    WatchedScan.NoFolder, null -> null
}

/** Los nuevos de la hoja, en el orden del recorrido; vacía si no queda ninguno o la carpeta no se lee. */
private fun sheetOf(
    scan: WatchedScan?,
    seen: Set<String>,
): List<WatchedRow> = (scan as? WatchedScan.Found)?.fresh(seen).orEmpty().map { document ->
    WatchedRow(document.documentId, document.uri, document.name, formatOf(document.name))
}

/** La insignia de un nuevo: la extensión de su nombre en mayúsculas, si tiene una de 1 a 4 letras o cifras. */
internal fun formatOf(name: String): String? = name.substringAfterLast('.', missingDelimiterValue = "")
    .takeIf { it.length in 1..MAX_EXTENSION && it.all(Char::isLetterOrDigit) }
    ?.uppercase(Locale.ROOT)

private fun folderOf(scan: WatchedScan?): FolderChoice = when (scan) {
    is WatchedScan.Found -> FolderChoice.Watching(scan.folderName)
    WatchedScan.Lost -> FolderChoice.Watching(folder = null)
    WatchedScan.NoFolder, null -> FolderChoice.None
}

/** La extensión más larga que se toma por formato («EPUB»). */
private const val MAX_EXTENSION = 4
