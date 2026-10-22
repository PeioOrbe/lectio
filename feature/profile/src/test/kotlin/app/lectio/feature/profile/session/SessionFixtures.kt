package app.lectio.feature.profile.session

import androidx.lifecycle.SavedStateHandle
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.DrillType
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.domain.AbandonTrainingSession
import app.lectio.domain.CompleteWarmup
import app.lectio.domain.FatigueRepository
import app.lectio.domain.FinishTrainingSession
import app.lectio.domain.IdSource
import app.lectio.domain.NextStep
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SessionRepository
import app.lectio.domain.TextRepository
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/*
 * Una sesión completa como la escribe `StartTrainingSession` (docs/07 §7.1): sus once
 * pasos, con los textos y los minutos del plan, en memoria. Los casos de uso del anfitrión son los de
 * verdad sobre estos pasos.
 */
internal object SessionFixtures {
    const val SESSION = "s1"
    val NOW: Instant = Instant.parse("2026-09-24T10:00:00Z")
    val CLOCK: Clock = Clock.fixed(NOW, ZoneOffset.UTC)
    val CONFIG: SessionConfigSnapshot = SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null)

    private fun step(
        index: Int,
        kind: BlockKind,
        mode: ReadingMode,
        minutes: Double,
    ) = SessionStepRecord(
        sessionId = SESSION,
        stepIndex = index,
        kind = kind,
        mode = mode,
        plannedMillis = (minutes * 60_000).toLong(),
        config = CONFIG,
    )

    private fun SessionStepRecord.reads(
        textId: String,
        segmentId: String,
        wpm: Int,
    ) = copy(textId = textId, segmentId = segmentId, textGenre = TextGenre.DIVULGACION, targetWpm = wpm)

    private fun SessionStepRecord.asks(
        about: Int,
        delay: DelayBucket,
        count: Int,
    ) = copy(aboutStepIndex = about, delayBucket = delay, questionCount = count)

    /** Los once pasos de la completa (docs/07 §7.1), todos pendientes, con el RSVP primero en el par. */
    val FULL: List<SessionStepRecord> = listOf(
        step(0, BlockKind.WARMUP, ReadingMode.PERIPHERAL_DRILL, 2.0),
        step(1, BlockKind.FIXATION, ReadingMode.GUIDED_FIXATIONS, 3.0).reads("t1", "k1", 250),
        step(2, BlockKind.VISUAL_FIELD, ReadingMode.PERIPHERAL_DRILL, 3.0).copy(drillType = DrillType.VISUAL_FIELD),
        step(3, BlockKind.RSVP, ReadingMode.RSVP, 10.0 / 3).reads("t1", "k2", 300),
        step(4, BlockKind.TEST, ReadingMode.COMPREHENSION_TEST, 2.0 / 3).asks(3, DelayBucket.IMMEDIATE, 3),
        step(5, BlockKind.RSVP_ORP, ReadingMode.RSVP_ORP, 10.0 / 3).reads("t1", "k3", 300),
        step(6, BlockKind.TEST, ReadingMode.COMPREHENSION_TEST, 2.0 / 3).asks(5, DelayBucket.IMMEDIATE, 3),
        step(7, BlockKind.CHUNKED, ReadingMode.CHUNKED, 3.0).reads("t1", "k4", 280),
        step(8, BlockKind.REAL_TEXT, ReadingMode.GUIDED_FIXATIONS, 4.0).reads("t2", "m1", 260).copy(forLevel = true),
        step(9, BlockKind.TEST, ReadingMode.COMPREHENSION_TEST, 2.0).asks(8, DelayBucket.IMMEDIATE, 6),
        step(10, BlockKind.TEST, ReadingMode.COMPREHENSION_TEST, 1.0).asks(3, DelayBucket.MIN_10, 3),
    )

    /** [FULL] con los [done] primeros pasos ya hechos, terminados en [at]. */
    fun fullDoneUpTo(
        done: Int,
        at: Instant = NOW,
    ): List<SessionStepRecord> = FULL.map {
        if (it.stepIndex < done) it.copy(status = StepStatus.DONE, completed = true, completedAt = at) else it
    }

    fun session(
        planKind: SessionPlanKind = SessionPlanKind.FULL,
        endedAt: Instant? = null,
        startedAt: Instant = NOW.minusSeconds(900),
    ) = SessionRecord(
        id = SESSION, profileId = "local", startedAt = startedAt, endedAt = endedAt,
        mode = ReadingMode.ADAPTIVE, textId = null, segmentId = null, levelId = 1,
        plannedBy = SessionOrigin.LEVEL_PROGRAM, role = "STANDARD", experimentRunId = null, experimentArm = null,
        textGenre = TextGenre.DIVULGACION, textDifficultyScore = 0.4, difficultyFormulaId = "inflesz_v1",
        wordsPresented = 0, charsPresented = 0, syllablesPresented = 0, activeMillis = 0L, nominalWpm = 260,
        nominalMillis = 0L, achievedWpm = 0.0, comprehension = null, comprehensionCorrected = null,
        effectiveWpm = null, scoreFormulaId = "NONE", retentionImmediate = null, backtrackCount = 0,
        pauseCount = 0, speedAdjustCount = 0, completed = false, timingValid = true, extractionQualityLow = false,
        powerSaveActive = false, excludedFromAnalysis = true, timingJitterP95Nanos = 0L, displayRefreshHz = 60f,
        deviceModel = "test", appVersionCode = 1, config = CONFIG, planKind = planKind,
    )

    fun text(
        id: String,
        title: String,
    ) = TextRecord(
        id = id, title = title, author = null, source = TextSource.PDF, originalUri = null,
        contentPath = "texts/$id.txt", contentHash = id, language = "es", genre = TextGenre.DIVULGACION,
        genreAssignedBy = AssignedBy.USER, wordCount = 5_000, charCount = 25_000, syllableCount = 10_000,
        sentenceCount = 300, paragraphCount = 60, inflesz = 60.0, fernandezHuerta = null, meanWordLength = 5.0,
        meanSentenceLength = 15.0, rareWordRatio = null, lexiconId = "NONE", difficultyScore = 0.4, ocrUsed = false,
        extractionQuality = 1.0, importedAt = Instant.EPOCH, lastOpenedAt = null, isCurated = false,
    )

    /** El anfitrión de [sessions] con los casos de uso de verdad, como lo construye Hilt. */
    fun host(
        sessions: PlanSessions,
        texts: TextRepository = PlanTexts(),
        fatigue: PlanFatigue = PlanFatigue(),
        savedState: SavedStateHandle = SavedStateHandle(mapOf("sessionId" to SESSION)),
    ): TrainingSessionViewModel {
        val lifecycle = SessionLifecycle(sessions, CLOCK, IdSource { "id" }, installedVersionCode = 1)
        return TrainingSessionViewModel(
            savedState = savedState,
            nextStep = NextStep(sessions),
            completeWarmup = CompleteWarmup(sessions, CLOCK),
            finish = FinishTrainingSession(sessions, lifecycle),
            abandon = AbandonTrainingSession(sessions, lifecycle),
            lifecycle = lifecycle,
            sessions = sessions,
            texts = texts,
            fatigue = fatigue,
        )
    }

    /** La fatiga de [SESSION], guardada tras cerrarla. */
    fun fatigueReport() = FatigueReportRecord(
        sessionId = SESSION, visualFatigue = 3, mentalFatigue = 4, perceivedDifficulty = 5, concentration = 6,
        subvocalization = null, note = null, recordedAt = NOW, secondsSinceSessionEnd = 30,
    )
}

/**
 * Una sesión con plan y sus pasos en memoria, con lo que tocan el anfitrión y sus casos de uso. [closes]
 * cuenta los cierres guardados, que es lo que suma la sesión al perfil. [broken] hace fallar toda lectura.
 * [applied]: la sesión ya dejó su ajuste en `adaptive_update`, y deja de salir entre las cerradas sin él.
 *
 * [openBefore] sigue la regla de actividad de docs/10 §103 (b+d, precisada en la fase 6), como Room y los
 * dobles del dominio y del lector: la última actividad es el mayor de su comienzo y del final de sus pasos
 * —el cierre de un fragmento no está, porque estos pasos no guardan fragmentos—.
 */
internal class PlanSessions(
    var session: SessionRecord? = SessionFixtures.session(),
    steps: List<SessionStepRecord> = SessionFixtures.FULL,
    var broken: Boolean = false,
    var applied: Boolean = false,
) : SessionRepository by refused<SessionRepository>() {
    val steps: MutableMap<Int, SessionStepRecord> = steps.associateBy { it.stepIndex }.toMutableMap()
    var closes = 0
        private set
    var reads = 0
        private set

    override suspend fun get(id: String): SessionRecord? {
        reads++
        check(!broken) { "la base no abre" }
        return session?.takeIf { it.id == id }
    }

    override suspend fun openBefore(before: Instant): List<SessionRecord> {
        check(!broken) { "la base no abre" }
        return listOfNotNull(session?.takeIf { it.isOpen && lastActivity(it).isBefore(before) })
    }

    override suspend fun openWithOtherVersion(appVersionCode: Int): List<SessionRecord> {
        check(!broken) { "la base no abre" }
        return listOfNotNull(session?.takeIf { it.isOpen && it.appVersionCode != appVersionCode })
    }

    /** El mayor de su comienzo y del final de sus pasos (docs/10 §103). */
    private fun lastActivity(session: SessionRecord): Instant = (
        listOf(session.startedAt) +
            steps.values.filter { it.sessionId == session.id }.mapNotNull { it.completedAt }
        ).max()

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

    override suspend fun closedWithoutOutcome(): List<SessionRecord> =
        listOfNotNull(session?.takeIf { !it.isOpen && !applied })

    override suspend fun close(
        closed: SessionRecord,
        addToTotals: Boolean,
    ): Boolean {
        val wasOpen = session?.isOpen == true
        session = closed
        if (wasOpen) closes++
        return wasOpen
    }
}

/** La fatiga guardada de cada sesión, como `RoomFatigueRepository`: guardar otra la sustituye. */
internal class PlanFatigue(vararg saved: FatigueReportRecord) : FatigueRepository by refused<FatigueRepository>() {
    val reports: MutableMap<String, FatigueReportRecord> = saved.associateBy { it.sessionId }.toMutableMap()

    override suspend fun get(sessionId: String): FatigueReportRecord? = reports[sessionId]
}

/** Los dos textos del plan, por su título. */
internal class PlanTexts : TextRepository by refused<TextRepository>() {
    override suspend fun get(id: String): TextRecord? = when (id) {
        "t1" -> SessionFixtures.text("t1", "Sobre la memoria")
        "t2" -> SessionFixtures.text("t2", "El pozo")
        else -> null
    }
}

/** Un puerto que el anfitrión no debería tocar: cualquier llamada falla y dice cuál fue. */
internal inline fun <reified T : Any> refused(): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, _ -> error("${T::class.simpleName}.${method.name}: el anfitrión no lo usa") } as T
