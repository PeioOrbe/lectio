package app.lectio.feature.comprehension

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillType
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.UserProfileRecord
import app.lectio.domain.BucketAdjustment
import app.lectio.domain.ScoringAnswer
import app.lectio.domain.SessionOutcome
import app.lectio.engine.adaptive.Adjustment
import app.lectio.engine.adaptive.AdjustmentReason
import app.lectio.engine.adaptive.FatigueAdvice
import app.lectio.engine.drills.staircase.Censoring
import app.lectio.engine.drills.staircase.ParameterUnit
import java.time.Instant

/**
 * Una sesión completa como la escribe el plan (docs/fase-6-diseno.md §3.1), terminada y medida, con lo
 * justo cambiado en cada caso: el calentamiento saltado, las fijaciones y los grupos sin preguntas, el
 * campo visual contra su tope, el par a 350 WPM con 2 de 3 y 3 de 3, el texto del nivel con seis
 * preguntas y la retención del primero del par a los once minutos.
 */
internal object PlanFixtures {
    const val SESSION = "plan-1"
    val START: Instant = Instant.parse("2026-09-24T09:00:00Z")
    val snapshot: SessionConfigSnapshot = SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null)

    /**
     * La configuración del paso de grupos en el nivel 3: dos palabras por fijación. Es lo que nombra el
     * paso (`planStepName`), y con una sola el modo del paso sería `RSVP` y no `CHUNKED`.
     */
    val chunkedConfig: SessionConfigSnapshot = snapshot.copy(wordsPerFixation = 2)

    val profile = UserProfileRecord(
        id = "local", createdAt = Instant.EPOCH, displayName = null, baselineWpm = null, baselineComprehension = null,
        baselineMeasuredAt = null, currentLevel = 3, maxWpmEverRecorded = 0, bestComprehension = null,
        totalSessions = 1, totalActiveMillis = 0, totalWordsProcessed = 0,
        preferredWordsPerFixation = UserProfileRecord.WORDS_PER_FIXATION_NOT_ASKED, fatigueStreak = 0,
    )

    fun session(
        kind: SessionPlanKind = SessionPlanKind.FULL,
        completed: Boolean = true,
        levelId: Int? = 3,
    ) = SessionRecord(
        id = SESSION, profileId = "local", startedAt = START, endedAt = START.plusSeconds(1_620),
        mode = ReadingMode.ADAPTIVE, textId = null, segmentId = null, levelId = levelId,
        // el origen va con el plan, como lo escribe StartTrainingSession: una fila con
        // planKind = BASELINE y otro origen no existe, y de él sale el para qué de sus preguntas
        plannedBy = if (kind == SessionPlanKind.BASELINE) SessionOrigin.BASELINE else SessionOrigin.LEVEL_PROGRAM,
        role = SessionRole.STANDARD.name, experimentRunId = null,
        experimentArm = null, textGenre = TextGenre.DIVULGACION, textDifficultyScore = 0.4,
        difficultyFormulaId = "DIFFICULTY_1", wordsPresented = 2_400, charsPresented = 12_000,
        syllablesPresented = 4_800, activeMillis = 900_000, nominalWpm = 300, nominalMillis = 880_000,
        achievedWpm = 298.0, comprehension = 0.83, comprehensionCorrected = 0.77, effectiveWpm = 229.0,
        scoreFormulaId = "chance_corrected_v1", retentionImmediate = null, backtrackCount = 3, pauseCount = 0,
        speedAdjustCount = 0, completed = completed, timingValid = true, extractionQualityLow = false,
        powerSaveActive = false, excludedFromAnalysis = !completed, timingJitterP95Nanos = 0,
        displayRefreshHz = 60f, deviceModel = "test", appVersionCode = 1, config = snapshot, planKind = kind,
    )

    fun text(
        id: String,
        title: String,
        source: TextSource = TextSource.PDF,
    ) = TextRecord(
        id = id, title = title, author = null, source = source, originalUri = null, contentPath = "texts/$id.txt",
        contentHash = id, language = "es", genre = TextGenre.DIVULGACION, genreAssignedBy = AssignedBy.USER,
        wordCount = 5_000, charCount = 25_000, syllableCount = 10_000, sentenceCount = 300, paragraphCount = 60,
        inflesz = 60.0, fernandezHuerta = null, meanWordLength = 5.0, meanSentenceLength = 15.0,
        rareWordRatio = null, lexiconId = "NONE", difficultyScore = 0.4, ocrUsed = false, extractionQuality = 1.0,
        importedAt = Instant.EPOCH, lastOpenedAt = null, isCurated = source == TextSource.CURATED,
    )

    /** Un paso de lectura terminado; con [comprehension], medido. */
    @Suppress("LongParameterList") // un paso con lo que cada caso cambia, cada cosa con su nombre
    fun reading(
        index: Int,
        kind: BlockKind,
        mode: ReadingMode,
        textId: String = "own",
        wpm: Double = 350.0,
        targetWpm: Int? = 350,
        comprehension: Double? = null,
        forLevel: Boolean = false,
        status: StepStatus = StepStatus.DONE,
        completed: Boolean = true,
        excluded: Boolean = comprehension == null,
        config: SessionConfigSnapshot = snapshot,
    ) = SessionStepRecord(
        sessionId = SESSION, stepIndex = index, kind = kind, mode = mode, status = status, forLevel = forLevel,
        textId = textId, segmentId = "$textId#$index", textGenre = TextGenre.DIVULGACION, textDifficultyScore = 0.4,
        difficultyFormulaId = "DIFFICULTY_1", targetWpm = targetWpm, config = config,
        startedAt = START.plusSeconds(index * 150L), completedAt = START.plusSeconds(index * 150L + 120),
        completed = completed, wordsPresented = 420, achievedWpm = wpm, nominalWpm = wpm.toInt(),
        excludedFromAnalysis = excluded, comprehension = comprehension,
        comprehensionCorrected = comprehension?.let { (it - 0.25) / 0.75 },
        effectiveWpm = comprehension?.let { wpm * ((it - 0.25) / 0.75) },
        scoreFormulaId = if (comprehension == null) SessionStepRecord.NO_SCORE else "chance_corrected_v1",
    )

    fun questions(
        index: Int,
        about: Int,
        delay: DelayBucket = DelayBucket.IMMEDIATE,
        count: Int = 3,
        status: StepStatus = StepStatus.DONE,
    ) = SessionStepRecord(
        sessionId = SESSION, stepIndex = index, kind = BlockKind.TEST, mode = ReadingMode.COMPREHENSION_TEST,
        status = status, config = snapshot, aboutStepIndex = about, delayBucket = delay, questionCount = count,
        questionIds = List(count) { "set-$about#$it" },
    )

    /** Un ejercicio; hecho, con una pasada que cuenta y sin el ahorro de batería: dentro del análisis. */
    fun drill(
        index: Int,
        type: DrillType,
        kind: BlockKind = if (type == DrillType.VISUAL_FIELD) BlockKind.VISUAL_FIELD else BlockKind.DRILL,
        status: StepStatus = StepStatus.DONE,
    ) = SessionStepRecord(
        sessionId = SESSION, stepIndex = index, kind = kind, mode = ReadingMode.PERIPHERAL_DRILL, status = status,
        config = snapshot, drillType = type, completed = status == StepStatus.DONE, accuracy = 0.8,
        excludedFromAnalysis = status != StepStatus.DONE,
    )

    fun warmup(skipped: Boolean = true) = SessionStepRecord(
        sessionId = SESSION,
        stepIndex = 0,
        kind = BlockKind.WARMUP,
        mode = ReadingMode.PERIPHERAL_DRILL,
        status = if (skipped) StepStatus.SKIPPED else StepStatus.DONE,
        config = snapshot,
    )

    /** Los once pasos de la completa, con el RSVP sin ORP primero (sesiones completas anteriores en número par). */
    fun fullSteps(pairConfig: SessionConfigSnapshot = snapshot): List<SessionStepRecord> = listOf(
        warmup(),
        reading(1, BlockKind.FIXATION, ReadingMode.GUIDED_FIXATIONS, wpm = 300.0, targetWpm = 300),
        drill(2, DrillType.VISUAL_FIELD),
        reading(3, BlockKind.RSVP, ReadingMode.RSVP, comprehension = 2.0 / 3, config = pairConfig),
        questions(4, about = 3),
        reading(5, BlockKind.RSVP_ORP, ReadingMode.RSVP_ORP, comprehension = 1.0, config = pairConfig),
        questions(6, about = 5),
        reading(7, BlockKind.CHUNKED, ReadingMode.CHUNKED, wpm = 320.0, targetWpm = 320, config = chunkedConfig),
        reading(
            8,
            BlockKind.REAL_TEXT,
            ReadingMode.GUIDED_FIXATIONS,
            textId = "level",
            wpm = 298.0,
            targetWpm = 300,
            comprehension = 0.83,
            forLevel = true,
        ),
        questions(9, about = 8, count = 6),
        questions(10, about = 3, delay = DelayBucket.MIN_10),
    )

    /** [correct] aciertos de [total] respuestas inmediatas que puntúan. */
    fun scoring(
        correct: Int,
        total: Int,
    ): List<ScoringAnswer> = List(total) {
        ScoringAnswer(QuestionType.LITERAL, isCorrect = it < correct, optionCount = 4)
    }

    /** Las inmediatas del par (2 de 3 y 3 de 3) y las seis del texto del nivel (5 de 6). */
    val fullImmediate: Map<Int, List<ScoringAnswer>> = mapOf(
        3 to scoring(2, 3),
        5 to scoring(3, 3),
        8 to scoring(5, 6),
    )

    /** La retención del paso 3: [correct] de tres, respondidas [minutesAfter] minutos después de leerlo. */
    fun retentionAnswers(
        correct: Int = 2,
        minutesAfter: Long = 11,
        readAt: Instant = START.plusSeconds(3 * 150L + 120),
    ): List<AnswerRecord> = List(3) {
        AnswerRecord(
            sessionId = SESSION, blockId = null, questionId = "set-3#$it", selectedIndex = 0, isCorrect = it < correct,
            responseMillis = 4_000, confidence = null, delayBucket = DelayBucket.MIN_10, stepIndex = 3,
            answeredAt = readAt.plusSeconds(minutesAfter * 60 + 10),
        )
    }

    /** Una pasada del campo visual, contra el tope de lo que cabía: «≥ 5,5°». */
    fun visualField(
        index: Int = 2,
        censoring: Censoring = Censoring.AT_CEILING,
        timingValid: Boolean = true,
    ) = DrillResultRecord(
        id = "drill-$index", sessionId = SESSION, stepIndex = index, drillType = DrillType.VISUAL_FIELD, level = 2,
        seed = 7, wordPoolId = "freq-es-50k", configJson = "{}", frameNanos = 16_666_667, displayRefreshHz = 60f,
        deviceModel = "test", appVersionCode = 1, fixationFrames = 30, maskFrames = 6, trialCount = 50,
        correctCount = 40, staircaseTrialCount = 38, staircaseCorrectCount = 33, flaggedCount = 0,
        meanResponseMillis = 900.0, thresholdEstimate = 5.5,
        thresholdUnit = ParameterUnit.DEGREES.name, thresholdMillis = null, thresholdCensoring = censoring.name,
        censoredAtHardEnd = censoring == Censoring.AT_CEILING, countedReversals = 8, stopReason = "MAX_TRIALS",
        accuracy = 0.8, timingValid = timingValid, powerSaveActive = false, eccentricityDeg = 5.5,
        eyeDistanceMethod = null,
        eyeDistanceCm = 35.0, startedAt = START, completedAt = START.plusSeconds(180),
    )

    /** Una pasada de las columnas: un ritmo, 13 fotogramas a 60 Hz, que se enseña en ms por salto (regla 2). */
    fun columns(index: Int) = visualField(index, Censoring.NONE).copy(
        id = "drill-$index",
        drillType = DrillType.COLUMN_SWITCH,
        level = 1,
        thresholdEstimate = 13.0,
        thresholdUnit = ParameterUnit.FRAMES.name,
        thresholdMillis = 216.7,
        censoredAtHardEnd = false,
        eccentricityDeg = 12.0,
    )

    val wordByWord = AdaptiveBucket("local", ModeFamily.WORD_BY_WORD, GenreFamily.INFORMATIVE)
    val pacedPage = AdaptiveBucket("local", ModeFamily.PACED_PAGE, GenreFamily.INFORMATIVE)

    fun adjustment(
        reason: AdjustmentReason,
        before: Int,
        after: Int,
    ) = Adjustment(
        reason = reason, targetBefore = before, targetAfter = after, sustainable = null, probeNext = false,
        probeWpm = null, fatigueAdvice = FatigueAdvice.NONE, plateauAdvice = emptyList(), curveActive = false,
    )

    /** Los dos buckets de la completa: el par palabra a palabra y el texto del nivel sobre la página. */
    val fullOutcome = SessionOutcome(
        adjustments = listOf(
            BucketAdjustment(wordByWord, adjustment(AdjustmentReason.RULE_HOLD, 350, 350)),
            BucketAdjustment(pacedPage, adjustment(AdjustmentReason.RULE_INCREASE, 300, 315)),
        ),
        level = null,
        profile = profile,
    )

    @Suppress("LongParameterList") // lo que cada caso cambia de la completa, cada cosa con su nombre
    fun fullSources(
        steps: List<SessionStepRecord> = fullSteps(),
        session: SessionRecord = session(),
        immediate: Map<Int, List<ScoringAnswer>> = fullImmediate,
        retention: List<AnswerRecord> = retentionAnswers(),
        texts: Map<String, TextRecord> = mapOf(
            "own" to text("own", "Cartas desde el faro"),
            "level" to text("level", "El suelo que baja"),
        ),
        drills: List<DrillResultRecord> = listOf(visualField()),
    ) = PlanSources(
        session = session,
        steps = steps,
        drills = drills,
        immediate = immediate,
        retentionAnswers = retention,
        texts = texts,
        outcome = fullOutcome,
        observationCounts = mapOf(wordByWord to 4, pacedPage to 7),
        fatigue = null,
    )
}
