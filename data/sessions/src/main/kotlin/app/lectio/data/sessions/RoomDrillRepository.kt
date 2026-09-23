package app.lectio.data.sessions

import app.lectio.core.database.dao.DrillDao
import app.lectio.core.database.entity.DrillResultEntity
import app.lectio.core.database.entity.DrillTrialEntity
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillTrialRecord
import app.lectio.core.model.DrillType
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.domain.DrillRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * [DrillRepository] sobre Room (`drill_result` y `drill_trial`, v7). La transacción de una pasada
 * entera vive en un solo DAO, [DrillDao.saveRun]; aquí se comprueba antes de escribir que lo que llega
 * cuadra —el resultado, los ensayos, el fragmento y el paso son de la misma pasada y del mismo paso—,
 * porque la base no lo impone: `drill_result.sessionId` no es clave ajena.
 */
class RoomDrillRepository(private val drills: DrillDao) : DrillRepository {
    override suspend fun saveRun(
        result: DrillResultRecord,
        trials: List<DrillTrialRecord>,
        block: BlockRecord?,
        step: SessionStepRecord?,
    ): Boolean {
        require(trials.all { it.drillResultId == result.id }) { "los ensayos son de la pasada ${result.id}" }
        require((block == null) == (step == null)) { "el fragmento y el paso van juntos" }
        require((step == null) == (result.sessionId == null)) {
            "una pasada de una sesión guarda su fragmento y su paso; una libre, ninguno"
        }
        if (step != null && block != null) {
            require(result.sessionId == step.sessionId && result.stepIndex == step.stepIndex) {
                "la pasada ${result.id} no es del paso ${step.stepIndex} de ${step.sessionId}"
            }
            require(block.sessionId == step.sessionId && block.stepIndex == step.stepIndex) {
                "el fragmento ${block.id} no es del paso ${step.stepIndex} de ${step.sessionId}"
            }
            require(step.status == StepStatus.DONE) { "el paso de una pasada guardada está hecho" }
        }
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
    flaggedCount = flaggedCount, meanResponseMillis = meanResponseMillis, thresholdEstimate = thresholdEstimate,
    thresholdUnit = thresholdUnit, thresholdMillis = thresholdMillis, thresholdCensoring = thresholdCensoring,
    censoredAtHardEnd = censoredAtHardEnd, countedReversals = countedReversals, stopReason = stopReason,
    accuracy = accuracy, timingValid = timingValid,
    eccentricityDeg = eccentricityDeg, eyeDistanceMethod = eyeDistanceMethod, eyeDistanceCm = eyeDistanceCm,
    startedAt = startedAt, completedAt = completedAt,
)

internal fun DrillResultEntity.toRecord() = DrillResultRecord(
    id = id, sessionId = sessionId, stepIndex = stepIndex, drillType = drillType, level = level, seed = seed,
    wordPoolId = wordPoolId, configJson = configJson, frameNanos = frameNanos, displayRefreshHz = displayRefreshHz,
    deviceModel = deviceModel, appVersionCode = appVersionCode,
    fixationFrames = fixationFrames, maskFrames = maskFrames, trialCount = trialCount, correctCount = correctCount,
    flaggedCount = flaggedCount, meanResponseMillis = meanResponseMillis, thresholdEstimate = thresholdEstimate,
    thresholdUnit = thresholdUnit, thresholdMillis = thresholdMillis, thresholdCensoring = thresholdCensoring,
    censoredAtHardEnd = censoredAtHardEnd, countedReversals = countedReversals, stopReason = stopReason,
    accuracy = accuracy, timingValid = timingValid,
    eccentricityDeg = eccentricityDeg, eyeDistanceMethod = eyeDistanceMethod, eyeDistanceCm = eyeDistanceCm,
    startedAt = startedAt, completedAt = completedAt,
)

internal fun DrillTrialRecord.toEntity() = DrillTrialEntity(
    drillResultId = drillResultId, trialIndex = trialIndex, parameterValue = parameterValue, stimulus = stimulus,
    expected = expected, given = given, isCorrect = isCorrect, responseMillis = responseMillis,
    plannedStimulusFrames = plannedStimulusFrames, shownStimulusFrames = shownStimulusFrames,
    stimulusNanos = stimulusNanos, maskNanos = maskNanos, flagged = flagged, flagReason = flagReason,
    eccentricityDeg = eccentricityDeg, side = side,
)

internal fun DrillTrialEntity.toRecord() = DrillTrialRecord(
    drillResultId = drillResultId, trialIndex = trialIndex, parameterValue = parameterValue, stimulus = stimulus,
    expected = expected, given = given, isCorrect = isCorrect, responseMillis = responseMillis,
    plannedStimulusFrames = plannedStimulusFrames, shownStimulusFrames = shownStimulusFrames,
    stimulusNanos = stimulusNanos, maskNanos = maskNanos, flagged = flagged, flagReason = flagReason,
    eccentricityDeg = eccentricityDeg, side = side,
)
