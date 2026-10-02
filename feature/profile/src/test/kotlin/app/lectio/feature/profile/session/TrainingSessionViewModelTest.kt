package app.lectio.feature.profile.session

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DrillType
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.StepSkipReason
import app.lectio.core.model.StepStatus
import app.lectio.domain.StepDestination
import app.lectio.feature.profile.session.SessionFixtures.NOW
import app.lectio.feature.profile.session.SessionFixtures.SESSION
import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Duration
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
 * El anfitrión de una sesión con plan (docs/02 §4) con sus casos de uso de verdad —`NextStep`,
 * `CompleteWarmup`, `FinishTrainingSession` y `AbandonTrainingSession`— sobre los pasos en memoria: enseña el
 * paso que toca, lo abre una sola vez, salta el calentamiento, sale preguntando, cierra la sesión cuando no
 * queda nada y lleva a la fatiga, y todo lo vuelve a preguntar a la base.
 *
 * Con Robolectric porque los fallos van al registro (`android.util.Log`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TrainingSessionViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        ShadowLog.clear()
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun enseñaElPrimerPasoPendienteConSuTextoYSusMinutos() = runTest(dispatcher) {
        val host = SessionFixtures.host(PlanSessions(steps = SessionFixtures.fullDoneUpTo(3)))
        host.refresh()
        advanceUntilIdle()

        val ready = host.uiState.value.shouldBeInstanceOf<TrainingSessionUiState.Ready>()
        ready.planKind shouldBe SessionPlanKind.FULL
        ready.step shouldBe StepCard(
            index = 3,
            total = 11,
            kind = BlockKind.RSVP,
            plannedMinutes = 3,
            textTitle = "Sobre la memoria",
            targetWpm = 300,
            paired = true,
        )
    }

    @Test
    fun empezarAbreElPasoUnaSolaVezAunqueSeToqueDosVeces() = runTest(dispatcher) {
        val host = SessionFixtures.host(PlanSessions(steps = SessionFixtures.fullDoneUpTo(2)))
        val events = collect(host)
        host.refresh()
        advanceUntilIdle()

        host.onIntent(TrainingSessionIntent.Start)
        host.onIntent(TrainingSessionIntent.Start)
        advanceUntilIdle()

        val opened = events.single().shouldBeInstanceOf<TrainingSessionEvent.OpenStep>().destination
        opened.shouldBeInstanceOf<StepDestination.Drill>().drillType shouldBe DrillType.VISUAL_FIELD
        opened.step.stepIndex shouldBe 2
        host.uiState.value.shouldBeInstanceOf<TrainingSessionUiState.Ready>().busy shouldBe true
    }

    @Test
    fun saltarElCalentamientoLoDejaSaltadoConSuMotivoYEnseñaElSiguiente() = runTest(dispatcher) {
        val sessions = PlanSessions()
        val host = SessionFixtures.host(sessions)
        host.refresh()
        advanceUntilIdle()
        host.uiState.value.shouldBeInstanceOf<TrainingSessionUiState.Ready>().step.skippable shouldBe true

        host.onIntent(TrainingSessionIntent.Skip)
        advanceUntilIdle()

        sessions.steps.getValue(0).status shouldBe StepStatus.SKIPPED
        sessions.steps.getValue(0).skipReason shouldBe StepSkipReason.SKIPPED_BY_READER
        val next = host.uiState.value.shouldBeInstanceOf<TrainingSessionUiState.Ready>().step
        next.index shouldBe 1
        next.skippable shouldBe false
    }

    @Test
    fun salirPreguntaYAlConfirmarCierraLaSesiónComoIncompletaYVuelveAlInicio() = runTest(dispatcher) {
        val sessions = PlanSessions(steps = SessionFixtures.fullDoneUpTo(4))
        val host = SessionFixtures.host(sessions)
        val events = collect(host)
        host.refresh()
        advanceUntilIdle()

        host.onIntent(TrainingSessionIntent.RequestExit)
        host.uiState.value.shouldBeInstanceOf<TrainingSessionUiState.Ready>().confirmingExit shouldBe true
        host.onIntent(TrainingSessionIntent.CancelExit)
        host.uiState.value.shouldBeInstanceOf<TrainingSessionUiState.Ready>().confirmingExit shouldBe false
        withClue("cancelar no toca la sesión") { sessions.session.shouldNotBeNull().isOpen shouldBe true }

        host.onIntent(TrainingSessionIntent.RequestExit)
        host.onIntent(TrainingSessionIntent.ConfirmExit)
        advanceUntilIdle()

        val closed = sessions.session.shouldNotBeNull()
        closed.endedAt shouldBe NOW
        closed.completed shouldBe false
        withClue("lo hecho se conserva") { sessions.steps.getValue(3).status shouldBe StepStatus.DONE }
        events shouldBe listOf(TrainingSessionEvent.Left)
    }

    @Test
    fun conTodoHechoCierraLaSesiónYPideLaFatigaUnaSolaVez() = runTest(dispatcher) {
        val sessions = PlanSessions(steps = SessionFixtures.fullDoneUpTo(11))
        val host = SessionFixtures.host(sessions)
        val events = collect(host)
        host.refresh()
        host.refresh()
        advanceUntilIdle()

        host.uiState.value shouldBe TrainingSessionUiState.Finishing
        sessions.session.shouldNotBeNull().completed shouldBe true
        sessions.closes shouldBe 1
        events shouldBe listOf(TrainingSessionEvent.Finished(SESSION))
    }

    @Test
    fun siElProcesoMurióEntreElCierreYLaFatigaSigueHaciaLaFatigaSinVolverACerrar() = runTest(dispatcher) {
        val sessions = PlanSessions(
            session = SessionFixtures.session(endedAt = NOW.minusSeconds(5)).copy(completed = true),
            steps = SessionFixtures.fullDoneUpTo(11),
        )
        val host = SessionFixtures.host(sessions)
        val events = collect(host)
        host.refresh()
        advanceUntilIdle()

        events shouldBe listOf(TrainingSessionEvent.Finished(SESSION))
        withClue("ya estaba cerrada: no se suma otra vez al perfil") { sessions.closes shouldBe 0 }
    }

    @Test
    fun unaSesiónCerradaConPasosPendientesSeDiceYNoSeToca() = runTest(dispatcher) {
        val sessions = PlanSessions(
            session = SessionFixtures.session(endedAt = NOW.minusSeconds(5)),
            steps = SessionFixtures.fullDoneUpTo(5),
        )
        val host = SessionFixtures.host(sessions)
        val events = collect(host)
        host.refresh()
        advanceUntilIdle()

        host.uiState.value shouldBe TrainingSessionUiState.Closed
        events shouldBe emptyList()
        host.onIntent(TrainingSessionIntent.GoHome)
        advanceUntilIdle()
        events shouldBe listOf(TrainingSessionEvent.Left)
        sessions.closes shouldBe 0
    }

    @Test
    fun atrásMientrasCargaPreguntaEnCuantoSeEnseñaElPaso() = runTest(dispatcher) {
        // el anfitrión nuevo está cargando durante toda su transición de entrada: atrás no se pierde ni sale
        val sessions = PlanSessions(steps = SessionFixtures.fullDoneUpTo(3))
        val host = SessionFixtures.host(sessions)
        val events = collect(host)
        host.uiState.value shouldBe TrainingSessionUiState.Loading

        host.onIntent(TrainingSessionIntent.RequestExit)
        host.refresh()
        advanceUntilIdle()

        host.uiState.value.shouldBeInstanceOf<TrainingSessionUiState.Ready>().confirmingExit shouldBe true
        sessions.session.shouldNotBeNull().isOpen shouldBe true
        events shouldBe emptyList()

        withClue("la pregunta pendiente se hace una vez: volver a primer plano no la repite") {
            host.onIntent(TrainingSessionIntent.CancelExit)
            host.refresh()
            advanceUntilIdle()
            host.uiState.value.shouldBeInstanceOf<TrainingSessionUiState.Ready>().confirmingExit shouldBe false
        }
    }

    @Test
    fun siElPasoQueAbrióCerróLaSesiónAlSalirVaAlInicio() = runTest(dispatcher) {
        // salir de una lectura, confirmado, cierra la sesión entera y vuelve aquí con atrás
        val sessions = PlanSessions(steps = SessionFixtures.fullDoneUpTo(3))
        val saved = SavedStateHandle(mapOf("sessionId" to SESSION))
        val host = SessionFixtures.host(sessions, savedState = saved)
        val events = collect(host)
        host.refresh()
        advanceUntilIdle()
        host.onIntent(TrainingSessionIntent.Start)
        advanceUntilIdle()

        sessions.session = sessions.session.shouldNotBeNull().copy(endedAt = NOW)
        host.refresh()
        advanceUntilIdle()

        events.last() shouldBe TrainingSessionEvent.Left
        host.uiState.value shouldBe TrainingSessionUiState.Closed

        withClue("tras matar el proceso con el paso encima, el anfitrión restaurado sabe que lo abrió") {
            val restored = SessionFixtures.host(sessions, savedState = saved)
            val restoredEvents = collect(restored)
            restored.refresh()
            advanceUntilIdle()
            restoredEvents shouldBe listOf(TrainingSessionEvent.Left)
        }
    }

    @Test
    fun unAnfitriónRestauradoSobreUnaSesiónCaducadaLaCierraIncompletaYVaAlInicio() = runTest(dispatcher) {
        // docs/10 §103 b+d: pasados 30 minutos sin actividad, la sesión no se retoma por ningún camino. Un
        // anfitrión restaurado tras matar el proceso no pasa por el inicio, que es donde se miraba
        val lastActivity = NOW.minus(Duration.ofMinutes(31))
        val sessions = PlanSessions(
            session = SessionFixtures.session(startedAt = lastActivity.minus(Duration.ofMinutes(10))),
            steps = SessionFixtures.fullDoneUpTo(3, at = lastActivity),
        )
        val host = SessionFixtures.host(sessions)
        val events = collect(host)
        host.refresh()
        advanceUntilIdle()

        val closed = sessions.session.shouldNotBeNull()
        closed.endedAt shouldBe NOW
        withClue("con pasos pendientes, caducar es quedar incompleta") { closed.completed shouldBe false }
        sessions.closes shouldBe 1
        withClue("no sigue por el paso siguiente: va al inicio") {
            events shouldBe listOf(TrainingSessionEvent.Left)
            host.uiState.value shouldBe TrainingSessionUiState.Closed
        }
        withClue("lo hecho se conserva y lo pendiente no se toca") {
            sessions.steps.getValue(2).status shouldBe StepStatus.DONE
            sessions.steps.getValue(3).status shouldBe StepStatus.PENDING
        }
    }

    @Test
    fun conActividadDeHaceMenosDeTreintaMinutosSeRetomaPorElPasoSiguiente() = runTest(dispatcher) {
        // la ventana cuenta desde la última actividad guardada (el final de un paso), no desde el comienzo
        val lastActivity = NOW.minus(Duration.ofMinutes(29))
        val sessions = PlanSessions(
            session = SessionFixtures.session(startedAt = NOW.minus(Duration.ofMinutes(45))),
            steps = SessionFixtures.fullDoneUpTo(3, at = lastActivity),
        )
        val host = SessionFixtures.host(sessions)
        val events = collect(host)
        host.refresh()
        advanceUntilIdle()

        host.uiState.value.shouldBeInstanceOf<TrainingSessionUiState.Ready>().step.index shouldBe 3
        sessions.session.shouldNotBeNull().isOpen shouldBe true
        sessions.closes shouldBe 0
        events shouldBe emptyList()
    }

    @Test
    fun unaSesiónCaducadaConTodoHechoSeCierraCompletaYSigueHaciaLaFatiga() = runTest(dispatcher) {
        // regla D1a: sin ningún paso abandonado, caducar no la deja incompleta; falta la fatiga
        val lastActivity = NOW.minus(Duration.ofMinutes(31))
        val sessions = PlanSessions(
            session = SessionFixtures.session(startedAt = lastActivity.minus(Duration.ofMinutes(27))),
            steps = SessionFixtures.fullDoneUpTo(11, at = lastActivity),
        )
        val host = SessionFixtures.host(sessions)
        val events = collect(host)
        host.refresh()
        advanceUntilIdle()

        sessions.session.shouldNotBeNull().completed shouldBe true
        sessions.closes shouldBe 1
        events shouldBe listOf(TrainingSessionEvent.Finished(SESSION))
    }

    @Test
    fun unAnfitriónViejoDeUnaSesiónQueYaPasóPorLaFatigaNoLaVuelveAPedir() = runTest(dispatcher) {
        val closedDone = SessionFixtures.session(endedAt = NOW.minusSeconds(5)).copy(completed = true)

        // la fatiga guardada: pedirla otra vez sustituiría el informe que usó el ajuste
        val withFatigue = SessionFixtures.host(
            PlanSessions(session = closedDone, steps = SessionFixtures.fullDoneUpTo(11)),
            fatigue = PlanFatigue(SessionFixtures.fatigueReport()),
        )
        val fatigueEvents = collect(withFatigue)
        withFatigue.refresh()
        advanceUntilIdle()
        withFatigue.uiState.value shouldBe TrainingSessionUiState.Closed
        fatigueEvents shouldBe emptyList()

        // sin fatiga, porque se salió de ella sin guardar, pero con el ajuste ya hecho por el barrido
        val applied = SessionFixtures.host(
            PlanSessions(session = closedDone, steps = SessionFixtures.fullDoneUpTo(11), applied = true),
        )
        val appliedEvents = collect(applied)
        applied.refresh()
        advanceUntilIdle()
        applied.uiState.value shouldBe TrainingSessionUiState.Closed
        appliedEvents shouldBe emptyList()
    }

    @Test
    fun noGuardaNadaEnMemoriaQueNoEstéEnLaBase() = runTest(dispatcher) {
        val sessions = PlanSessions(steps = SessionFixtures.fullDoneUpTo(1))
        val host = SessionFixtures.host(sessions)
        host.refresh()
        advanceUntilIdle()
        host.uiState.value.shouldBeInstanceOf<TrainingSessionUiState.Ready>().step.index shouldBe 1

        // la pantalla del paso lo hace y lo marca; el anfitrión vuelve a primer plano y pregunta otra vez
        sessions.updateStep(sessions.steps.getValue(1).copy(status = StepStatus.DONE, completed = true))
        host.refresh()
        advanceUntilIdle()
        host.uiState.value.shouldBeInstanceOf<TrainingSessionUiState.Ready>().step.index shouldBe 2

        // tras matar el proceso, un anfitrión nuevo sobre la misma base enseña lo mismo
        val restored = SessionFixtures.host(sessions)
        restored.refresh()
        advanceUntilIdle()
        restored.uiState.value shouldBe host.uiState.value
    }

    @Test
    fun unFalloAlLeerLaSesiónSeDiceVaAlRegistroYSePuedeReintentar() = runTest(dispatcher) {
        val sessions = PlanSessions(broken = true)
        val host = SessionFixtures.host(sessions)
        host.refresh()
        advanceUntilIdle()

        host.uiState.value shouldBe TrainingSessionUiState.Failed
        ShadowLog.getLogsForTag("Lectio").single { it.type == Log.WARN }.throwable.message shouldBe "la base no abre"

        sessions.broken = false
        host.onIntent(TrainingSessionIntent.Retry)
        advanceUntilIdle()
        host.uiState.value.shouldBeInstanceOf<TrainingSessionUiState.Ready>().step.index shouldBe 0
    }

    /**
     * Los eventos del anfitrión, recogidos desde ya. Con un despachador sin confinar: el de fondo no corre en
     * `advanceUntilIdle` cuando ya no queda trabajo del test, y se perdería lo que el anfitrión envía al final.
     */
    private fun TestScope.collect(host: TrainingSessionViewModel): List<TrainingSessionEvent> {
        val events = mutableListOf<TrainingSessionEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { host.events.collect { events += it } }
        return events
    }
}
