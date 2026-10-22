package app.lectio.feature.library

import androidx.annotation.StringRes
import app.lectio.core.model.TextGenre
import app.lectio.core.ui.cover.CoverArt
import app.lectio.core.ui.cover.CoverUi
import app.lectio.domain.ReadingReservation
import app.lectio.domain.Shelf
import java.time.LocalDate

/**
 * Los estados de ejemplo de la lista de la biblioteca, en un sitio: los usan las previsualizaciones y las capturas de
 * Roborazzi (docs/10 §156b), así que lo que se revisa en el IDE es exactamente lo que compara el CI. Los de la ficha
 * están en `DetailSamples`.
 *
 * Son los de las maquetas aprobadas («Biblioteca en lista» y «El corpus aparte»), con lo que la capa E cambió de ellas:
 * «Sin serie» solo en un EPUB (G645) y la comprensión del corpus en porcentaje con seis ítems (G647). Todo es fijo
 * —ninguna fecha «ahora», ningún sorteo—: una captura que cambia sola no vale para comparar.
 */
// Datos de ejemplo: los números son el ejemplo mismo —el capítulo 7 de 18, el 38 %— y ponerles nombre no diría nada
// que no diga el sitio donde están.
@Suppress("MagicNumber")
internal object LibrarySamples {

    /** «Libros» con tres que se están leyendo, «Leyendo» por defecto y dos nuevos en la carpeta vigilada. */
    fun books() = LibraryUiState(
        loading = false,
        chips = listOf(
            ShelfChip(Shelf.READING, count = 3, selected = true),
            ShelfChip(Shelf.TO_READ, count = 4, selected = false),
            ShelfChip(Shelf.READ, count = 2, selected = false),
        ),
        shelf = Shelf.READING,
        books = listOf(
            reading(
                id = "trafalgar",
                title = "Trafalgar",
                author = "Benito Pérez Galdós",
                series = SeriesLabel("Episodios nacionales", 1.0),
                format = R.string.library_source_epub,
                where = BookWhere.Chapter(7, 18),
                percent = 38,
                lastRead = LastRead.Today,
            ),
            reading(
                id = "regenta",
                title = "La Regenta",
                author = "Leopoldo Alas «Clarín»",
                series = null,
                format = R.string.library_source_epub,
                where = BookWhere.Chapter(12, 30),
                percent = 41,
                lastRead = LastRead.DaysAgo(1),
            ),
            reading(
                id = "pazos",
                title = "Los pazos de Ulloa",
                author = "Emilia Pardo Bazán",
                series = null,
                format = R.string.library_source_pdf,
                where = BookWhere.Chapter(3, 30),
                percent = 9,
                lastRead = LastRead.DaysAgo(4),
            ),
        ),
        watched = WatchedBanner.Fresh(folder = "Libros", count = 2, truncated = false),
        folder = FolderChoice.Watching("Libros"),
    )

    /**
     * «Corpus»: los textos por género —en el orden del enum— y título, con dos reservados para la línea base, uno
     * empezado y uno leído con la comprensión de su primera lectura.
     */
    fun corpus() = LibraryUiState(
        loading = false,
        tab = LibraryTab.CORPUS,
        corpus = listOf(
            corpusRow("nar-001", "El pan de la calle del Pozo", TextGenre.NARRATIVA_SENCILLA, CorpusRowState.Unread),
            corpusRow("nar-004", "La silla de la cocina", TextGenre.NARRATIVA_SENCILLA, BASELINE),
            corpusRow("div-002", "Afinar una campana", TextGenre.DIVULGACION, BASELINE),
            corpusRow("div-001", "El terreno que baja", TextGenre.DIVULGACION, CorpusRowState.Unread),
            corpusRow("div-003", "La junta que ya no está", TextGenre.DIVULGACION, CorpusRowState.Started),
            corpusRow(
                "div-005",
                "Por qué el puente se hiela primero",
                TextGenre.DIVULGACION,
                CorpusRowState.Read(ReadingScore.Percent(83)),
            ),
            corpusRow(
                "ens-001",
                "Lo que un muro roto todavía no ha contestado",
                TextGenre.ENSAYO,
                CorpusRowState.Unread,
            ),
            corpusRow("not-001", "El puente de la Barca vuelve a abrirse", TextGenre.NOTICIAS, CorpusRowState.Unread),
        ),
    )

    /** Recién instalada: ningún libro propio, el vacío dentro de «Libros» y las pestañas a la vista (G674). */
    fun empty() = LibraryUiState(loading = false, empty = LibraryEmpty.NO_BOOKS)

    /**
     * La tableta (G659, la maqueta «Tableta biblioteca y ficha»): «Todos» elegido, con los cuatro chips sin cuenta
     * (G642), nueve libros de los tres estantes en la rejilla y «Trafalgar» elegido, que es la ficha de
     * `DetailSamples` al lado.
     */
    fun tablet() = LibraryUiState(
        loading = false,
        chips = listOf(null, Shelf.READING, Shelf.TO_READ, Shelf.READ).map { ShelfChip(it, null, it == null) },
        shelf = null,
        books = listOf(
            reading(
                id = "trafalgar",
                title = "Trafalgar",
                author = GALDOS,
                series = SeriesLabel("Episodios nacionales", 1.0),
                format = R.string.library_source_epub,
                where = BookWhere.Chapter(7, 18),
                percent = 38,
                lastRead = LastRead.Today,
            ),
            reading(
                id = "regenta",
                title = "La Regenta",
                author = "Leopoldo Alas «Clarín»",
                series = null,
                format = R.string.library_source_epub,
                where = BookWhere.Chapter(12, 30),
                percent = 41,
                lastRead = LastRead.DaysAgo(1),
            ),
            reading(
                id = "pazos",
                title = "Los pazos de Ulloa",
                author = "Emilia Pardo Bazán",
                series = null,
                format = R.string.library_source_pdf,
                where = BookWhere.Chapter(3, 30),
                percent = 9,
                lastRead = LastRead.DaysAgo(4),
            ),
            other("fortunata", "Fortunata y Jacinta", GALDOS, R.string.library_source_epub, BookWhere.ToRead),
            other("corte", "La corte de Carlos IV", GALDOS, R.string.library_source_epub, BookWhere.ToRead),
            other("niebla", "Niebla", "Miguel de Unamuno", R.string.library_source_epub, finished(2026, 9, 14)),
            reading(
                id = "quijote",
                title = "Don Quijote de la Mancha",
                author = "Miguel de Cervantes",
                series = null,
                format = R.string.library_source_epub,
                where = BookWhere.Chapter(1, 52),
                percent = 1,
                lastRead = LastRead.DaysAgo(9),
            ),
            other("marianela", "Marianela", GALDOS, R.string.library_source_pdf, BookWhere.ToRead),
            other("perfecta", "Doña Perfecta", GALDOS, R.string.library_source_epub, finished(2026, 8, 20)),
        ),
        folder = FolderChoice.Watching("Libros"),
        selectedId = "trafalgar",
    )

    @Suppress("LongParameterList") // un parámetro por cosa que la fila enseña
    private fun reading(
        id: String,
        title: String,
        author: String,
        series: SeriesLabel?,
        @StringRes format: Int,
        where: BookWhere,
        percent: Int,
        lastRead: LastRead,
    ) = BookRow(
        id = id,
        cover = CoverUi(title = title, caption = CoverArt.shortAuthor(author), imagePath = null),
        title = title,
        author = author,
        series = series,
        noSeries = series == null && format == R.string.library_source_epub,
        format = format,
        shelf = Shelf.READING,
        where = where,
        percent = percent,
        lastRead = lastRead,
    )

    /** Un libro sin empezar (`ToRead`) o terminado (`Finished`), sin barra ni fecha de última lectura. */
    private fun other(
        id: String,
        title: String,
        author: String,
        @StringRes format: Int,
        where: BookWhere,
    ) = BookRow(
        id = id,
        cover = CoverUi(title = title, caption = CoverArt.shortAuthor(author), imagePath = null),
        title = title,
        author = author,
        series = null,
        noSeries = format == R.string.library_source_epub,
        format = format,
        shelf = if (where is BookWhere.Finished) Shelf.READ else Shelf.TO_READ,
        where = where,
        percent = null,
        lastRead = null,
    )

    /** «Última lectura en sept.»: terminado, con el mes de su última lectura de este año. */
    private fun finished(
        year: Int,
        month: Int,
        day: Int,
    ) = BookWhere.Finished(LocalDate.of(year, month, day).toEpochDay(), sameYear = true)

    private fun corpusRow(
        id: String,
        title: String,
        genre: TextGenre,
        state: CorpusRowState,
    ) = CorpusRow(id = id, title = title, genre = genre, state = state)

    private val BASELINE = CorpusRowState.Reserved(ReadingReservation.BASELINE)
    private const val GALDOS = "Benito Pérez Galdós"
}
