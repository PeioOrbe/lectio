package app.lectio.feature.library

import androidx.annotation.StringRes
import app.lectio.core.model.TextGenre
import app.lectio.core.ui.cover.CoverArt
import app.lectio.core.ui.cover.CoverUi
import app.lectio.domain.ReadingReservation
import app.lectio.domain.Shelf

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

    private fun corpusRow(
        id: String,
        title: String,
        genre: TextGenre,
        state: CorpusRowState,
    ) = CorpusRow(id = id, title = title, genre = genre, state = state)

    private val BASELINE = CorpusRowState.Reserved(ReadingReservation.BASELINE)
}
