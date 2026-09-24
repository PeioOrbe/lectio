package app.lectio.feature.home

import android.util.Log
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextRecord
import app.lectio.core.model.UserProfileRecord
import app.lectio.domain.AdaptiveRepository
import app.lectio.domain.ApplyPendingOutcomes
import app.lectio.domain.ApplySessionOutcome
import app.lectio.domain.FatigueRepository
import app.lectio.domain.IdSource
import app.lectio.domain.LevelRepository
import app.lectio.domain.NextStep
import app.lectio.domain.ObserveLibrary
import app.lectio.domain.ObserveTextOverview
import app.lectio.domain.PendingOutcomeException
import app.lectio.domain.ProfileRepository
import app.lectio.domain.QuestionRepository
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.TextReadingSummary
import app.lectio.domain.TextRepository
import app.lectio.engine.adaptive.LevelTable
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * El barrido de pendientes que el inicio lanza al crearse (KDoc de [HomeViewModel] y de
 * `ApplyPendingOutcomes`): corre una vez, un fallo no se lleva el proceso y el registro dice qué
 * sesión lo detuvo, y salir del inicio a mitad no lo corta.
 *
 * Con Robolectric porque lo que se comprueba incluye el registro (`android.util.Log`). Los puertos
 * que el inicio no toca fallan si alguien los llama ([untouched]); `ApplySessionOutcome` es el de
 * verdad, y lo que el test ve de él es la primera consulta que hace, `sessions.get`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class HomeViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        ShadowLog.clear()
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun crearloNoBarreYCadaVezQuePasaAPrimerPlanoBarreDeNuevo() = runTest(dispatcher) {
        // Crear el ViewModel no basta: la vista previa del atrás predictivo lo crea sin pasar a
        // RESUMED, y con un cuestionario restaurado encima el barrido no debe correr.
        val sessions = HomeSessions()
        val home = viewModel(sessions)
        advanceUntilIdle()
        sessions.sweeps shouldBe 0

        home.onResumed()
        advanceUntilIdle()
        sessions.sweeps shouldBe 1

        // al volver de una fatiga abandonada el ViewModel es el mismo: el barrido corre otra vez
        home.onResumed()
        advanceUntilIdle()
        sessions.sweeps shouldBe 2
    }

    @Test
    fun primeroMiraSiHaySesionQueRetomarYDespuesBarre() = runTest(dispatcher) {
        // las dos escriben el perfil: mirar cierra las caducadas y suma sus totales, y el barrido
        // aplica sus ajustes; a la vez, una podía pisar a la otra
        val sessions = HomeSessions()
        viewModel(sessions).onResumed()
        advanceUntilIdle()

        sessions.calls shouldContainExactly listOf("openBefore", "latestOpenSince", "closedWithoutOutcome")
    }

    @Test
    fun unBarridoQueFallaNoTumbaLaAppYElRegistroDiceQueSesionLoDetuvo() = runTest(dispatcher) {
        // la sesión no existe cuando ApplySessionOutcome la busca: un fallo como cualquier otro
        val sessions = HomeSessions(pending = listOf(closed("rota")))
        viewModel(sessions).onResumed()
        advanceUntilIdle()

        sessions.lookedUp shouldContainExactly listOf("rota")
        val warning = ShadowLog.getLogsForTag(TAG).single { it.type == Log.WARN }
        warning.msg shouldContain "rota"
        withClue("la excepción va con el registro, con su causa") {
            (warning.throwable as PendingOutcomeException).sessionId shouldBe "rota"
        }
    }

    @Test
    fun limpiarElViewModelAMitadDelBarridoNoLoCorta() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val sessions = HomeSessions(pending = listOf(closed("pendiente")), gate = gate)
        val store = ViewModelStore()
        ViewModelProvider(store, viewModelFactory { initializer { viewModel(sessions) } })[HomeViewModel::class.java]
            .onResumed()
        runCurrent()

        store.clear()
        gate.complete(Unit)
        advanceUntilIdle()

        withClue("tras limpiar el ViewModel, el barrido siguió hasta intentar aplicar la sesión") {
            sessions.lookedUp shouldContainExactly listOf("pendiente")
        }
    }

    @Test
    fun unaSesionConPlanAbiertaSeOfreceConElPasoQueTocaContadoDesdeUno() = runTest(dispatcher) {
        // cuatro pasos hechos de once: toca el quinto (stepIndex 4), «paso 5 de 11»
        val sessions = HomeSessions(open = Samples.planSession(), steps = Samples.planSteps(done = 4, total = 11))
        val home = viewModel(sessions)
        backgroundScope.launch { home.uiState.collect {} }
        home.onResumed()
        advanceUntilIdle()

        home.uiState.value.resumePlan shouldBe
            PlanResumeCard(sessionId = "plan", kind = SessionPlanKind.FULL, nextStep = 5, stepCount = 11)
        withClue("una sesión con plan no es una lectura de un texto: no sale en la tarjeta de retomar la lectura") {
            home.uiState.value.resume.shouldBeNull()
        }
    }

    @Test
    fun unaSesionConPlanSinPasosPendientesSeOfreceSinNumeroDePaso() = runTest(dispatcher) {
        val sessions = HomeSessions(open = Samples.planSession(), steps = Samples.planSteps(done = 4, total = 4))
        val home = viewModel(sessions)
        backgroundScope.launch { home.uiState.collect {} }
        home.onResumed()
        advanceUntilIdle()

        home.uiState.value.resumePlan shouldBe
            PlanResumeCard(sessionId = "plan", kind = SessionPlanKind.FULL, nextStep = null, stepCount = null)
    }

    @Test
    fun elRegistroNombraLaSesionQueDetuvoElBarridoOLaConsultaQueFallo() {
        sweepFailureMessage(PendingOutcomeException("s7", IllegalStateException())) shouldContain "s7"
        sweepFailureMessage(IllegalStateException("la base no abre")) shouldContain "antes de aplicar"
    }

    private fun viewModel(sessions: HomeSessions): HomeViewModel = homeViewModel(sessions, dispatcher)

    /** Una sesión cerrada del RSVP, con bucket: el barrido la recoge. */
    private fun closed(id: String): SessionRecord =
        Samples.session().copy(id = id, endedAt = Instant.EPOCH.plusSeconds(SESSION_SECONDS))

    private companion object {
        const val TAG = "Lectio"
        const val SESSION_SECONDS = 90L
    }
}

/** El inicio con los casos de uso de verdad sobre los puertos de mentira; el barrido corre en [sweepDispatcher]. */
internal fun homeViewModel(
    sessions: HomeSessions,
    sweepDispatcher: CoroutineDispatcher,
): HomeViewModel {
    val texts = HomeTexts()
    val profiles = HomeProfiles()
    val clock = Clock.fixed(Instant.parse("2026-09-21T09:00:00Z"), ZoneOffset.UTC)
    val ids = IdSource { "id" }
    val apply = ApplySessionOutcome(
        sessions, untouched<QuestionRepository>(), untouched<AdaptiveRepository>(), untouched<FatigueRepository>(),
        untouched<LevelRepository>(), profiles, untouched<SettingsRepository>(), clock, ids,
    )
    return HomeViewModel(
        observeLibrary = ObserveLibrary(texts, sessions),
        observeTextOverview = ObserveTextOverview(texts, sessions),
        profiles = profiles,
        levelTable = LevelTable(),
        lifecycle = SessionLifecycle(sessions, clock, ids),
        nextStep = NextStep(sessions),
        applyPending = ApplyPendingOutcomes(sessions, apply),
        sweepDispatcher = sweepDispatcher,
    )
}

/**
 * Las sesiones que el inicio ve: [open] como la que se puede retomar, con sus pasos [steps] si tiene plan, y
 * [pending] como cerradas sin ajuste. Cuenta los barridos y apunta cada sesión que se busca y no es la
 * abierta: buscarla es lo primero que hace aplicarla, y como aquí no existe, aplicarla falla justo después.
 */
internal class HomeSessions(
    private val pending: List<SessionRecord> = emptyList(),
    private val gate: CompletableDeferred<Unit>? = null,
    private val open: SessionRecord? = null,
    private val steps: List<SessionStepRecord> = emptyList(),
) : SessionRepository by untouched<SessionRepository>() {
    var sweeps = 0
        private set
    val lookedUp = mutableListOf<String>()

    /** Las consultas de sesiones en el orden en que llegan: el inicio mira y después barre. */
    val calls = mutableListOf<String>()

    override suspend fun closedWithoutOutcome(): List<SessionRecord> {
        sweeps++
        calls += "closedWithoutOutcome"
        gate?.await()
        return pending
    }

    override suspend fun get(id: String): SessionRecord? {
        if (open?.id == id) return open
        lookedUp += id
        return null
    }

    override suspend fun stepsOf(sessionId: String): List<SessionStepRecord> =
        steps.filter { it.sessionId == sessionId }

    override suspend fun openBefore(before: Instant): List<SessionRecord> {
        calls += "openBefore"
        return emptyList()
    }

    override suspend fun latestOpenSince(since: Instant): SessionRecord? {
        calls += "latestOpenSince"
        return open
    }

    override fun observeReadingSummaries(): Flow<Map<String, TextReadingSummary>> = flowOf(emptyMap())
}

internal class HomeTexts : TextRepository by untouched<TextRepository>() {
    override fun observeAll(): Flow<List<TextRecord>> = flowOf(emptyList())

    override fun observeChunkCounts(): Flow<Map<String, Int>> = flowOf(emptyMap())
}

internal class HomeProfiles : ProfileRepository by untouched<ProfileRepository>() {
    override fun observe(id: String): Flow<UserProfileRecord?> = flowOf(null)
}

/** Un puerto que el inicio no debería tocar: cualquier llamada falla y dice cuál fue. */
private inline fun <reified T : Any> untouched(): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, _ -> error("${T::class.simpleName}.${method.name}: el inicio no lo usa") } as T
