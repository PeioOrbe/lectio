package app.lectio.feature.library

import androidx.annotation.StringRes
import app.lectio.core.model.TextGenre
import app.lectio.core.ui.cover.CoverUi
import app.lectio.domain.ReadingReservation
import app.lectio.domain.Shelf

/**
 * Lo que la biblioteca pinta (docs/05 §6, capa E de la fase 11, la maqueta «Biblioteca en lista»): cuatro pestañas
 * —«Libros», «Autores», «Series» y «Corpus»—, los estantes de «Libros» con su cuenta, el aviso de la carpeta vigilada
 * y lo que esté abierto encima.
 *
 * Son valores de presentación —etiquetas ya resueltas a recurso, números, portadas— y no objetos del dominio: así la
 * pantalla se prueba y se captura sin base de datos (docs/02 §3.1). Lo decide todo `LibraryMapping`. **Ningún WPM**
 * (CLAUDE.md, regla 2): la lista dice dónde va cada libro, que es un sitio y no un resultado, y el corpus dice la
 * comprensión de su primera lectura sin ninguna velocidad al lado.
 */
data class LibraryUiState(
    val loading: Boolean = true,
    val tab: LibraryTab = LibraryTab.BOOKS,
    /**
     * Lo que el usuario acaba de elegir. Es lo que pintan la búsqueda y los filtros, y se actualiza sin esperar a la
     * base de datos: atar el texto del campo a la respuesta de una consulta es lo que pierde y reordena letras al
     * escribir deprisa.
     */
    val filters: LibraryFilters = LibraryFilters(),
    /** Con qué filtros se sacó lo que se ve. Van unas décimas por detrás de [filters] mientras se escribe. */
    val appliedFilters: LibraryFilters = LibraryFilters(),
    /** Los chips de los estantes (G642); vacíos sin libros propios. */
    val chips: List<ShelfChip> = emptyList(),
    /** El estante que se ve en «Libros» (G642); null = todos. */
    val shelf: Shelf? = null,
    /** Los libros de «Libros» con [shelf], o los del [group] abierto. */
    val books: List<BookRow> = emptyList(),
    /** El autor o la serie abiertos dentro de su pestaña (G646); null en la lista de grupos. */
    val group: LibraryGroup? = null,
    val authors: List<GroupRow> = emptyList(),
    val series: List<GroupRow> = emptyList(),
    val corpus: List<CorpusRow> = emptyList(),
    /** G674: qué vacío enseña la pestaña que se ve; null si tiene algo que enseñar. */
    val empty: LibraryEmpty? = null,
    /** El aviso de la carpeta vigilada, solo en «Libros» (§3.4); null sin nada que decir. */
    val watched: WatchedBanner? = null,
    /** La hoja de los nuevos de la carpeta; null = cerrada, vacía = abierta y sin nada que importar ya. */
    val watchedSheet: List<WatchedRow>? = null,
    /** Qué ofrece «Añadir» sobre la carpeta: vigilar una, o cambiar y dejar la que hay. */
    val folder: FolderChoice = FolderChoice.None,
    /** El campo de búsqueda, desplegado bajo la barra (G662). */
    val searchOpen: Boolean = false,
    /** La hoja «Filtrar» (G662). */
    val filtersOpen: Boolean = false,
    /** La hoja «Añadir». */
    val addOptionsOpen: Boolean = false,
    /** Lo que salió mal en algo que se pidió (elegir la carpeta, descartar un nuevo), hasta que se cierra. */
    val notice: LibraryNotice? = null,
    /**
     * El texto de la ficha al lado, en la tableta (G659): el elegido, o el primero de lo que se ve; null sin nada que
     * enseñar —el panel dice «Elige un libro»— y siempre en el móvil, que no tiene panel.
     */
    val selectedId: String? = null,
)

/** Las pestañas de la biblioteca, en este orden. */
enum class LibraryTab { BOOKS, AUTHORS, SERIES, CORPUS }

/** Un autor o una serie abiertos dentro de su pestaña (G646). [key] es `Shelves.keyOf` del nombre. */
sealed interface LibraryGroup {
    val key: String
    val name: String

    data class Author(
        override val key: String,
        override val name: String,
    ) : LibraryGroup

    data class Series(
        override val key: String,
        override val name: String,
    ) : LibraryGroup
}

/**
 * Un chip de estante (G642). [shelf] null es «Todos» (la tableta); [count] null, sin cuenta (la tableta), y con ella
 * «Leyendo · 3» (el móvil).
 */
data class ShelfChip(
    val shelf: Shelf?,
    val count: Int?,
    val selected: Boolean,
)

/** G674: qué vacío enseña la pestaña que se ve. Va dentro de la pestaña: las pestañas siguen. */
enum class LibraryEmpty {
    /** Ningún libro propio y ningún filtro: importar, pegar o vigilar una carpeta. */
    NO_BOOKS,

    /** Hay libros, pero ninguno en el estante elegido. */
    EMPTY_SHELF,

    /** Con búsqueda o filtros, nada en esta pestaña: quitar los filtros. */
    NO_MATCHES,

    /** Ningún libro tiene autor. */
    NO_AUTHORS,

    /** Ningún libro tiene serie. */
    NO_SERIES,
}

/**
 * Lo que el usuario ha elegido filtrar: búsqueda por título y autor (docs/10 §72a), géneros (varios a la vez) y un
 * tramo de dificultad. «Sin terminar» se fue con la capa E: lo sustituyen los estantes (G642).
 */
data class LibraryFilters(
    val query: String = "",
    val genres: Set<TextGenre> = emptySet(),
    val difficulty: DifficultyBand? = null,
) {
    val active: Boolean get() = query.isNotBlank() || genres.isNotEmpty() || difficulty != null
}

/** Un libro de la lista, ya traducido a lo que se pinta (§3.3). */
data class BookRow(
    val id: String,
    /** La portada, con el autor corto en el pie (G640). */
    val cover: CoverUi,
    val title: String,
    val author: String?,
    /** «Episodios nacionales · 1». */
    val series: SeriesLabel?,
    /** «Sin serie»: solo un EPUB sin serie (G645); de un PDF o un texto pegado no se sabe. */
    val noSeries: Boolean,
    /** EPUB, PDF, TXT, Markdown o Pegado (`sourceLabel`). */
    @StringRes val format: Int,
    val shelf: Shelf,
    val where: BookWhere,
    /** La barra de la portada (G643): el porcentaje de la ficha, solo leyendo, con lugar y sin trozos leídos detrás. */
    val percent: Int?,
    /** Cuándo fue la última lectura, solo leyendo. */
    val lastRead: LastRead?,
)

/** La línea del lugar de una fila (G643), en el orden en que se decide. */
sealed interface BookWhere {
    /** Leyendo, sin su lugar todavía (o no se pudo leer): «Leyendo», sin número inventado. */
    data object Reading : BookWhere

    /** «Cap. 7 de 18»: el ordinal del capítulo del marcador entre los que tienen título. */
    data class Chapter(
        val number: Int,
        val of: Int,
    ) : BookWhere

    /** Sin capítulos con título: el porcentaje del marcador, el mismo de la ficha. */
    data class Percent(val value: Int) : BookWhere

    /** Con trozos leídos detrás del marcador: «9 de 10 trozos», sin barra ni capítulo (P1). */
    data class Chunks(
        val read: Int,
        val of: Int,
    ) : BookWhere

    /** Leído entero antes de que existieran los trozos, como lo dice la ficha. */
    data object ReadBeforeChunks : BookWhere

    data object ToRead : BookWhere

    /** «Última lectura en sept.»; [sameYear] false añade el año; [epochDay] null, «Leído». */
    data class Finished(
        val epochDay: Long?,
        val sameYear: Boolean,
    ) : BookWhere
}

/**
 * La última lectura como se dice (docs/05 §6): hoy, hace tantos días mientras sea reciente —«Ayer» es hace uno—, y
 * su fecha cuando ya no lo es. Ausente —null— no es «hace mucho»: es que no se ha leído nunca.
 */
sealed interface LastRead {
    data object Today : LastRead

    data class DaysAgo(val days: Int) : LastRead

    /** Días desde la época; la pantalla lo formatea con la configuración regional. */
    data class OnDate(val epochDay: Long) : LastRead
}

/** Un autor o una serie de su pestaña, con cuántos libros tiene. */
data class GroupRow(
    val group: LibraryGroup,
    val count: Int,
)

/** Un texto del corpus (G647), con su género para la barra de color y su estado. */
data class CorpusRow(
    val id: String,
    val title: String,
    val genre: TextGenre,
    val state: CorpusRowState,
)

sealed interface CorpusRowState {
    data object Unread : CorpusRowState

    data object Started : CorpusRowState

    /**
     * Leído, con la comprensión de su primera lectura si fue ella la que lo terminó; si no se midió o no fue ella,
     * [ReadingScore.NotMeasured]: «leído · comprensión sin medir» (G647).
     */
    data class Read(val score: ReadingScore) : CorpusRowState

    /** Reservado para una medida (G668): sin «Medir», con para qué. */
    data class Reserved(val reservation: ReadingReservation) : CorpusRowState
}

/** El aviso de la carpeta vigilada (§3.4). */
sealed interface WatchedBanner {
    /** «2 libros nuevos en «Libros»»; con [truncated], además el tope (G648). */
    data class Fresh(
        val folder: String,
        val count: Int,
        val truncated: Boolean,
    ) : WatchedBanner

    /** Sin nuevos y con el recorrido cortado: el aviso solo dice el tope (G648). */
    data class Truncated(val folder: String) : WatchedBanner

    /** El permiso se fue o la carpeta ya no está (G650): una sola señal. */
    data object Lost : WatchedBanner
}

/** Un nuevo de la carpeta. [format]: la extensión del nombre en mayúsculas, o null sin una de 1 a 4 caracteres. */
data class WatchedRow(
    val documentId: String,
    val uri: String,
    val name: String,
    val format: String?,
)

/** Qué ofrece «Añadir» sobre la carpeta vigilada. */
sealed interface FolderChoice {
    data object None : FolderChoice

    /** [folder] null: no se pudo leer su nombre (la carpeta se perdió). */
    data class Watching(val folder: String?) : FolderChoice
}

/** Lo que salió mal al pedir algo, con su frase. Se cierra con [LibraryIntent.DismissNotice]. */
enum class LibraryNotice {
    /** El sistema no dio el permiso de lectura de la carpeta elegida: no se guardó nada. */
    FOLDER_REFUSED,

    /** No se pudo guardar la carpeta, o dejar de vigilarla. */
    FOLDER_FAILED,

    /** El móvil no tiene con qué elegir una carpeta. */
    NO_FOLDER_PICKER,

    /** No se pudo guardar que un nuevo se descartó: sigue en el aviso. */
    WATCHED_NOT_SAVED,
}

sealed interface LibraryIntent {
    data class QueryChanged(val query: String) : LibraryIntent

    data class ToggleGenre(val genre: TextGenre) : LibraryIntent

    /** El mismo tramo otra vez lo deselecciona: el filtro guarda un solo intervalo. */
    data class SelectDifficulty(val band: DifficultyBand) : LibraryIntent

    data object ClearFilters : LibraryIntent

    data object OpenFilters : LibraryIntent

    data object CloseFilters : LibraryIntent

    /** Abre el campo, o lo cierra **vaciando** la búsqueda (G662). */
    data object ToggleSearch : LibraryIntent

    data class SelectTab(val tab: LibraryTab) : LibraryIntent

    /** Un chip: el estante que se ve; el que ya se veía otra vez, todos (G642). null = todos. */
    data class SelectShelf(val shelf: Shelf?) : LibraryIntent

    data class OpenGroup(val group: LibraryGroup) : LibraryIntent

    data object CloseGroup : LibraryIntent

    data object ShowAddOptions : LibraryIntent

    data object HideAddOptions : LibraryIntent

    /** La navegación: importar un archivo con el selector del sistema. */
    data object ImportFile : LibraryIntent

    /** La navegación: pegar un texto. */
    data object PasteText : LibraryIntent

    /** La ruta lanza el selector de carpetas del sistema (`OpenDocumentTree`). */
    data object ChooseFolder : LibraryIntent

    /** El selector devolvió [treeUri]: se vigila y se revisa. */
    data class FolderChosen(val treeUri: String) : LibraryIntent

    /** El móvil no tiene selector de carpetas. */
    data object FolderPickerMissing : LibraryIntent

    data object ForgetFolder : LibraryIntent

    data object ShowWatched : LibraryIntent

    data object HideWatched : LibraryIntent

    /** La navegación: importar ese nuevo, que se da por visto al guardarlo (G649). */
    data class ImportWatched(val row: WatchedRow) : LibraryIntent

    data class DismissWatched(val documentId: String) : LibraryIntent

    /** Todos los nuevos por vistos, en una escritura (G651). */
    data object DismissAllWatched : LibraryIntent

    data object DismissNotice : LibraryIntent

    /** Móvil: la ficha del texto (la navegación). Tableta: lo elige para la ficha al lado, sin navegar (G659). */
    data class OpenText(val textId: String) : LibraryIntent

    /** El «Atrás» de la barra: cierra el grupo, después la búsqueda, y solo entonces sale (G662). */
    data object Back : LibraryIntent
}
