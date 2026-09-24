package app.lectio.feature.drills.warmup

import app.lectio.core.model.BlockKind
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepSkipReason
import app.lectio.core.model.StepStatus
import app.lectio.core.model.UserPreferences
import app.lectio.feature.drills.DrillFixtures
import app.lectio.feature.drills.FakeSessions
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout

/**
 * El calentamiento (docs/10 §120 b+d y §121d): libre no deja nada; como paso de una sesión, terminarlo lo
 * deja hecho y saltarlo, saltado con su motivo, y en los dos casos se avisa al anfitrión.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WarmupViewModelTest : StringSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    val step = SessionStepRecord(
        sessionId = "s",
        stepIndex = 0,
        kind = BlockKind.WARMUP,
        mode = ReadingMode.PERIPHERAL_DRILL,
        plannedMillis = 120_000,
        config = SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null),
    )

    "libre: se empieza, el guion corre y al terminar se dice, sin tocar ninguna sesión" {
        val vm = WarmupViewModel(FakeSessions(), DrillFixtures.CLOCK)
        vm.start(sessionId = null, stepIndex = null, minutes = 2)
        vm.uiState.value shouldBe WarmupUiState.Ready(2, inSession = false)
        vm.onIntent(WarmupIntent.Start)
        val running = vm.uiState.value.shouldBeInstanceOf<WarmupUiState.Running>()
        running.script.totalNanos shouldBe 120_000_000_000L
        vm.onIntent(WarmupIntent.WentToBackground)
        vm.uiState.value.shouldBeInstanceOf<WarmupUiState.Running>().paused.shouldBeTrue()
        vm.onIntent(WarmupIntent.CameToForeground)
        vm.uiState.value.shouldBeInstanceOf<WarmupUiState.Running>().paused.shouldBeFalse()
        vm.onIntent(WarmupIntent.Completed(GUION_NANOS))
        vm.uiState.value shouldBe WarmupUiState.Finished(2, inSession = false)
        vm.onIntent(WarmupIntent.Done)
        withTimeout(1_000) { vm.events.first() } shouldBe WarmupEvent.Exit
    }

    "libre: saltar es salir" {
        val vm = WarmupViewModel(FakeSessions(), DrillFixtures.CLOCK)
        vm.start(null, null, 1)
        vm.onIntent(WarmupIntent.Start)
        vm.uiState.value.shouldBeInstanceOf<WarmupUiState.Running>().script.totalNanos shouldBe 60_000_000_000L
        vm.onIntent(WarmupIntent.Skip)
        withTimeout(1_000) { vm.events.first() } shouldBe WarmupEvent.Exit
    }

    "en una sesión, terminarlo deja el paso hecho y avisa" {
        val sessions = FakeSessions(listOf(step))
        val vm = WarmupViewModel(sessions, DrillFixtures.CLOCK)
        vm.start("s", 0, 2)
        vm.uiState.value.inSession.shouldBeTrue()
        vm.onIntent(WarmupIntent.Start)
        // el guion perdió fotogramas y duró 1,5 s menos de sus dos minutos: es lo que se guarda
        vm.onIntent(WarmupIntent.Completed(GUION_NANOS - 1_500_000_000L))
        withTimeout(1_000) { vm.events.first() } shouldBe WarmupEvent.StepDone("s")
        val done = sessions.steps.getValue("s" to 0)
        done.status shouldBe StepStatus.DONE
        done.completed.shouldBeTrue()
        withClue("el tiempo activo es el que midió su bucle de fotogramas, no los minutos del guion") {
            done.activeMillis shouldBe 118_500L
        }
        done.startedAt shouldBe DrillFixtures.CLOCK.instant()
        done.completedAt shouldBe DrillFixtures.CLOCK.instant()
    }

    "en una sesión, saltarlo lo deja saltado con su motivo, y un segundo toque no escribe otra vez" {
        val sessions = FakeSessions(listOf(step))
        val vm = WarmupViewModel(sessions, DrillFixtures.CLOCK)
        vm.start("s", 0, 2)
        vm.onIntent(WarmupIntent.Skip)
        vm.onIntent(WarmupIntent.Skip)
        withTimeout(1_000) { vm.events.first() } shouldBe WarmupEvent.StepDone("s")
        val skipped = sessions.steps.getValue("s" to 0)
        skipped.status shouldBe StepStatus.SKIPPED
        skipped.skipReason shouldBe StepSkipReason.SKIPPED_BY_READER
        skipped.completed.shouldBeFalse()
    }

    "un paso que ya no está pendiente no se reescribe" {
        val sessions = FakeSessions(listOf(step.copy(status = StepStatus.DONE, activeMillis = 7)))
        val vm = WarmupViewModel(sessions, DrillFixtures.CLOCK)
        vm.start("s", 0, 2)
        vm.onIntent(WarmupIntent.Skip)
        withTimeout(1_000) { vm.events.first() } shouldBe WarmupEvent.StepDone("s")
        sessions.steps.getValue("s" to 0).let {
            it.status shouldBe StepStatus.DONE
            it.activeMillis shouldBe 7L
        }
    }

    "el guion de cada duración: 2 minutos en la completa, 1 en la corta" {
        WarmupViewModel.scriptFor(2).totalNanos shouldBe 120_000_000_000L
        WarmupViewModel.scriptFor(1).totalNanos shouldBe 60_000_000_000L
        WarmupViewModel.scriptFor(3).totalNanos shouldBe 180_000_000_000L
    }
})

/** Los dos minutos del guion de la sesión completa, en nanosegundos. */
private const val GUION_NANOS = 120_000_000_000L
