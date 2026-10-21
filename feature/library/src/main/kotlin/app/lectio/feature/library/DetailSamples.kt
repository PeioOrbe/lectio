package app.lectio.feature.library

import app.lectio.core.model.HighlightColor
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextSource
import app.lectio.core.ui.cover.CoverUi
import app.lectio.core.ui.marks.MarkKey
import app.lectio.core.ui.marks.MarkRow
import app.lectio.core.ui.text.BookPlaceLabel
import app.lectio.core.ui.text.difficultyLabel
import java.time.Duration
import java.time.LocalDate

/**
 * Los estados de ejemplo de la ficha, en un sitio: los usan las previsualizaciones y las capturas de Roborazzi
 * (docs/10 §156b), así que lo que se revisa en el IDE es exactamente lo que compara el CI. Son los de las maquetas
 * aprobadas («Ficha del libro» y «Ficha pestaña Medir»): un libro propio de un EPUB a medias, en el capítulo VII.
 *
 * Todo es fijo —ninguna fecha «ahora», ningún sorteo— porque una captura que cambia sola no vale para comparar
 * (CLAUDE.md: nada de aleatoriedad sin semilla). La portada es la generada: una real se descodifica en otro hilo y
 * la captura podría salir antes o después de que llegue.
 */
// Datos de ejemplo: los números son el ejemplo mismo —48.300 palabras, el trozo 3 de 5— y ponerles nombre no diría
// nada que no diga el sitio donde están.
@Suppress("MagicNumber")
internal object DetailSamples {
    /** «Capítulos»: seis leídos, el VII por donde se va y el tiempo leído en páginas al pie. */
    fun chapters() = TextDetailUiState(
        loading = false,
        content = content(),
        tab = DetailTab.CHAPTERS,
        marks = DetailMarks(count = MARKS.size),
        timeInPages = Duration.ofMinutes(190),
        quiz = QuizTab.Off,
    )

    /** «Medir», con el trozo que se propone, los tres modos, «Repetir» y dos lecturas debajo. */
    fun measure() = chapters().copy(tab = DetailTab.MEASURE)

    /** «Marcas», con sus filtros y las filas de la hoja del lector. */
    fun marks() = chapters().copy(tab = DetailTab.MARKS, marks = DetailMarks(count = MARKS.size, rows = MARKS))

    /** La hoja con treinta notas: si dejara de rodar, las últimas y el botón de cerrar caerían fuera. */
    fun manyNotes() = chapters().let { state ->
        state.copy(content = state.content?.copy(noteCount = MANY_NOTES.size), notes = MANY_NOTES)
    }

    private fun content() = TextDetailContent(
        header = header(),
        chapters = ROMAN.mapIndexed { i, numeral ->
            ChapterRow(
                id = "c${i + 1}",
                label = "Capítulo $numeral",
                bodyStart = i * 14_000,
                state = when {
                    i < 6 -> ChapterState.READ
                    i == 6 -> ChapterState.HERE
                    else -> ChapterState.NONE
                },
            )
        },
        measure = ChunkTarget(
            segmentId = "k33",
            number = 33,
            total = 88,
            chapterLabel = "Capítulo VII",
            numberInChapter = 3,
            chunksInChapter = 5,
        ),
        startedMarker = null,
        repeat = ChunkTarget(
            segmentId = "k32",
            number = 32,
            total = 88,
            chapterLabel = "Capítulo VII",
            numberInChapter = 2,
            chunksInChapter = 5,
        ),
        finished = false,
        noteCount = 2,
        bibliographyCount = 0,
        needsSegments = false,
        readings = READINGS,
        continuous = true,
        reservation = null,
        progress = DetailProgress.At(
            BookPlaceLabel(chapter = "Capítulo VII", page = null, pageCount = null, percent = 38, finished = false),
        ),
        anyReading = true,
    )

    private fun header() = TextHeader(
        title = "Trafalgar",
        author = "Benito Pérez Galdós",
        genre = TextGenre.LITERATURA,
        genreByUser = true,
        source = sourceLabel(TextSource.EPUB),
        wordCount = 48_300,
        difficultyLabel = difficultyLabel(0.45),
        lowQualityPercent = null,
        chunksRead = 31,
        chunkCount = 88,
        readWholeBeforeChunks = false,
        removable = true,
        cover = CoverUi(title = "Trafalgar", caption = "Benito Pérez Galdós · Episodios nacionales", imagePath = null),
        series = SeriesLabel(name = "Episodios nacionales", index = 1.0),
        chapterCount = ROMAN.size,
    )

    private val ROMAN = listOf(
        "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX",
        "X", "XI", "XII", "XIII", "XIV", "XV", "XVI", "XVII", "XVIII",
    )

    /**
     * Dos lecturas medidas del libro: un trozo libre con su porcentaje y el paso del par de una sesión completa en
     * recuento —tres ítems no son una medida por sí solos—. Ningún WPM.
     */
    private val READINGS = listOf(
        ReadingRow(
            key = "f#5", epochDay = LocalDate.of(2026, 10, 14).toEpochDay(), mode = ReadingMode.RSVP_ORP,
            chunkNumber = 30, chunkCount = 88, plan = SessionPlanKind.FULL, stepNumber = 6, stepCount = 11,
            finished = true, comprehension = ReadingScore.Count(correct = 2, of = 3),
        ),
        ReadingRow(
            key = "l#0", epochDay = LocalDate.of(2026, 10, 9).toEpochDay(), mode = ReadingMode.CONVENTIONAL,
            chunkNumber = 12, chunkCount = 88, plan = SessionPlanKind.READING, stepNumber = null, stepCount = null,
            finished = true, comprehension = ReadingScore.Percent(83),
        ),
    )

    /** Cinco marcas en el orden del libro: dos marcadores y tres subrayados, uno con nota. Citas de ejemplo. */
    private val MARKS = listOf(
        mark("b1", "Capítulo I", 1, "Se me permitirá que antes de referir el gran suceso de que fui testigo"),
        mark("h1", "Capítulo II", 6, "la mar estaba tranquila y el cielo limpio", HighlightColor.YELLOW, NOTE),
        mark("h2", "Capítulo IV", 19, "los navíos ingleses", HighlightColor.BLUE),
        mark("b2", "Capítulo VI", 31, "Al amanecer del día siguiente subí a cubierta"),
        mark("h3", "Capítulo VII", 37, "y entonces comprendí lo que significaba aquel silencio", HighlightColor.GREEN),
    )

    private const val NOTE = "Volver a este pasaje: el narrador ya es viejo cuando lo cuenta."

    @Suppress("LongParameterList") // una marca con cada uno de sus campos de la captura
    private fun mark(
        id: String,
        chapter: String,
        percent: Int,
        quote: String,
        color: HighlightColor? = null,
        note: String? = null,
    ) = MarkRow(
        key = if (color == null) MarkKey.Bookmark(id) else MarkKey.Highlight(id),
        bodyOffset = percent * 3_000,
        chapterLabel = chapter,
        percent = percent,
        quote = quote,
        color = color,
        note = note,
    )

    /** Treinta notas: más de las que caben en una pantalla, que es justo lo que se quiere ver. */
    private val MANY_NOTES = (1..30).map { n ->
        "$n. Nota al pie número $n, apartada del cuerpo al importar el documento (docs/05 §3.8)."
    }
}
