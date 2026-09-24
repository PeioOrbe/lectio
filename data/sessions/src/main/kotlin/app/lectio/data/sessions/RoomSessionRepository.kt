package app.lectio.data.sessions

import app.lectio.core.database.dao.BlockDao
import app.lectio.core.database.dao.SessionDao
import app.lectio.core.database.dao.TimingDao
import app.lectio.core.database.entity.BlockSegmentEntity
import app.lectio.core.database.entity.InteractionEventEntity
import app.lectio.core.database.entity.PresentationSampleEntity
import app.lectio.core.database.entity.SessionBlockEntity
import app.lectio.core.database.entity.SessionEntity
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.SessionRecord
import app.lectio.domain.SessionRepository
import app.lectio.domain.TextReadingSummary
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * [SessionRepository] sobre Room, en dos bases: el histórico en `lectio.db` ([sessions],
 * [blocks]) y las muestras de timing en `timing.db` ([timing]), que queda fuera del respaldo en
 * la nube (docs/03 §5.1).
 */
@Suppress("TooManyFunctions") // implementa SessionRepository entero: un repositorio por agregado
class RoomSessionRepository(
    private val sessions: SessionDao,
    private val blocks: BlockDao,
    private val timing: TimingDao,
) : SessionRepository {
    override suspend fun create(session: SessionRecord) = sessions.insert(session.toEntity())

    override suspend fun update(session: SessionRecord) = sessions.update(session.toEntity())

    /** La sesión y los totales del perfil en una transacción de `lectio.db` ([SessionDao.close]). */
    override suspend fun close(closed: SessionRecord): Boolean = sessions.close(closed.toEntity())

    override suspend fun get(id: String): SessionRecord? = sessions.get(id)?.toRecord()

    /**
     * Primero la transacción de `lectio.db` (la sesión al día, el bloque, sus segmentos y
     * eventos, que hace [SessionDao.saveBlock]); después las muestras en `timing.db`, fechadas con
     * el `endedAt` del bloque para la poda.
     *
     * **No es atómico entre las dos bases**: son dos bases de Room con conexiones propias y no
     * comparten transacción. Si la app muere entre las dos escrituras, el bloque queda guardado
     * sin muestras; si falla la segunda, también, y la excepción sube. El orden garantiza que nunca
     * queden muestras de un bloque que no existe. Perder las muestras de un bloque no pierde su
     * timing: el error medio, el jitter y su validez van en el bloque.
     */
    override suspend fun saveBlock(
        session: SessionRecord,
        block: BlockRecord,
        segments: List<BlockSegmentRecord>,
        samples: List<PresentationSampleRecord>,
        events: List<InteractionRecord>,
    ) {
        sessions.saveBlock(
            session.toEntity(),
            block.toEntity(),
            segments.map { it.toEntity() },
            events.map { it.toEntity() },
        )
        if (samples.isNotEmpty()) timing.insertSamples(samples.map { it.toEntity(recordedAt = block.endedAt) })
    }

    override suspend fun blocksOf(sessionId: String): List<BlockRecord> = blocks.blocksOf(sessionId).map {
        it.toRecord()
    }

    override suspend fun segmentsOf(blockId: String): List<BlockSegmentRecord> = blocks.segmentsOf(blockId).map {
        it.toRecord()
    }

    override suspend fun latestOpenSince(since: Instant): SessionRecord? = sessions.latestOpenSince(since)?.toRecord()

    override suspend fun openBefore(before: Instant): List<SessionRecord> = sessions.openBefore(before).map {
        it.toRecord()
    }

    override fun observeAll(): Flow<List<SessionRecord>> = sessions.observeAll().map { list ->
        list.map { it.toRecord() }
    }

    override fun observeOfText(textId: String): Flow<List<SessionRecord>> =
        sessions.observeOfText(textId).map { list -> list.map { it.toRecord() } }

    /** Room vuelve a emitir con cualquier cambio en `session`; solo pasa un conjunto que cambió. */
    override fun observeCompletedSegmentIds(textId: String): Flow<Set<String>> =
        sessions.observeCompletedSegmentIds(textId).map { it.toSet() }.distinctUntilChanged()

    override suspend fun hasSessions(textId: String): Boolean = sessions.hasSessions(textId)

    /**
     * Una consulta agregada para todos los textos ([SessionDao.observeReadingSummaries]); un texto
     * sin sesiones no está en el mapa. Como [observeCompletedSegmentIds], solo pasa lo que cambió:
     * cada bloque guardado toca `session`, y la biblioteca no tiene por qué recomponerse con él.
     */
    override fun observeReadingSummaries(): Flow<Map<String, TextReadingSummary>> = sessions
        .observeReadingSummaries()
        .map { rows ->
            rows.associate {
                it.textId to TextReadingSummary(
                    lastReadAt = it.lastReadAt,
                    completedChunks = it.completedSegments,
                    readWholeBeforeChunks = it.readWholeBeforeChunks,
                )
            }
        }.distinctUntilChanged()

    /** Solo `timing.db`: los agregados de timing de cada bloque siguen en `lectio.db` (docs/10 §29b). */
    override suspend fun pruneSamplesRecordedBefore(before: Instant): Int = timing.pruneRecordedBefore(before)

    override suspend fun measuredForAnalysis(): List<SessionRecord> = sessions.measuredForAnalysis().map {
        it.toRecord()
    }

    override suspend fun ofLevel(levelId: Int): List<SessionRecord> = sessions.ofLevel(levelId).map { it.toRecord() }

    override suspend fun closedWithoutOutcome(): List<SessionRecord> = sessions.closedWithoutOutcome().map {
        it.toRecord()
    }
}

internal fun SessionRecord.toEntity() = SessionEntity(
    id = id, profileId = profileId, startedAt = startedAt, endedAt = endedAt, mode = mode, textId = textId,
    segmentId = segmentId, levelId = levelId, plannedBy = plannedBy, role = role, experimentRunId = experimentRunId,
    experimentArm = experimentArm, textGenre = textGenre, textDifficultyScore = textDifficultyScore,
    difficultyFormulaId = difficultyFormulaId,
    wordsPresented = wordsPresented, charsPresented = charsPresented,
    syllablesPresented = syllablesPresented, activeMillis = activeMillis, nominalWpm = nominalWpm,
    nominalMillis = nominalMillis,
    achievedWpm = achievedWpm, comprehension = comprehension, comprehensionCorrected = comprehensionCorrected,
    effectiveWpm = effectiveWpm, scoreFormulaId = scoreFormulaId, retentionImmediate = retentionImmediate,
    backtrackCount = backtrackCount, pauseCount = pauseCount, speedAdjustCount = speedAdjustCount,
    completed = completed, timingValid = timingValid, extractionQualityLow = extractionQualityLow,
    powerSaveActive = powerSaveActive, excludedFromAnalysis = excludedFromAnalysis,
    timingJitterP95Nanos = timingJitterP95Nanos, displayRefreshHz = displayRefreshHz, deviceModel = deviceModel,
    appVersionCode = appVersionCode, config = config,
)

internal fun SessionEntity.toRecord() = SessionRecord(
    id = id, profileId = profileId, startedAt = startedAt, endedAt = endedAt, mode = mode, textId = textId,
    segmentId = segmentId, levelId = levelId, plannedBy = plannedBy, role = role, experimentRunId = experimentRunId,
    experimentArm = experimentArm, textGenre = textGenre, textDifficultyScore = textDifficultyScore,
    difficultyFormulaId = difficultyFormulaId,
    wordsPresented = wordsPresented, charsPresented = charsPresented,
    syllablesPresented = syllablesPresented, activeMillis = activeMillis, nominalWpm = nominalWpm,
    nominalMillis = nominalMillis,
    achievedWpm = achievedWpm, comprehension = comprehension, comprehensionCorrected = comprehensionCorrected,
    effectiveWpm = effectiveWpm, scoreFormulaId = scoreFormulaId, retentionImmediate = retentionImmediate,
    backtrackCount = backtrackCount, pauseCount = pauseCount, speedAdjustCount = speedAdjustCount,
    completed = completed, timingValid = timingValid, extractionQualityLow = extractionQualityLow,
    powerSaveActive = powerSaveActive, excludedFromAnalysis = excludedFromAnalysis,
    timingJitterP95Nanos = timingJitterP95Nanos, displayRefreshHz = displayRefreshHz, deviceModel = deviceModel,
    appVersionCode = appVersionCode, config = config,
)

internal fun BlockRecord.toEntity() = SessionBlockEntity(
    id = id, sessionId = sessionId, orderIndex = orderIndex, kind = kind, mode = mode, startedAt = startedAt,
    endedAt = endedAt, nominalWpm = nominalWpm, achievedWpm = achievedWpm, wordsPresented = wordsPresented,
    charsPresented = charsPresented, syllablesPresented = syllablesPresented, itemsPresented = itemsPresented,
    activeMillis = activeMillis, nominalMillis = nominalMillis, backtrackCount = backtrackCount,
    timingErrorMeanNanos = timingErrorMeanNanos, timingJitterP95Nanos = timingJitterP95Nanos,
    timingValid = timingValid, timingErrorSignedNanos = timingErrorSignedNanos, timingEventCount = timingEventCount,
    comprehension = comprehension, comprehensionCorrected = comprehensionCorrected, accuracy = accuracy,
    startWordIndex = startWordIndex, endWordIndex = endWordIndex,
)

internal fun SessionBlockEntity.toRecord() = BlockRecord(
    id = id, sessionId = sessionId, orderIndex = orderIndex, kind = kind, mode = mode, startedAt = startedAt,
    endedAt = endedAt, nominalWpm = nominalWpm, achievedWpm = achievedWpm, wordsPresented = wordsPresented,
    charsPresented = charsPresented, syllablesPresented = syllablesPresented, itemsPresented = itemsPresented,
    activeMillis = activeMillis, nominalMillis = nominalMillis, backtrackCount = backtrackCount,
    timingErrorMeanNanos = timingErrorMeanNanos, timingJitterP95Nanos = timingJitterP95Nanos,
    timingValid = timingValid, timingErrorSignedNanos = timingErrorSignedNanos, timingEventCount = timingEventCount,
    comprehension = comprehension, comprehensionCorrected = comprehensionCorrected, accuracy = accuracy,
    startWordIndex = startWordIndex, endWordIndex = endWordIndex,
)

internal fun BlockSegmentRecord.toEntity() = BlockSegmentEntity(
    blockId = blockId,
    segmentIndex = segmentIndex,
    nominalWpm = nominalWpm,
    startItem = startItem,
    wordsPresented = wordsPresented,
    activeMillis = activeMillis,
    nominalMillis = nominalMillis,
    timingErrorMeanNanos = timingErrorMeanNanos,
    timingJitterP95Nanos = timingJitterP95Nanos,
)

internal fun BlockSegmentEntity.toRecord() = BlockSegmentRecord(
    blockId = blockId,
    segmentIndex = segmentIndex,
    nominalWpm = nominalWpm,
    startItem = startItem,
    wordsPresented = wordsPresented,
    activeMillis = activeMillis,
    nominalMillis = nominalMillis,
    timingErrorMeanNanos = timingErrorMeanNanos,
    timingJitterP95Nanos = timingJitterP95Nanos,
)

internal fun PresentationSampleRecord.toEntity(recordedAt: Instant) = PresentationSampleEntity(
    blockId = blockId, recordedAt = recordedAt, segmentIndex = segmentIndex, itemIndex = itemIndex,
    wordIndex = wordIndex, itemChars = itemChars, itemWords = itemWords,
    nominalDurationNanos = nominalDurationNanos, actualDurationNanos = actualDurationNanos,
    nominalOnsetNanos = nominalOnsetNanos, onsetOffsetNanos = onsetOffsetNanos, orpIndex = orpIndex,
    orpStrategyId = orpStrategyId, anchorRelaxed = anchorRelaxed,
)

internal fun InteractionRecord.toEntity() = InteractionEventEntity(
    blockId = blockId,
    segmentIndex = segmentIndex,
    atOffsetNanos = atOffsetNanos,
    type = type,
    wordIndex = wordIndex,
    valueAfter = valueAfter,
)
