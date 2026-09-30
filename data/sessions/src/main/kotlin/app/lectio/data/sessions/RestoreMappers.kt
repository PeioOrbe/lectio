package app.lectio.data.sessions

import app.lectio.core.database.entity.AnswerEntity
import app.lectio.core.database.entity.PresentationSampleEntity
import app.lectio.core.database.entity.QuestionEntity
import app.lectio.core.database.entity.QuestionSetEntity
import app.lectio.core.database.entity.UserProfileEntity
import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionSetRecord
import app.lectio.core.model.UserProfileRecord
import java.time.Instant

/*
 * Traductores que solo hacía falta tener en el sentido de leer, hasta que hubo que restaurar una
 * copia de seguridad (docs/03 §5). Van aparte de los repositorios porque no los usa ninguno: son del
 * importador, y tenerlos juntos deja claro qué es lo que la app escribe al restaurar y nada más.
 *
 * **Y por eso las tres tablas de la v10 no están aquí**, aunque el importador las escriba: los
 * `toEntity` de `ExperimentRunRecord`, `ExperimentSlotRecord` y `TransferTestRecord` viven junto a su
 * repositorio —`RoomExperimentRepository.kt` y `RoomTransferRepository.kt`—, porque allí se usan los
 * **dos** sentidos y el criterio de este fichero es «lo que solo usa el importador». Escribirlos otra
 * vez aquí no sería una duplicación que se pueda separar con el tiempo: sería una redeclaración en el
 * mismo paquete, y no compilaría.
 */

internal fun QuestionSetRecord.toEntity() = QuestionSetEntity(
    id = id,
    segmentId = segmentId,
    segmentHash = segmentHash,
    generatorId = generatorId,
    generatorVersion = generatorVersion,
    qualityTier = qualityTier,
    variant = variant,
    createdAt = createdAt,
    language = language,
)

internal fun QuestionRecord.toEntity() = QuestionEntity(
    id = id,
    questionSetId = questionSetId,
    orderIndex = orderIndex,
    type = type,
    stem = stem,
    options = options,
    correctIndex = correctIndex,
    optionCount = optionCount,
    sourceCharStart = sourceCharStart,
    sourceCharEnd = sourceCharEnd,
    isTrap = isTrap,
    discriminationHint = discriminationHint,
)

internal fun UserProfileRecord.toEntity() = UserProfileEntity(
    id = id,
    createdAt = createdAt,
    displayName = displayName,
    baselineWpm = baselineWpm,
    baselineComprehension = baselineComprehension,
    baselineMeasuredAt = baselineMeasuredAt,
    currentLevel = currentLevel,
    maxWpmEverRecorded = maxWpmEverRecorded,
    bestComprehension = bestComprehension,
    totalSessions = totalSessions,
    totalActiveMillis = totalActiveMillis,
    totalWordsProcessed = totalWordsProcessed,
    preferredWordsPerFixation = preferredWordsPerFixation,
    fatigueStreak = fatigueStreak,
)

/**
 * Como `toEntity(stampedAt)` pero **conservando el `answeredAt` que trae la copia, nulo incluido**.
 *
 * El de escribir pone el reloj de ahora cuando la respuesta no lo trae, que es lo correcto al
 * responder. Al restaurar sería una mentira: diría que contestaste en el momento de restaurar. Un
 * `answeredAt` nulo significa «respuesta anterior a la v7, no se sabe cuándo», y eso es lo que era.
 */
internal fun AnswerRecord.toRestoredEntity() = AnswerEntity(
    sessionId = sessionId,
    blockId = blockId,
    questionId = questionId,
    selectedIndex = selectedIndex,
    isCorrect = isCorrect,
    responseMillis = responseMillis,
    confidence = confidence,
    delayBucket = delayBucket,
    stepIndex = stepIndex,
    answeredAt = answeredAt,
)

/**
 * Una muestra restaurada, con su fecha de poda.
 *
 * **El volcado no la trae**, y no es un descuido: `recordedAt` no es un dato de la presentación sino
 * la fecha por la que las muestras se podan a los seis meses (docs/03 §5.1), así que
 * `PresentationSampleRecord` no la tiene. Se recupera **exacta** y no se inventa: la entidad la
 * define como «el `endedAt` del fragmento», y el fragmento sí viaja en la copia. Si algún día una
 * muestra pudiera llegar sin su fragmento, esto dejaría de ser exacto y habría que llevar la columna
 * en el volcado.
 */
internal fun PresentationSampleRecord.toRestoredEntity(blockEndedAt: Instant) = PresentationSampleEntity(
    blockId = blockId,
    recordedAt = blockEndedAt,
    segmentIndex = segmentIndex,
    itemIndex = itemIndex,
    wordIndex = wordIndex,
    itemChars = itemChars,
    itemWords = itemWords,
    nominalDurationNanos = nominalDurationNanos,
    actualDurationNanos = actualDurationNanos,
    nominalOnsetNanos = nominalOnsetNanos,
    onsetOffsetNanos = onsetOffsetNanos,
    orpIndex = orpIndex,
    orpStrategyId = orpStrategyId,
    anchorRelaxed = anchorRelaxed,
)
