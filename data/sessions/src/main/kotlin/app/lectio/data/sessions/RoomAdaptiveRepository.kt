package app.lectio.data.sessions

import app.lectio.core.database.dao.AdaptiveDao
import app.lectio.core.database.entity.AdaptiveStateEntity
import app.lectio.core.database.entity.AdaptiveUpdateEntity
import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.domain.AdaptiveCommit
import app.lectio.domain.AdaptiveRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * [AdaptiveRepository] sobre Room (docs/03 §2.7 y §6). El bucket va desplegado en tres columnas en
 * las dos tablas y aquí se vuelve a juntar en [AdaptiveBucket]; los consejos de un ajuste van como
 * nombres separados por coma y aquí vuelven a ser lista.
 */
@Suppress("TooManyFunctions") // implementa AdaptiveRepository entero: un repositorio por agregado
class RoomAdaptiveRepository(private val adaptive: AdaptiveDao) : AdaptiveRepository {
    override suspend fun get(bucket: AdaptiveBucket): AdaptiveStateRecord? =
        adaptive.get(bucket.profileId, bucket.modeFamily, bucket.genreFamily)?.toRecord()

    override suspend fun upsert(state: AdaptiveStateRecord) = adaptive.upsert(state.toEntity())

    override fun observeStates(): Flow<List<AdaptiveStateRecord>> = adaptive.observeAll().map { list ->
        list.map { it.toRecord() }
    }

    override suspend fun recordUpdate(update: AdaptiveUpdateRecord) = adaptive.insertUpdate(update.toEntity())

    /** Una transacción de Room (`AdaptiveDao.applyOutcome`): el ajuste primero, el estado después, o nada. */
    override suspend fun commit(
        state: AdaptiveStateRecord,
        update: AdaptiveUpdateRecord,
    ) = adaptive.applyOutcome(state.toEntity(), update.toEntity())

    override suspend fun updateOf(
        sessionId: String,
        bucket: AdaptiveBucket,
    ): AdaptiveUpdateRecord? =
        adaptive.updateOf(sessionId, bucket.profileId, bucket.modeFamily, bucket.genreFamily)?.toRecord()

    override suspend fun updatesOf(
        bucket: AdaptiveBucket,
        limit: Int,
    ): List<AdaptiveUpdateRecord> =
        adaptive.updatesOf(bucket.profileId, bucket.modeFamily, bucket.genreFamily, limit).map { it.toRecord() }

    override suspend fun observedUpdatesOf(
        bucket: AdaptiveBucket,
        limit: Int,
    ): List<AdaptiveUpdateRecord> =
        adaptive.observedUpdatesOf(bucket.profileId, bucket.modeFamily, bucket.genreFamily, limit)
            .map { it.toRecord() }

    override suspend fun sustainableUpdatesOf(
        bucket: AdaptiveBucket,
        limit: Int,
    ): List<AdaptiveUpdateRecord> =
        adaptive.sustainableUpdatesOf(bucket.profileId, bucket.modeFamily, bucket.genreFamily, limit)
            .map { it.toRecord() }

    override fun observeUpdates(bucket: AdaptiveBucket): Flow<List<AdaptiveUpdateRecord>> =
        adaptive.observeUpdates(bucket.profileId, bucket.modeFamily, bucket.genreFamily).map { list ->
            list.map { it.toRecord() }
        }

    /**
     * Una transacción de Room (`AdaptiveDao.applySessionOutcome`): los ajustes de todos los buckets en
     * su orden, sus estados y la racha del perfil, o nada.
     */
    override suspend fun commitSession(commit: AdaptiveCommit) = adaptive.applySessionOutcome(
        states = commit.buckets.map { it.state.toEntity() },
        updates = commit.buckets.map { it.update.toEntity() },
        profileId = commit.profileId,
        fatigueStreak = commit.fatigueStreak,
    )
}

internal fun AdaptiveStateRecord.toEntity() = AdaptiveStateEntity(
    profileId = bucket.profileId, modeFamily = bucket.modeFamily, genreFamily = bucket.genreFamily,
    priorAsymptote = priorAsymptote, priorW50 = priorW50, priorSlope = priorSlope,
    w50 = w50, slope = slope, asymptote = asymptote, fitConfidence = fitConfidence,
    observationCount = observationCount, currentTargetWpm = currentTargetWpm, sustainableWpm = sustainableWpm,
    sustainableWpmError = sustainableWpmError, plateauDetected = plateauDetected, plateauWpm = plateauWpm,
    lastComprehension = lastComprehension, consecutiveHighComprehension = consecutiveHighComprehension,
    consecutiveLowComprehension = consecutiveLowComprehension, sessionsSinceProbe = sessionsSinceProbe,
    fatigueCap = fatigueCap, updatedAt = updatedAt,
)

internal fun AdaptiveStateEntity.toRecord() = AdaptiveStateRecord(
    bucket = AdaptiveBucket(profileId, modeFamily, genreFamily),
    priorAsymptote = priorAsymptote, priorW50 = priorW50, priorSlope = priorSlope,
    w50 = w50, slope = slope, asymptote = asymptote, fitConfidence = fitConfidence,
    observationCount = observationCount, currentTargetWpm = currentTargetWpm, sustainableWpm = sustainableWpm,
    sustainableWpmError = sustainableWpmError, plateauDetected = plateauDetected, plateauWpm = plateauWpm,
    lastComprehension = lastComprehension, consecutiveHighComprehension = consecutiveHighComprehension,
    consecutiveLowComprehension = consecutiveLowComprehension, sessionsSinceProbe = sessionsSinceProbe,
    fatigueCap = fatigueCap, updatedAt = updatedAt,
)

internal fun AdaptiveUpdateRecord.toEntity() = AdaptiveUpdateEntity(
    id = id, sessionId = sessionId, profileId = bucket.profileId, modeFamily = bucket.modeFamily,
    genreFamily = bucket.genreFamily, observedWpm = observedWpm, observedComprehensionRaw = observedComprehensionRaw,
    observedComprehensionCorrected = observedComprehensionCorrected, observationWeight = observationWeight,
    reason = reason, targetBefore = targetBefore, targetAfter = targetAfter, sustainableWpm = sustainableWpm,
    sustainableWpmError = sustainableWpmError, fitConfidence = fitConfidence, observationCount = observationCount,
    curveActive = curveActive, plateauDetected = plateauDetected, probeNext = probeNext, probeWpm = probeWpm,
    fatigueAdvice = fatigueAdvice.joinNames(), plateauAdvice = plateauAdvice.joinNames(), recordedAt = recordedAt,
)

internal fun AdaptiveUpdateEntity.toRecord() = AdaptiveUpdateRecord(
    id = id, sessionId = sessionId, bucket = AdaptiveBucket(profileId, modeFamily, genreFamily),
    observedWpm = observedWpm, observedComprehensionRaw = observedComprehensionRaw,
    observedComprehensionCorrected = observedComprehensionCorrected, observationWeight = observationWeight,
    reason = reason, targetBefore = targetBefore, targetAfter = targetAfter, sustainableWpm = sustainableWpm,
    sustainableWpmError = sustainableWpmError, fitConfidence = fitConfidence, observationCount = observationCount,
    curveActive = curveActive, plateauDetected = plateauDetected, probeNext = probeNext, probeWpm = probeWpm,
    fatigueAdvice = fatigueAdvice.splitNames(), plateauAdvice = plateauAdvice.splitNames(), recordedAt = recordedAt,
)

/**
 * Nombres de enum separados por coma, como `text.cleanersDisabled`; la lista vacía es `""`. Un
 * nombre con coma o vacío no es un nombre de enum, y aquí se rechaza antes de que llegue a la base.
 */
private fun List<String>.joinNames(): String {
    require(all { it.isNotEmpty() && ',' !in it }) { "un consejo se guarda por el nombre de su enum: $this" }
    return joinToString(",")
}

private fun String.splitNames(): List<String> = if (isEmpty()) emptyList() else split(',')
