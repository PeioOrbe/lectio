package app.lectio.feature.library

import androidx.annotation.StringRes
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.finishedChunk
import app.lectio.core.ui.text.BookPlaceLabel
import app.lectio.core.ui.text.difficultyLabel
import app.lectio.core.ui.text.extractionQualityPercent
import app.lectio.core.ui.text.toLabel
import app.lectio.domain.BookProgress
import app.lectio.domain.ChapterEntry
import app.lectio.domain.ChunkEntry
import app.lectio.domain.Removal
import app.lectio.domain.StepQuestionSplit
import app.lectio.domain.TextOverview
import app.lectio.domain.TextReading
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * La ficha con el marcador de la lectura (fase 9, `ObserveBookProgress`): la de [TextOverview.toContent]
 * con el lugar del libro en la palabra por la que sigue «Seguir leyendo».
 */
internal fun BookProgress.toContent(
    expanded: Set<String>?,
    presentation: LibraryPresentation = LibraryPresentation.DEFAULT,
    readings: List<TextReading> = emptyList(),
    zone: ZoneId = ZoneId.systemDefault(),
): TextDetailContent = overview.toContent(expanded, presentation, readings, zone, place = place?.toLabel())

/**
 * De lo que sabe el dominio a lo que pinta la ficha. Todo es función pura: es lo que se puede
 * probar sin base de datos y sin pantalla, y lo que hace que la pantalla no decida nada.
 *
 * Un texto propio va de corrido (fase 9, [TextDetailContent.continuous]) y lleva su lugar en el libro;
 * uno curado, no: su «Seguir» sigue abriendo un trozo con sus preguntas, como siempre.
 *
 * @param expanded los capítulos que el usuario ha desplegado; null mientras no ha tocado ninguno,
 *   y entonces se despliega el del trozo por el que toca seguir, que es el que va a mirar.
 * @param readings las lecturas del texto (`ObserveTextReadings`), la más reciente primero.
 * @param zone la del dispositivo: el día de una lectura es el del usuario.
 * @param place dónde va la lectura del libro (`BookProgress.place`); solo se enseña de corrido, con algo
 *   que seguir y sin trozos leídos detrás del de seguir (ver abajo).
 */
internal fun TextOverview.toContent(
    expanded: Set<String>?,
    presentation: LibraryPresentation = LibraryPresentation.DEFAULT,
    readings: List<TextReading> = emptyList(),
    zone: ZoneId = ZoneId.systemDefault(),
    place: BookPlaceLabel? = null,
): TextDetailContent {
    val next = suggestion.continueWith
    val continueWith = next?.toTarget(chunkCount)
    val openByDefault = setOfNotNull(chapterIdOf(next))
    val open = expanded ?: openByDefault
    val continuous = !text.isCurated
    // Con trozos leídos detrás del de seguir —se leyó saltando y la regla de seguir volvió al primero sin
    // leer—, el porcentaje del lugar es la posición de ese trozo y no lo leído: «Vas por el 4 %» con nueve de
    // diez trozos leídos. La plantilla ya dice que es una posición (R6), pero aquí, bajo la cabecera de lo
    // leído, se leería como avance: la línea no se enseña (P1); lo leído lo dicen la cabecera y la lista.
    val readPastNext = next != null && chapters.any { c -> c.chunks.any { it.read && it.position > next.position } }
    return TextDetailContent(
        header = header(presentation),
        chapters = chapters.map { it.toSection(open) },
        continueWith = continueWith,
        repeat = suggestion.repeat?.toTarget(chunkCount),
        finished = chunkCount > 0 && chunksRead >= chunkCount,
        noteCount = noteCount,
        bibliographyCount = bibliographyCount,
        needsSegments = chunkCount == 0,
        readings = readings.map { it.toRow(this, zone) },
        continuous = continuous,
        // terminado no hay por dónde seguir: lo dice «Terminado», no una línea de lugar al 100 %
        place = place.takeIf { continuous && continueWith != null && !readPastNext },
        // algo leído o empezado: un trozo, una lectura —también un paso de un plan—, una sesión del texto o
        // su lectura entera de la fase 1. Las lecturas pueden no haberse podido leer, y no son lo único.
        anyReading = chunksRead > 0 || readings.isNotEmpty() || lastSession != null || readWholeBeforeChunks,
    )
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
        comprehension = scoreOf(this),
    )
}

/**
 * La comprensión de una lectura: sin medir, en porcentaje si sus ítems son una medida, o en recuento. Si
 * sus respuestas no se encuentran —no debería pasar: la comprensión sale de ellas—, el porcentaje, que es
 * lo que se guardó; «0 de 0» no diría nada.
 */
private fun scoreOf(reading: TextReading): ReadingScore {
    val raw = reading.step.comprehension ?: return ReadingScore.NotMeasured
    return if (reading.scoredItems == 0 || StepQuestionSplit.measuresAlone(reading.scoredItems)) {
        ReadingScore.Percent((raw * PERCENT).roundToInt())
    } else {
        ReadingScore.Count(correct = reading.correctItems, of = reading.scoredItems)
    }
}

private const val PERCENT = 100

private fun TextOverview.header(presentation: LibraryPresentation) = TextHeader(
    title = text.title,
    author = text.author?.takeIf { it.isNotBlank() },
    genre = text.genre,
    genreByUser = text.genreAssignedBy == AssignedBy.USER,
    source = sourceLabel(text.source),
    wordCount = text.wordCount,
    difficulty = text.difficultyScore.toFloat().coerceIn(0f, 1f),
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
)

private fun ChapterEntry.toSection(expanded: Set<String>): ChapterSection {
    val id = chapter?.id.orEmpty()
    val label = chapter?.label.orEmpty()
    // Un capítulo se pliega si tiene título que tocar. Sin título no lo hay: ni un texto sin
    // capítulos (`chapter == null`) ni el tramo anterior al primer título —el prólogo, que
    // `SegmentPlanner` guarda como «capítulo sin etiqueta»— tendrían cómo volver a abrirse.
    val collapsible = chapter != null && label.isNotEmpty()
    return ChapterSection(
        id = id,
        label = label,
        chunks = chunks.map { it.toRow() },
        collapsible = collapsible,
        expanded = !collapsible || id in expanded,
    )
}

private fun ChunkEntry.toRow() = ChunkRow(
    segmentId = segment.id,
    number = position + 1,
    wordCount = segment.wordCount,
    read = read,
)

private fun ChunkEntry.toTarget(total: Int) = ChunkTarget(
    segmentId = segment.id,
    number = position + 1,
    total = total,
    chapterLabel = segment.label,
)

/** El capítulo al que pertenece un trozo, para desplegarlo; null si el texto no tiene títulos. */
private fun TextOverview.chapterIdOf(chunk: ChunkEntry?): String? {
    if (chunk == null) return null
    return chapters.firstOrNull { section -> section.chunks.any { it.segment.id == chunk.segment.id } }?.chapter?.id
}

/** Lo que se dice después de quitar un texto (docs/03 §2.1); `NOT_ALLOWED` no llega a pedirse. */
@StringRes
internal fun removalMessage(removal: Removal): Int? = when (removal) {
    Removal.REMOVED -> R.string.library_removed
    Removal.DELETED -> R.string.library_deleted
    Removal.NOT_ALLOWED -> null
}
