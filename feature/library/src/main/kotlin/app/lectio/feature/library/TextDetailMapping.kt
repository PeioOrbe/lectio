package app.lectio.feature.library

import androidx.annotation.StringRes
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.finishedChunk
import app.lectio.core.ui.cover.CoverUi
import app.lectio.core.ui.text.BookPlaceLabel
import app.lectio.core.ui.text.difficultyLabel
import app.lectio.core.ui.text.extractionQualityPercent
import app.lectio.core.ui.text.toLabel
import app.lectio.domain.BookProgress
import app.lectio.domain.ChapterEntry
import app.lectio.domain.ChunkEntry
import app.lectio.domain.MeasureChoice
import app.lectio.domain.Removal
import app.lectio.domain.TextOverview
import app.lectio.domain.TextReading
import app.lectio.domain.readPastSuggestion
import app.lectio.domain.readingReservation
import java.time.ZoneId

/** Lo que «Medir» propone cuando no hay nada que mirar: un texto terminado, reservado o sin trozos (G669). */
internal val NO_MEASURE = MeasureChoice(fresh = null, startedMarker = null)

/**
 * La ficha con el marcador de la lectura (`ObserveBookProgress`): la de [TextOverview.toContent] con el lugar del
 * libro en la palabra por la que siguen «Seguir leyendo» y «Entrenar».
 */
internal fun BookProgress.toContent(
    measure: MeasureChoice? = NO_MEASURE,
    readings: List<TextReading> = emptyList(),
    coverPath: String? = null,
    zone: ZoneId = ZoneId.systemDefault(),
    presentation: LibraryPresentation = LibraryPresentation.DEFAULT,
): TextDetailContent = overview.toContent(measure, readings, place?.toLabel(), coverPath, zone, presentation)

/**
 * De lo que sabe el dominio a lo que pinta la ficha. Todo es función pura: es lo que se puede probar sin base de
 * datos y sin pantalla, y lo que hace que la pantalla no decida nada.
 *
 * - Un texto **propio** lleva las pestañas y los dos botones (G652, G653); uno **curado**, lo de «Medir» y sus
 *   lecturas; uno **reservado** (G668), ninguna lectura que ofrecer: ni el trozo que se mide, ni «Repetir».
 * - [measure] es lo que encontró `FindFreshChunk` (G669); null si no se pudo mirar, y la pestaña lo dice.
 * - [readings]: las lecturas del texto (`ObserveTextReadings`), la más reciente primero.
 * - [place]: dónde va la lectura del libro (`BookProgress.place`), para la línea de progreso.
 * - [coverPath]: la portada real, si se encontró (`CoverLookup`); sin ella se pinta la generada.
 * - [zone]: la del dispositivo: el día de una lectura es el del usuario.
 */
// lo que la ficha junta de cinco fuentes, más la presentación configurable: cada cosa con su nombre
@Suppress("LongParameterList")
internal fun TextOverview.toContent(
    measure: MeasureChoice? = NO_MEASURE,
    readings: List<TextReading> = emptyList(),
    place: BookPlaceLabel? = null,
    coverPath: String? = null,
    zone: ZoneId = ZoneId.systemDefault(),
    presentation: LibraryPresentation = LibraryPresentation.DEFAULT,
): TextDetailContent {
    val reservation = text.readingReservation
    val readable = reservation == null
    val choice = measure ?: NO_MEASURE
    // algo leído o empezado: un trozo, una lectura —también un paso de un plan—, una sesión del texto o su lectura
    // entera de la fase 1. Las lecturas pueden no haberse podido leer, y no son lo único.
    val anyReading = chunksRead > 0 || readings.isNotEmpty() || lastSession != null || readWholeBeforeChunks
    return TextDetailContent(
        header = header(presentation, coverPath),
        chapters = chapterRows(),
        measure = choice.fresh?.takeIf { readable }?.toTarget(this),
        startedMarker = choice.startedMarker?.takeIf { readable }?.let { it.position + 1 },
        repeat = suggestion.repeat?.takeIf { readable }?.toTarget(this),
        finished = chunkCount > 0 && chunksRead >= chunkCount,
        noteCount = noteCount,
        bibliographyCount = bibliographyCount,
        needsSegments = chunkCount == 0,
        readings = readings.map { it.toRow(this, zone) },
        continuous = !text.isCurated,
        reservation = reservation,
        progress = progressOf(place, anyReading),
        anyReading = anyReading,
        measureUnknown = measure == null && readable,
    )
}

/**
 * La línea de progreso (G643, G652), en este orden: terminado; leído entero antes de los trozos; con trozos leídos
 * **detrás** del marcador, «9 de 10 trozos leídos» y no el lugar, que sería una posición y no lo leído (P1); y si
 * no, el lugar del marcador. Sin ninguna lectura no sale, ni en un curado (su primera lectura es una medida y no un
 * avance) ni sin trozos.
 */
private fun TextOverview.progressOf(
    place: BookPlaceLabel?,
    anyReading: Boolean,
): DetailProgress? = when {
    text.isCurated || chunkCount == 0 || !anyReading -> null
    chunksRead >= chunkCount -> DetailProgress.Finished
    readWholeBeforeChunks && chunksRead == 0 -> DetailProgress.ReadBeforeChunks
    readPastSuggestion -> DetailProgress.Chunks(read = chunksRead, of = chunkCount)
    else -> place?.let { DetailProgress.At(it) }
}

/**
 * Los capítulos del libro (G654), uno por segmento CHAPTER: «Por aquí» el del trozo de «Seguir leyendo», «Leído» el
 * que tiene todos sus trozos leídos. Vacía si ninguno tiene título: entonces la pestaña dice que no hay capítulos con
 * título. El tramo anterior al primer título va con la etiqueta vacía y se pinta como en el índice del lector.
 */
private fun TextOverview.chapterRows(): List<ChapterRow> {
    if (chapters.none { it.chapter?.label?.isNotBlank() == true }) return emptyList()
    val marker = suggestion.continueWith?.segment?.id
    return chapters.mapNotNull { entry ->
        entry.chapter?.let { chapter ->
            ChapterRow(
                id = chapter.id,
                label = chapter.label.trim(),
                bodyStart = chapter.charStart,
                state = entry.stateOf(marker),
            )
        }
    }
}

private fun ChapterEntry.stateOf(marker: String?): ChapterState = when {
    marker != null && chunks.any { it.segment.id == marker } -> ChapterState.HERE
    chunks.isNotEmpty() && chunks.all { it.read } -> ChapterState.READ
    else -> ChapterState.NONE
}

/**
 * Una lectura en valores de presentación. Su trozo se busca entre los del texto para decir su número;
 * uno que ya no está —el texto se volvió a trocear antes de leerlo, o se leyó entero en la fase 1— sale
 * sin número.
 */
internal fun TextReading.toRow(
    overview: TextOverview,
    zone: ZoneId,
): ReadingRow {
    val chunk = overview.chapters.asSequence()
        .flatMap { it.chunks }
        .firstOrNull { it.segment.id == step.segmentId }
    val planned = planKind != SessionPlanKind.READING
    val startedAt = checkNotNull(step.startedAt) { "una lectura es un paso que empezó" }
    return ReadingRow(
        key = "${step.sessionId}#${step.stepIndex}",
        epochDay = startedAt.atZone(zone).toLocalDate().toEpochDay(),
        mode = step.mode,
        chunkNumber = chunk?.let { it.position + 1 },
        chunkCount = overview.chunkCount,
        plan = planKind,
        stepNumber = (step.stepIndex + 1).takeIf { planned },
        stepCount = stepCount.takeIf { planned },
        // una continuación que llegó al final dejó el trozo leído aunque no sea `completed` (v11)
        finished = step.finishedChunk,
        comprehension = score(),
    )
}

private fun TextOverview.header(
    presentation: LibraryPresentation,
    coverPath: String?,
): TextHeader {
    val author = text.author?.trim()?.takeIf { it.isNotEmpty() }
    val series = text.series?.trim()?.takeIf { it.isNotEmpty() }?.let { SeriesLabel(it, text.seriesIndex) }
    return TextHeader(
        title = text.title,
        author = author,
        genre = text.genre,
        genreByUser = text.genreAssignedBy == AssignedBy.USER,
        source = sourceLabel(text.source),
        wordCount = text.wordCount,
        difficultyLabel = difficultyLabel(text.difficultyScore),
        // En porcentaje entero, la misma unidad que en la revisión de la importación (:core:ui).
        lowQualityPercent = text.extractionQuality
            .takeIf { it < presentation.qualityWarnBelow }
            ?.let(::extractionQualityPercent),
        chunksRead = chunksRead,
        chunkCount = chunkCount,
        readWholeBeforeChunks = readWholeBeforeChunks,
        // Los curados no salen de la biblioteca: la acción no se ofrece en lugar de fallar (Removal.NOT_ALLOWED).
        removable = !text.isCurated,
        cover = CoverUi(title = text.title, caption = captionOf(author, series), imagePath = coverPath),
        series = series,
        chapterCount = chapters.count { it.chapter?.label?.isNotBlank() == true },
    )
}

/** El pie largo de la portada de la cabecera (G640): «autor · serie», con lo que haya; null sin ninguno. */
private fun captionOf(
    author: String?,
    series: SeriesLabel?,
): String? = listOfNotNull(author, series?.name).joinToString(CAPTION_SEPARATOR).ifEmpty { null }

/**
 * El separador del pie, el punto medio con que la app separa datos en una línea («Marcador · 12 %»): es
 * tipografía, la misma en los dos idiomas, y no texto que traducir.
 */
private const val CAPTION_SEPARATOR = " · "

/**
 * Un trozo al que lleva un botón, con su número en el libro y dentro de su capítulo: «Capítulo VII · trozo 3 de 5».
 * Su capítulo es aquel entre cuyos trozos está, como en la ficha (`ObserveTextOverview`).
 */
private fun ChunkEntry.toTarget(overview: TextOverview): ChunkTarget {
    val entry = overview.chapters.firstOrNull { chapter -> chapter.chunks.any { it.segment.id == segment.id } }
    val inChapter = entry?.chunks.orEmpty()
    return ChunkTarget(
        segmentId = segment.id,
        number = position + 1,
        total = overview.chunkCount,
        chapterLabel = entry?.chapter?.label?.trim().orEmpty(),
        numberInChapter = inChapter.indexOfFirst { it.segment.id == segment.id } + 1,
        chunksInChapter = inChapter.size,
    )
}

/** Lo que se dice después de quitar un texto (docs/03 §2.1); `NOT_ALLOWED` no llega a pedirse. */
@StringRes
internal fun removalMessage(removal: Removal): Int? = when (removal) {
    Removal.REMOVED -> R.string.library_removed
    Removal.DELETED -> R.string.library_deleted
    Removal.NOT_ALLOWED -> null
}
