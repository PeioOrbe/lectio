package app.lectio.data.sessions

import app.lectio.core.database.dao.BlockDao
import app.lectio.core.database.dao.SessionDao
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
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** [SessionRepository] sobre Room. La transacción de [saveBlock] la hace el DAO. */
class RoomSessionRepository(
    private val sessions: SessionDao,
    private val blocks: BlockDao,
) : SessionRepository {
    override suspend fun create(session: SessionRecord) = sessions.insert(session.toEntity())

    override suspend fun update(session: SessionRecord) = sessions.update(session.toEntity())

    override suspend fun get(id: String): SessionRecord? = sessions.get(id)?.toRecord()

    override suspend fun saveBlock(
        session: SessionRecord,
        block: BlockRecord,
        segments: List<BlockSegmentRecord>,
        samples: List<PresentationSampleRecord>,
        events: List<InteractionRecord>,
    ) = sessions.saveBlock(
        session.toEntity(),
        block.toEntity(),
        segments.map { it.toEntity() },
        samples.map { it.toEntity() },
        events.map { it.toEntity() },
    )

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
}

internal fun SessionRecord.toEntity() = SessionEntity(
    id = id, profileId = profileId, startedAt = startedAt, endedAt = endedAt, mode = mode, textId = textId,
    segmentId = segmentId, levelId = levelId, plannedBy = plannedBy, experimentRunId = experimentRunId,
    experimentArm = experimentArm, textGenre = textGenre, textDifficultyScore = textDifficultyScore,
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
    segmentId = segmentId, levelId = levelId, plannedBy = plannedBy, experimentRunId = experimentRunId,
    experimentArm = experimentArm, textGenre = textGenre, textDifficultyScore = textDifficultyScore,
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

internal fun PresentationSampleRecord.toEntity() = PresentationSampleEntity(
    blockId = blockId, segmentIndex = segmentIndex, itemIndex = itemIndex, wordIndex = wordIndex, itemChars = itemChars,
    itemWords = itemWords, nominalDurationNanos = nominalDurationNanos, actualDurationNanos = actualDurationNanos,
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
