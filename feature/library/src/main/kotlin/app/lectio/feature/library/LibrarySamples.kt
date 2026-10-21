package app.lectio.feature.library

import app.lectio.core.model.TextGenre
import app.lectio.core.ui.text.difficultyLabel
import app.lectio.core.ui.text.genreLabel

/**
 * Los estados de ejemplo de la biblioteca, en un sitio: los usan las previsualizaciones y las
 * capturas de Roborazzi (docs/10 §156b), así que lo que se revisa en el IDE es exactamente lo que
 * compara el CI.
 *
 * Todo es fijo —ninguna fecha «ahora», ningún sorteo— porque una captura que cambia sola no vale
 * para comparar (CLAUDE.md: nada de aleatoriedad sin semilla).
 */
// Datos de ejemplo: los números son el ejemplo mismo —4.820 palabras, el trozo 3 de 5— y ponerles
// nombre no diría nada que no diga el sitio donde están; los constructores llevan un parámetro por
// campo que la captura enseña.
@Suppress("TooManyFunctions", "MagicNumber", "LongParameterList")
internal object LibrarySamples {

    fun empty() = LibraryUiState(loading = false)

    fun withTexts() = LibraryUiState(
        loading = false,
        items = listOf(
            item(
                id = "1",
                title = "El aprendizaje rápido",
                author = "Ana Beltrán",
                genre = TextGenre.DIVULGACION,
                difficulty = 0.28,
                chunksRead = 4,
                chunkCount = 12,
                lastRead = LastRead.DaysAgo(3),
            ),
            item(
                id = "2",
                title = "Sobre la memoria",
                author = "Carlos Ruiz",
                genre = TextGenre.ENSAYO,
                difficulty = 0.66,
                chunksRead = 7,
                chunkCount = 7,
                lastRead = LastRead.Today,
            ),
            item(
                id = "3",
                title = "Sentencia 214/2019",
                author = null,
                genre = TextGenre.JURIDICO,
                difficulty = 0.81,
                chunksRead = 0,
                chunkCount = 5,
                lastRead = null,
            ),
            item(
                id = "4",
                title = "Cuentos de la meseta",
                author = "Lucía Ortega",
                genre = TextGenre.NARRATIVA_SENCILLA,
                difficulty = 0.19,
                chunksRead = 2,
                chunkCount = 9,
                // 1-06-2024, para que la fecha de la captura no dependa del día en que se grabó.
                lastRead = LastRead.OnDate(19_875),
            ),
            // Un texto de la fase 1, leído de una vez antes de que existieran los trozos: la lista
            // lo dice con esas palabras y no «0 de 6 trozos» (`LibraryEntry.readWholeBeforeChunks`).
            item(
                id = "5",
                title = "La atención sostenida",
                author = "Marta Sanz",
                genre = TextGenre.DIVULGACION,
                difficulty = 0.47,
                chunksRead = 0,
                chunkCount = 6,
                lastRead = LastRead.DaysAgo(12),
                readWholeBeforeChunks = true,
            ),
        ),
    )

    /** Buscando «mem»: la lista ya filtrada por el dominio (docs/10 §72a). */
    fun searching() = withTexts().let { state ->
        val filters = state.filters.copy(query = "mem")
        state.copy(
            // Lo elegido y lo consultado, ya al día: la lista corresponde a esta búsqueda.
            filters = filters,
            appliedFilters = filters,
            items = state.items.filter { it.id == "2" },
        )
    }

    /**
     * Con el panel de filtros abierto: dos géneros, un tramo de dificultad y «sin terminar». Lo que
     * queda en la lista es lo que esos filtros dejarían pasar de verdad, para que la captura no
     * enseñe un estado que el dominio nunca produciría.
     */
    fun withFilters() = withTexts().let { state ->
        val filters = state.filters.copy(
            genres = setOf(TextGenre.DIVULGACION, TextGenre.ENSAYO),
            difficulty = DifficultyBand.EASY,
            unfinishedOnly = true,
        )
        state.copy(
            filtersExpanded = true,
            filters = filters,
            appliedFilters = filters,
            items = state.items.filter { it.id == "1" },
        )
    }

    /** Filtros que no dejan pasar nada: el mensaje y quitar filtros, no importar. */
    fun noMatches() = withFilters().copy(items = emptyList())

    private fun item(
        id: String,
        title: String,
        author: String?,
        genre: TextGenre,
        difficulty: Double,
        chunksRead: Int,
        chunkCount: Int,
        lastRead: LastRead?,
        readWholeBeforeChunks: Boolean = false,
    ) = LibraryItem(
        id = id,
        title = title,
        author = author,
        genre = genreLabel(genre),
        difficulty = difficulty.toFloat(),
        difficultyLabel = difficultyLabel(difficulty),
        chunksRead = chunksRead,
        chunkCount = chunkCount,
        finished = chunkCount > 0 && chunksRead >= chunkCount,
        readWholeBeforeChunks = readWholeBeforeChunks,
        lastRead = lastRead,
    )
}
