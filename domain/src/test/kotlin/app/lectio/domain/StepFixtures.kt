package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.UserPreferences
import app.lectio.engine.rsvp.RsvpItems
import app.lectio.engine.rsvp.RsvpPlan
import app.lectio.engine.scheduling.PresentationClock
import app.lectio.engine.scheduling.PresentationScheduler
import app.lectio.engine.scheduling.TimingRecorder
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.GeneratedQuestionSet
import app.lectio.qgen.api.GenerationFailure
import app.lectio.qgen.api.GeneratorIds
import app.lectio.qgen.api.QuestionGenerator
import app.lectio.qgen.api.QuestionSpec
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/*
 * Una sesión con plan escrita a mano, con la forma del de la sesión completa (docs/fase-6-diseno.md
 * §3.1) comprimida en siete pasos —el plan de verdad lo escribe otra tarea—, y lo que hace falta para
 * leer y preguntar sus pasos con los dobles.
 */

/** Un reloj de pared que avanza cuando el test lo dice: para los diez minutos de la retención. */
class SteppingClock(
    var now: Instant,
) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId?): Clock = this

    override fun instant(): Instant = now

    fun advance(by: Duration) {
        now = now.plus(by)
    }
}

/**
 * Un generador local de mentira: para cada trozo, un conjunto de [scoringBySegment] ítems que puntúan
 * (seis si no se dice), ordenados por tipo como el de verdad, más la trampa; para los de [failing], el
 * fallo de la puerta de calidad. Ignora cuántos se piden, pero los apunta ([specs]).
 */
class ScriptedLocalGenerator(
    private val scoringBySegment: Map<String, Int> = emptyMap(),
    private val failing: Set<String> = emptySet(),
) : QuestionGenerator {
    val specs = mutableListOf<QuestionSpec>()

    override val id = GeneratorIds.LOCAL_HEURISTIC
    override val version = "LOCAL_TEST"
    override val qualityTier = QualityTier.C
    override val requiresNetwork = false
    override val requiresDownload = false

    override fun canHandle(
        text: String,
        language: String,
    ) = true

    override suspend fun generate(
        text: String,
        segment: TextSegmentRecord,
        spec: QuestionSpec,
    ): Result<GeneratedQuestionSet> {
        specs += spec
        if (segment.id in failing) return Result.failure(GenerationFailure.NotEnoughItems(2, spec.count))
        val n = scoringBySegment[segment.id] ?: QuestionSpec.DEFAULT_COUNT
        return Result.success(StepPlans.questionSet(segment.contentHash, n, id))
    }
}

/**
 * El corpus curado de mentira: el conjunto que se le dé para cada trozo, o ninguno. [unusedBySegment]
 * son las variantes sin usar de un trozo, que una medida comparable gasta **todas a la vez** (docs/06
 * §2.4); si no se dicen, la única que haya en [bySegment].
 */
class ScriptedCurated(
    private val bySegment: Map<String, GeneratedQuestionSet> = emptyMap(),
    private val unusedBySegment: Map<String, List<GeneratedQuestionSet>> = emptyMap(),
) : CuratedSource {
    override suspend fun find(segment: TextSegmentRecord) = bySegment[segment.id]

    override suspend fun findUnused(segment: TextSegmentRecord) = findAllUnused(segment).firstOrNull()

    override suspend fun findAllUnused(segment: TextSegmentRecord) =
        unusedBySegment[segment.id] ?: listOfNotNull(bySegment[segment.id])
}

object StepPlans {
    const val CHUNK_A1 = "Uno dos tres cuatro cinco seis."
    const val CHUNK_A2 = "Siete ocho nueve diez once doce trece."
    const val CONTENT_A = "$CHUNK_A1\n\n$CHUNK_A2"
    const val CONTENT_B = "El perro corre por el campo verde hasta la casa."
    const val SESSION = "f"
    const val PAIR_WPM = 300
    const val LEVEL_WPM = 250

    /**
     * Los pasos: 0 el calentamiento; 1 y 3 el par, 5 la lectura del nivel, cada uno con sus preguntas
     * detrás, y 7 la retención del 1. Ninguna lectura es el paso 0, que es el `stepIndex` por defecto
     * de una respuesta: así se ve que las respuestas cuelgan de la lectura y no del valor por defecto.
     */
    const val WARMUP = 0
    const val RSVP = 1
    const val TEST_RSVP = 2
    const val RSVP_ORP = 3
    const val TEST_RSVP_ORP = 4
    const val LEVEL = 5
    const val TEST_LEVEL = 6
    const val RETENTION = 7

    val TYPES = listOf(
        QuestionType.LITERAL,
        QuestionType.LITERAL,
        QuestionType.CAUSAL,
        QuestionType.DETAIL,
        QuestionType.DETAIL,
        QuestionType.MAIN_IDEA,
    )

    /** Un conjunto de [scoring] ítems que puntúan, ordenados por tipo, y su trampa al final. */
    fun questionSet(
        segmentHash: String,
        scoring: Int,
        generatorId: String = GeneratorIds.LOCAL_HEURISTIC,
        variant: String? = null,
        trap: Boolean = true,
    ) = GeneratedQuestionSet(
        segmentHash = segmentHash,
        generatorId = generatorId,
        generatorVersion = "v1",
        qualityTier = if (generatorId == GeneratorIds.CURATED) QualityTier.B else QualityTier.C,
        language = "es",
        variant = variant,
        questions = List(scoring) { i ->
            GeneratedQuestion(
                type = TYPES[i % TYPES.size],
                stem = "¿Qué dice el trozo en la pregunta número ${i + 1}?",
                options = listOf("La primera opción", "La segunda opción", "La tercera opción", "La cuarta opción"),
                correctIndex = i % 4,
            )
        } + listOfNotNull(
            GeneratedQuestion(
                type = QuestionType.DETAIL,
                stem = "¿Cuál de estas cosas aparecía en el texto?",
                options = listOf("Un barco", "Una torre", "Un río", "Nada de esto aparecía"),
                correctIndex = 3,
                isTrap = true,
            ).takeIf { trap },
        ),
    )

    val a1 = TestRecords.segment("a1", "a", SegmentKind.CHUNK, 0, 0, CHUNK_A1.length)
    val a2 = TestRecords.segment("a2", "a", SegmentKind.CHUNK, 1, CHUNK_A1.length + 2, CONTENT_A.length)
    val b1 = TestRecords.segment("b1", "b", SegmentKind.CHUNK, 0, 0, CONTENT_B.length)

    fun config(orp: Boolean = false): SessionConfigSnapshot =
        SessionConfigSnapshot.of(UserPreferences(orpEnabled = orp), "NONE", orpAbSeed = null)

    /**
     * La fila de la sesión con plan. El origen va **con** el plan, como lo escribe `StartTrainingSession`:
     * una línea base es `plannedBy = BASELINE`, y es de ahí de donde sale el para qué de sus preguntas
     * (`purposeOf`). Una fila con `planKind = BASELINE` y otro origen no existe.
     */
    fun session(
        powerSave: Boolean = false,
        planKind: SessionPlanKind = SessionPlanKind.FULL,
    ): SessionRecord = TestRecords.session(SESSION, "a", null, startedAtMillis = 0, completed = false, open = true)
        .copy(
            planKind = planKind,
            plannedBy = if (planKind == SessionPlanKind.BASELINE) {
                SessionOrigin.BASELINE
            } else {
                SessionOrigin.LEVEL_PROGRAM
            },
            mode = ReadingMode.ADAPTIVE,
            textId = null,
            // la sesión con plan se abre con el WPM de la lectura del nivel (SessionLifecycle, D1a)
            nominalWpm = LEVEL_WPM,
            powerSaveActive = powerSave,
            excludedFromAnalysis = true,
        )

    @Suppress("LongParameterList") // los hechos de un paso de lectura del plan, cada uno con su nombre
    fun reading(
        index: Int,
        kind: BlockKind,
        mode: ReadingMode,
        segment: TextSegmentRecord,
        targetWpm: Int?,
        orp: Boolean = false,
        role: SessionRole = SessionRole.STANDARD,
    ) = SessionStepRecord(
        sessionId = SESSION,
        stepIndex = index,
        kind = kind,
        mode = mode,
        role = role.name,
        textId = segment.textId,
        segmentId = segment.id,
        targetWpm = targetWpm,
        config = config(orp),
    )

    fun test(
        index: Int,
        about: Int,
        count: Int?,
        delay: DelayBucket = DelayBucket.IMMEDIATE,
    ) = SessionStepRecord(
        sessionId = SESSION,
        stepIndex = index,
        kind = BlockKind.TEST,
        mode = ReadingMode.COMPREHENSION_TEST,
        aboutStepIndex = about,
        delayBucket = delay,
        questionCount = count,
        config = config(),
    )

    fun steps(
        levelTestCount: Int? = 6,
        withRetention: Boolean = true,
    ): List<SessionStepRecord> = listOfNotNull(
        SessionStepRecord(
            sessionId = SESSION,
            stepIndex = WARMUP,
            kind = BlockKind.WARMUP,
            mode = ReadingMode.PERIPHERAL_DRILL,
            config = config(),
        ),
        reading(RSVP, BlockKind.RSVP, ReadingMode.RSVP, a1, PAIR_WPM),
        test(TEST_RSVP, about = RSVP, count = 3),
        reading(RSVP_ORP, BlockKind.RSVP_ORP, ReadingMode.RSVP_ORP, a2, PAIR_WPM, orp = true),
        test(TEST_RSVP_ORP, about = RSVP_ORP, count = 3),
        reading(LEVEL, BlockKind.REAL_TEXT, ReadingMode.GUIDED_FIXATIONS, b1, LEVEL_WPM, role = SessionRole.PROBE),
        test(TEST_LEVEL, about = LEVEL, count = levelTestCount),
        test(RETENTION, about = RSVP, count = 3, delay = DelayBucket.MIN_10).takeIf { withRetention },
    )
}

/**
 * Todo lo de una sesión con plan sobre los dobles: textos, sesiones, preguntas, ajustes y reloj, con
 * los casos de uso de los pasos montados encima.
 */
class StepWorld(
    prefs: UserPreferences = UserPreferences(),
    val clock: SteppingClock = SteppingClock(Instant.ofEpochMilli(600_000)),
    val local: ScriptedLocalGenerator = ScriptedLocalGenerator(),
    curated: ScriptedCurated = ScriptedCurated(),
) {
    val questions = FakeQuestionRepository()
    val sessions = FakeSessionRepository(questions = questions)
    val texts = FakeTextRepository(sessions)
    val settings = FakeSettingsRepository(prefs)
    val prepareReading = PrepareReading(texts, settings, SpanishProfile(), CountingSeeds())
    val resolver = QuestionResolver(curated, local, StoredQuestionSetCache(questions))
    val prepareQuestions = PrepareQuestions(resolver, questions, texts)

    fun prepareStep() = PrepareStepReading(sessions, prepareReading)

    fun recordStep() = RecordStepBlock(sessions, CountingIds("b"), clock)

    fun completeStep() = CompleteReadingStep(sessions, texts, clock)

    init {
        texts.put(TestRecords.text("a"), StepPlans.CONTENT_A, listOf(StepPlans.a1, StepPlans.a2))
        texts.put(TestRecords.text("b"), StepPlans.CONTENT_B, listOf(StepPlans.b1))
    }

    suspend fun plan(
        session: SessionRecord = StepPlans.session(),
        steps: List<SessionStepRecord> = StepPlans.steps(),
    ) {
        sessions.createWithSteps(session, steps)
    }

    suspend fun step(index: Int): SessionStepRecord = checkNotNull(sessions.step(StepPlans.SESSION, index))

    /** Una lectura ya terminada, sin pasar por el lector: para preguntar por ella. */
    suspend fun finishReading(
        index: Int,
        completed: Boolean = true,
        excluded: Boolean = !completed,
        achievedWpm: Double = 300.0,
    ) {
        sessions.updateStep(
            step(index).copy(
                status = StepStatus.DONE,
                completed = completed,
                completedAt = clock.instant(),
                excludedFromAnalysis = excluded,
                achievedWpm = achievedWpm,
            ),
        )
    }
}

/**
 * Presenta con fotogramas perfectos desde la palabra [fromWord] hasta el final o, con [untilWord],
 * hasta que aparece esa palabra (un punto de guardado a mitad), y devuelve lo que deja.
 */
@Suppress("LongParameterList") // cada parámetro, con nombre: el test pone solo los suyos
fun presentStep(
    m: ReadingMaterial,
    items: RsvpItems,
    wpm: Int,
    fromWord: Int = 0,
    untilWord: Int? = null,
    interactions: List<InteractionDraft> = emptyList(),
    startedAt: Instant = Instant.ofEpochMilli(30_000),
    frame: Long = 10_000_000L,
): BlockOutcome {
    val from = items.firstItemOfWord(fromWord)
    val plan = RsvpPlan.build(m.tokens, items, wpm, from)
    val recorder = TimingRecorder(items.size, frame)
    val clock = PresentationClock(recorder)
    clock.startTramo(PresentationScheduler(plan.durationsNanos(), frame, from))
    var t = 0L
    val stop = untilWord?.let { items.firstItemOfWord(it) }
    while (true) {
        val item = clock.onFrame(t)
        if (item < 0 || (stop != null && item >= stop)) break
        t += frame
    }
    return BlockOutcome(
        spec = BlockSpec(ReadingMode.RSVP, BlockKind.RSVP),
        items = items,
        recorder = recorder,
        startedAt = startedAt,
        activeNanos = clock.elapsedNanos,
        segments = listOf(SegmentDraft(0, wpm, from, 0L)),
        interactions = interactions,
        anchors = AnchorTrace(IntArray(items.size) { -1 }, arrayOfNulls(items.size), BooleanArray(items.size)),
    )
}
