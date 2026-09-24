package app.lectio.feature.profile

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.UserProfileRecord
import app.lectio.domain.AdaptiveRepository
import app.lectio.domain.ApplyPendingOutcomes
import app.lectio.domain.ApplySessionOutcome
import app.lectio.domain.DeviceContext
import app.lectio.domain.FatigueRepository
import app.lectio.domain.IdSource
import app.lectio.domain.LevelRepository
import app.lectio.domain.PlanProgramSession
import app.lectio.domain.PlanTrainingSession
import app.lectio.domain.ProfileRepository
import app.lectio.domain.QuestionRepository
import app.lectio.domain.ReadingRequirement
import app.lectio.domain.SeedSource
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.StartTrainingSession
import app.lectio.domain.SuggestedStart
import app.lectio.domain.TextReadingSummary
import app.lectio.domain.TextRepository
import app.lectio.engine.adaptive.FatigueAdvice
import app.lectio.engine.tokenizer.SpanishProfile
import io.kotest.assertions.withClue
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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
 * «Entrenar» con los casos de uso de verdad (`PlanTrainingSession`, `StartTrainingSession`) sobre una
 * biblioteca de un solo texto propio de tres trozos, en el nivel 1: da para la corta (que lee un trozo en
 * el texto del nivel) y no para la completa (que lee cuatro más el del nivel, dos seguidos). Con
 * Robolectric porque un fallo va al registro (`android.util.Log`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TrainViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun saleLaDeAjustesYSinTextoPropioParaElParDiceQueFaltaYLaCortaSePlanificaAlElegirla() = runTest(dispatcher) {
        val train = Rig().viewModel()
        train.refresh()
        advanceUntilIdle()
        train.uiState.value.choice?.selected shouldBe SessionPlanKind.FULL
        train.uiState.value.content.shouldBeInstanceOf<TrainContent.Missing>().let {
            it.reading shouldBe ReadingRequirement(chunks = 4, consecutive = 2)
            it.levelText.shouldBeNull()
        }

        train.onIntent(TrainIntent.Choose(SessionPlanKind.SHORT))
        advanceUntilIdle()
        train.uiState.value.choice?.selected shouldBe SessionPlanKind.SHORT
        val steps = train.uiState.value.content.shouldBeInstanceOf<TrainContent.Ready>().steps
        steps.map { it.kind } shouldBe
            listOf(TrainStepKind.WARMUP, TrainStepKind.VISUAL_FIELD, TrainStepKind.LEVEL_TEXT, TrainStepKind.QUESTIONS)
        withClue("sin estado del adaptativo, el WPM inicial de Ajustes, dicho como tal") {
            steps[2].pace shouldBe StepPace(UserPreferences().defaultWpm, false, probe = false, fixedInPair = false)
        }

        withClue("volver a primer plano no deshace la elección") {
            train.refresh()
            advanceUntilIdle()
            train.uiState.value.choice?.selected shouldBe SessionPlanKind.SHORT
        }
    }

    @Test
    fun conLaRachaDeFatigaSaleLaCortaYDiceElConsejo() = runTest(dispatcher) {
        val train = Rig(fatigueStreak = 3).viewModel()
        train.refresh()
        advanceUntilIdle()
        train.uiState.value.choice.let {
            it?.selected shouldBe SessionPlanKind.SHORT
            it?.preferred shouldBe SessionPlanKind.SHORT
            it?.fatigueAdvice shouldBe FatigueAdvice.SHORTEN_SESSION
            it?.fatigueStreak shouldBe 3
        }
        train.uiState.value.content.shouldBeInstanceOf<TrainContent.Ready>()
    }

    @Test
    fun empezarEscribeLaSesionConTodosSusPasosYAvisaConSuIdUnaSolaVez() = runTest(dispatcher) {
        val rig = Rig(prefs = UserPreferences(defaultSessionKind = SessionPlanKind.SHORT))
        val train = rig.viewModel()
        train.refresh()
        advanceUntilIdle()

        // dos toques seguidos: una sesión
        train.start(DEVICE)
        train.start(DEVICE)
        advanceUntilIdle()

        rig.sessions.created shouldHaveSize 1
        val (session, steps) = rig.sessions.created.single()
        session.planKind shouldBe SessionPlanKind.SHORT
        steps shouldHaveSize 4
        train.startedSession.value shouldBe session.id
        train.uiState.value.starting.shouldBeFalse()

        train.onStartHandled()
        train.startedSession.value.shouldBeNull()
    }

    @Test
    fun sinPlanEmpezarNoEscribeNada() = runTest(dispatcher) {
        val rig = Rig()
        val train = rig.viewModel()
        train.refresh()
        advanceUntilIdle()
        train.uiState.value.content.shouldBeInstanceOf<TrainContent.Missing>()

        train.start(DEVICE)
        advanceUntilIdle()
        rig.sessions.created shouldHaveSize 0
        train.startedSession.value.shouldBeNull()
    }

    @Test
    fun siEmpezarFallaSeDiceYSePuedeVolverAIntentar() = runTest(dispatcher) {
        val rig = Rig(prefs = UserPreferences(defaultSessionKind = SessionPlanKind.SHORT))
        rig.sessions.failCreate = true
        val train = rig.viewModel()
        train.refresh()
        advanceUntilIdle()

        train.start(DEVICE)
        advanceUntilIdle()
        train.uiState.value.startFailed.shouldBeTrue()
        train.uiState.value.starting.shouldBeFalse()
        train.startedSession.value.shouldBeNull()

        rig.sessions.failCreate = false
        train.start(DEVICE)
        advanceUntilIdle()
        train.uiState.value.startFailed.shouldBeFalse()
        rig.sessions.created shouldHaveSize 1
    }

    /** Los puertos y los casos de uso de verdad, con [prefs] y la racha [fatigueStreak] en el perfil. */
    private class Rig(
        private val prefs: UserPreferences = UserPreferences(),
        private val fatigueStreak: Int = 0,
    ) {
        val sessions = TrainSessions()
        private val texts = OneText()
        private val settings = object : SettingsRepository {
            override val preferences: Flow<UserPreferences> = flowOf(prefs)

            override suspend fun update(transform: (UserPreferences) -> UserPreferences) = error("no se escribe")
        }
        private val profiles = object : ProfileRepository by untouched<ProfileRepository>() {
            override suspend fun get(id: String): UserProfileRecord =
                Samples.profile(currentLevel = 1).copy(fatigueStreak = fatigueStreak)
        }
        private val adaptive = object : AdaptiveRepository by untouched<AdaptiveRepository>() {
            override suspend fun get(bucket: AdaptiveBucket): AdaptiveStateRecord? = null
        }

        fun viewModel(): TrainViewModel {
            val clock = Clock.fixed(Instant.parse("2026-09-24T09:00:00Z"), ZoneOffset.UTC)
            val apply = ApplySessionOutcome(
                sessions, untouched<QuestionRepository>(), adaptive, untouched<FatigueRepository>(),
                untouched<LevelRepository>(), profiles, settings, clock, IdSource { "ajuste" },
            )
            val suggested = SuggestedStart(adaptive, settings, ApplyPendingOutcomes(sessions, apply))
            val program = PlanProgramSession(texts, sessions, profiles)
            val seeds = SeedSource { 7L }
            return TrainViewModel(
                plan = PlanTrainingSession(texts, sessions, settings, program, suggested, SpanishProfile(), seeds),
                startSession = StartTrainingSession(sessions, clock, IdSource { "sesion" }),
                settings = settings,
                profiles = profiles,
            )
        }
    }

    private companion object {
        val DEVICE = DeviceContext("test", appVersionCode = 1, displayRefreshHz = 60f, powerSaveActive = false)
    }
}

/** Un texto propio de tres trozos sin leer, y nada más en la biblioteca. */
private class OneText : TextRepository by untouched<TextRepository>() {
    private val text: TextRecord = TrainSamples.text()
    private val segments = List(3) { i ->
        TrainSamples.chunk(i, total = 3, chapter = "", words = 480).segment.copy(kind = SegmentKind.CHUNK)
    }

    override fun observeAll(): Flow<List<TextRecord>> = flowOf(listOf(text))

    override fun observeChunkCounts(): Flow<Map<String, Int>> = flowOf(mapOf(text.id to segments.size))

    override fun observe(id: String): Flow<TextRecord?> = flowOf(text.takeIf { it.id == id })

    override fun observeSegments(textId: String): Flow<List<TextSegmentRecord>> = flowOf(segments)

    override suspend fun notes(id: String): List<String> = emptyList()

    override suspend fun bibliography(id: String): List<String> = emptyList()

    override suspend fun get(id: String): TextRecord? = text.takeIf { it.id == id }

    override suspend fun segment(id: String): TextSegmentRecord? = segments.firstOrNull { it.id == id }
}

/** Ninguna sesión todavía; guarda las que se empiezan, o falla si [failCreate]. */
private class TrainSessions : SessionRepository by untouched<SessionRepository>() {
    val created = mutableListOf<Pair<SessionRecord, List<SessionStepRecord>>>()
    var failCreate = false
    private val all = MutableStateFlow<List<SessionRecord>>(emptyList())

    override fun observeAll(): Flow<List<SessionRecord>> = all

    override fun observeReadingSummaries(): Flow<Map<String, TextReadingSummary>> = flowOf(emptyMap())

    override fun observeOfText(textId: String): Flow<List<SessionRecord>> = flowOf(emptyList())

    override fun observeReadingsOf(textId: String): Flow<List<SessionStepRecord>> = flowOf(emptyList())

    override fun observeCompletedSegmentIds(textId: String): Flow<Set<String>> = flowOf(emptySet())

    override suspend fun closedWithoutOutcome(): List<SessionRecord> = emptyList()

    override suspend fun createWithSteps(
        session: SessionRecord,
        steps: List<SessionStepRecord>,
    ) {
        check(!failCreate) { "la base no escribe" }
        created += session to steps
        all.value = all.value + session
    }

    override suspend fun stepsOf(sessionId: String): List<SessionStepRecord> =
        created.firstOrNull { it.first.id == sessionId }?.second.orEmpty()
}

/** Un puerto que «Entrenar» no debería tocar aquí: cualquier llamada falla y dice cuál fue. */
private inline fun <reified T : Any> untouched(): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, _ -> error("${T::class.simpleName}.${method.name}: el test no lo espera") } as T
