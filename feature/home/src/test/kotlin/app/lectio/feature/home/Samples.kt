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
import app.lectio.domain.ChapterEntry
import app.lectio.domain.ChunkEntry
import app.lectio.domain.LibraryEntry
import app.lectio.domain.ReadingSuggestion
import app.lectio.domain.TextOverview
import java.time.Instant

/** Registros del dominio para los tests del inicio, con lo justo cambiado en cada caso. */
internal object Samples {
    fun text(
        id: String = "t",
        title: String = "Sobre la memoria",
        author: String? = "Autora",
        words: Int = 5_400,
        difficulty: Double = 0.45,
    ) = TextRecord(
        id = id, title = title, author = author, source = TextSource.PDF, originalUri = null,
        contentPath = "texts/$id.txt", contentHash = id, language = "es", genre = TextGenre.DIVULGACION,
        genreAssignedBy = AssignedBy.USER, wordCount = words, charCount = words * 5, syllableCount = words * 2,
        sentenceCount = words / 15, paragraphCount = words / 80, inflesz = 60.0, fernandezHuerta = null,
        meanWordLength = 5.0, meanSentenceLength = 15.0, rareWordRatio = null, lexiconId = "NONE",
        difficultyScore = difficulty, ocrUsed = false, extractionQuality = 1.0, importedAt = Instant.EPOCH,
        lastOpenedAt = null, isCurated = false,
    )

    fun entry(
        text: TextRecord = text(),
        chunkCount: Int = 12,
        chunksRead: Int = 0,
        lastReadAt: Instant? = null,
    ) = LibraryEntry(text, chunkCount = chunkCount, chunksRead = chunksRead, lastReadAt = lastReadAt)

    /**
     * La ficha de un texto con [chunkCount] trozos (`k0`, `k1`…), donde [next] es el índice del que
     * se propone seguir; con [chapter], todos llevan ese título de capítulo (docs/10 §65b).
     */
    fun overview(
        text: TextRecord = text(),
        chunkCount: Int = 5,
        next: Int? = null,
        chapter: String = "",
    ): TextOverview {
        val chunks = List(chunkCount) { position ->
            ChunkEntry(segment("k$position", text.id, chapter, position), position, read = position < (next ?: 0))
        }
        return TextOverview(
            text = text,
            chapters = listOf(ChapterEntry(chapter = null, chunks = chunks)),
            chunkCount = chunks.size,
            chunksRead = chunks.count { it.read },
            suggestion = ReadingSuggestion(continueWith = next?.let { chunks[it] }, repeat = null),
            lastSession = null,
            noteCount = 0,
        )
    }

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
        charStart = order * 3_000, charEnd = (order + 1) * 3_000, contentHash = id, wordCount = 500,
        syllableCount = 1_000, difficultyScore = 0.4, genreOverride = null, hasQuestionSet = false,
    )
}
