package app.lectio.data.sessions

import app.lectio.core.database.dao.DrillDao
import app.lectio.core.database.entity.DrillResultEntity
import app.lectio.core.database.entity.DrillTrialEntity
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillTrialRecord
import app.lectio.core.model.DrillType
import app.lectio.core.model.SessionStepRecord
import app.lectio.domain.DrillRepository
import app.lectio.domain.SessionWriteRules
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * [DrillRepository] sobre Room (`drill_result` y `drill_trial`, v7). La transacción de una pasada
 * entera vive en un solo DAO, [DrillDao.saveRun]; antes de escribir, [SessionWriteRules.requireDrillRun]
 * comprueba que lo que llega cuadra —los recuentos con los ensayos; el resultado, el fragmento y el paso,
 * del mismo paso—, porque la base no lo impone: `drill_result.sessionId` no es clave ajena.
 */
class RoomDrillRepository(private val drills: DrillDao) : DrillRepository {
    override suspend fun saveRun(
        result: DrillResultRecord,
        trials: List<DrillTrialRecord>,
        block: BlockRecord?,
        step: SessionStepRecord?,
    ): Boolean {
        SessionWriteRules.requireDrillRun(result, trials, block, step)
        return drills.saveRun(result.toEntity(), trials.map { it.toEntity() }, block?.toEntity(), step?.toEntity())
    }

    override suspend fun get(id: String): DrillResultRecord? = drills.get(id)?.toRecord()

    override suspend fun history(type: DrillType): List<DrillResultRecord> = drills.historyOf(type).map {
        it.toRecord()
    }

    override fun observeHistory(type: DrillType): Flow<List<DrillResultRecord>> =
        drills.observeHistoryOf(type).map { list -> list.map { it.toRecord() } }

    override suspend fun ofSession(sessionId: String): List<DrillResultRecord> =
        drills.resultsOfSession(sessionId).map { it.toRecord() }

    override suspend fun trialsOf(resultId: String): List<DrillTrialRecord> = drills.trialsOf(resultId).map {
        it.toRecord()
    }
}

internal fun DrillResultRecord.toEntity() = DrillResultEntity(
    id = id, sessionId = sessionId, stepIndex = stepIndex, drillType = drillType, level = level, seed = seed,
    wordPoolId = wordPoolId, configJson = configJson, frameNanos = frameNanos, displayRefreshHz = displayRefreshHz,
    deviceModel = deviceModel, appVersionCode = appVersionCode,
    fixationFrames = fixationFrames, maskFrames = maskFrames, trialCount = trialCount, correctCount = correctCount,
    staircaseTrialCount = staircaseTrialCount, staircaseCorrectCount = staircaseCorrectCount,
    flaggedCount = flaggedCount, meanResponseMillis = meanResponseMillis, thresholdEstimate = thresholdEstimate,
    thresholdUnit = thresholdUnit, thresholdMillis = thresholdMillis, thresholdCensoring = thresholdCensoring,
    censoredAtHardEnd = censoredAtHardEnd, countedReversals = countedReversals, stopReason = stopReason,
    accuracy = accuracy, timingValid = timingValid, powerSaveActive = powerSaveActive,
    eccentricityDeg = eccentricityDeg, eyeDistanceMethod = eyeDistanceMethod, eyeDistanceCm = eyeDistanceCm,
    startedAt = startedAt, completedAt = completedAt,
)

internal fun DrillResultEntity.toRecord() = DrillResultRecord(
    id = id, sessionId = sessionId, stepIndex = stepIndex, drillType = drillType, level = level, seed = seed,
    wordPoolId = wordPoolId, configJson = configJson, frameNanos = frameNanos, displayRefreshHz = displayRefreshHz,
    deviceModel = deviceModel, appVersionCode = appVersionCode,
    fixationFrames = fixationFrames, maskFrames = maskFrames, trialCount = trialCount, correctCount = correctCount,
    staircaseTrialCount = staircaseTrialCount, staircaseCorrectCount = staircaseCorrectCount,
    flaggedCount = flaggedCount, meanResponseMillis = meanResponseMillis, thresholdEstimate = thresholdEstimate,
    thresholdUnit = thresholdUnit, thresholdMillis = thresholdMillis, thresholdCensoring = thresholdCensoring,
    censoredAtHardEnd = censoredAtHardEnd, countedReversals = countedReversals, stopReason = stopReason,
    accuracy = accuracy, timingValid = timingValid, powerSaveActive = powerSaveActive,
    eccentricityDeg = eccentricityDeg, eyeDistanceMethod = eyeDistanceMethod, eyeDistanceCm = eyeDistanceCm,
    startedAt = startedAt, completedAt = completedAt,
)

internal fun DrillTrialRecord.toEntity() = DrillTrialEntity(
    drillResultId = drillResultId, trialIndex = trialIndex, parameterValue = parameterValue, stimulus = stimulus,
    expected = expected, given = given, isCorrect = isCorrect, responseMillis = responseMillis,
    plannedStimulusFrames = plannedStimulusFrames, shownStimulusFrames = shownStimulusFrames,
    stimulusNanos = stimulusNanos, maskNanos = maskNanos, flagged = flagged, flagReason = flagReason,
    eccentricityDeg = eccentricityDeg, side = side, drivesStaircase = drivesStaircase,
)

internal fun DrillTrialEntity.toRecord() = DrillTrialRecord(
    drillResultId = drillResultId, trialIndex = trialIndex, parameterValue = parameterValue, stimulus = stimulus,
    expected = expected, given = given, isCorrect = isCorrect, responseMillis = responseMillis,
    plannedStimulusFrames = plannedStimulusFrames, shownStimulusFrames = shownStimulusFrames,
    stimulusNanos = stimulusNanos, maskNanos = maskNanos, flagged = flagged, flagReason = flagReason,
    eccentricityDeg = eccentricityDeg, side = side, drivesStaircase = drivesStaircase,
)
