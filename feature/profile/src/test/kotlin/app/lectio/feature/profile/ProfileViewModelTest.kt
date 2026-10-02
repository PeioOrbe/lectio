package app.lectio.feature.profile

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.TextGenre
import app.lectio.domain.DeviceContext
import io.kotest.assertions.withClue
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * El perfil (docs/07 §6) con los casos de uso de verdad sobre los puertos en memoria de [ProfileRig]: un
 * corpus con dos textos reservados para la línea base, de géneros distintos, y el nivel 1 vigente. Lo que
 * no tenía ningún test: el cerrojo de «Hacer la línea base», el plan que falta, la sesión empezada que un
 * [ProfileViewModel.refresh] no puede perder, el aviso de nivel y el perfil que no se puede leer.
 *
 * Con Robolectric porque los fallos van al registro (`android.util.Log`). El estado es un `stateIn` que solo
 * corre con alguien mirando, como la pantalla: cada test lo recoge desde el principio.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ProfileViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        ShadowLog.clear()
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun dosToquesSeguidosEnHacerLaLíneaBaseEscribenUnaSolaSesión() = runTest(dispatcher) {
        // docs/10 §85b y docs/06 §2.2: dos sesiones gastarían los textos reservados, que no tienen repuesto
        val rig = ProfileRig()
        val profile = watched(rig)
        profile.refresh()
        advanceUntilIdle()
        profile.uiState.value.baseline.canStart.shouldBeTrue()
        val perPlan = rig.texts.reads

        profile.start(DEVICE)
        profile.start(DEVICE)
        advanceUntilIdle()

        withClue(
            "el segundo toque no planifica otra vez: lo para el cerrojo del perfil y no la deduplicación del " +
                "dominio, que con la misma semilla devolvería la misma sesión sin que nada lo notara",
        ) {
            rig.texts.reads shouldBe perPlan * 2
        }
        rig.sessions.created shouldHaveSize 1
        val (session, steps) = rig.sessions.created.single()
        session.planKind shouldBe SessionPlanKind.BASELINE
        session.plannedBy shouldBe SessionOrigin.BASELINE
        withClue("los dos textos reservados, uno de cada género (docs/10 §84b)") {
            steps.mapNotNull { it.textId }.toSet() shouldBe setOf("base-0", "base-1")
        }
        profile.startedSession.value shouldBe session.id
        profile.uiState.value.baseline.starting.shouldBeFalse()
        profile.uiState.value.baseline.startFailed.shouldBeFalse()

        withClue("un tercer toque, con la sesión ya escrita y sin empezar, la devuelve y no escribe otra") {
            profile.onStartHandled()
            profile.start(DEVICE)
            advanceUntilIdle()
            rig.sessions.created shouldHaveSize 1
            profile.startedSession.value shouldBe session.id
        }
    }

    @Test
    fun sinPlanEmpezarDiceQueNoSePudoNoEscribeNadaYDejaDeEstarEmpezando() = runTest(dispatcher) {
        // dos reservados del mismo género valen por uno: no hay ronda (docs/10 §84b)
        val rig = ProfileRig(reservedGenres = listOf(TextGenre.DIVULGACION, TextGenre.DIVULGACION))
        val profile = watched(rig)
        profile.refresh()
        advanceUntilIdle()
        profile.uiState.value.baseline.let {
            it.canStart.shouldBeFalse()
            it.missing shouldBe BaselineTexts(available = 1, needed = 2)
        }

        profile.start(DEVICE)
        advanceUntilIdle()

        rig.sessions.created.shouldBeEmpty()
        profile.startedSession.value.shouldBeNull()
        profile.uiState.value.baseline.let {
            it.startFailed.shouldBeTrue()
            it.starting.shouldBeFalse()
        }
        ShadowLog.getLogsForTag("Lectio").single { it.type == Log.WARN }.msg shouldBe
            "no se pudo empezar la línea base"
    }

    @Test
    fun unRefreshAMitadNoPierdeLaSesiónEmpezadaHastaQueLaNavegaciónLaRecoge() = runTest(dispatcher) {
        val rig = ProfileRig()
        val profile = watched(rig)
        profile.refresh()
        advanceUntilIdle()

        // vuelve a primer plano mientras se escribe la sesión
        profile.start(DEVICE)
        profile.refresh()
        advanceUntilIdle()
        val started = rig.sessions.created.single().first.id
        profile.startedSession.value shouldBe started

        profile.refresh()
        advanceUntilIdle()
        withClue("otra vuelta a primer plano tampoco la pierde: si no, quedaría abierta sin que nadie fuera a ella") {
            profile.startedSession.value shouldBe started
        }

        profile.onStartHandled()
        profile.startedSession.value.shouldBeNull()
    }

    @Test
    fun unRefreshQueFallaDejaLaTarjetaComoEstabaYVaAlRegistro() = runTest(dispatcher) {
        val rig = ProfileRig()
        val profile = watched(rig)
        profile.refresh()
        advanceUntilIdle()
        val before = profile.uiState.value.baseline
        before.round shouldBe 1

        rig.texts.failReads = true
        profile.refresh()
        advanceUntilIdle()

        profile.uiState.value.baseline shouldBe before
        withClue("un fallo de la línea base no rompe el perfil") { profile.uiState.value.failed.shouldBeFalse() }
        val warning = ShadowLog.getLogsForTag("Lectio").single { it.type == Log.WARN }
        warning.msg shouldBe "no se pudo leer la línea base"
        warning.throwable.message shouldBe "la biblioteca no abre"
    }

    @Test
    fun unRefreshCanceladoNoSeTomaPorUnFalloNiTocaLaTarjeta() = runTest(dispatcher) {
        val rig = ProfileRig()
        val profile = watched(rig)
        profile.refresh()
        advanceUntilIdle()
        val before = profile.uiState.value.baseline

        rig.texts.cancelReads = true
        profile.refresh()
        advanceUntilIdle()

        profile.uiState.value.baseline shouldBe before
        withClue("la cancelación sigue su camino: no va al registro como un fallo") {
            ShadowLog.getLogsForTag("Lectio").filter { it.type == Log.WARN }.shouldBeEmpty()
        }
    }

    @Test
    fun pasarAUnNivelCerradoSeNiegaConUnAvisoQueSePuedeCerrar() = runTest(dispatcher) {
        // docs/10 §90b: no se salta; el nivel 3 está cerrado
        val rig = ProfileRig()
        val profile = watched(rig)
        advanceUntilIdle()
        profile.uiState.value.levelChangeFailed.shouldBeNull()

        profile.onIntent(ProfileIntent.ChangeLevel(3))
        advanceUntilIdle()

        profile.uiState.value.levelChangeFailed shouldBe 3
        rig.levelChanges.shouldBeEmpty()
        profile.uiState.value.current.shouldNotBeNull().definition.id shouldBe 1
        ShadowLog.getLogsForTag("Lectio").single { it.type == Log.WARN }.msg shouldBe "no se pudo pasar al nivel 3"

        profile.onIntent(ProfileIntent.DismissNotice)
        advanceUntilIdle()
        profile.uiState.value.levelChangeFailed.shouldBeNull()
    }

    @Test
    fun siElPerfilNoSePuedeLeerLoDiceEnVezDeQuedarseCargando() = runTest(dispatcher) {
        // docs/07 §8: un fallo se dice
        val rig = ProfileRig()
        rig.brokenLevels = true
        val profile = watched(rig)
        advanceUntilIdle()

        profile.uiState.value.let {
            it.failed.shouldBeTrue()
            it.loading.shouldBeFalse()
        }
        ShadowLog.getLogsForTag("Lectio").single { it.type == Log.WARN }.throwable.message shouldBe "la base no abre"
    }

    /**
     * El perfil de [rig] con su estado recogido desde ya, como lo recoge la pantalla. Con un despachador sin
     * confinar, para que cada emisión llegue en cuanto se produce.
     */
    private fun TestScope.watched(rig: ProfileRig): ProfileViewModel {
        val profile = rig.viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { profile.uiState.collect {} }
        return profile
    }

    private companion object {
        val DEVICE = DeviceContext("test", appVersionCode = 1, displayRefreshHz = 60f, powerSaveActive = false)
    }
}
