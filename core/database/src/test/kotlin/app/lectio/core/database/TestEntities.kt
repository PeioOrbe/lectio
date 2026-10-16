package app.lectio.core.database

import app.lectio.core.database.dao.SessionDao
import app.lectio.core.database.entity.SessionBlockEntity
import app.lectio.core.database.entity.SessionEntity
import app.lectio.core.database.entity.SessionStepEntity
import app.lectio.core.database.entity.TextEntity
import app.lectio.core.database.entity.TextSegmentEntity
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.BlockKind
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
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
    // v11: un texto pegado no tiene páginas; el mapa de un PDF se pone con `copy` donde haga falta
    pageMap = null,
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

@Suppress("LongParameterList") // los hechos de la sesión que las consultas miran, cada uno con su nombre
internal fun sessionEntity(
    id: String = "s1",
    textId: String? = "t1",
    segmentId: String? = null,
    completed: Boolean = false,
    startedAt: Instant = Instant.ofEpochMilli(1_000),
    continuedToEnd: Boolean = false,
    sittingId: String? = null,
) = SessionEntity(
    id = id, profileId = "local", startedAt = startedAt, endedAt = null,
    mode = ReadingMode.RSVP, textId = textId, segmentId = segmentId, levelId = null, plannedBy = SessionOrigin.FREE,
    role = SessionRole.STANDARD.name, planKind = SessionPlanKind.READING, experimentRunId = null, experimentArm = null,
    textGenre = TextGenre.DIVULGACION,
    textDifficultyScore = 0.4, difficultyFormulaId = ImportProvenance.DIFFICULTY_FORMULA,
    wordsPresented = 0, charsPresented = 0, syllablesPresented = 0,
    activeMillis = 0, nominalWpm = 300, nominalMillis = 0, achievedWpm = 0.0, comprehension = null,
    comprehensionCorrected = null, effectiveWpm = null, scoreFormulaId = "NONE", retentionImmediate = null,
    backtrackCount = 0, pauseCount = 0, speedAdjustCount = 0, completed = completed, timingValid = true,
    extractionQualityLow = false, powerSaveActive = false, excludedFromAnalysis = false,
    timingJitterP95Nanos = 0, displayRefreshHz = 60f, deviceModel = "test", appVersionCode = 1,
    config = SessionConfigSnapshot.of(UserPreferences(), "NONE", null),
    continuedToEnd = continuedToEnd, sittingId = sittingId,
)

/**
 * El paso 0 de [session] tal como lo escriben la migración 6 → 7 y el espejo del repositorio
 * (docs/03 §2.4), escrito aquí campo a campo y no con el código que lo produce: el tipo,
 * el de [kind] o el de su modo; `DONE` si está cerrada; `forLevel` si la planificó el programa; sin
 * minutos, sin WPM del plan, sin ejercicio ni preguntas; lo demás, copia de la sesión.
 */
internal fun stepZeroOf(
    session: SessionEntity,
    kind: BlockKind = SessionStepRecord.kindFor(session.mode),
) = SessionStepEntity(
    sessionId = session.id, stepIndex = 0, kind = kind, mode = session.mode,
    status = if (session.endedAt == null) StepStatus.PENDING else StepStatus.DONE, skipReason = null,
    plannedMillis = 0,
    forLevel = session.plannedBy == SessionOrigin.LEVEL_PROGRAM, role = session.role, textId = session.textId,
    segmentId = session.segmentId, textGenre = session.textGenre, textDifficultyScore = session.textDifficultyScore,
    // la fila de la sesión no guarda la dificultad del trozo: el paso 0 no puede inventarla
    segmentDifficultyScore = null,
    difficultyFormulaId = session.difficultyFormulaId, targetWpm = null, drillType = null, aboutStepIndex = null,
    delayBucket = null, questionCount = null, questionSetId = null, questionIds = emptyList(),
    startedAt = session.startedAt, completedAt = session.endedAt, completed = session.completed,
    wordsPresented = session.wordsPresented, charsPresented = session.charsPresented,
    syllablesPresented = session.syllablesPresented, activeMillis = session.activeMillis,
    nominalMillis = session.nominalMillis, nominalWpm = session.nominalWpm, achievedWpm = session.achievedWpm,
    backtrackCount = session.backtrackCount, timingValid = session.timingValid,
    timingJitterP95Nanos = session.timingJitterP95Nanos, extractionQualityLow = session.extractionQualityLow,
    excludedFromAnalysis = session.excludedFromAnalysis,
    displayRefreshHz = session.displayRefreshHz, powerSaveActive = session.powerSaveActive,
    comprehension = session.comprehension,
    comprehensionCorrected = session.comprehensionCorrected, effectiveWpm = session.effectiveWpm,
    scoreFormulaId = session.scoreFormulaId, accuracy = null, config = session.config,
    // v11: la continuación terminada y la tanda también son espejo de la sesión
    continuedToEnd = session.continuedToEnd, sittingId = session.sittingId,
)

/**
 * Un paso de una sesión con plan que lee [segmentId] de [textId]; sin texto, un paso que no lee (un
 * ejercicio). Sin [startedAt], un paso que todavía no ha empezado.
 */
@Suppress("LongParameterList") // los hechos del paso que las consultas miran, cada uno con su nombre
internal fun stepEntity(
    sessionId: String,
    stepIndex: Int,
    textId: String? = "t1",
    segmentId: String? = null,
    completed: Boolean = false,
    startedAt: Instant? = null,
    completedAt: Instant? = null,
    status: StepStatus = if (completedAt == null) StepStatus.PENDING else StepStatus.DONE,
    kind: BlockKind = if (textId == null) BlockKind.VISUAL_FIELD else BlockKind.RSVP,
    continuedToEnd: Boolean = false,
) = stepZeroOf(sessionEntity(id = sessionId, textId = textId, segmentId = segmentId)).copy(
    stepIndex = stepIndex, kind = kind, status = status, startedAt = startedAt, completedAt = completedAt,
    completed = completed, textGenre = textId?.let { TextGenre.DIVULGACION }, textDifficultyScore = textId?.let { 0.4 },
    difficultyFormulaId = textId?.let { ImportProvenance.DIFFICULTY_FORMULA }, continuedToEnd = continuedToEnd,
)

/**
 * Un fragmento del paso [stepIndex] de [sessionId] que llegó a la palabra [endWordIndex] y se cerró en
 * [endedAt]; lo demás, valores cualesquiera pero válidos. El id sale de la sesión, el paso y el orden
 * para que dos fragmentos de un mismo paso no choquen.
 */
@Suppress("LongParameterList") // lo que mira el marcador de «Seguir leyendo», cada uno con su nombre
internal fun blockEntity(
    sessionId: String,
    stepIndex: Int = 0,
    orderIndex: Int = 0,
    endedAt: Instant = Instant.ofEpochMilli(2_000),
    startWordIndex: Int = 0,
    endWordIndex: Int = 9,
) = SessionBlockEntity(
    id = "$sessionId-$stepIndex-$orderIndex", sessionId = sessionId, orderIndex = orderIndex, kind = BlockKind.RSVP,
    mode = ReadingMode.RSVP, startedAt = endedAt.minusMillis(1_000), endedAt = endedAt, nominalWpm = 300,
    achievedWpm = 290.0, wordsPresented = 10, charsPresented = 50, syllablesPresented = 20, itemsPresented = 10,
    activeMillis = 1_000, nominalMillis = 1_000, backtrackCount = 0, timingErrorMeanNanos = 0,
    timingJitterP95Nanos = 0, timingValid = true, timingErrorSignedNanos = 0, timingEventCount = 9,
    framePeriodNanos = null, comprehension = null, comprehensionCorrected = null, accuracy = null,
    startWordIndex = startWordIndex, endWordIndex = endWordIndex, stepIndex = stepIndex,
)

/** Una sesión con plan (`FULL`), sin texto propio: sus textos los leen sus pasos. */
internal fun fullSessionEntity(
    id: String,
    startedAt: Instant = Instant.ofEpochMilli(1_000),
) = sessionEntity(id = id, textId = null, startedAt = startedAt).copy(planKind = SessionPlanKind.FULL)

/** Una sesión de un texto con su paso 0, como la escribe el repositorio: en una transacción. */
internal suspend fun SessionDao.insertReading(session: SessionEntity) =
    insertWithSteps(session, listOf(stepZeroOf(session)))
