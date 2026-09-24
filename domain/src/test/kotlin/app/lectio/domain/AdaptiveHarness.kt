package app.lectio.domain

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.engine.adaptive.Adjustment
import app.lectio.engine.metrics.corrected
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.GeneratedQuestionSet
import app.lectio.qgen.api.GeneratorIds
import java.time.Duration
import java.time.Instant

/** Todo en memoria, con un reloj que avanza dos minutos por sesión. */
class AdaptiveHarness(
    prefs: UserPreferences = UserPreferences(),
    baselineWpm: Int? = null,
) {
    val clock = MutableClock(Instant.ofEpochMilli(1_000_000_000))
    val profiles = FakeProfileRepository(baselineWpm = baselineWpm)
    val adaptive = FakeAdaptiveRepository(profiles)
    val sessions = FakeSessionRepository(adaptive, profiles)
    val questions = FakeQuestionRepository()
    val fatigue = FakeFatigueRepository()
    val levels = FakeLevelRepository(profiles = profiles)
    val settings = FakeSettingsRepository(prefs)
    val ids = CountingIds("u")
    val apply = ApplySessionOutcome(sessions, questions, adaptive, fatigue, levels, profiles, settings, clock, ids)
    val suggest = SuggestedStart(adaptive, settings, ApplyPendingOutcomes(sessions, apply))
    val reconstruct = ReconstructAdaptiveState(sessions, questions, adaptive, fatigue, profiles, settings)
    val changeLevel = ChangeCurrentLevel(levels, profiles)
    private var count = 0
    private var questionSet: StoredQuestionSet? = null

    /**
     * Seis ítems que puntúan y una trampa (docs/06 §3.1), guardados una vez: las respuestas del
     * arnés apuntan a preguntas de verdad, y así el peso de una observación —los ítems que
     * puntúan— se distingue de «cuántas respuestas hay».
     */
    private suspend fun questionSet(): StoredQuestionSet = questionSet ?: questions.persist(
        GeneratedQuestionSet(
            segmentHash = "hash-t1",
            generatorId = GeneratorIds.LOCAL_HEURISTIC,
            generatorVersion = "LOCAL_1",
            qualityTier = QualityTier.C,
            language = "es",
            questions = List(SCORING_ITEMS) { question("Ítem ${it + 1}") } + question("Trampa", trap = true),
        ),
        segmentId = null,
    ).also { questionSet = it }

    private fun question(
        stem: String,
        trap: Boolean = false,
    ) = GeneratedQuestion(QuestionType.LITERAL, stem, listOf("a", "b", "c", "d"), correctIndex = 0, isTrap = trap)

    /**
     * Una sesión cerrada y guardada, con [items] respuestas que puntúan si se midió —más una a la
     * trampa y una sonda de retención, que no puntúan— y su informe de fatiga si lo hay; el reloj
     * avanza después, para que la siguiente cierre más tarde.
     */
    @Suppress("LongParameterList") // cada hecho de la sesión con su nombre; el test pone solo los suyos
    suspend fun closed(
        raw: Double?,
        mode: ReadingMode = ReadingMode.RSVP,
        genre: TextGenre = TextGenre.DIVULGACION,
        nominal: Int = 300,
        achieved: Double = 310.0,
        excluded: Boolean = false,
        role: SessionRole = SessionRole.STANDARD,
        origin: SessionOrigin = SessionOrigin.FREE,
        levelId: Int? = null,
        fatigue: Pair<Int, Int>? = null,
        items: Int = SCORING_ITEMS,
    ): SessionRecord {
        val id = "s${++count}"
        val startedAt = clock.instant()
        val record = TestRecords.session(id, "t1", null, startedAt.toEpochMilli(), completed = true).copy(
            mode = mode, textGenre = genre, nominalWpm = nominal, achievedWpm = achieved,
            comprehension = raw, comprehensionCorrected = raw?.let { corrected(it, 4) },
            excludedFromAnalysis = excluded, role = role.name, plannedBy = origin, levelId = levelId,
            wordsPresented = 500, activeMillis = 90_000,
        )
        sessions.create(record)
        if (raw != null) {
            val set = questionSet()
            val scoring = set.scoring.take(items)
            fun answer(
                question: QuestionRecord,
                delay: DelayBucket = DelayBucket.IMMEDIATE,
            ) = AnswerRecord(id, null, question.id, 0, true, 1_000, null, delay)
            // la trampa y la sonda de retención se responden y no puntúan (docs/06 §3.1): el peso
            // de la observación son los ítems que puntúan, no las respuestas que hay
            questions.saveAnswers(
                scoring.map { answer(it) } + answer(set.trap!!) + answer(scoring.first(), DelayBucket.HOURS_24),
            )
        }
        fatigue?.let { (visual, mental) ->
            this.fatigue.save(
                FatigueReportRecord(id, visual, mental, null, null, null, null, startedAt.plusSeconds(70), 10),
            )
        }
        clock.advance(Duration.ofMinutes(2))
        return record
    }

    /** Lee a la velocidad que el adaptativo propone, cierra la sesión y la pasa por él. */
    suspend fun train(
        raw: Double?,
        fatigue: Pair<Int, Int>? = null,
        role: SessionRole = SessionRole.STANDARD,
        nominal: Int? = null,
    ): SessionOutcome {
        val wpm = nominal ?: suggest(TextGenre.DIVULGACION, ReadingMode.RSVP).wpm
        return apply(closed(raw, nominal = wpm, role = role, fatigue = fatigue).id)
    }

    companion object {
        /** Los ítems que puntúan de cada sesión medida del arnés; el peso de su observación. */
        const val SCORING_ITEMS = 6

        /** El bucket de las sesiones del arnés por defecto: RSVP con un texto de divulgación. */
        val BUCKET = AdaptiveBucket(SessionLifecycle.LOCAL_PROFILE, ModeFamily.WORD_BY_WORD, GenreFamily.INFORMATIVE)
    }
}

/**
 * El ajuste de una sesión de un texto, que toca un bucket como mucho (el de su paso 0): lo que
 * `SessionOutcome` llevaba antes de la v7. Falla si la sesión tocó más de uno.
 */
val SessionOutcome.adjustment: Adjustment?
    get() {
        check(adjustments.size <= 1) { "la sesión tocó ${adjustments.size} buckets: ${adjustments.map { it.bucket }}" }
        return adjustments.singleOrNull()?.adjustment
    }
