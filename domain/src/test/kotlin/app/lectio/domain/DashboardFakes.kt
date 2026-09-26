package app.lectio.domain

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.engine.metrics.corrected
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/*
 * Dobles y filas de prueba del panel (docs/07 §8). Las lecturas se construyen a mano y no cerrando
 * sesiones de verdad: lo que se prueba aquí es la **clasificación** y los agregados, y una lectura «sin
 * comprensión pero con velocidad efectiva» —una incoherencia que el cierre no puede producir— hay que poder
 * escribirla para comprobar que el panel la dice en vez de pintarla.
 */

/** [DashboardRepository] en memoria: dos listas y nada más. */
class FakeDashboardRepository(
    steps: List<SessionStepRecord> = emptyList(),
    answers: List<TimedScoringAnswer> = emptyList(),
) : DashboardRepository {
    private val stepState = MutableStateFlow(steps)
    private val answerState = MutableStateFlow(answers)

    override fun observeSteps(): Flow<List<SessionStepRecord>> = stepState

    override fun observeUnscheduledRetentionAnswers(): Flow<List<TimedScoringAnswer>> = answerState

    fun setSteps(steps: List<SessionStepRecord>) {
        stepState.value = steps
    }

    fun setAnswers(answers: List<TimedScoringAnswer>) {
        answerState.value = answers
    }
}

/** Filas de prueba del panel, con lo mínimo que cada test cambia. */
@Suppress("LongParameterList") // cada parámetro con su valor neutro: el test pone solo los suyos
object DashboardFixtures {
    const val WORDS = 500

    fun bucket(
        mode: ModeFamily = ModeFamily.WORD_BY_WORD,
        genre: GenreFamily = GenreFamily.INFORMATIVE,
    ): AdaptiveBucket = AdaptiveBucket(SessionLifecycle.LOCAL_PROFILE, mode, genre)

    /** Una lectura de un texto, cerrada: su paso 0 es el espejo de la sesión. */
    fun freeSession(
        id: String,
        atMillis: Long,
        mode: ReadingMode = ReadingMode.RSVP,
        genre: TextGenre = TextGenre.DIVULGACION,
        nominalWpm: Int = 400,
        achievedWpm: Double = 400.0,
        comprehension: Double? = 0.80,
        optionCount: Int = 4,
        excluded: Boolean = false,
        origin: SessionOrigin = SessionOrigin.FREE,
        columns: Int = 1,
    ): SessionRecord {
        val base = TestRecords.session(
            id = id,
            textId = "t1",
            segmentId = "s1",
            startedAtMillis = atMillis,
            completed = true,
        )
        return base.copy(
            mode = mode,
            textGenre = genre,
            plannedBy = origin,
            nominalWpm = nominalWpm,
            achievedWpm = achievedWpm,
            wordsPresented = WORDS,
            comprehension = comprehension,
            comprehensionCorrected = comprehension?.let { corrected(it, optionCount) },
            effectiveWpm = comprehension?.let { achievedWpm * corrected(it, optionCount) },
            excludedFromAnalysis = excluded,
            config = snapshot(optionCount, columns),
        )
    }

    /** La sesión de una sesión con plan: su modo es `ADAPTIVE` y sus lecturas viven en sus pasos. */
    fun planSession(
        id: String,
        atMillis: Long,
        kind: SessionPlanKind = SessionPlanKind.FULL,
        origin: SessionOrigin = SessionOrigin.LEVEL_PROGRAM,
        excluded: Boolean = false,
    ): SessionRecord = TestRecords.session(
        id = id,
        textId = "t1",
        segmentId = "s1",
        startedAtMillis = atMillis,
        completed = true,
    ).copy(
        // una sesión con plan no nombra texto en su fila: lo nombran sus pasos (docs/07 §8)
        textId = null,
        segmentId = null,
        mode = ReadingMode.ADAPTIVE,
        planKind = kind,
        plannedBy = origin,
        levelId = 1,
        excludedFromAnalysis = excluded,
    )

    /** Un paso de lectura de una sesión con plan, ya terminado. */
    fun readingStep(
        sessionId: String,
        stepIndex: Int,
        atMillis: Long,
        mode: ReadingMode = ReadingMode.RSVP,
        genre: TextGenre = TextGenre.DIVULGACION,
        nominalWpm: Int = 400,
        achievedWpm: Double = 400.0,
        comprehension: Double? = 0.80,
        optionCount: Int = 4,
        excluded: Boolean = false,
        targetWpm: Int? = 400,
        segmentDifficulty: Double? = 0.45,
        backtracks: Int = 0,
        columns: Int = 1,
        textId: String = "t1",
    ): SessionStepRecord = SessionStepRecord(
        sessionId = sessionId,
        stepIndex = stepIndex,
        kind = SessionStepRecord.kindFor(mode),
        mode = mode,
        status = StepStatus.DONE,
        textId = textId,
        segmentId = "s$stepIndex",
        textGenre = genre,
        textDifficultyScore = 0.5,
        segmentDifficultyScore = segmentDifficulty,
        difficultyFormulaId = "DIFFICULTY_1",
        targetWpm = targetWpm,
        config = snapshot(optionCount, columns),
        startedAt = Instant.ofEpochMilli(atMillis),
        completedAt = Instant.ofEpochMilli(atMillis + STEP_MILLIS),
        completed = true,
        wordsPresented = WORDS,
        nominalWpm = nominalWpm,
        achievedWpm = achievedWpm,
        backtrackCount = backtracks,
        excludedFromAnalysis = excluded,
        comprehension = comprehension,
        comprehensionCorrected = comprehension?.let { corrected(it, optionCount) },
        effectiveWpm = comprehension?.let { achievedWpm * corrected(it, optionCount) },
    )

    /** El paso de preguntas que dice cuántos ítems midieron una lectura. */
    fun testStep(
        sessionId: String,
        stepIndex: Int,
        about: Int,
        items: Int,
        bucket: DelayBucket = DelayBucket.IMMEDIATE,
        status: StepStatus = StepStatus.DONE,
    ): SessionStepRecord = SessionStepRecord(
        sessionId = sessionId,
        stepIndex = stepIndex,
        kind = BlockKind.TEST,
        mode = ReadingMode.COMPREHENSION_TEST,
        status = status,
        aboutStepIndex = about,
        delayBucket = bucket,
        questionCount = items,
        config = snapshot(),
    )

    /** Un ajuste con observación: lo que el controlador vio y guardó en un cierre. */
    fun update(
        id: String,
        bucket: AdaptiveBucket,
        atMillis: Long,
        wpm: Double,
        comprehensionRaw: Double,
        weight: Double = 6.0,
        sustainableWpm: Int? = null,
        curveActive: Boolean = false,
        optionCount: Int = 4,
    ): AdaptiveUpdateRecord = AdaptiveUpdateRecord(
        id = id,
        sessionId = "s-$id",
        bucket = bucket,
        observedWpm = wpm,
        observedComprehensionRaw = comprehensionRaw,
        observedComprehensionCorrected = corrected(comprehensionRaw, optionCount),
        observationWeight = weight,
        reason = "CURVE",
        targetBefore = 400,
        targetAfter = 400,
        sustainableWpm = sustainableWpm,
        sustainableWpmError = sustainableWpm?.let { DEFAULT_ERROR },
        fitConfidence = 0.5,
        observationCount = 8,
        curveActive = curveActive,
        plateauDetected = false,
        probeNext = false,
        probeWpm = null,
        fatigueAdvice = emptyList(),
        plateauAdvice = emptyList(),
        recordedAt = Instant.ofEpochMilli(atMillis),
    )

    /** Una respuesta que puntúa de una ventana sin cita. */
    fun answer(
        sessionId: String,
        stepIndex: Int,
        bucket: DelayBucket,
        correct: Boolean,
        answeredAtMillis: Long?,
        optionCount: Int = 4,
    ): TimedScoringAnswer = TimedScoringAnswer(
        sessionId = sessionId,
        stepIndex = stepIndex,
        delayBucket = bucket,
        answeredAt = answeredAtMillis?.let { Instant.ofEpochMilli(it) },
        type = QuestionType.LITERAL,
        isCorrect = correct,
        optionCount = optionCount,
    )

    /** Una sonda diferida. [completedAtMillis] nulo es «sin responder», que no es un cero. */
    fun probe(
        id: String,
        sessionId: String,
        bucket: DelayBucket,
        scheduledForMillis: Long,
        completedAtMillis: Long? = null,
        score: Double? = null,
        notifiedAtMillis: Long? = null,
    ): RetentionProbeRecord = RetentionProbeRecord(
        id = id,
        originSessionId = sessionId,
        originBlockId = null,
        scheduledFor = Instant.ofEpochMilli(scheduledForMillis),
        completedAt = completedAtMillis?.let { Instant.ofEpochMilli(it) },
        delayBucket = bucket,
        score = score,
        questionSetId = "set-$id",
        notifiedAt = notifiedAtMillis?.let { Instant.ofEpochMilli(it) },
    )

    fun snapshot(
        optionCount: Int = 4,
        columns: Int = 1,
    ): SessionConfigSnapshot = SessionConfigSnapshot
        .of(UserPreferences(optionCount = optionCount), lexiconId = "NONE", orpAbSeed = null)
        .copy(columnCount = columns)

    /** Lo que dura un paso de lectura en estas filas: el `completedAt` es el que ordena el eje de tiempo. */
    const val STEP_MILLIS = 60_000L

    private const val DEFAULT_ERROR = 38
}
