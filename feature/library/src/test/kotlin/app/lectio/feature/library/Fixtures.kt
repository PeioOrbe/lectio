package app.lectio.feature.library

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.domain.ChapterEntry
import app.lectio.domain.ChunkEntry
import app.lectio.domain.LibraryEntry
import app.lectio.domain.ReadingSuggestion
import app.lectio.domain.TextOverview
import java.time.Instant

/**
 * Los objetos del dominio que las pruebas del mapeo necesitan. Se construyen a mano y con todos
 * sus campos: si `TextRecord` gana uno, el compilador lo dice aquí.
 */
@Suppress("LongParameterList") // un parámetro por campo que alguna prueba cambia; agruparlos los escondería
internal object Fixtures {

    fun text(
        id: String = "t1",
        title: String = "El aprendizaje rápido",
        author: String? = "Ana Beltrán",
        source: TextSource = TextSource.PDF,
        genre: TextGenre = TextGenre.DIVULGACION,
        genreAssignedBy: AssignedBy = AssignedBy.HEURISTIC,
        wordCount: Int = 4_820,
        difficultyScore: Double = 0.42,
        extractionQuality: Double = 1.0,
        isCurated: Boolean = false,
    ) = TextRecord(
        id = id,
        title = title,
        author = author,
        source = source,
        originalUri = null,
        contentPath = "texts/$id.txt",
        contentHash = id,
        language = "es",
        genre = genre,
        genreAssignedBy = genreAssignedBy,
        wordCount = wordCount,
        charCount = wordCount * 5,
        syllableCount = wordCount * 2,
        sentenceCount = wordCount / 15,
        paragraphCount = wordCount / 80,
        inflesz = 60.0,
        fernandezHuerta = null,
        meanWordLength = 5.0,
        meanSentenceLength = 15.0,
        rareWordRatio = null,
        lexiconId = "NONE",
        difficultyScore = difficultyScore,
        ocrUsed = false,
        extractionQuality = extractionQuality,
        importedAt = Instant.EPOCH,
        lastOpenedAt = null,
        isCurated = isCurated,
    )

    /** Una lectura libre del RSVP de [textId], cerrada: una sesión de un texto, sin plan. */
    fun session(
        id: String,
        textId: String = "t1",
    ) = SessionRecord(
        id = id, profileId = "local", startedAt = Instant.EPOCH, endedAt = Instant.EPOCH.plusSeconds(90),
        mode = ReadingMode.RSVP, textId = textId, segmentId = null, levelId = null, plannedBy = SessionOrigin.FREE,
        role = "STANDARD", experimentRunId = null, experimentArm = null, textGenre = TextGenre.DIVULGACION,
        textDifficultyScore = 0.42, difficultyFormulaId = "DIFFICULTY_1", wordsPresented = 500,
        charsPresented = 2_500, syllablesPresented = 1_000, activeMillis = 90_000, nominalWpm = 300,
        nominalMillis = 90_000, achievedWpm = 300.0, comprehension = null, comprehensionCorrected = null,
        effectiveWpm = null, scoreFormulaId = "NONE", retentionImmediate = null, backtrackCount = 0, pauseCount = 0,
        speedAdjustCount = 0, completed = true, timingValid = true, extractionQualityLow = false,
        powerSaveActive = false, excludedFromAnalysis = false, timingJitterP95Nanos = 0, displayRefreshHz = 60f,
        deviceModel = "test", appVersionCode = 1, config = SessionConfigSnapshot.of(UserPreferences(), "NONE", null),
    )

    fun segment(
        id: String,
        kind: SegmentKind = SegmentKind.CHUNK,
        label: String = "",
        orderIndex: Int = 0,
        wordCount: Int = 500,
        textId: String = "t1",
    ) = TextSegmentRecord(
        id = id,
        textId = textId,
        kind = kind,
        label = label,
        orderIndex = orderIndex,
        charStart = orderIndex * 2_500,
        charEnd = (orderIndex + 1) * 2_500,
        contentHash = id,
        wordCount = wordCount,
        syllableCount = wordCount * 2,
        difficultyScore = 0.42,
        genreOverride = null,
        hasQuestionSet = false,
    )

    fun chunk(
        id: String,
        position: Int,
        read: Boolean = false,
        label: String = "",
    ) = ChunkEntry(
        segment = segment(id, SegmentKind.CHUNK, label = label, orderIndex = position),
        position = position,
        read = read,
    )

    fun chapter(
        id: String?,
        label: String,
        chunks: List<ChunkEntry>,
    ) = ChapterEntry(
        chapter = id?.let { segment(it, SegmentKind.CHAPTER, label = label, orderIndex = 0) },
        chunks = chunks,
    )

    fun entry(
        text: TextRecord = text(),
        chunkCount: Int = 12,
        chunksRead: Int = 4,
        lastReadAt: Instant? = null,
        readWholeBeforeChunks: Boolean = false,
    ) = LibraryEntry(
        text = text,
        chunkCount = chunkCount,
        chunksRead = chunksRead,
        lastReadAt = lastReadAt,
        readWholeBeforeChunks = readWholeBeforeChunks,
    )

    fun overview(
        text: TextRecord = text(),
        chapters: List<ChapterEntry>,
        chunksRead: Int = 0,
        continueWith: ChunkEntry? = null,
        repeat: ChunkEntry? = null,
        noteCount: Int = 0,
        bibliographyCount: Int = 0,
        readWholeBeforeChunks: Boolean = false,
    ) = TextOverview(
        text = text,
        chapters = chapters,
        chunkCount = chapters.sumOf { it.chunks.size },
        chunksRead = chunksRead,
        suggestion = ReadingSuggestion(continueWith = continueWith, repeat = repeat),
        lastSession = null,
        noteCount = noteCount,
        bibliographyCount = bibliographyCount,
        readWholeBeforeChunks = readWholeBeforeChunks,
    )
}
