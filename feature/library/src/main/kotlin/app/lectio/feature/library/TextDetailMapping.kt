package app.lectio.feature.library

import androidx.annotation.StringRes
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.ui.text.difficultyLabel
import app.lectio.core.ui.text.extractionQualityPercent
import app.lectio.domain.ChapterEntry
import app.lectio.domain.ChunkEntry
import app.lectio.domain.Removal
import app.lectio.domain.StepQuestionSplit
import app.lectio.domain.TextOverview
import app.lectio.domain.TextReading
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * De lo que sabe el dominio a lo que pinta la ficha. Todo es función pura: es lo que se puede
 * probar sin base de datos y sin pantalla, y lo que hace que la pantalla no decida nada.
 *
 * @param expanded los capítulos que el usuario ha desplegado; null mientras no ha tocado ninguno,
 *   y entonces se despliega el del trozo por el que toca seguir, que es el que va a mirar.
 * @param readings las lecturas del texto (`ObserveTextReadings`), la más reciente primero.
 * @param zone la del dispositivo: el día de una lectura es el del usuario.
 */
internal fun TextOverview.toContent(
    expanded: Set<String>?,
    presentation: LibraryPresentation = LibraryPresentation.DEFAULT,
    readings: List<TextReading> = emptyList(),
    zone: ZoneId = ZoneId.systemDefault(),
): TextDetailContent {
    val continueWith = suggestion.continueWith?.toTarget(chunkCount)
    val openByDefault = setOfNotNull(chapterIdOf(suggestion.continueWith))
    val open = expanded ?: openByDefault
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
        finished = step.completed,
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
