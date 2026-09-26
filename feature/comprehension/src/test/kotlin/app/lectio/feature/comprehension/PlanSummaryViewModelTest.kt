package app.lectio.feature.comprehension

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionSetRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.UserProfileRecord
import app.lectio.domain.AdaptiveRepository
import app.lectio.domain.ApplyPendingOutcomes
import app.lectio.domain.ApplySessionOutcome
import app.lectio.domain.ChangeCurrentLevel
import app.lectio.domain.DrillRepository
import app.lectio.domain.FatigueRepository
import app.lectio.domain.IdSource
import app.lectio.domain.LevelRepository
import app.lectio.domain.ProfileRepository
import app.lectio.domain.QuestionRepository
import app.lectio.domain.RetentionRepository
import app.lectio.domain.ScoringAnswer
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.StoredQuestionSet
import app.lectio.domain.TextRepository
import app.lectio.engine.adaptive.AdjustmentReason
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Los dos ViewModel que cierran una sesión con plan, con los puertos de mentira (docs/07 §7.3–7.4): la
 * fatiga pide las escalas de la clase de sesión, y el resumen lee los pasos, los ejercicios y las
 * respuestas —la retención sin la trampa ni las inmediatas— y el «llevas n» de cada bucket. El cierre
 * en el adaptativo es el de verdad (`ApplyPendingOutcomes`) sobre una sesión ya aplicada: devuelve lo
 * guardado sin escribir nada.
 *
 * Con Robolectric porque los ViewModel registran con `android.util.Log` cuando algo falla.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PlanSummaryViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun laFatigaDeLaCortaPideSoloLaVisualYLaMental() = runTest(dispatcher) {
        val form = fatigue(PlanFixtures.session(kind = SessionPlanKind.SHORT))
        advanceUntilIdle()

        form.state.value shouldBe
            FatigueUiState.Form(scales = listOf(FatigueScale.VISUAL, FatigueScale.MENTAL))
    }

    @Test
    fun laFatigaDeLaCompletaPideLasCuatroYLaSubvocalizacion() = runTest(dispatcher) {
        val form = fatigue(PlanFixtures.session(kind = SessionPlanKind.FULL))
        advanceUntilIdle()

        form.state.value.shouldBeInstanceOf<FatigueUiState.Form>().scales shouldBe
            scalesFor(SessionPlanKind.FULL, ReadingMode.ADAPTIVE)
    }

    @Test
    fun elResumenDeUnaCompletaLeeSusPasosSusEjerciciosYSusRespuestas() = runTest(dispatcher) {
        val summary = adjustment()
        advanceUntilIdle()

        val state = summary.state.value.shouldBeInstanceOf<AdjustmentUiState.PlanReady>()
        state.kind shouldBe SessionPlanKind.FULL
        state.pair shouldBe PairSummary(
            PairSide.Counted(AnswerTally(2, 3)),
            PairSide.Counted(AnswerTally(3, 3)),
            wpm = 350,
            ownTexts = true,
        )
        withClue("la retención: sus tres respuestas, sin la trampa ni las inmediatas del mismo paso") {
            state.retention shouldBe RetentionSummary.Measured(ReadingMode.RSVP, AnswerTally(2, 3), minutes = 11)
        }
        state.steps.filterIsInstance<StepSummary.Exercise>().single().result
            .shouldBeInstanceOf<ExerciseResult.Done>().levelName shouldBe "B"
        state.principal.shouldNotBeNull().title shouldBe "El suelo que baja"
        withClue("un apartado por bucket, con el «llevas n» de la fila de su ajuste") {
            state.changes.map { it.change.reason } shouldContainExactly
                listOf(AdjustmentReason.RULE_HOLD, AdjustmentReason.RULE_INCREASE)
            state.changes.map { it.change.observationCount } shouldContainExactly listOf(4, 7)
        }
        state.fatigue shouldBe DeclaredFatigue(3, 5, 6, 7, subvocalization = 2)
    }

    @Test
    fun unaLecturaDeUnTextoSigueTeniendoSuResumenDeSiempre() = runTest(dispatcher) {
        val reading = PlanFixtures.session(kind = SessionPlanKind.READING, levelId = null).copy(
            mode = ReadingMode.RSVP,
            textId = "own",
            segmentId = "own#0",
        )
        val summary = adjustment(session = reading, steps = listOf(SessionStepRecord.mirrorOf(reading)))
        advanceUntilIdle()

        summary.state.value.shouldBeInstanceOf<AdjustmentUiState.Ready>().title shouldBe "Cartas desde el faro"
    }

    private fun fatigue(session: SessionRecord) = FatigueViewModel(
        savedState = SavedStateHandle(mapOf("sessionId" to PlanFixtures.SESSION)),
        sessions = Sessions(session, emptyList()),
        fatigue = untouched<FatigueRepository>(),
        clock = CLOCK,
    )

    private fun adjustment(
        session: SessionRecord = PlanFixtures.session(levelId = null),
        // la trampa, entre las preguntas de la retención: el reparto no la pone ahí, y si llegara no cuenta
        steps: List<SessionStepRecord> = PlanFixtures.fullSteps().map {
            if (it.delayBucket == DelayBucket.MIN_10) it.copy(questionIds = it.questionIds + TRAP) else it
        },
    ): AdjustmentViewModel {
        val sessions = Sessions(session, steps)
        val questions = Questions()
        val adaptive = Adaptive()
        val fatigue = Fatigue()
        val profiles = Profiles()
        val levels = untouched<LevelRepository>()
        val apply = ApplySessionOutcome(
            sessions, questions, adaptive, fatigue, levels, profiles, Settings(), CLOCK, IdSource { "id" },
        )
        return AdjustmentViewModel(
            savedState = SavedStateHandle(mapOf("sessionId" to PlanFixtures.SESSION)),
            sessions = sessions,
            texts = Texts(),
            adaptive = adaptive,
            fatigue = fatigue,
            pending = ApplyPendingOutcomes(sessions, apply),
            changeLevel = ChangeCurrentLevel(levels, profiles),
            drills = Drills(),
            questions = questions,
            probes = NoProbes(),
            clock = CLOCK,
        )
    }

    /** La sesión cerrada y sus pasos; nada pendiente de ajuste antes que ella. */
    private class Sessions(
        private val session: SessionRecord,
        private val steps: List<SessionStepRecord>,
    ) : SessionRepository by untouched<SessionRepository>() {
        override suspend fun get(id: String): SessionRecord? = session.takeIf { it.id == id }

        override suspend fun stepsOf(sessionId: String): List<SessionStepRecord> = steps

        override suspend fun closedWithoutOutcome(): List<SessionRecord> = emptyList()
    }

    /**
     * Las respuestas de la sesión: las inmediatas del par y del texto del nivel, y las de la retención
     * del paso 3 —más una trampa, que no debería estar ahí y no tiene que contar—.
     */
    private class Questions : QuestionRepository by untouched<QuestionRepository>() {
        override suspend fun scoringAnswersOf(
            sessionId: String,
            stepIndex: Int,
        ): List<ScoringAnswer> = PlanFixtures.fullImmediate[stepIndex].orEmpty()

        override suspend fun answersOf(sessionId: String): List<AnswerRecord> {
            val retention = PlanFixtures.retentionAnswers()
            val trap = retention.first().copy(questionId = TRAP, isCorrect = false)
            val immediate = retention.map { it.copy(delayBucket = DelayBucket.IMMEDIATE, questionId = "set-3#i") }
            return retention + trap + immediate
        }

        override suspend fun load(setId: String): StoredQuestionSet? = StoredQuestionSet(
            QuestionSetRecord(setId, null, "hash", "local", "1", QualityTier.C, null, Instant.EPOCH, "es"),
            listOf(question(0).copy(id = TRAP, questionSetId = setId, isTrap = true)),
        )
    }

    /** La sesión ya se aplicó: cada bucket tiene su fila, y el cierre la devuelve sin recalcular. */
    private class Adaptive : AdaptiveRepository by untouched<AdaptiveRepository>() {
        override suspend fun updateOf(
            sessionId: String,
            bucket: AdaptiveBucket,
        ): AdaptiveUpdateRecord? = when (bucket) {
            PlanFixtures.wordByWord -> update(bucket, AdjustmentReason.RULE_HOLD, 350, 350, count = 4)
            PlanFixtures.pacedPage -> update(bucket, AdjustmentReason.RULE_INCREASE, 300, 315, count = 7)
            else -> null
        }

        private fun update(
            bucket: AdaptiveBucket,
            reason: AdjustmentReason,
            before: Int,
            after: Int,
            count: Int,
        ) = AdaptiveUpdateRecord(
            id = "u-${bucket.modeFamily}", sessionId = PlanFixtures.SESSION, bucket = bucket, observedWpm = 350.0,
            observedComprehensionRaw = 0.83, observedComprehensionCorrected = 0.77, observationWeight = 6.0,
            reason = reason.name, targetBefore = before, targetAfter = after, sustainableWpm = null,
            sustainableWpmError = null, fitConfidence = 0.0, observationCount = count, curveActive = false,
            plateauDetected = false, probeNext = false, probeWpm = null, fatigueAdvice = emptyList(),
            plateauAdvice = emptyList(), recordedAt = Instant.EPOCH,
        )
    }

    private class Fatigue : FatigueRepository by untouched<FatigueRepository>() {
        override suspend fun get(sessionId: String): FatigueReportRecord =
            FatigueReportRecord(sessionId, 3, 5, 6, 7, 2, null, Instant.EPOCH, 30)
    }

    private class Profiles : ProfileRepository by untouched<ProfileRepository>() {
        override suspend fun get(id: String): UserProfileRecord = PlanFixtures.profile

        override suspend fun recordResult(
            id: String,
            achievedWpm: Int,
            comprehension: Double,
        ) = Unit
    }

    private class Settings : SettingsRepository by untouched<SettingsRepository>() {
        override val preferences: Flow<UserPreferences> = flowOf(UserPreferences())
    }

    private class Texts : TextRepository by untouched<TextRepository>() {
        override suspend fun get(id: String): TextRecord? = when (id) {
            "own" -> PlanFixtures.text("own", "Cartas desde el faro")
            "level" -> PlanFixtures.text("level", "El suelo que baja")
            else -> null
        }
    }

    private class Drills : DrillRepository by untouched<DrillRepository>() {
        override suspend fun ofSession(sessionId: String): List<DrillResultRecord> = listOf(PlanFixtures.visualField())
    }

    /**
     * Ninguna sonda de retención pendiente. Es un doble de verdad y no un [untouched] porque el resumen
     * **consulta** las sondas vencidas para el pie de la pantalla, y un puerto que falla dejaría un aviso
     * en el registro que no es de este caso.
     */
    private class NoProbes : RetentionRepository by untouched<RetentionRepository>() {
        override suspend fun due(now: Instant): List<RetentionProbeRecord> = emptyList()
    }

    private companion object {
        const val TRAP = "set-3#9"
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-09-24T10:00:00Z"), ZoneOffset.UTC)
    }
}

/** Un puerto que el caso no debería tocar: cualquier llamada falla y dice cuál fue. */
private inline fun <reified T : Any> untouched(): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, _ -> error("${T::class.simpleName}.${method.name}: el caso no llega a usarlo") } as T
