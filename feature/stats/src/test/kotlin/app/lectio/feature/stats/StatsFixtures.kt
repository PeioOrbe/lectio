package app.lectio.feature.stats

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillType
import app.lectio.core.model.EyeDistanceMethod
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.domain.ConventionalColumns
import app.lectio.domain.conventionalPage
import app.lectio.engine.drills.DrillConfig
import app.lectio.engine.drills.staircase.Censoring
import app.lectio.engine.drills.staircase.ParameterUnit
import app.lectio.engine.metrics.ScoreFormula
import java.time.Instant

/** Sesiones, pasos y pasadas para las estadísticas, con lo justo cambiado en cada caso. */
internal object StatsFixtures {
    val START: Instant = Instant.parse("2026-09-24T09:00:00Z")
    private val snapshot = SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null)

    /**
     * Una sesión cerrada, de un texto por defecto; con [kind], una con plan en el modo `ADAPTIVE`. Con
     * [words] = 0, una que no llegó a presentar ninguna palabra.
     */
    @Suppress("LongParameterList") // una sesión con lo que cada caso cambia, cada cosa con su nombre
    fun session(
        id: String,
        kind: SessionPlanKind = SessionPlanKind.READING,
        mode: ReadingMode = if (kind == SessionPlanKind.READING) ReadingMode.RSVP else ReadingMode.ADAPTIVE,
        wpm: Double = 420.0,
        comprehension: Double? = 0.83,
        excluded: Boolean = false,
        open: Boolean = false,
        words: Int = 420,
    ) = SessionRecord(
        id = id, profileId = "local", startedAt = START, endedAt = if (open) null else START.plusSeconds(600),
        mode = mode, textId = if (kind == SessionPlanKind.READING) "t-$id" else null, segmentId = null,
        levelId = if (kind == SessionPlanKind.READING) null else 3,
        plannedBy = if (kind == SessionPlanKind.READING) SessionOrigin.FREE else SessionOrigin.LEVEL_PROGRAM,
        role = SessionRole.STANDARD.name, experimentRunId = null, experimentArm = null,
        textGenre = TextGenre.DIVULGACION, textDifficultyScore = 0.4, difficultyFormulaId = "DIFFICULTY_1",
        wordsPresented = words, charsPresented = 2_000, syllablesPresented = 800, activeMillis = 60_000,
        nominalWpm = wpm.toInt(), nominalMillis = 60_000, achievedWpm = wpm, comprehension = comprehension,
        comprehensionCorrected = comprehension?.let { (it - 0.25) / 0.75 },
        effectiveWpm = comprehension?.let { wpm * ((it - 0.25) / 0.75) },
        scoreFormulaId = if (comprehension == null) ScoreFormula.NONE else ScoreFormula.CHANCE_CORRECTED,
        retentionImmediate = null,
        backtrackCount = 0, pauseCount = 0, speedAdjustCount = 0, completed = !excluded, timingValid = true,
        extractionQualityLow = false, powerSaveActive = false, excludedFromAnalysis = excluded,
        timingJitterP95Nanos = 0, displayRefreshHz = 60f, deviceModel = "test", appVersionCode = 1,
        config = snapshot, planKind = kind,
    )

    /**
     * Un paso de lectura de la sesión [sessionId], empezado y terminado. Con [columns] = 2, el texto
     * continuo en dos columnas (docs/10 §119c): el modo 1 con lo que congela `conventionalPage`. Con
     * comprensión, su fórmula es la de por defecto ([formula]), como la deja `PrepareStepQuestions`; sin ella,
     * el centinela.
     */
    @Suppress("LongParameterList") // un paso con lo que cada caso cambia, cada cosa con su nombre
    fun reading(
        sessionId: String,
        index: Int,
        mode: ReadingMode,
        wpm: Double,
        comprehension: Double?,
        forLevel: Boolean = false,
        excluded: Boolean = comprehension == null,
        started: Boolean = true,
        columns: Int = ConventionalColumns.ONE,
        textId: String = if (forLevel) "level" else "own",
        formula: String = if (comprehension == null) ScoreFormula.NONE else ScoreFormula.CHANCE_CORRECTED,
    ) = SessionStepRecord(
        sessionId = sessionId, stepIndex = index, kind = SessionStepRecord.kindFor(mode), mode = mode,
        status = if (started) StepStatus.DONE else StepStatus.PENDING, forLevel = forLevel,
        textId = textId, segmentId = "seg-$index", textGenre = TextGenre.DIVULGACION,
        config = if (mode == ReadingMode.CONVENTIONAL) snapshot.conventionalPage(null, columns) else snapshot,
        startedAt = if (started) START.plusSeconds(index * 60L) else null, completed = started,
        wordsPresented = 420, achievedWpm = wpm, nominalWpm = wpm.toInt(), excludedFromAnalysis = excluded,
        comprehension = comprehension, comprehensionCorrected = comprehension?.let { (it - 0.25) / 0.75 },
        effectiveWpm = comprehension?.let { wpm * ((it - 0.25) / 0.75) },
        scoreFormulaId = formula,
    )

    /** Un paso que no lee: un ejercicio o unas preguntas, con su propia comprensión si son preguntas. */
    fun notReading(
        sessionId: String,
        index: Int,
        kind: BlockKind,
    ) = SessionStepRecord(
        sessionId = sessionId, stepIndex = index, kind = kind,
        mode = if (kind == BlockKind.TEST) ReadingMode.COMPREHENSION_TEST else ReadingMode.PERIPHERAL_DRILL,
        status = StepStatus.DONE, config = snapshot, startedAt = START, completed = true,
        comprehension = 0.66.takeIf { kind == BlockKind.TEST }, excludedFromAnalysis = true,
        drillType = DrillType.VISUAL_FIELD.takeIf { kind == BlockKind.VISUAL_FIELD },
    )

    /**
     * Las preguntas del paso [about], hechas: [count] que puntúan, como las deja `PrepareStepQuestions` en
     * `questionCount` (la trampa fuera). Con [delay] `MIN_10`, las de la retención.
     */
    fun questions(
        sessionId: String,
        index: Int,
        about: Int,
        count: Int,
        delay: DelayBucket = DelayBucket.IMMEDIATE,
    ) = notReading(sessionId, index, BlockKind.TEST).copy(
        aboutStepIndex = about,
        delayBucket = delay,
        questionCount = count,
    )

    /**
     * Una completa medida: el par con tres preguntas cada uno, 2 de 3 y 3 de 3; el texto del nivel al 83 %
     * con seis; las fijaciones y los grupos sin preguntas, y la retención del primero del par.
     */
    fun fullSteps(sessionId: String): List<SessionStepRecord> = listOf(
        notReading(sessionId, 0, BlockKind.WARMUP),
        reading(sessionId, 1, ReadingMode.GUIDED_FIXATIONS, 300.0, comprehension = null),
        notReading(sessionId, 2, BlockKind.VISUAL_FIELD),
        reading(sessionId, 3, ReadingMode.RSVP, 350.0, comprehension = 2.0 / 3),
        questions(sessionId, 4, about = 3, count = 3),
        reading(sessionId, 5, ReadingMode.RSVP_ORP, 350.0, comprehension = 1.0),
        questions(sessionId, 6, about = 5, count = 3),
        reading(sessionId, 7, ReadingMode.CHUNKED, 320.0, comprehension = null),
        reading(sessionId, 8, ReadingMode.GUIDED_FIXATIONS, 298.0, comprehension = 0.83, forLevel = true),
        questions(sessionId, 9, about = 8, count = 6),
        questions(sessionId, 10, about = 3, count = 3, delay = DelayBucket.MIN_10),
    )

    /**
     * Una **línea base** medida (docs/07 §6.2): dos textos en el modo 1 con diez preguntas
     * cada uno, el campo visual y el elemento distinto. **Ningún paso es del nivel**, a propósito.
     */
    fun baselineSteps(sessionId: String): List<SessionStepRecord> = listOf(
        reading(sessionId, 0, ReadingMode.CONVENTIONAL, 240.0, comprehension = 0.8, textId = "base-1"),
        questions(sessionId, 1, about = 0, count = 10),
        reading(sessionId, 2, ReadingMode.CONVENTIONAL, 260.0, comprehension = 0.9, textId = "base-2"),
        questions(sessionId, 3, about = 2, count = 10),
        notReading(sessionId, 4, BlockKind.VISUAL_FIELD),
        notReading(sessionId, 5, BlockKind.DRILL),
    )

    /**
     * Un **experimento** (docs/08 §3): una lectura en la condición de su brazo, [mode], y sus preguntas
     * inmediatas. **Ningún paso es del nivel** —un experimento no cuenta para ninguno (docs/04 §6.6)— y lee un
     * solo texto (`ExperimentPlan.Ready`). Con [started] = false, uno cerrado antes de empezar su lectura.
     */
    fun experimentSteps(
        sessionId: String,
        mode: ReadingMode = ReadingMode.RSVP_ORP,
        started: Boolean = true,
    ): List<SessionStepRecord> {
        val read = reading(
            sessionId,
            0,
            mode,
            wpm = if (started) 410.0 else 0.0,
            comprehension = 0.75.takeIf { started },
            started = started,
            textId = "exp-1",
        )
        val asked = questions(sessionId, 1, about = 0, count = 6)
        return listOf(
            read,
            if (started) asked else asked.copy(status = StepStatus.PENDING, startedAt = null, comprehension = null),
        )
    }

    /**
     * Una **ronda de transferencia** medida (docs/08 §4.1): dos pruebas, cada una con sus preguntas, en modos
     * distintos y sin paso del nivel (`PlanTransferSession`).
     */
    fun transferSteps(sessionId: String): List<SessionStepRecord> = listOf(
        reading(sessionId, 0, ReadingMode.RSVP, 380.0, comprehension = 0.7, textId = "tr-1"),
        questions(sessionId, 1, about = 0, count = 6),
        reading(sessionId, 2, ReadingMode.CONVENTIONAL, 250.0, comprehension = 0.85, textId = "tr-2"),
        questions(sessionId, 3, about = 2, count = 6),
    )

    /** Una corta abandonada tras su ejercicio: el texto del nivel no llegó a empezar, y sus preguntas tampoco. */
    fun shortAbandonedSteps(sessionId: String): List<SessionStepRecord> {
        val level = reading(sessionId, 2, ReadingMode.GUIDED_FIXATIONS, 0.0, null, forLevel = true, started = false)
        val asked = questions(sessionId, 3, about = 2, count = 6)
        return listOf(
            notReading(sessionId, 0, BlockKind.WARMUP),
            notReading(sessionId, 1, BlockKind.VISUAL_FIELD),
            level,
            asked.copy(status = StepStatus.PENDING, startedAt = null, comprehension = null),
        )
    }

    /** Una pasada de [type] en [level] con su umbral en [unit]; [minutes] después del comienzo. */
    @Suppress("LongParameterList") // una pasada con lo que cada caso cambia, cada cosa con su nombre
    fun pass(
        type: DrillType,
        value: Double?,
        minutes: Long,
        level: Int = 1,
        unit: ParameterUnit = ParameterUnit.DEGREES,
        millis: Double? = null,
        censoring: Censoring = Censoring.NONE,
        timingValid: Boolean = true,
    ) = DrillResultRecord(
        id = "$type-$minutes", sessionId = null, stepIndex = null, drillType = type, level = level, seed = minutes,
        wordPoolId = "freq-es-50k", configJson = DrillConfig.defaultFor(type, level).toJson(),
        frameNanos = 16_666_667, displayRefreshHz = 60f,
        deviceModel = "test", appVersionCode = 1, fixationFrames = 30, maskFrames = 6, trialCount = 50,
        correctCount = 40, staircaseTrialCount = 50, staircaseCorrectCount = 40, flaggedCount = 0,
        meanResponseMillis = 900.0, thresholdEstimate = value,
        thresholdUnit = unit.name, thresholdMillis = millis, thresholdCensoring = censoring.name,
        censoredAtHardEnd = censoring == Censoring.AT_CEILING, countedReversals = 8, stopReason = "MAX_TRIALS",
        accuracy = 0.8, timingValid = timingValid, powerSaveActive = false, eccentricityDeg = null,
        eyeDistanceMethod = EyeDistanceMethod.USER_ENTERED.takeIf { unit == ParameterUnit.DEGREES },
        eyeDistanceCm = 35.0.takeIf { unit == ParameterUnit.DEGREES },
        startedAt = START.plusSeconds(minutes * 60), completedAt = START.plusSeconds(minutes * 60 + 180),
    )
}
