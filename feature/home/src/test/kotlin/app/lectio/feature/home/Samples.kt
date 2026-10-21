package app.lectio.feature.home

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DrillType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.domain.BookProgress
import app.lectio.domain.BookProgresses
import app.lectio.domain.ChapterEntry
import app.lectio.domain.ChunkEntry
import app.lectio.domain.LibraryEntry
import app.lectio.domain.ReadingSuggestion
import app.lectio.domain.TextOverview
import app.lectio.engine.ingest.PageMap
import java.time.Instant

/** Registros del dominio para los tests del inicio, con lo justo cambiado en cada caso. */
internal object Samples {
    /** Las palabras de cada trozo de [chunks]: con cinco trozos, el libro son 2.500. */
    const val CHUNK_WORDS = 500

    /** Los caracteres de cada trozo, para que cada uno empiece donde acaba el anterior. */
    private const val CHUNK_CHARS = 3_000

    @Suppress("LongParameterList") // cada hecho de la muestra con su nombre
    fun text(
        id: String = "t",
        title: String = "Sobre la memoria",
        author: String? = "Autora",
        words: Int = 5_400,
        difficulty: Double = 0.45,
        curated: Boolean = false,
    ) = TextRecord(
        id = id, title = title, author = author, source = TextSource.PDF, originalUri = null,
        contentPath = "texts/$id.txt", contentHash = id, language = "es", genre = TextGenre.DIVULGACION,
        genreAssignedBy = AssignedBy.USER, wordCount = words, charCount = words * 5, syllableCount = words * 2,
        sentenceCount = words / 15, paragraphCount = words / 80, inflesz = 60.0, fernandezHuerta = null,
        meanWordLength = 5.0, meanSentenceLength = 15.0, rareWordRatio = null, lexiconId = "NONE",
        difficultyScore = difficulty, ocrUsed = false, extractionQuality = 1.0, importedAt = Instant.EPOCH,
        lastOpenedAt = null, isCurated = curated,
    )

    /**
     * Un PDF importado desde la v11, con su mapa de páginas: una página cada [wordsPerPage] palabras y
     * [pages] páginas en el original (`sourcePageCount`).
     */
    fun paged(
        text: TextRecord = text(),
        pages: Int = 5,
        wordsPerPage: Int = CHUNK_WORDS,
    ): TextRecord = text.copy(
        sourcePageCount = pages,
        pageMap = PageMap(IntArray(pages) { it }, IntArray(pages) { it * wordsPerPage }).encode(),
    )

    fun entry(
        text: TextRecord = text(),
        chunkCount: Int = 12,
        chunksRead: Int = 0,
        lastReadAt: Instant? = null,
    ) = LibraryEntry(text, chunkCount = chunkCount, chunksRead = chunksRead, lastReadAt = lastReadAt)

    /**
     * Los [count] trozos de un texto (`k0`, `k1`…), de [CHUNK_WORDS] palabras cada uno, seguidos en el
     * cuerpo; con [chapter], la etiqueta de su capítulo, como la deja `SegmentPlanner`.
     */
    fun chunkSegments(
        textId: String = "t",
        count: Int = 5,
        chapter: String = "",
    ): List<TextSegmentRecord> = List(count) { position -> segment("k$position", textId, chapter, position) }

    /** Un capítulo con título que cubre los [chunkCount] trozos de [chunkSegments]. */
    fun chapterSegment(
        textId: String = "t",
        label: String,
        chunkCount: Int,
    ) = TextSegmentRecord(
        id = "c0", textId = textId, kind = SegmentKind.CHAPTER, label = label, orderIndex = 0,
        charStart = 0, charEnd = chunkCount * CHUNK_CHARS, contentHash = "c0", wordCount = chunkCount * CHUNK_WORDS,
        syllableCount = chunkCount * CHUNK_WORDS * 2, difficultyScore = 0.4, genreOverride = null,
        hasQuestionSet = false,
    )

    /**
     * La ficha de un texto con [chunkCount] trozos (`k0`, `k1`…), donde [next] es el índice del que
     * se propone seguir y los anteriores están leídos; con [chapter], todos están en un capítulo con ese
     * título (docs/10 §65b). [readPast] son índices de trozos leídos **detrás** de [next]: se leyó saltando.
     */
    fun overview(
        text: TextRecord = text(),
        chunkCount: Int = 5,
        next: Int? = null,
        chapter: String = "",
        readPast: Set<Int> = emptySet(),
    ): TextOverview {
        val chunks = chunkSegments(text.id, chunkCount, chapter).mapIndexed { position, segment ->
            ChunkEntry(segment, position, read = position < (next ?: 0) || position in readPast)
        }
        val titled = chapter.takeIf { it.isNotBlank() }?.let { chapterSegment(text.id, it, chunkCount) }
        return TextOverview(
            text = text,
            chapters = listOf(ChapterEntry(chapter = titled, chunks = chunks)),
            chunkCount = chunks.size,
            chunksRead = chunks.count { it.read },
            suggestion = ReadingSuggestion(continueWith = next?.let { chunks[it] }, repeat = null),
            lastSession = null,
            noteCount = 0,
        )
    }

    /**
     * La ficha con su marcador, como la da `ObserveBookProgress`: [lastWord] es la última palabra leída
     * del trozo que toca; null sin fragmentos, y entonces se sigue por la palabra 0.
     */
    fun progress(
        overview: TextOverview,
        lastWord: Int? = null,
    ): BookProgress = BookProgresses.of(overview, lastWord)

    fun session(
        textId: String? = "t",
        wordsPresented: Int = 380,
    ) = SessionRecord(
        id = "s", profileId = "local", startedAt = Instant.EPOCH, endedAt = null, mode = ReadingMode.RSVP,
        textId = textId, segmentId = "k0", levelId = null, plannedBy = SessionOrigin.FREE, role = "STANDARD",
        experimentRunId = null, experimentArm = null, textGenre = TextGenre.DIVULGACION, textDifficultyScore = 0.4,
        difficultyFormulaId = "DIFFICULTY_1",
        wordsPresented = wordsPresented, charsPresented = wordsPresented * 5, syllablesPresented = wordsPresented * 2,
        activeMillis = 76_000, nominalWpm = 300, nominalMillis = 76_000, achievedWpm = 297.5, comprehension = null,
        comprehensionCorrected = null, effectiveWpm = null, scoreFormulaId = "NONE", retentionImmediate = null,
        backtrackCount = 0, pauseCount = 1, speedAdjustCount = 0, completed = false, timingValid = true,
        extractionQualityLow = false, powerSaveActive = false, excludedFromAnalysis = true,
        timingJitterP95Nanos = 0, displayRefreshHz = 60f, deviceModel = "test", appVersionCode = 1,
        config = SessionConfigSnapshot.of(UserPreferences(), "NONE", null),
    )

    /**
     * El paso 0 de una lectura libre de [segmentId], empezada en [startedAt]: lo que
     * `SessionRepository.observeReadingsOf` da de ella. [completed] lo deja leído.
     */
    @Suppress("LongParameterList") // cada hecho de la muestra con su nombre
    fun reading(
        segmentId: String,
        startedAt: Instant,
        completed: Boolean = false,
        sessionId: String = "r-$segmentId",
        textId: String = "t",
        wordsPresented: Int = 0,
    ) = SessionStepRecord(
        sessionId = sessionId,
        stepIndex = 0,
        kind = BlockKind.RSVP,
        mode = ReadingMode.RSVP,
        status = if (completed) StepStatus.DONE else StepStatus.PENDING,
        textId = textId,
        segmentId = segmentId,
        config = SessionConfigSnapshot.of(UserPreferences(), "NONE", null),
        startedAt = startedAt,
        completed = completed,
        wordsPresented = wordsPresented,
    )

    /** Una sesión con plan [kind] abierta, sin texto en su fila: lo nombran sus pasos. */
    fun planSession(
        id: String = "plan",
        kind: SessionPlanKind = SessionPlanKind.FULL,
    ) = session(textId = null).copy(id = id, planKind = kind, segmentId = null, mode = ReadingMode.ADAPTIVE)

    /**
     * Los [total] pasos de [sessionId], los [done] primeros hechos: el calentamiento y ejercicios, que son los
     * que `StepDestination` sabe abrir sin texto.
     */
    fun planSteps(
        sessionId: String = "plan",
        done: Int,
        total: Int,
    ): List<SessionStepRecord> = List(total) { i ->
        SessionStepRecord(
            sessionId = sessionId,
            stepIndex = i,
            kind = if (i == 0) BlockKind.WARMUP else BlockKind.DRILL,
            mode = ReadingMode.PERIPHERAL_DRILL,
            status = if (i < done) StepStatus.DONE else StepStatus.PENDING,
            drillType = DrillType.NUMBER_FLASH.takeIf { i > 0 },
            config = SessionConfigSnapshot.of(UserPreferences(), "NONE", null),
        )
    }

    private fun segment(
        id: String,
        textId: String,
        label: String,
        order: Int,
    ) = TextSegmentRecord(
        id = id, textId = textId, kind = SegmentKind.CHUNK, label = label, orderIndex = order,
        charStart = order * CHUNK_CHARS, charEnd = (order + 1) * CHUNK_CHARS, contentHash = id,
        wordCount = CHUNK_WORDS, syllableCount = CHUNK_WORDS * 2, difficultyScore = 0.4, genreOverride = null,
        hasQuestionSet = false,
    )
}
