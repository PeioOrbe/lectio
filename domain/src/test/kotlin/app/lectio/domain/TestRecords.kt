package app.lectio.domain

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import java.time.Instant

/** Filas de prueba con lo mínimo que cada test cambia; el resto, valores neutros. */
@Suppress("LongParameterList") // cada parámetro, con nombre y un valor neutro: el test pone solo los suyos
object TestRecords {
    fun text(
        id: String,
        title: String = "Texto $id",
        author: String? = null,
        genre: TextGenre = TextGenre.DIVULGACION,
        difficulty: Double = 0.5,
        importedAt: Instant = Instant.EPOCH,
        removedAt: Instant? = null,
        curated: Boolean = false,
    ): TextRecord = TextRecord(
        id = id, title = title, author = author, source = TextSource.PASTED, originalUri = null,
        contentPath = "texts/$id.txt", contentHash = "hash-$id", language = "es", genre = genre,
        genreAssignedBy = AssignedBy.USER, wordCount = 0, charCount = 0, syllableCount = 0, sentenceCount = 0,
        paragraphCount = 0, inflesz = null, fernandezHuerta = null, meanWordLength = 0.0,
        meanSentenceLength = 0.0, rareWordRatio = null, lexiconId = "NONE", difficultyScore = difficulty,
        ocrUsed = false, extractionQuality = 1.0, importedAt = importedAt, lastOpenedAt = null,
        isCurated = curated, removedAt = removedAt,
    )

    fun segment(
        id: String,
        textId: String,
        kind: SegmentKind,
        orderIndex: Int,
        charStart: Int,
        charEnd: Int,
        label: String = "",
    ): TextSegmentRecord = TextSegmentRecord(
        id = id, textId = textId, kind = kind, label = label, orderIndex = orderIndex, charStart = charStart,
        charEnd = charEnd, contentHash = "hash-$id", wordCount = 100, syllableCount = 200, difficultyScore = 0.5,
        genreOverride = null, hasQuestionSet = false,
    )

    /** Una sesión cerrada o abierta sobre un trozo; [segmentId] null es una de la fase 1. */
    fun session(
        id: String,
        textId: String,
        segmentId: String?,
        startedAtMillis: Long,
        completed: Boolean,
        open: Boolean = false,
    ): SessionRecord = SessionRecord(
        id = id, profileId = SessionLifecycle.LOCAL_PROFILE, startedAt = Instant.ofEpochMilli(startedAtMillis),
        endedAt = if (open) null else Instant.ofEpochMilli(startedAtMillis + 60_000), mode = ReadingMode.RSVP,
        textId = textId, segmentId = segmentId, levelId = null, plannedBy = SessionOrigin.FREE,
        role = SessionRole.STANDARD.name, experimentRunId = null, experimentArm = null,
        textGenre = TextGenre.DIVULGACION, textDifficultyScore = 0.5,
        difficultyFormulaId = "DIFFICULTY_1",
        wordsPresented = 0, charsPresented = 0, syllablesPresented = 0, activeMillis = 0, nominalWpm = 300,
        nominalMillis = 0, achievedWpm = 0.0, comprehension = null, comprehensionCorrected = null,
        effectiveWpm = null, scoreFormulaId = SessionLifecycle.NO_SCORE, retentionImmediate = null,
        backtrackCount = 0, pauseCount = 0, speedAdjustCount = 0, completed = completed, timingValid = true,
        extractionQualityLow = false, powerSaveActive = false, excludedFromAnalysis = !completed,
        timingJitterP95Nanos = 0, displayRefreshHz = 60f, deviceModel = "test", appVersionCode = 1,
        config = SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null),
    )

    /**
     * [config] como lo dejan las subidas a la v12 (G588) y a la v13 en una fila anterior, migrada o de un
     * volcado de la v11: el interlineado con su centinela y el justificado, los guiones, la animación y el
     * desplazamiento continuo en null.
     */
    fun recordedBeforeV12(config: SessionConfigSnapshot): SessionConfigSnapshot = recordedBeforeV13(config).copy(
        lineHeightEm = SessionConfigSnapshot.LINE_HEIGHT_NOT_RECORDED,
        justified = null,
        hyphenated = null,
        pageTurnAnimated = null,
    )

    /** [config] como lo deja la subida a la v13 en una fila de la v12: el desplazamiento continuo en null. */
    fun recordedBeforeV13(config: SessionConfigSnapshot): SessionConfigSnapshot = config.copy(continuousScroll = null)
}
