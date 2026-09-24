package app.lectio.feature.comprehension

import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionSetRecord
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.domain.QuestionRepository
import app.lectio.domain.SessionRepository
import app.lectio.domain.SessionWriteRules
import app.lectio.domain.SettingsRepository
import app.lectio.domain.StoredQuestionSet
import app.lectio.domain.TextRepository
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/*
 * Una sesión completa reducida a lo que el cuestionario de un paso lee (docs/fase-6-diseno.md §3.1 y
 * §3.4): la lectura del paso 3, el primero del par; sus inmediatas, el paso 4; y su retención, el 10.
 * El conjunto tiene seis ítems que puntúan y la trampa, y está ya repartido como lo deja
 * `PrepareStepQuestions`: las posiciones pares para el 4, con la trampa, y las impares para el 10.
 */
internal object StepFixtures {
    const val SESSION = "s1"
    const val TEXT = "t1"
    const val READING = 3
    const val IMMEDIATE = 4
    const val RETENTION = 10

    /** Cuando terminó la lectura del paso 3. */
    val READ_AT: Instant = Instant.parse("2026-09-24T10:00:00Z")

    val CONFIG: SessionConfigSnapshot = SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null)

    /** El conjunto del trozo: seis que puntúan, uno de cada tipo, y la trampa al final. */
    val SET = StoredQuestionSet(
        set = QuestionSetRecord(
            id = "set-1",
            segmentId = "k1",
            segmentHash = "h1",
            generatorId = "local_heuristic",
            generatorVersion = "1",
            qualityTier = QualityTier.C,
            variant = null,
            createdAt = READ_AT,
            language = "es",
        ),
        questions = (0 until 6).map { question(it, type = QuestionType.entries[it]) } + question(6, trap = true),
    )

    /** El texto: la evidencia de cada pregunta son sus primeros 41 caracteres (`question`). */
    const val CONTENT = "La tubería del pozo sobresale del suelo porque el terreno se hunde con los años."

    fun session(planKind: SessionPlanKind = SessionPlanKind.FULL) = SessionRecord(
        id = SESSION,
        profileId = "local",
        startedAt = READ_AT.minusSeconds(600),
        endedAt = null,
        mode = ReadingMode.ADAPTIVE,
        textId = null,
        segmentId = null,
        levelId = 1,
        plannedBy = SessionOrigin.LEVEL_PROGRAM,
        role = "STANDARD",
        experimentRunId = null,
        experimentArm = null,
        textGenre = TextGenre.DIVULGACION,
        textDifficultyScore = 0.4,
        difficultyFormulaId = "inflesz_v1",
        wordsPresented = 0,
        charsPresented = 0,
        syllablesPresented = 0,
        activeMillis = 0L,
        nominalWpm = 300,
        nominalMillis = 0L,
        achievedWpm = 0.0,
        comprehension = null,
        comprehensionCorrected = null,
        effectiveWpm = null,
        scoreFormulaId = "NONE",
        retentionImmediate = null,
        backtrackCount = 0,
        pauseCount = 0,
        speedAdjustCount = 0,
        completed = false,
        timingValid = true,
        extractionQualityLow = false,
        powerSaveActive = false,
        excludedFromAnalysis = true,
        timingJitterP95Nanos = 0L,
        displayRefreshHz = 60f,
        deviceModel = "test",
        appVersionCode = 1,
        config = CONFIG,
        planKind = planKind,
    )

    /** La lectura del paso 3, el RSVP del par, terminada a 300 WPM. */
    fun reading(completed: Boolean = true) = SessionStepRecord(
        sessionId = SESSION,
        stepIndex = READING,
        kind = BlockKind.RSVP,
        mode = ReadingMode.RSVP,
        status = StepStatus.DONE,
        textId = TEXT,
        segmentId = "k1",
        targetWpm = 300,
        config = CONFIG,
        startedAt = READ_AT.minusSeconds(200),
        completedAt = READ_AT,
        completed = completed,
        wordsPresented = 1_000,
        activeMillis = 200_000L,
        nominalWpm = 300,
        achievedWpm = 300.0,
        excludedFromAnalysis = !completed,
    )

    /** Las inmediatas del paso 4: ya preparadas —las pares y la trampa— o sin preparar. */
    fun immediate(prepared: Boolean = true) = SessionStepRecord(
        sessionId = SESSION,
        stepIndex = IMMEDIATE,
        kind = BlockKind.TEST,
        mode = ReadingMode.COMPREHENSION_TEST,
        config = CONFIG,
        aboutStepIndex = READING,
        delayBucket = DelayBucket.IMMEDIATE,
        questionCount = 3,
        questionSetId = "set-1".takeIf { prepared },
        questionIds = if (prepared) listOf("set-1#0", "set-1#2", "set-1#4", "set-1#6") else emptyList(),
        startedAt = READ_AT.takeIf { prepared },
    )

    /** La retención del paso 10, con las impares que le dejó el paso 4 o sin ellas. */
    fun retention(prepared: Boolean = true) = SessionStepRecord(
        sessionId = SESSION,
        stepIndex = RETENTION,
        kind = BlockKind.TEST,
        mode = ReadingMode.COMPREHENSION_TEST,
        config = CONFIG,
        aboutStepIndex = READING,
        delayBucket = DelayBucket.MIN_10,
        questionCount = 3,
        questionSetId = "set-1".takeIf { prepared },
        questionIds = if (prepared) listOf("set-1#1", "set-1#3", "set-1#5") else emptyList(),
    )
}

/** Un reloj de pared que el test mueve: para los minutos de la retención. */
internal class MovableClock(var now: Instant) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId?): Clock = this

    override fun instant(): Instant = now
}

/**
 * La sesión y sus pasos en memoria, con la regla de escritura de Room para completar un paso de
 * preguntas (`SessionWriteRules.requireQuestionStep`) y sus respuestas, que lee [StepQuestionRepository].
 */
internal class StepSessions(
    var session: SessionRecord? = StepFixtures.session(),
    steps: List<SessionStepRecord>,
) : SessionRepository by unexpected<SessionRepository>() {
    val steps: MutableMap<Int, SessionStepRecord> = steps.associateBy { it.stepIndex }.toMutableMap()
    val answers = mutableListOf<AnswerRecord>()

    override suspend fun get(id: String): SessionRecord? = session?.takeIf { it.id == id }

    override suspend fun stepsOf(sessionId: String): List<SessionStepRecord> =
        steps.values.filter { it.sessionId == sessionId }.sortedBy { it.stepIndex }

    override suspend fun step(
        sessionId: String,
        stepIndex: Int,
    ): SessionStepRecord? = steps[stepIndex]?.takeIf { it.sessionId == sessionId }

    override suspend fun updateStep(step: SessionStepRecord) {
        checkNotNull(steps[step.stepIndex]) { "el paso ${step.stepIndex} no existe" }
        steps[step.stepIndex] = step
    }

    override suspend fun updateSteps(steps: List<SessionStepRecord>) = steps.forEach { updateStep(it) }

    override suspend fun completeQuestionStep(
        step: SessionStepRecord,
        answers: List<AnswerRecord>,
        readingStep: SessionStepRecord?,
        retentionStep: SessionStepRecord?,
    ): Boolean {
        SessionWriteRules.requireQuestionStep(step, answers, readingStep, retentionStep)
        if (checkNotNull(steps[step.stepIndex]).status != StepStatus.PENDING) return false
        listOfNotNull(step, readingStep, retentionStep).forEach { steps[it.stepIndex] = it }
        this.answers += answers
        return true
    }
}

/** El conjunto de [StepFixtures.SET] y las respuestas guardadas en [sessions]. */
internal class StepQuestionRepository(
    private val sessions: StepSessions,
) : QuestionRepository by unexpected<QuestionRepository>() {
    override suspend fun load(setId: String): StoredQuestionSet? = StepFixtures.SET.takeIf { it.set.id == setId }

    override suspend fun answersOf(sessionId: String): List<AnswerRecord> =
        sessions.answers.filter { it.sessionId == sessionId }
}

/** El texto de [StepFixtures.TEXT], lo único que la corrección lee de la biblioteca. */
internal class StepTexts : TextRepository by unexpected<TextRepository>() {
    override suspend fun content(id: String): String {
        check(id == StepFixtures.TEXT) { "no existe el texto $id" }
        return StepFixtures.CONTENT
    }
}

internal class StepSettings(initial: UserPreferences = UserPreferences()) : SettingsRepository {
    private val state = MutableStateFlow(initial)

    override val preferences: Flow<UserPreferences> = state

    override suspend fun update(transform: (UserPreferences) -> UserPreferences) {
        state.value = transform(state.value)
    }
}

/** Un puerto que el test no espera que se use: cualquier llamada falla y dice cuál fue. */
internal inline fun <reified T : Any> unexpected(): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, _ -> error("${T::class.simpleName}.${method.name}: el test no lo espera") } as T
