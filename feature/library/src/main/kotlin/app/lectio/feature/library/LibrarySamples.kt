package app.lectio.feature.library

import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextSource
import app.lectio.core.ui.text.difficultyLabel
import app.lectio.core.ui.text.genreLabel
import java.time.LocalDate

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

    fun detailWithChapters() = TextDetailUiState(
        loading = false,
        content = TextDetailContent(
            header = header(),
            chapters = listOf(
                ChapterSection(
                    id = "c1",
                    label = "1. La medida y el método",
                    chunks = listOf(chunk("s1", 1, read = true), chunk("s2", 2, read = true)),
                    collapsible = true,
                    expanded = false,
                ),
                ChapterSection(
                    id = "c2",
                    label = "2. Lo que se sabe de la velocidad",
                    chunks = listOf(chunk("s3", 3, read = true), chunk("s4", 4, read = false)),
                    collapsible = true,
                    expanded = true,
                ),
                ChapterSection(
                    id = "c3",
                    label = "3. Lo que no se sabe",
                    chunks = listOf(chunk("s5", 5, read = false)),
                    collapsible = true,
                    expanded = false,
                ),
            ),
            continueWith = ChunkTarget("s4", number = 4, total = 5, chapterLabel = "2. Lo que se sabe de la velocidad"),
            repeat = ChunkTarget("s3", number = 3, total = 5, chapterLabel = "2. Lo que se sabe de la velocidad"),
            finished = false,
            noteCount = 0,
            bibliographyCount = 0,
            needsSegments = false,
        ),
    )

    /**
     * Con prólogo: lo que va antes del primer título es un capítulo sin etiqueta (`SegmentPlanner`),
     * y sus trozos tienen que verse aunque no haya cabecera que desplegar.
     */
    fun detailWithPrologue() = TextDetailUiState(
        loading = false,
        content = TextDetailContent(
            // Un título largo de verdad: en la barra se recorta y en la cabecera se lee entero.
            header = header(
                title = "Breve historia de casi todo: una guía para el lector con prisa",
                chunksRead = 2,
                chunkCount = 4,
            ),
            chapters = listOf(
                ChapterSection(
                    id = "c0",
                    label = "",
                    chunks = listOf(chunk("s1", 1, read = true), chunk("s2", 2, read = true)),
                    collapsible = false,
                    expanded = true,
                ),
                ChapterSection(
                    id = "c1",
                    label = "1. La medida y el método",
                    chunks = listOf(chunk("s3", 3), chunk("s4", 4)),
                    collapsible = true,
                    expanded = true,
                ),
            ),
            continueWith = ChunkTarget("s3", number = 3, total = 4, chapterLabel = "1. La medida y el método"),
            repeat = ChunkTarget("s2", number = 2, total = 4, chapterLabel = ""),
            finished = false,
            noteCount = 0,
            bibliographyCount = 0,
            needsSegments = false,
        ),
    )

    /** Un fallo al trocear: se dice y la ficha sigue sirviendo. */
    fun detailWithError() = detailWithChapters().copy(error = TextDetailError.PREPARE)

    /** Un texto pegado: sin títulos, los trozos directamente (docs/05 §5). */
    fun detailWithoutChapters() = TextDetailUiState(
        loading = false,
        content = TextDetailContent(
            header = header(
                title = "Sobre la memoria",
                source = TextSource.PASTED,
                genreByUser = false,
                chunksRead = 1,
                chunkCount = 3,
            ),
            chapters = listOf(
                ChapterSection(
                    id = "",
                    label = "",
                    chunks = listOf(chunk("s1", 1, read = true), chunk("s2", 2), chunk("s3", 3)),
                    collapsible = false,
                    expanded = true,
                ),
            ),
            continueWith = ChunkTarget("s2", number = 2, total = 3, chapterLabel = ""),
            repeat = ChunkTarget("s1", number = 1, total = 3, chapterLabel = ""),
            finished = false,
            noteCount = 0,
            bibliographyCount = 0,
            needsSegments = false,
        ),
    )

    /** Texto terminado: se dice, y lo que queda es repetir (docs/10 §70d). */
    fun detailFinished() = detailWithoutChapters().let { state ->
        val content = requireNotNull(state.content)
        state.copy(
            content = content.copy(
                header = content.header.copy(chunksRead = 3, chunkCount = 3),
                chapters = content.chapters.map { section ->
                    section.copy(chunks = section.chunks.map { it.copy(read = true) })
                },
                continueWith = null,
                repeat = ChunkTarget("s3", number = 3, total = 3, chapterLabel = ""),
                finished = true,
            ),
        )
    }

    /**
     * Con sus lecturas (fase 6): un paso del par de una sesión completa, con su comprensión en recuento
     * —tres ítems no son una medida por sí solos—; una lectura libre con su porcentaje; y el texto del
     * nivel de una corta que se quedó a medias y sin preguntas respondidas, «sin medir». Los trozos
     * leídos enteros son los de las dos lecturas terminadas: el 1 y el 2.
     */
    fun detailWithReadings() = detailWithoutChapters().let { state ->
        val content = requireNotNull(state.content)
        state.copy(
            content = content.copy(
                header = content.header.copy(chunksRead = 2),
                chapters = content.chapters.map { section ->
                    section.copy(chunks = section.chunks.map { it.copy(read = it.number <= 2) })
                },
                continueWith = ChunkTarget("s3", number = 3, total = 3, chapterLabel = ""),
                repeat = ChunkTarget("s2", number = 2, total = 3, chapterLabel = ""),
                readings = listOf(
                    ReadingRow(
                        key = "f#5", epochDay = LocalDate.of(2026, 9, 23).toEpochDay(), mode = ReadingMode.RSVP_ORP,
                        chunkNumber = 2, chunkCount = 3, plan = SessionPlanKind.FULL, stepNumber = 6, stepCount = 11,
                        finished = true, comprehension = ReadingScore.Count(correct = 2, of = 3),
                    ),
                    ReadingRow(
                        key = "l#0", epochDay = LocalDate.of(2026, 9, 21).toEpochDay(), mode = ReadingMode.RSVP,
                        chunkNumber = 1, chunkCount = 3, plan = SessionPlanKind.READING, stepNumber = null,
                        stepCount = null, finished = true, comprehension = ReadingScore.Percent(83),
                    ),
                    ReadingRow(
                        key = "c#2", epochDay = LocalDate.of(2026, 9, 20).toEpochDay(),
                        mode = ReadingMode.GUIDED_FIXATIONS, chunkNumber = 3, chunkCount = 3,
                        plan = SessionPlanKind.SHORT, stepNumber = 3, stepCount = 4, finished = false,
                        comprehension = ReadingScore.NotMeasured,
                    ),
                ),
            ),
        )
    }

    /** Calidad de la extracción por debajo del umbral: la ficha avisa (docs/05 §7). */
    fun detailLowQuality() = detailWithChapters().let { state ->
        val content = requireNotNull(state.content)
        state.copy(
            content = content.copy(
                header = content.header.copy(lowQualityPercent = 61),
            ),
        )
    }

    /** Con notas al pie apartadas al importar (docs/10 §63b). */
    fun detailWithNotes() = detailWithChapters().let { state ->
        val content = requireNotNull(state.content)
        state.copy(content = content.copy(noteCount = NOTES.size))
    }

    /** Con bibliografía apartada al importar (docs/10 §64b): se consulta como las notas. */
    fun detailWithBibliography() = detailWithChapters().let { state ->
        val content = requireNotNull(state.content)
        state.copy(content = content.copy(bibliographyCount = BIBLIOGRAPHY.size))
    }

    fun detailBibliography() = detailWithBibliography().copy(bibliography = BIBLIOGRAPHY)

    /**
     * Un texto de la fase 1 leído de una vez, ya troceado: la ficha lo dice con esas palabras en
     * lugar de «0 de 5 trozos», que de un texto leído no es verdad.
     */
    fun detailReadBeforeChunks() = detailWithChapters().let { state ->
        val content = requireNotNull(state.content)
        state.copy(
            content = content.copy(
                header = content.header.copy(chunksRead = 0, readWholeBeforeChunks = true),
                chapters = content.chapters.map { section ->
                    section.copy(chunks = section.chunks.map { it.copy(read = false) })
                },
                continueWith = ChunkTarget("s1", number = 1, total = 5, chapterLabel = "1. La medida y el método"),
                repeat = null,
            ),
        )
    }

    fun detailRemoveAsked() = detailWithChapters().copy(removeAsked = true)

    fun detailNotes() = detailWithNotes().copy(notes = NOTES)

    /**
     * La hoja con muchas notas: un PDF académico deja decenas (docs/05 §3.8 las aparta todas). Si
     * la hoja dejara de rodar, esta captura lo enseñaría: las últimas notas y el botón de cerrar
     * quedarían fuera.
     */
    fun detailManyNotes() = detailWithChapters().let { state ->
        val content = requireNotNull(state.content)
        state.copy(
            content = content.copy(noteCount = MANY_NOTES.size),
            notes = MANY_NOTES,
        )
    }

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

    private fun header(
        title: String = "El aprendizaje rápido",
        source: TextSource = TextSource.PDF,
        genreByUser: Boolean = true,
        chunksRead: Int = 3,
        chunkCount: Int = 5,
        readWholeBeforeChunks: Boolean = false,
    ) = TextHeader(
        title = title,
        author = "Ana Beltrán",
        genre = TextGenre.DIVULGACION,
        genreByUser = genreByUser,
        source = sourceLabel(source),
        wordCount = 4_820,
        difficulty = 0.42f,
        difficultyLabel = difficultyLabel(0.42),
        lowQualityPercent = null,
        chunksRead = chunksRead,
        chunkCount = chunkCount,
        readWholeBeforeChunks = readWholeBeforeChunks,
        removable = true,
    )

    private fun chunk(
        id: String,
        number: Int,
        read: Boolean = false,
    ) = ChunkRow(segmentId = id, number = number, wordCount = 480 + number, read = read)

    /** Treinta notas: más de las que caben en una pantalla, que es justo lo que se quiere ver. */
    private val MANY_NOTES = (1..30).map { n ->
        "$n. Nota al pie número $n, apartada del cuerpo al importar el documento (docs/05 §3.8)."
    }

    /** Tres entradas de bibliografía de muestra, como las deja `BibliographyCleaner`. */
    private val BIBLIOGRAPHY = listOf(
        "Barrio-Cantalejo, I. M. et al. (2008). Validación de la Escala INFLESZ. Anales del Sistema " +
            "Sanitario de Navarra, 31(2), 135–152.",
        "Kahneman, D. (2011). Thinking, Fast and Slow. Farrar, Straus and Giroux.",
        "Rayner, K. (1998). Eye movements in reading and information processing. Psychological " +
            "Bulletin, 124(3), 372–422.",
    )

    /** Dos notas de muestra; el texto no importa, lo que se mira es cómo se presentan. */
    private val NOTES = listOf(
        "1. Rayner, K. et al. (2016). So much to read, so little time. Psychological Science in the " +
            "Public Interest, 17(1), 4–34.",
        "2. La cifra del capítulo anterior sale de la media de los diez primeros bloques, no de la " +
            "sesión entera.",
    )
}
