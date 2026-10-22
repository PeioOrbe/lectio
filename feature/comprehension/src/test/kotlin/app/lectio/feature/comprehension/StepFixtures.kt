package app.lectio.feature.comprehension

import androidx.lifecycle.SavedStateHandle
import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionSetRecord
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.UserPreferences
import app.lectio.domain.CuratedSource
import app.lectio.domain.IdSource
import app.lectio.domain.PrepareQuestions
import app.lectio.domain.PrepareStepQuestions
import app.lectio.domain.QuestionRepository
import app.lectio.domain.QuestionResolver
import app.lectio.domain.RetentionRepository
import app.lectio.domain.RetentionScheduler
import app.lectio.domain.ScheduleRetention
import app.lectio.domain.ScoreAnswers
import app.lectio.domain.ScoreStepQuestions
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SessionRepository
import app.lectio.domain.SessionWriteRules
import app.lectio.domain.SettingsRepository
import app.lectio.domain.StoredQuestionSet
import app.lectio.domain.TextRepository
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.GeneratedQuestionSet
import app.lectio.qgen.api.QuestionGenerator
import app.lectio.qgen.api.QuestionSetCache
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/*
 * Una sesión completa reducida a lo que el cuestionario de un paso lee (docs/07 §7.1 y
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

    /** El trozo que se leyó: la evidencia de cada pregunta son sus primeros 41 caracteres (`question`). */
    const val CONTENT = "La tubería del pozo sobresale del suelo porque el terreno se hunde con los años."

    /**
     * Lo que va **antes** del trozo en el documento. Ninguna de sus palabras está en [CONTENT], así que
     * una evidencia recortada aquí se reconoce a simple vista, que es lo que se vio en el emulador.
     */
    const val PREAMBLE = "Este prólogo pertenece a otro trozo y nadie ha preguntado por él: " +
        "habla de relojería suiza, de pastoreo trashumante y de ajedrez por correspondencia.\n\n"

    /** El documento entero, de dos trozos: [PREAMBLE] y después [CONTENT]. */
    const val DOCUMENT = PREAMBLE + CONTENT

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
    fun reading(
        completed: Boolean = true,
        segmentId: String = "k1",
    ) = SessionStepRecord(
        sessionId = SESSION,
        stepIndex = READING,
        kind = BlockKind.RSVP,
        mode = ReadingMode.RSVP,
        status = StepStatus.DONE,
        textId = TEXT,
        segmentId = segmentId,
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

    /** El trozo que lee la sesión de un texto del cuestionario libre: el **primero**, el que empieza en 0. */
    val SEGMENT = TextSegmentRecord(
        id = "k1", textId = TEXT, kind = SegmentKind.CHUNK, label = "", orderIndex = 0, charStart = 0,
        charEnd = CONTENT.length, contentHash = "h1", wordCount = 16, syllableCount = 32, difficultyScore = 0.4,
        genreOverride = null, hasQuestionSet = true,
    )

    /**
     * El **segundo** trozo de [DOCUMENT], el que empieza pasado [PREAMBLE]. Es el caso que destapó el
     * defecto: con el primero los offsets del trozo y los del documento coinciden y no se nota nada.
     */
    val SECOND_CHUNK = TextSegmentRecord(
        id = "k2", textId = TEXT, kind = SegmentKind.CHUNK, label = "", orderIndex = 1,
        charStart = PREAMBLE.length, charEnd = DOCUMENT.length, contentHash = "h2", wordCount = 16,
        syllableCount = 32, difficultyScore = 0.4, genreOverride = null, hasQuestionSet = true,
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
 * El cuestionario con los casos de uso de verdad sobre los dobles de este fichero: el de un paso con
 * [stepIndex], el libre sin él. El libre prepara con el corpus curado, que da [StepFixtures.SET] para
 * cualquier trozo. [clock] es también el de [SessionLifecycle], que cierra las sesiones caducadas antes de
 * un paso (docs/10 §103): moverlo más de 30 minutos tras la última actividad caduca la sesión.
 */
@Suppress("LongParameterList") // los dobles que el cuestionario necesita, cada uno con su nombre
internal fun stepViewModel(
    sessions: StepSessions,
    clock: MovableClock,
    stepIndex: Int?,
    texts: StepTexts = StepTexts(),
    set: StoredQuestionSet = StepFixtures.SET,
    probes: StepProbes = StepProbes(),
): ComprehensionViewModel {
    val questions = StepQuestionRepository(sessions, set)
    val settings = StepSettings()
    val prepare = PrepareQuestions(
        QuestionResolver(CuratedSet(), unexpected<QuestionGenerator>(), unexpected<QuestionSetCache>()),
        questions,
        texts,
    )
    return ComprehensionViewModel(
        savedState = SavedStateHandle(
            listOfNotNull("sessionId" to StepFixtures.SESSION, stepIndex?.let { "stepIndex" to it }).toMap(),
        ),
        sessions = sessions,
        texts = texts,
        prepare = prepare,
        score = ScoreAnswers(questions),
        settings = settings,
        prepareStep = PrepareStepQuestions(sessions, texts, questions, prepare, clock),
        scoreStep = ScoreStepQuestions(sessions, questions, settings, clock),
        scheduleRetention = ScheduleRetention(probes, probes, probes.ids),
        lifecycle = SessionLifecycle(
            sessions,
            clock,
            IdSource { error("cerrar una sesión no abre ninguna") },
            installedVersionCode = 1,
        ),
        clock = clock,
    )
}

/**
 * La sesión y sus pasos en memoria, con la regla de escritura de Room para completar un paso de
 * preguntas (`SessionWriteRules.requireQuestionStep`) y sus respuestas, que lee [StepQuestionRepository].
 * Con [failWrites], completar un paso falla sin escribir nada, como una transacción que no se hizo; con
 * [failUpdates], escribir la fila de la sesión falla igual (el cuestionario libre, que escribe ahí su
 * comprensión). Con [failAnswerReads], leer sus respuestas guardadas falla, como una consulta de Room que no
 * llega.
 *
 * [openBefore] y [close] son lo que `SessionLifecycle.closeExpired` necesita (docs/10 §103): la actividad de
 * la sesión es la de Room —su comienzo y el final de sus pasos; aquí no hay fragmentos—, y [close] solo cierra
 * la que sigue abierta, como `RoomSessionRepository`.
 */
internal class StepSessions(
    var session: SessionRecord? = StepFixtures.session(),
    steps: List<SessionStepRecord>,
    var failWrites: Boolean = false,
    var failUpdates: Boolean = false,
) : SessionRepository by unexpected<SessionRepository>() {
    val steps: MutableMap<Int, SessionStepRecord> = steps.associateBy { it.stepIndex }.toMutableMap()
    val answers = mutableListOf<AnswerRecord>()
    var failAnswerReads: Boolean = false

    override suspend fun get(id: String): SessionRecord? = session?.takeIf { it.id == id }

    override suspend fun update(session: SessionRecord) {
        check(!failUpdates) { "la base no escribe la sesión" }
        this.session = session
    }

    override suspend fun openBefore(before: Instant): List<SessionRecord> =
        listOfNotNull(session).filter { it.isOpen && activityOf(it) < before }

    override suspend fun openWithOtherVersion(appVersionCode: Int): List<SessionRecord> =
        listOfNotNull(session).filter { it.isOpen && it.appVersionCode != appVersionCode }

    override suspend fun close(
        closed: SessionRecord,
        addToTotals: Boolean,
    ): Boolean {
        if (session?.takeIf { it.id == closed.id }?.isOpen != true) return false
        session = closed
        return true
    }

    /** La última actividad guardada (docs/10 §103): el comienzo de la sesión o el final de un paso suyo. */
    private fun activityOf(session: SessionRecord): Instant =
        (steps.values.filter { it.sessionId == session.id }.mapNotNull { it.completedAt } + session.startedAt).max()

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
        check(!failWrites) { "la base no escribe" }
        if (checkNotNull(steps[step.stepIndex]).status != StepStatus.PENDING) return false
        listOfNotNull(step, readingStep, retentionStep).forEach { steps[it.stepIndex] = it }
        this.answers += answers
        return true
    }
}

/**
 * El conjunto guardado —[StepFixtures.SET] si no se dice otro— y las respuestas guardadas en [sessions]:
 * las de un paso, con él (`completeQuestionStep`); las del cuestionario libre, sueltas (`saveAnswers`), y
 * sin clave natural, como en Room: guardarlas dos veces las duplica. Es `ScoreAnswers` quien no las guarda
 * dos veces, mirando antes [answersOf]; [load] de otro conjunto es null, como un conjunto que ya no está.
 */
internal class StepQuestionRepository(
    private val sessions: StepSessions,
    private val stored: StoredQuestionSet = StepFixtures.SET,
) : QuestionRepository by unexpected<QuestionRepository>() {
    override suspend fun load(setId: String): StoredQuestionSet? = stored.takeIf { it.set.id == setId }

    override suspend fun persist(
        set: GeneratedQuestionSet,
        segmentId: String?,
    ): StoredQuestionSet = stored

    override suspend fun saveAnswers(answers: List<AnswerRecord>) {
        sessions.answers += answers
    }

    override suspend fun answersOf(sessionId: String): List<AnswerRecord> {
        check(!sessions.failAnswerReads) { "la base no lee las respuestas" }
        return sessions.answers.filter { it.sessionId == sessionId }
    }
}

/**
 * El texto de [StepFixtures.TEXT] y sus trozos, lo único que el cuestionario lee de la biblioteca. Con
 * [brokenContent], leer el texto falla: la evidencia de la corrección no se puede sacar. Por defecto el
 * documento es un solo trozo ([StepFixtures.SEGMENT]); con [document] y [segments] se le pone el
 * preámbulo delante y el trozo que se leyó es el segundo.
 */
internal class StepTexts(
    var brokenContent: Boolean = false,
    private val document: String = StepFixtures.CONTENT,
    private val segments: List<TextSegmentRecord> = listOf(StepFixtures.SEGMENT),
    /**
     * La ficha del texto. **Null por defecto**, que es lo que había: sin ella el texto no está reservado
     * para nada, y con ella se puede decir además si es del corpus, que es lo que decide si una lectura gana
     * pruebas diferidas al cerrarse (docs/06 §7). Un texto sin ficha **no** programa sondas: no se sabe si
     * le tocaría la variante C, y darlo por propio avisaría de una prueba que solo puede decir «sin medir».
     */
    var record: TextRecord? = null,
) : TextRepository by unexpected<TextRepository>() {
    override suspend fun content(id: String): String {
        check(id == StepFixtures.TEXT) { "no existe el texto $id" }
        check(!brokenContent) { "el fichero del texto no se lee" }
        return document
    }

    override suspend fun segment(id: String): TextSegmentRecord? = segments.firstOrNull { it.id == id }

    override suspend fun get(id: String): TextRecord? = record
}

/**
 * Las sondas de retención que una lectura gana al cerrarse: las filas escritas y las citas puestas.
 *
 * Es a la vez el repositorio y la cola, porque los dos se comprueban juntos —una fila sin cita no avisa y
 * una cita sin fila no se puede abrir— y porque así `ScheduleRetention` se arma con un solo doble.
 * [save] se traga la repetida sin tocar la que hay, como el índice único de `retention_probe`.
 */
internal class StepProbes :
    RetentionRepository by unexpected<RetentionRepository>(),
    RetentionScheduler {

    val saved = mutableListOf<RetentionProbeRecord>()

    /** Los identificadores que llegaron a la cola, en orden de plazo. */
    val queued = mutableListOf<String>()

    private var n = 0

    /** Ids `p1`, `p2`…: deterministas, para poder comparar la fila con su cita. */
    val ids = IdSource { "p${++n}" }

    override suspend fun probesOf(sessionId: String): List<RetentionProbeRecord> =
        saved.filter { it.originSessionId == sessionId }.sortedBy { it.scheduledFor }

    override suspend fun save(probe: RetentionProbeRecord) {
        val repetida = saved.any {
            it.originSessionId == probe.originSessionId && it.delayBucket == probe.delayBucket
        }
        if (!repetida) saved += probe
    }

    override suspend fun schedule(
        probeId: String,
        bucket: DelayBucket,
        at: Instant,
    ) {
        queued += probeId
    }

    override suspend fun cancel(probeId: String): Unit = error("este doble no cancela ninguna cita")
}

/** El corpus curado, con un conjunto para cualquier trozo, que [StepQuestionRepository.persist] guarda como el suyo. */
private class CuratedSet : CuratedSource by unexpected<CuratedSource>() {
    override suspend fun find(segment: TextSegmentRecord): GeneratedQuestionSet = GeneratedQuestionSet(
        segmentHash = segment.contentHash,
        generatorId = "curated",
        generatorVersion = "1",
        qualityTier = QualityTier.B,
        language = "es",
        questions = listOf(GeneratedQuestion(QuestionType.LITERAL, "¿Qué?", listOf("Esto", "Aquello"), 0)),
    )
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
