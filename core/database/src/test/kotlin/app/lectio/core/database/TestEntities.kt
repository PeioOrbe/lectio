package app.lectio.core.database

import app.lectio.core.database.entity.SessionEntity
import app.lectio.core.database.entity.TextEntity
import app.lectio.core.database.entity.TextSegmentEntity
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import java.time.Instant

// Filas de prueba de los tests de DAO: valores cualesquiera, pero válidos. Los de MigrationTest
// no salen de aquí: aquellos describen lo que guardaba una versión concreta y no deben cambiar.

internal fun textEntity(
    id: String = "t1",
    contentHash: String = "hash",
    isCurated: Boolean = false,
    reservedFor: String = ImportProvenance.NO_RESERVATION,
    importedAt: Instant = Instant.ofEpochMilli(500),
) = TextEntity(
    id = id, title = "Prueba", author = null, source = TextSource.PASTED, originalUri = null,
    contentPath = "texts/$id.txt", contentHash = contentHash, language = "es", genre = TextGenre.DIVULGACION,
    genreAssignedBy = AssignedBy.USER, wordCount = 100, charCount = 480, syllableCount = 200,
    sentenceCount = 6, paragraphCount = 2, inflesz = 62.0, fernandezHuerta = 70.0, meanWordLength = 4.8,
    meanSentenceLength = 16.7, rareWordRatio = null, lexiconId = "NONE", difficultyScore = 0.4, ocrUsed = false,
    extractionQuality = 1.0, importedAt = importedAt, lastOpenedAt = null, isCurated = isCurated,
    reservedFor = reservedFor,
    removedAt = null, cleanersDisabled = "", hyphenJoinsApplied = 0, hyphenJoinsConfirmed = 0,
    hyphenJoinsRejected = 0,
    manuallyEdited = false, pipelineVersion = ImportProvenance.PASTED_PIPELINE_VERSION, sourcePages = null,
    sourcePageCount = null, qualityFormulaId = ImportProvenance.NONE,
    difficultyFormulaId = ImportProvenance.DIFFICULTY_FORMULA, genreSuggested = null,
)

/** Un segmento de [textId]; los offsets y las medidas se derivan de [orderIndex] para que no se repitan. */
internal fun segmentEntity(
    textId: String,
    kind: SegmentKind,
    orderIndex: Int,
    id: String = "$textId-${kind.name.lowercase()}-$orderIndex",
) = TextSegmentEntity(
    id = id,
    textId = textId,
    kind = kind,
    label = if (kind == SegmentKind.CHAPTER) "Capítulo ${orderIndex + 1}" else "Capítulo 1",
    orderIndex = orderIndex,
    charStart = orderIndex * 3_000,
    charEnd = (orderIndex + 1) * 3_000,
    contentHash = "segment-hash-$id",
    wordCount = 500 + orderIndex,
    charCount = 2_400 + 5 * orderIndex,
    syllableCount = 1_000 + 2 * orderIndex,
    difficultyScore = 0.4,
    genreOverride = if (orderIndex == 1) TextGenre.ENSAYO else null,
    hasQuestionSet = false,
)

internal fun sessionEntity(
    id: String = "s1",
    textId: String? = "t1",
    segmentId: String? = null,
    completed: Boolean = false,
    startedAt: Instant = Instant.ofEpochMilli(1_000),
) = SessionEntity(
    id = id, profileId = "local", startedAt = startedAt, endedAt = null,
    mode = ReadingMode.RSVP, textId = textId, segmentId = segmentId, levelId = null, plannedBy = SessionOrigin.FREE,
    role = SessionRole.STANDARD.name, experimentRunId = null, experimentArm = null, textGenre = TextGenre.DIVULGACION,
    textDifficultyScore = 0.4, difficultyFormulaId = ImportProvenance.DIFFICULTY_FORMULA,
    wordsPresented = 0, charsPresented = 0, syllablesPresented = 0,
    activeMillis = 0, nominalWpm = 300, nominalMillis = 0, achievedWpm = 0.0, comprehension = null,
    comprehensionCorrected = null, effectiveWpm = null, scoreFormulaId = "NONE", retentionImmediate = null,
    backtrackCount = 0, pauseCount = 0, speedAdjustCount = 0, completed = completed, timingValid = true,
    extractionQualityLow = false, powerSaveActive = false, excludedFromAnalysis = false,
    timingJitterP95Nanos = 0, displayRefreshHz = 60f, deviceModel = "test", appVersionCode = 1,
    config = SessionConfigSnapshot.of(UserPreferences(), "NONE", null),
)
