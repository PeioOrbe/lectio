package app.lectio.feature.importer

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.domain.DocumentInfo
import app.lectio.domain.DocumentRef
import app.lectio.domain.DocumentReview
import app.lectio.domain.PlannedSegment
import app.lectio.domain.ReviewChoices
import app.lectio.domain.ReviewSnapshot
import app.lectio.domain.SegmentPlan
import app.lectio.engine.difficulty.TextMetrics
import app.lectio.engine.ingest.ChangedSpan
import app.lectio.engine.ingest.ChunkConfig
import app.lectio.engine.ingest.CleanResult
import app.lectio.engine.ingest.CleanStep
import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.ComposedText
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.EditableText
import app.lectio.engine.ingest.ExtractionQualityReport
import app.lectio.engine.ingest.Heading
import app.lectio.engine.ingest.PipelineResult
import app.lectio.engine.ingest.RemovedSpan
import app.lectio.engine.tokenizer.SpanishProfile
import java.time.Instant

/**
 * Instantáneas y registros fabricados: los cuerpos de `ImportDocument` y `DocumentReview.evaluate`
 * son de otra oleada, y la pantalla y el ViewModel se prueban con lo que el contrato dice que llega.
 */
internal object ImportSamples {
    const val URI = "content://docs/libro.pdf"

    val body = listOf(
        "El cerebro humano puede procesar información visual con enorme rapidez cuando la atención está dirigida.",
        "La concentración no es un estado fijo: sube y baja a lo largo del día.",
        "Leer deprisa sin entender no es leer.",
    ).joinToString("\n")

    val composed = ComposedText(
        body = body,
        headings = listOf(Heading("Capítulo 1", 1, 0), Heading("La atención", 2, body.indexOf("La concentración"))),
        footnotes = listOf("1 Véase el capítulo 3."),
    )

    fun ref(name: String? = "Libro.pdf") = DocumentRef(URI, name, "application/pdf")

    fun info(
        source: TextSource = TextSource.PDF,
        pages: Int = 3,
        title: String? = null,
        author: String? = null,
    ) = DocumentInfo(source, pages, title, author)

    fun review(
        info: DocumentInfo? = info(),
        ref: DocumentRef? = ref(),
        pages: Set<Int>? = null,
    ) = DocumentReview(DocumentModel(emptyList()), info, ref, pages, SpanishProfile(), ChunkConfig())

    fun join(
        key: String,
        before: String = "concen-|tración",
        after: String = "concentración",
    ) = ChangedSpan(CleanerIds.HYPHENATION, key, 0, before, after, confidence = 0.6, applied = false)

    /**
     * Una revisión con los nueve limpiadores: encabezados, números de página, notas, títulos y
     * uniones con algo que enseñar; los de [ReviewChoices.disabledCleaners], apagados y sin resultado.
     */
    fun snapshot(
        choices: ReviewChoices = ReviewChoices(),
        pendingJoins: List<ChangedSpan> = emptyList(),
        suggestedGenre: TextGenre = TextGenre.DIVULGACION,
        qualityLow: Boolean = false,
        words: Int = 1_847,
    ): ReviewSnapshot {
        val steps = CleanerIds.ORDER.map { id ->
            val enabled = id !in choices.disabledCleaners
            CleanStep(id, enabled, result = if (enabled) result(id) else null)
        }
        val text = choices.editedText?.let(EditableText::parse) ?: composed
        return ReviewSnapshot(
            choices = choices,
            pipeline = PipelineResult(DocumentModel(emptyList()), steps),
            composed = text,
            editable = EditableText.from(text),
            metrics = metrics(words),
            difficultyScore = 0.58,
            quality = quality(qualityLow),
            suggestedGenre = suggestedGenre,
            plan = SegmentPlan(
                chapters = List(2) {
                    segment(SegmentKind.CHAPTER, it)
                },
                chunks = List(4) { segment(SegmentKind.CHUNK, it) },
            ),
            pendingJoins = pendingJoins,
        )
    }

    private fun result(id: String): CleanResult {
        val empty = DocumentModel(emptyList())
        return when (id) {
            CleanerIds.HEADERS_FOOTERS -> CleanResult(
                empty,
                removed = List(12) {
                    RemovedSpan(id, it, "Capítulo 3 — La memoria")
                },
            )
            CleanerIds.PAGE_NUMBERS -> CleanResult(empty, removed = List(18) { RemovedSpan(id, it, "${it + 12}") })
            CleanerIds.FOOTNOTES -> CleanResult(empty, removed = listOf(RemovedSpan(id, 1, "1 Véase el capítulo 3.")))
            CleanerIds.HEADINGS -> CleanResult(empty, removed = listOf(RemovedSpan(id, 0, "Capítulo 1")))
            CleanerIds.HYPHENATION -> CleanResult(
                empty,
                changed = listOf(
                    ChangedSpan(id, "0:concen-|tración#0", 0, "concen-|tración", "concentración", 1.0, applied = true),
                    ChangedSpan(
                        id,
                        "1:teórico-|práctico#0",
                        1,
                        "teórico-|práctico",
                        "teórico-práctico",
                        1.0,
                        applied = true,
                    ),
                ),
                affected = 1,
            )
            CleanerIds.PARAGRAPHS -> CleanResult(empty, affected = 41)
            else -> CleanResult(empty)
        }
    }

    fun metrics(words: Int) = TextMetrics(
        wordCount = words,
        charCount = words * 5,
        syllableCount = words * 2,
        sentenceCount = maxOf(1, words / 15),
        paragraphCount = 14,
        meanWordLength = 5.0,
        meanSentenceLength = 15.0,
        rareWordRatio = 0.1,
        abstractSuffixRatio = 0.02,
        subordinationDensity = 1.0,
        inflesz = 52.3,
        fernandezHuerta = 60.0,
    )

    fun quality(low: Boolean) = ExtractionQualityReport(
        nonLexiconRatio = if (low) 0.3 else 0.02,
        damagedWordRatio = 0.0,
        unterminatedLineRatio = 0.1,
        singleCharTokenRatio = 0.0,
        meanParagraphWords = 60.0,
        score = if (low) 0.41 else 0.93,
        isLow = low,
    )

    private fun segment(
        kind: SegmentKind,
        index: Int,
    ) = PlannedSegment(
        kind = kind,
        label = "Capítulo ${index + 1}",
        orderIndex = index,
        charStart = 0,
        charEnd = 10,
        wordCount = 450,
        syllableCount = 900,
        difficultyScore = 0.5,
        contentHash = "h$index",
    )

    fun textRecord(id: String = "t1") = TextRecord(
        id = id, title = "Libro", author = null, source = TextSource.PDF, originalUri = URI,
        contentPath = "texts/$id.txt", contentHash = id, language = "es", genre = TextGenre.DIVULGACION,
        genreAssignedBy = AssignedBy.HEURISTIC, wordCount = 1_847, charCount = 9_000, syllableCount = 3_700,
        sentenceCount = 120, paragraphCount = 14, inflesz = 52.3, fernandezHuerta = 60.0,
        meanWordLength = 5.0, meanSentenceLength = 15.0, rareWordRatio = 0.1, lexiconId = "FW2018",
        difficultyScore = 0.58, ocrUsed = false, extractionQuality = 0.93, importedAt = Instant.EPOCH,
        lastOpenedAt = null, isCurated = false,
    )

    fun chunk(
        id: String = "c1",
        textId: String = "t1",
    ) = TextSegmentRecord(
        id = id, textId = textId, kind = SegmentKind.CHUNK, label = "Capítulo 1", orderIndex = 0,
        charStart = 0, charEnd = 10, contentHash = "h", wordCount = 450, syllableCount = 900,
        difficultyScore = 0.5, genreOverride = null, hasQuestionSet = false,
    )
}
