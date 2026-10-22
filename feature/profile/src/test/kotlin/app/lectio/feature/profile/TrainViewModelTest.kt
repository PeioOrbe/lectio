package app.lectio.feature.profile

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.UserPreferences
import app.lectio.domain.DeviceContext
import app.lectio.domain.ReadingRequirement
import app.lectio.engine.adaptive.FatigueAdvice
import io.kotest.assertions.withClue
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

/**
 * «Entrenar» con los casos de uso de verdad sobre la biblioteca de [TrainRig]: un solo texto propio de tres
 * trozos, en el nivel 1. Con Robolectric porque un fallo va al registro (`android.util.Log`).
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
        val train = TrainRig().viewModel()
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
        val train = TrainRig(fatigueStreak = 3).viewModel()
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
        val rig = TrainRig(prefs = UserPreferences(defaultSessionKind = SessionPlanKind.SHORT))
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
        val rig = TrainRig()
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
        val rig = TrainRig(prefs = UserPreferences(defaultSessionKind = SessionPlanKind.SHORT))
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

    @Test
    fun laRachaSeLeeDespuesDeBarrerLasPendientesYLaCortaSaleAunqueElBarridoLaSubaATres() = runTest(dispatcher) {
        // la tercera sesión seguida con la fatiga alta está cerrada pero sin aplicar: el barrido sube la racha
        val rig = TrainRig(fatigueStreak = 2, streakAfterSweep = 3)
        val train = rig.viewModel()
        train.refresh()
        advanceUntilIdle()

        rig.streak shouldBe 3
        train.uiState.value.choice.let {
            it?.fatigueStreak shouldBe 3
            it?.selected shouldBe SessionPlanKind.SHORT
            it?.fatigueAdvice shouldBe FatigueAdvice.SHORTEN_SESSION
        }
    }

    @Test
    fun unEmpezarMientrasSeVuelveAPlanificarNoEscribeElPlanViejo() = runTest(dispatcher) {
        val rig = TrainRig(prefs = UserPreferences(defaultSessionKind = SessionPlanKind.SHORT))
        val train = rig.viewModel()
        train.refresh()
        advanceUntilIdle()
        train.uiState.value.content.shouldBeInstanceOf<TrainContent.Ready>()

        // vuelve de una sesión: el plan de antes puede leer un trozo que esa sesión ya leyó
        train.refresh()
        train.start(DEVICE)
        advanceUntilIdle()

        rig.sessions.created.shouldBeEmpty()
        train.startedSession.value.shouldBeNull()
    }

    @Test
    fun elegirOtraClaseAMitadDeUnaCargaDescartaLaCargaVieja() = runTest(dispatcher) {
        val rig = TrainRig()
        val train = rig.viewModel()
        train.refresh()
        advanceUntilIdle()

        // la corta se queda a medias de planificar, y entretanto se elige la completa
        val gate = CompletableDeferred<Unit>()
        rig.sessions.hold = gate
        train.onIntent(TrainIntent.Choose(SessionPlanKind.SHORT))
        runCurrent()
        train.onIntent(TrainIntent.Choose(SessionPlanKind.FULL))
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()

        withClue("se enseña la completa, sin plan en esta biblioteca, y no la corta que llegó tarde") {
            train.uiState.value.choice?.selected shouldBe SessionPlanKind.FULL
            train.uiState.value.content.shouldBeInstanceOf<TrainContent.Missing>()
        }
        train.start(DEVICE)
        advanceUntilIdle()
        rig.sessions.created.shouldBeEmpty()
    }

    @Test
    fun elMenuDelLibroOfreceElTextoYElegirloSeGuardaYVuelveAPlanificarConEl() = runTest(dispatcher) {
        val rig = TrainRig(prefs = UserPreferences(defaultSessionKind = SessionPlanKind.SHORT))
        val train = rig.viewModel()
        train.refresh()
        advanceUntilIdle()
        val book = train.uiState.value.book!!
        book.options.map { it.textId } shouldBe listOf("t")
        book.options.single().unreadChunks shouldBe 3
        book.selectedId.shouldBeNull()

        train.onIntent(TrainIntent.ChooseBook("t"))
        advanceUntilIdle()
        rig.stored.value.trainingTextId shouldBe "t"
        train.uiState.value.book?.selected?.title shouldBe "Sobre la memoria"
        withClue("el único texto lo da todo: ningún paso lee otro") {
            train.uiState.value.content.shouldBeInstanceOf<TrainContent.Ready>().stepsOutsideBook shouldBe 0
        }

        train.onIntent(TrainIntent.ChooseBook(null))
        advanceUntilIdle()
        rig.stored.value.trainingTextId.shouldBeNull()
        train.uiState.value.book?.selectedId.shouldBeNull()
    }

    @Test
    fun unLibroGuardadoQueYaNoEsCandidatoSePlanificaComoSinElegir() = runTest(dispatcher) {
        val train = TrainRig(prefs = UserPreferences(trainingTextId = "quitado")).viewModel()
        train.refresh()
        advanceUntilIdle()
        train.uiState.value.book?.selectedId.shouldBeNull()
    }

    private companion object {
        val DEVICE = DeviceContext("test", appVersionCode = 1, displayRefreshHz = 60f, powerSaveActive = false)
    }
}
