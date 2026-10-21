package app.lectio.data.strength

import app.lectio.core.database.entity.BodyWeightEntity
import app.lectio.core.database.entity.StrengthDoubtEntity
import app.lectio.core.database.entity.StrengthRepEntity
import app.lectio.core.database.entity.StrengthSessionEntity
import app.lectio.core.database.entity.StrengthSetEntity
import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthRepRecord
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord

/*
 * Los traductores entre las entidades de `strength.db` y los registros de `:core:model` (fase 12, docs/03 §7):
 * **los únicos del proyecto**. Los usan el repositorio de la sesión en vivo, el del registro y el panel
 * (`RoomStrengthHistory`, que solo los compone), el volcado y la restauración, y vivir en un solo sitio es lo que
 * impide que dos copias se separen sin que nadie lo note (docs/09 G309, G775).
 *
 * Son campo a campo y con argumentos con nombre: una entidad y su registro tienen los mismos campos, y un campo
 * nuevo que no se traduzca no compila en vez de viajar vacío. El congelado de la sesión no se traduce: la entidad lo
 * embebe tal cual (`@Embedded(prefix = "cfg_")`), sin una segunda clase que lo copie.
 */

internal fun StrengthSessionEntity.toRecord(): StrengthSessionRecord = StrengthSessionRecord(
    id = id,
    startedAt = startedAt,
    endedAt = endedAt,
    endReason = endReason,
    recordedDurationMicros = recordedDurationMicros,
    linkMode = linkMode,
    liveGapCount = liveGapCount,
    registryState = registryState,
    definitiveAt = definitiveAt,
    analyzerId = analyzerId,
    analyzerThresholdsHash = analyzerThresholdsHash,
    unreliable = unreliable,
    uploadState = uploadState,
    uploadAttempts = uploadAttempts,
    uploadLastError = uploadLastError,
    uploadLastAttemptAt = uploadLastAttemptAt,
    videoFileName = videoFileName,
    videoDeletedAt = videoDeletedAt,
    deviceModel = deviceModel,
    appVersionCode = appVersionCode,
    config = config,
)

internal fun StrengthSessionRecord.toEntity(): StrengthSessionEntity = StrengthSessionEntity(
    id = id,
    startedAt = startedAt,
    endedAt = endedAt,
    endReason = endReason,
    recordedDurationMicros = recordedDurationMicros,
    linkMode = linkMode,
    liveGapCount = liveGapCount,
    registryState = registryState,
    definitiveAt = definitiveAt,
    analyzerId = analyzerId,
    analyzerThresholdsHash = analyzerThresholdsHash,
    unreliable = unreliable,
    uploadState = uploadState,
    uploadAttempts = uploadAttempts,
    uploadLastError = uploadLastError,
    uploadLastAttemptAt = uploadLastAttemptAt,
    videoFileName = videoFileName,
    videoDeletedAt = videoDeletedAt,
    deviceModel = deviceModel,
    appVersionCode = appVersionCode,
    config = config,
)

internal fun StrengthSetEntity.toRecord(): StrengthSetRecord = StrengthSetRecord(
    id = id,
    sessionId = sessionId,
    orderIndex = orderIndex,
    exercise = exercise,
    exerciseOrigin = exerciseOrigin,
    exerciseConfidence = exerciseConfidence,
    startMicros = startMicros,
    endMicros = endMicros,
    detectedRepCount = detectedRepCount,
    repCount = repCount,
    repCountOrigin = repCountOrigin,
    repCountConfidence = repCountConfidence,
    loadKg = loadKg,
    loadOrigin = loadOrigin,
    detectedLoadKg = detectedLoadKg,
    loadConfidence = loadConfidence,
    discsRead = discsRead,
    clipName = clipName,
    clipSha256 = clipSha256,
)

internal fun StrengthSetRecord.toEntity(): StrengthSetEntity = StrengthSetEntity(
    id = id,
    sessionId = sessionId,
    orderIndex = orderIndex,
    exercise = exercise,
    exerciseOrigin = exerciseOrigin,
    exerciseConfidence = exerciseConfidence,
    startMicros = startMicros,
    endMicros = endMicros,
    detectedRepCount = detectedRepCount,
    repCount = repCount,
    repCountOrigin = repCountOrigin,
    repCountConfidence = repCountConfidence,
    loadKg = loadKg,
    loadOrigin = loadOrigin,
    detectedLoadKg = detectedLoadKg,
    loadConfidence = loadConfidence,
    discsRead = discsRead,
    clipName = clipName,
    clipSha256 = clipSha256,
)

internal fun StrengthRepEntity.toRecord(): StrengthRepRecord = StrengthRepRecord(
    setId = setId,
    repIndex = repIndex,
    startMicros = startMicros,
    turnMicros = turnMicros,
    endMicros = endMicros,
    confidence = confidence,
    bottomReached = bottomReached,
    topReached = topReached,
    meanConcentricVelocityCmPerS = meanConcentricVelocityCmPerS,
    rangeOfMotionCm = rangeOfMotionCm,
)

internal fun StrengthRepRecord.toEntity(): StrengthRepEntity = StrengthRepEntity(
    setId = setId,
    repIndex = repIndex,
    startMicros = startMicros,
    turnMicros = turnMicros,
    endMicros = endMicros,
    confidence = confidence,
    bottomReached = bottomReached,
    topReached = topReached,
    meanConcentricVelocityCmPerS = meanConcentricVelocityCmPerS,
    rangeOfMotionCm = rangeOfMotionCm,
)

internal fun StrengthDoubtEntity.toRecord(): StrengthDoubtRecord = StrengthDoubtRecord(
    id = id,
    sessionId = sessionId,
    setId = setId,
    setStartMicros = setStartMicros,
    kind = kind,
    raisedBy = raisedBy,
    moment = moment,
    confidence = confidence,
    detected = detected,
    answer = answer,
    outcome = outcome,
    askedAt = askedAt,
    answeredAt = answeredAt,
    reaskOf = reaskOf,
)

internal fun StrengthDoubtRecord.toEntity(): StrengthDoubtEntity = StrengthDoubtEntity(
    id = id,
    sessionId = sessionId,
    setId = setId,
    setStartMicros = setStartMicros,
    kind = kind,
    raisedBy = raisedBy,
    moment = moment,
    confidence = confidence,
    detected = detected,
    answer = answer,
    outcome = outcome,
    askedAt = askedAt,
    answeredAt = answeredAt,
    reaskOf = reaskOf,
)

internal fun BodyWeightEntity.toRecord(): BodyWeightRecord = BodyWeightRecord(id = id, recordedAt = recordedAt, kg = kg)

internal fun BodyWeightRecord.toEntity(): BodyWeightEntity = BodyWeightEntity(id = id, recordedAt = recordedAt, kg = kg)
