package app.lectio.domain

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.engine.tokenizer.SpanishProfile
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Duration
import java.time.Instant

/**
 * Las sesiones con plan en memoria (docs/07 §7.1 y docs/02 §4): la biblioteca, las sesiones con sus
 * pasos, el perfil en el nivel 1 y el adaptativo sin estado hasta que [bucketWith] le ponga uno, con un
 * reloj que avanza cuando el test lo dice.
 */
class TrainingHarness(
    prefs: UserPreferences = UserPreferences(),
    /** El corpus curado: vacío es el de hoy, sin firmar (A5), donde una medida sale «sin medir». */
    val curated: ScriptedCurated = ScriptedCurated(),
) {
    val clock = MutableClock(Instant.ofEpochMilli(1_000_000_000))
    val profiles = FakeProfileRepository()

    // como en AdaptiveHarness: el cierre del adaptativo escribe la racha en el perfil (AdaptiveFakes)
    val adaptive = FakeAdaptiveRepository(profiles)
    val sessions = FakeSessionRepository(adaptive, profiles)
    val texts = FakeTextRepository(sessions)
    val settings = FakeSettingsRepository(prefs)
    val apply = ApplySessionOutcome(
        sessions, FakeQuestionRepository(), adaptive, FakeFatigueRepository(), FakeLevelRepository(profiles = profiles),
        profiles, settings, clock, CountingIds("u"),
    )
    val pending = ApplyPendingOutcomes(sessions, apply)
    val suggest = SuggestedStart(adaptive, settings, pending)

    // Sin experimentos: el arnés de la sesión con plan no monta ninguno, y la reserva de una plaza tiene
    // su propio test en `ExperimentSessionTest`. Explícito porque el parámetro ya no tiene valor por
    // defecto: quien construya el plan tiene que decidir, y aquí la decisión es «no hay ninguno».
    val program = PlanProgramSession(texts, sessions, profiles, experiments = null)
    val seeds = CountingSeeds()
    val plan = PlanTrainingSession(texts, sessions, settings, program, suggest, SpanishProfile(), seeds)
    val baseline =
        PlanBaselineSession(texts, sessions, settings, profiles, curated, clock, SpanishProfile(), seeds)
    private val ids = CountingIds("s")
    val lifecycle = SessionLifecycle(sessions, clock, ids, installedVersionCode = 1)
    val start = StartTrainingSession(sessions, clock, ids)
    val next = NextStep(sessions)
    val warmup = CompleteWarmup(sessions, clock)
    val finish = FinishTrainingSession(sessions, lifecycle)
    val abandon = AbandonTrainingSession(sessions, lifecycle)
    val device = DeviceContext("test", 1, 60f, powerSaveActive = false)
    private var buckets = 0

    suspend fun atLevel(level: Int) = apply { profiles.update(profiles.local().copy(currentLevel = level)) }

    /** Un texto propio troceado en [chunks] trozos de 500 palabras, `<id>k0`, `<id>k1`… */
    fun own(
        id: String,
        chunks: Int = 6,
        genre: TextGenre = TextGenre.DIVULGACION,
        importedAt: Instant = Instant.EPOCH,
        extractionQuality: Double = 1.0,
    ): TextRecord {
        val record = TestRecords.text(id, genre = genre, importedAt = importedAt).copy(
            wordCount = 500 * chunks,
            reservedFor = ImportProvenance.NO_RESERVATION,
            extractionQuality = extractionQuality,
        )
        // cada trozo con su propia dificultad, distinta de la del texto (0,5): un libro no es homogéneo
        // (docs/03 §2.1), y es la del trozo la que el paso congela
        val segments = List(chunks) { i ->
            TestRecords.segment("${id}k$i", id, SegmentKind.CHUNK, i, i * 100, (i + 1) * 100)
                .copy(wordCount = 500, difficultyScore = CHUNK_DIFFICULTY_BASE + i * CHUNK_DIFFICULTY_STEP)
        }
        texts.put(record, "x".repeat(chunks * 100), segments)
        return record
    }

    /** Un texto de un solo trozo, `<id>k0`: del corpus curado si [curated], y si no uno propio completo. */
    fun single(
        id: String,
        words: Int = 700,
        curated: Boolean = true,
        genre: TextGenre = TextGenre.NARRATIVA_SENCILLA,
        reservedFor: String = ImportProvenance.NO_RESERVATION,
    ): TextRecord {
        val record = TestRecords.text(id, genre = genre, curated = curated).copy(
            source = if (curated) TextSource.CURATED else TextSource.PASTED,
            wordCount = words,
            reservedFor = reservedFor,
        )
        val only = TestRecords.segment("${id}k0", id, SegmentKind.CHUNK, 0, 0, 600).copy(wordCount = words)
        texts.put(record, "x".repeat(600), listOf(only))
        return record
    }

    suspend fun ready(kind: SessionPlanKind): TrainingPlan.Ready = plan(kind).shouldBeInstanceOf<TrainingPlan.Ready>()

    /** Planifica y empieza una sesión [kind]; devuelve su id. */
    suspend fun started(kind: SessionPlanKind): String = start(ready(kind), device)

    /** El plan de la ronda de línea base que toca, que tiene que haberlo. */
    suspend fun baselineReady(): TrainingPlan.Ready = baseline().shouldBeInstanceOf<TrainingPlan.Ready>()

    /** Un texto del corpus reservado para la línea base (docs/06 §2.2), de un solo trozo. */
    fun reserved(
        id: String,
        genre: TextGenre,
    ): TextRecord = single(id, genre = genre, reservedFor = CorpusReservation.BASELINE.name)

    /** Lo que dejaría la pantalla de un paso al terminarlo entero: `DONE`, completo y con sus cifras. */
    suspend fun done(
        sessionId: String,
        index: Int,
        transform: (SessionStepRecord) -> SessionStepRecord = { it },
    ) {
        val step = requireNotNull(sessions.step(sessionId, index))
        val reads = step.textId != null
        sessions.updateStep(
            transform(
                step.copy(
                    status = StepStatus.DONE,
                    startedAt = clock.instant(),
                    completedAt = clock.instant(),
                    completed = true,
                    wordsPresented = if (reads) WORDS else 0,
                    activeMillis = if (reads || step.drillType != null) ACTIVE_MILLIS else 0L,
                    nominalWpm = step.targetWpm ?: 0,
                    achievedWpm = if (reads) (step.targetWpm ?: 0) - 10.0 else 0.0,
                    excludedFromAnalysis = !reads,
                ),
            ),
        )
    }

    /**
     * El bucket de [mode] × [genre] con estado en [target], y un último ajuste que anuncia un sondeo a
     * [probeWpm] (ninguno si es null). El estado nace de verdad —una sesión cerrada del bucket que el
     * barrido aplica—, y después se retoca, como en `SuggestedStartTest`.
     */
    suspend fun bucketWith(
        mode: ReadingMode,
        genre: TextGenre,
        target: Int,
        probeWpm: Int?,
    ) {
        val bucket = AdaptiveBucket(SessionLifecycle.LOCAL_PROFILE, ModeFamily.of(mode)!!, GenreFamily.of(genre))
        val n = ++buckets
        val record = TestRecords.session("b$n", "fuera", null, clock.instant().toEpochMilli(), completed = true)
            .copy(mode = mode, textGenre = genre)
        sessions.create(record)
        clock.advance(Duration.ofMinutes(2))
        pending()
        val state = requireNotNull(adaptive.get(bucket))
        adaptive.upsert(state.copy(currentTargetWpm = target))
        val last = adaptive.updatesOf(bucket, 1).single()
        clock.advance(Duration.ofMinutes(1))
        adaptive.recordUpdate(
            last.copy(
                id = "anuncio$n",
                sessionId = "anuncio$n",
                targetAfter = target,
                probeNext = probeWpm != null,
                probeWpm = probeWpm,
                recordedAt = clock.instant(),
            ),
        )
    }

    companion object {
        const val WORDS = 500
        const val ACTIVE_MILLIS = 100_000L
    }
}

/** La dificultad del primer trozo de un texto de [TrainingHarness.own]; la del texto es 0,5. */
private const val CHUNK_DIFFICULTY_BASE = 0.30

/** Lo que sube de un trozo al siguiente: así ningún par de trozos comparte dificultad. */
private const val CHUNK_DIFFICULTY_STEP = 0.05
