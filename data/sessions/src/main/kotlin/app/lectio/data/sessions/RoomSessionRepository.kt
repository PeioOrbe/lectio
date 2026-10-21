package app.lectio.data.sessions

import app.lectio.core.database.dao.BlockDao
import app.lectio.core.database.dao.SessionDao
import app.lectio.core.database.dao.TimingDao
import app.lectio.core.database.entity.BlockSegmentEntity
import app.lectio.core.database.entity.InteractionEventEntity
import app.lectio.core.database.entity.PresentationSampleEntity
import app.lectio.core.database.entity.SessionBlockEntity
import app.lectio.core.database.entity.SessionEntity
import app.lectio.core.database.entity.SessionStepEntity
import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.domain.SessionRepository
import app.lectio.domain.SessionWriteRules
import app.lectio.domain.TextReadingSummary
import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * [SessionRepository] sobre Room, en dos bases: el histórico en `lectio.db` ([sessions],
 * [blocks]) y las muestras de timing en `timing.db` ([timing]), que queda fuera del respaldo en
 * la nube (docs/03 §5.1).
 *
 * **El espejo** (v7, docs/03 §2.4): en una sesión [SessionPlanKind.READING], [create],
 * [update], [close] y [saveBlock] escriben también su paso 0 en la misma transacción que la sesión
 * (`SessionDao.insertWithSteps`, `updateMirrored`, `closeMirrored`, `saveBlockMirrored`), así que
 * ninguna escritura de la sesión deja el paso 0 desfasado. Lo que el paso 0 copia de la sesión y lo que
 * conserva lo decide [SessionStepRecord.mirrorOf]; aquí solo se escribe. Las sesiones con plan no tienen
 * espejo.
 *
 * Lo que la base no impone —qué clase de sesión se crea por dónde, de qué paso es un fragmento, de qué
 * lectura cuelgan unas respuestas— lo comprueba [SessionWriteRules] antes de escribir, igual que en los
 * dobles de las pruebas.
 *
 * **La lectura de corrido** (v11, fase 9): `continuedToEnd` y `sittingId` van y vuelven en los cuatro
 * traductores de abajo, de la sesión y del paso, y en el paso 0 los copia [SessionStepRecord.mirrorOf]
 * como todo lo demás. El marcador de «Seguir leyendo» no es una columna: es [lastWordReadIn].
 */
@Suppress("TooManyFunctions") // implementa SessionRepository entero: un repositorio por agregado
class RoomSessionRepository(
    private val sessions: SessionDao,
    private val blocks: BlockDao,
    private val timing: TimingDao,
    /** Solo para fechar las respuestas que llegan sin `answeredAt` ([completeQuestionStep]). */
    private val clock: Clock = Clock.systemUTC(),
) : SessionRepository {
    override suspend fun create(session: SessionRecord) {
        SessionWriteRules.requireCreatable(session)
        sessions.insertWithSteps(session.toEntity(), listOf(SessionStepRecord.mirrorOf(session).toEntity()))
    }

    override suspend fun update(session: SessionRecord) {
        if (session.mirrored) {
            sessions.updateMirrored(session.toEntity(), session.mirror())
        } else {
            sessions.update(session.toEntity())
        }
    }

    /**
     * La sesión y los totales del perfil en una transacción de `lectio.db` ([SessionDao.close]) y, en
     * una sesión `READING`, también su paso 0, que pasa a `DONE` con ella ([SessionDao.closeMirrored]).
     * [addToTotals] va tal cual: lo decide quien cierra (`SessionLifecycle.finish`, G578), no esto.
     */
    override suspend fun close(
        closed: SessionRecord,
        addToTotals: Boolean,
    ): Boolean = if (closed.mirrored) {
        sessions.closeMirrored(closed.toEntity(), addToTotals, closed.mirror())
    } else {
        sessions.close(closed.toEntity(), addToTotals)
    }

    override suspend fun get(id: String): SessionRecord? = sessions.get(id)?.toRecord()

    /**
     * Primero la transacción de `lectio.db` (la sesión al día, el bloque, sus segmentos y
     * eventos, que hace [SessionDao.saveBlock], y en una sesión `READING` también su paso 0); después
     * las muestras en `timing.db`, fechadas con el `endedAt` del bloque para la poda.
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
        SessionWriteRules.requireSessionBlock(session, block)
        if (session.mirrored) {
            sessions.saveBlockMirrored(
                session.toEntity(),
                session.mirror(),
                block.toEntity(),
                segments.map { it.toEntity() },
                events.map { it.toEntity() },
            )
        } else {
            sessions.saveBlock(
                session.toEntity(),
                block.toEntity(),
                segments.map { it.toEntity() },
                events.map { it.toEntity() },
            )
        }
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

    override suspend fun openWithOtherVersion(appVersionCode: Int): List<SessionRecord> =
        sessions.openWithOtherVersion(appVersionCode).map { it.toRecord() }

    override fun observeAll(): Flow<List<SessionRecord>> = sessions.observeAll().map { list ->
        list.map { it.toRecord() }
    }

    override fun observeOfText(textId: String): Flow<List<SessionRecord>> =
        sessions.observeOfText(textId).map { list -> list.map { it.toRecord() } }

    /**
     * Los trozos que dejó leídos algún paso: completados o continuaciones terminadas (`continuedToEnd`,
     * v11), que es la regla de `SessionStepRecord.finishedChunk` y la escribe la consulta
     * ([SessionDao.observeCompletedSegmentIds]). Room vuelve a emitir con cualquier cambio en
     * `session_step`; solo pasa un conjunto que cambió.
     */
    override fun observeCompletedSegmentIds(textId: String): Flow<Set<String>> =
        sessions.observeCompletedSegmentIds(textId).map { it.toSet() }.distinctUntilChanged()

    override fun observeReadingsOf(textId: String): Flow<List<SessionStepRecord>> =
        sessions.observeStartedStepsOfText(textId).map { list -> list.map { it.toRecord() } }.distinctUntilChanged()

    /**
     * El tiempo leído en páginas del texto ([SessionDao.comfortActiveMillisOf]): solo los pasos `COMFORT` ya
     * cerrados. Cada fragmento guardado toca `session_step` y Room vuelve a emitir; solo pasa una suma que
     * cambió.
     */
    override fun observeComfortActiveMillis(textId: String): Flow<Long> =
        sessions.comfortActiveMillisOf(textId).distinctUntilChanged()

    /**
     * El marcador de «Seguir leyendo» (v11, fase 9): la última palabra del fragmento más reciente, por su
     * cierre, que leyó [segmentId], sea del paso que sea —también el de una sesión con plan, cuya fila no
     * nombra ningún trozo— ([BlockDao.lastEndWordOfSegment]). Los fragmentos sin palabra no cuentan. Sale
     * de lo que ya se guarda, solo de `lectio.db`, así que viaja en el respaldo con las sesiones.
     */
    override suspend fun lastWordReadIn(segmentId: String): Int? = blocks.lastEndWordOfSegment(segmentId)

    override suspend fun hasSessions(textId: String): Boolean = sessions.hasSessions(textId)

    /**
     * Una consulta agregada para todos los textos ([SessionDao.observeReadingSummaries]); un texto
     * sin lecturas no está en el mapa. Como [observeCompletedSegmentIds], solo pasa lo que cambió:
     * cada bloque guardado toca `session_step`, y la biblioteca no tiene por qué recomponerse con él.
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

    override suspend fun ofLevel(levelId: Int): List<SessionRecord> = sessions.ofLevel(levelId).map { it.toRecord() }

    override suspend fun closedWithoutOutcome(): List<SessionRecord> = sessions.closedWithoutOutcome().map {
        it.toRecord()
    }

    // --- pasos (v7, docs/03 §2.4) ---

    override suspend fun createWithSteps(
        session: SessionRecord,
        steps: List<SessionStepRecord>,
    ) {
        SessionWriteRules.requirePlan(session, steps)
        sessions.insertWithSteps(session.toEntity(), steps.map { it.toEntity() })
    }

    override suspend fun stepsOf(sessionId: String): List<SessionStepRecord> = sessions.stepsOf(sessionId).map {
        it.toRecord()
    }

    override suspend fun step(
        sessionId: String,
        stepIndex: Int,
    ): SessionStepRecord? = sessions.step(sessionId, stepIndex)?.toRecord()

    override fun observeSteps(sessionId: String): Flow<List<SessionStepRecord>> =
        sessions.observeSteps(sessionId).map { list -> list.map { it.toRecord() } }

    /** Room vuelve a emitir con cualquier cambio en `session_step`; solo pasa una lista que cambió. */
    override fun observeForLevelSteps(): Flow<List<SessionStepRecord>> =
        sessions.observeForLevelSteps().map { list -> list.map { it.toRecord() } }.distinctUntilChanged()

    override suspend fun updateStep(step: SessionStepRecord) {
        check(sessions.updateStep(step.toEntity()) == 1) { "el paso ${step.stepIndex} de ${step.sessionId} no existe" }
    }

    override suspend fun updateSteps(steps: List<SessionStepRecord>) = sessions.updateSteps(steps.map { it.toEntity() })

    /**
     * Como [saveBlock]: primero la transacción de `lectio.db` —con la sesión, si llega, en la misma
     * ([SessionDao.saveStepBlockAndSession])— y después las muestras en `timing.db`.
     */
    override suspend fun saveStepBlock(
        step: SessionStepRecord,
        block: BlockRecord,
        segments: List<BlockSegmentRecord>,
        samples: List<PresentationSampleRecord>,
        events: List<InteractionRecord>,
        session: SessionRecord?,
    ) {
        SessionWriteRules.requireStepBlock(step, block, session)
        val stepRow = step.toEntity()
        val blockRow = block.toEntity()
        val segmentRows = segments.map { it.toEntity() }
        val eventRows = events.map { it.toEntity() }
        if (session == null) {
            sessions.saveStepBlock(stepRow, blockRow, segmentRows, eventRows)
        } else {
            sessions.saveStepBlockAndSession(session.toEntity(), stepRow, blockRow, segmentRows, eventRows)
        }
        if (samples.isNotEmpty()) timing.insertSamples(samples.map { it.toEntity(recordedAt = block.endedAt) })
    }

    override suspend fun completeQuestionStep(
        step: SessionStepRecord,
        answers: List<AnswerRecord>,
        readingStep: SessionStepRecord?,
        retentionStep: SessionStepRecord?,
    ): Boolean {
        SessionWriteRules.requireQuestionStep(step, answers, readingStep, retentionStep)
        val others = listOfNotNull(readingStep, retentionStep)
        val now = Instant.now(clock)
        return sessions.completeQuestionStep(
            step.toEntity(),
            answers.map { it.toEntity(stampedAt = now) },
            others.map { it.toEntity() },
        )
    }

    /** Una sesión `READING` tiene su paso 0 como espejo (docs/03 §2.4); las demás, no. */
    private val SessionRecord.mirrored: Boolean get() = planKind == SessionPlanKind.READING

    /** El paso 0 que tiene que quedar a partir del que hay: la regla es [SessionStepRecord.mirrorOf]. */
    private fun SessionRecord.mirror(): (SessionStepEntity?) -> SessionStepEntity = { previous ->
        SessionStepRecord.mirrorOf(this, previous?.toRecord()).toEntity()
    }
}

internal fun SessionRecord.toEntity() = SessionEntity(
    id = id, profileId = profileId, startedAt = startedAt, endedAt = endedAt, mode = mode, textId = textId,
    segmentId = segmentId, levelId = levelId, plannedBy = plannedBy, role = role, planKind = planKind,
    experimentRunId = experimentRunId, experimentArm = experimentArm, textGenre = textGenre,
    textDifficultyScore = textDifficultyScore, difficultyFormulaId = difficultyFormulaId,
    wordsPresented = wordsPresented, charsPresented = charsPresented,
    syllablesPresented = syllablesPresented, activeMillis = activeMillis, nominalWpm = nominalWpm,
    nominalMillis = nominalMillis,
    achievedWpm = achievedWpm, comprehension = comprehension, comprehensionCorrected = comprehensionCorrected,
    effectiveWpm = effectiveWpm, scoreFormulaId = scoreFormulaId, retentionImmediate = retentionImmediate,
    backtrackCount = backtrackCount, pauseCount = pauseCount, speedAdjustCount = speedAdjustCount,
    completed = completed, timingValid = timingValid, extractionQualityLow = extractionQualityLow,
    powerSaveActive = powerSaveActive, excludedFromAnalysis = excludedFromAnalysis,
    timingJitterP95Nanos = timingJitterP95Nanos, displayRefreshHz = displayRefreshHz, deviceModel = deviceModel,
    appVersionCode = appVersionCode, config = config, continuedToEnd = continuedToEnd, sittingId = sittingId,
)

internal fun SessionEntity.toRecord() = SessionRecord(
    id = id, profileId = profileId, startedAt = startedAt, endedAt = endedAt, mode = mode, textId = textId,
    segmentId = segmentId, levelId = levelId, plannedBy = plannedBy, role = role, planKind = planKind,
    experimentRunId = experimentRunId, experimentArm = experimentArm, textGenre = textGenre,
    textDifficultyScore = textDifficultyScore, difficultyFormulaId = difficultyFormulaId,
    wordsPresented = wordsPresented, charsPresented = charsPresented,
    syllablesPresented = syllablesPresented, activeMillis = activeMillis, nominalWpm = nominalWpm,
    nominalMillis = nominalMillis,
    achievedWpm = achievedWpm, comprehension = comprehension, comprehensionCorrected = comprehensionCorrected,
    effectiveWpm = effectiveWpm, scoreFormulaId = scoreFormulaId, retentionImmediate = retentionImmediate,
    backtrackCount = backtrackCount, pauseCount = pauseCount, speedAdjustCount = speedAdjustCount,
    completed = completed, timingValid = timingValid, extractionQualityLow = extractionQualityLow,
    powerSaveActive = powerSaveActive, excludedFromAnalysis = excludedFromAnalysis,
    timingJitterP95Nanos = timingJitterP95Nanos, displayRefreshHz = displayRefreshHz, deviceModel = deviceModel,
    appVersionCode = appVersionCode, config = config, continuedToEnd = continuedToEnd, sittingId = sittingId,
)

internal fun BlockRecord.toEntity() = SessionBlockEntity(
    id = id, sessionId = sessionId, orderIndex = orderIndex, kind = kind, mode = mode, startedAt = startedAt,
    endedAt = endedAt, nominalWpm = nominalWpm, achievedWpm = achievedWpm, wordsPresented = wordsPresented,
    charsPresented = charsPresented, syllablesPresented = syllablesPresented, itemsPresented = itemsPresented,
    activeMillis = activeMillis, nominalMillis = nominalMillis, backtrackCount = backtrackCount,
    timingErrorMeanNanos = timingErrorMeanNanos, timingJitterP95Nanos = timingJitterP95Nanos,
    timingValid = timingValid, timingErrorSignedNanos = timingErrorSignedNanos, timingEventCount = timingEventCount,
    framePeriodNanos = framePeriodNanos,
    comprehension = comprehension, comprehensionCorrected = comprehensionCorrected, accuracy = accuracy,
    startWordIndex = startWordIndex, endWordIndex = endWordIndex, stepIndex = stepIndex,
)

internal fun SessionBlockEntity.toRecord() = BlockRecord(
    id = id, sessionId = sessionId, orderIndex = orderIndex, kind = kind, mode = mode, startedAt = startedAt,
    endedAt = endedAt, nominalWpm = nominalWpm, achievedWpm = achievedWpm, wordsPresented = wordsPresented,
    charsPresented = charsPresented, syllablesPresented = syllablesPresented, itemsPresented = itemsPresented,
    activeMillis = activeMillis, nominalMillis = nominalMillis, backtrackCount = backtrackCount,
    timingErrorMeanNanos = timingErrorMeanNanos, timingJitterP95Nanos = timingJitterP95Nanos,
    timingValid = timingValid, timingErrorSignedNanos = timingErrorSignedNanos, timingEventCount = timingEventCount,
    framePeriodNanos = framePeriodNanos,
    comprehension = comprehension, comprehensionCorrected = comprehensionCorrected, accuracy = accuracy,
    startWordIndex = startWordIndex, endWordIndex = endWordIndex, stepIndex = stepIndex,
)

internal fun SessionStepRecord.toEntity() = SessionStepEntity(
    sessionId = sessionId, stepIndex = stepIndex, kind = kind, mode = mode, status = status, skipReason = skipReason,
    plannedMillis = plannedMillis, forLevel = forLevel, role = role, textId = textId, segmentId = segmentId,
    textGenre = textGenre, textDifficultyScore = textDifficultyScore,
    segmentDifficultyScore = segmentDifficultyScore, difficultyFormulaId = difficultyFormulaId,
    targetWpm = targetWpm, drillType = drillType, aboutStepIndex = aboutStepIndex, delayBucket = delayBucket,
    questionCount = questionCount, questionSetId = questionSetId, questionIds = questionIds, startedAt = startedAt,
    completedAt = completedAt, completed = completed, wordsPresented = wordsPresented,
    charsPresented = charsPresented, syllablesPresented = syllablesPresented, activeMillis = activeMillis,
    nominalMillis = nominalMillis, nominalWpm = nominalWpm, achievedWpm = achievedWpm,
    backtrackCount = backtrackCount, timingValid = timingValid, timingJitterP95Nanos = timingJitterP95Nanos,
    extractionQualityLow = extractionQualityLow, excludedFromAnalysis = excludedFromAnalysis,
    displayRefreshHz = displayRefreshHz, powerSaveActive = powerSaveActive,
    comprehension = comprehension, comprehensionCorrected = comprehensionCorrected, effectiveWpm = effectiveWpm,
    scoreFormulaId = scoreFormulaId, accuracy = accuracy, config = config, continuedToEnd = continuedToEnd,
    sittingId = sittingId,
)

internal fun SessionStepEntity.toRecord() = SessionStepRecord(
    sessionId = sessionId, stepIndex = stepIndex, kind = kind, mode = mode, status = status, skipReason = skipReason,
    plannedMillis = plannedMillis, forLevel = forLevel, role = role, textId = textId, segmentId = segmentId,
    textGenre = textGenre, textDifficultyScore = textDifficultyScore,
    segmentDifficultyScore = segmentDifficultyScore, difficultyFormulaId = difficultyFormulaId,
    targetWpm = targetWpm, drillType = drillType, aboutStepIndex = aboutStepIndex, delayBucket = delayBucket,
    questionCount = questionCount, questionSetId = questionSetId, questionIds = questionIds, startedAt = startedAt,
    completedAt = completedAt, completed = completed, wordsPresented = wordsPresented,
    charsPresented = charsPresented, syllablesPresented = syllablesPresented, activeMillis = activeMillis,
    nominalMillis = nominalMillis, nominalWpm = nominalWpm, achievedWpm = achievedWpm,
    backtrackCount = backtrackCount, timingValid = timingValid, timingJitterP95Nanos = timingJitterP95Nanos,
    extractionQualityLow = extractionQualityLow, excludedFromAnalysis = excludedFromAnalysis,
    displayRefreshHz = displayRefreshHz, powerSaveActive = powerSaveActive,
    comprehension = comprehension, comprehensionCorrected = comprehensionCorrected, effectiveWpm = effectiveWpm,
    scoreFormulaId = scoreFormulaId, accuracy = accuracy, config = config, continuedToEnd = continuedToEnd,
    sittingId = sittingId,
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
