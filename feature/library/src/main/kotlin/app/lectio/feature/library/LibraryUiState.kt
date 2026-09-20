package app.lectio.feature.library

import androidx.annotation.StringRes
import app.lectio.core.model.TextGenre

/**
 * Lo que la lista de la biblioteca pinta (docs/05 §6).
 *
 * Son valores de presentación —etiquetas ya resueltas a recurso, fracciones, cuentas— y no
 * objetos del dominio: así la pantalla se prueba y se captura sin base de datos (docs/02 §3.1).
 * Ningún WPM aparece aquí (CLAUDE.md, regla 2): en la biblioteca no se ha medido comprensión.
 */
data class LibraryUiState(
    val loading: Boolean = true,
    /**
     * Lo que el usuario acaba de elegir. Es lo que pintan la búsqueda y los chips, y se actualiza
     * sin esperar a la base de datos: atar el texto del campo a la respuesta de una consulta es lo
     * que pierde y reordena letras al escribir deprisa.
     */
    val filters: LibraryFilters = LibraryFilters(),
    /** Con qué filtros se sacó [items]. Van unas décimas por detrás de [filters] mientras se escribe. */
    val appliedFilters: LibraryFilters = LibraryFilters(),
    val items: List<LibraryItem> = emptyList(),
    /** El panel de filtros, desplegado o no; plegado por defecto, que es lo que se ve al entrar. */
    val filtersExpanded: Boolean = false,
    /** La hoja de «importar un archivo» o «pegar un texto». */
    val addOptionsOpen: Boolean = false,
) {
    /** Sin filtros y sin textos, la biblioteca está vacía de verdad. */
    val empty: Boolean get() = !loading && items.isEmpty() && !appliedFilters.active

    /**
     * Con filtros y sin textos, lo que falta es quitar filtros, no importar nada. Se mira el filtro
     * con el que se sacó la lista: con el recién elegido, la pantalla diría «ningún texto coincide»
     * antes de haber buscado.
     */
    val noMatches: Boolean get() = !loading && items.isEmpty() && appliedFilters.active
}

/**
 * Lo que el usuario ha elegido filtrar: búsqueda por título y autor (docs/10 §72a), géneros
 * (varios a la vez), un tramo de dificultad y «sin terminar». «Tiene preguntas» llega con la
 * fase 3, cuando haya preguntas.
 */
data class LibraryFilters(
    val query: String = "",
    val genres: Set<TextGenre> = emptySet(),
    val difficulty: DifficultyBand? = null,
    val unfinishedOnly: Boolean = false,
) {
    val active: Boolean
        get() = query.isNotBlank() || genres.isNotEmpty() || difficulty != null || unfinishedOnly
}

/** Lo que está abierto en la pantalla y no filtra nada. */
internal data class LibraryPanels(
    val filtersExpanded: Boolean = false,
    val addOptionsOpen: Boolean = false,
)

/** Un texto de la lista, ya traducido a lo que se pinta. */
data class LibraryItem(
    val id: String,
    val title: String,
    val author: String?,
    @StringRes val genre: Int,
    /** 0..1, para la barra; es ordinal y sin calibrar (docs/04 §5.3). */
    val difficulty: Float,
    @StringRes val difficultyLabel: Int,
    val chunksRead: Int,
    val chunkCount: Int,
    val finished: Boolean,
    /**
     * Se leyó entero antes de que existieran los trozos (`LibraryEntry.readWholeBeforeChunks`): la
     * lista lo dice con esas palabras en vez de «0 de N trozos». No es lo mismo que [finished]
     * —ningún trozo está leído y releerlo por trozos sigue pendiente—, así que el filtro «sin
     * terminar» lo sigue enseñando: cambia lo que se dice de él, no si se esconde.
     */
    val readWholeBeforeChunks: Boolean,
    val lastRead: LastRead?,
)

/**
 * La última lectura como se dice (docs/05 §6): hoy, hace tantos días mientras sea reciente, y su
 * fecha cuando ya no lo es. Ausente —null— no es «hace mucho»: es que no se ha leído nunca.
 */
sealed interface LastRead {
    data object Today : LastRead

    data class DaysAgo(val days: Int) : LastRead

    /** Días desde la época; la pantalla lo formatea con la configuración regional. */
    data class OnDate(val epochDay: Long) : LastRead
}

sealed interface LibraryIntent {
    data class QueryChanged(val query: String) : LibraryIntent

    data class ToggleGenre(val genre: TextGenre) : LibraryIntent

    /** El mismo tramo otra vez lo deselecciona: el filtro guarda un solo intervalo. */
    data class SelectDifficulty(val band: DifficultyBand) : LibraryIntent

    data object ToggleUnfinished : LibraryIntent

    data object ToggleFilters : LibraryIntent

    data object ClearFilters : LibraryIntent

    data object ShowAddOptions : LibraryIntent

    data object HideAddOptions : LibraryIntent

    data class OpenText(val textId: String) : LibraryIntent

    data object ImportFile : LibraryIntent

    data object PasteText : LibraryIntent

    data object Back : LibraryIntent
}
