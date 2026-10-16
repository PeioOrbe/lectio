package app.lectio.feature.strength

import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.strength.PcState
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/**
 * «Sesión terminada» (G750; contrato de la capa B §4.3, §4.4 y §6.1): lee la sesión de la base, cierra como
 * interrumpida la que se quedó abierta sin ser la que se graba, y sube la pendiente si el PC responde, con el mismo
 * progreso que ve Fuerza y una subida a la vez.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StoppedViewModelTest : StringSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    "si el PC la tiene entera por el directo, lo dice y no sube nada" {
        val world = StrengthWorld()
        world.sessions.put(closedSession("s", uploadState = StrengthUploadState.NOT_NEEDED))
        val vm = world.stoppedViewModel()

        vm.bind("s")

        val state = vm.uiState.awaitValue { it.content is StoppedContent.Ready }
        (state.content as StoppedContent.Ready).uploadState shouldBe StrengthUploadState.NOT_NEEDED
        state.upload shouldBe UploadLine.Idle
        world.link.uploads.shouldBeEmpty()
    }

    "pendiente y con el PC respondiendo: la sube y enseña lo que escribió la subida" {
        val world = StrengthWorld()
        world.sessions.put(closedSession("s"))
        world.files.put("s.lfz", size = 2_000)
        val vm = world.stoppedViewModel()

        vm.bind("s")

        vm.uiState.awaitValue { it.content.uploadState == StrengthUploadState.DONE }.upload shouldBe UploadLine.Idle
        world.link.uploads shouldContainExactly listOf("s")
    }

    "pendiente sin PC: dice por qué, no sube, y «Volver a probar» la sube cuando hay PC" {
        val world = StrengthWorld(pairing = null)
        world.sessions.put(closedSession("s"))
        world.files.put("s.lfz", size = 2_000)
        val vm = world.stoppedViewModel()

        vm.bind("s")

        vm.uiState.awaitValue { it.upload is UploadLine.NoPc }.upload shouldBe UploadLine.NoPc(PcState.NotPaired)
        world.link.uploads.shouldBeEmpty()

        world.pairings.pairing = LAN_PAIRING
        vm.onIntent(StoppedIntent.RetryUpload)

        vm.uiState.awaitValue { it.content.uploadState == StrengthUploadState.DONE }
    }

    "con otra subiéndose espera su turno, y la sube después: una a la vez para toda la app (§4.4)" {
        val world = StrengthWorld()
        world.sessions.put(closedSession("otra"), closedSession("s", minutes = 60))
        world.files.put("otra.lfz", size = 1_000)
        world.files.put("s.lfz", size = 2_000)
        val gate = CompletableDeferred<Unit>()
        world.link.putGate = gate
        world.processScope.launch { world.uploads("otra") }
        val vm = world.stoppedViewModel()

        vm.bind("s")
        vm.uiState.awaitValue { it.upload == UploadLine.Queued }

        gate.complete(Unit)

        vm.uiState.awaitValue { it.content.uploadState == StrengthUploadState.DONE }
        world.link.uploads shouldContainExactly listOf("otra", "s")
    }

    "abierta y sin ser la que se graba: la cierra como interrumpida antes de enseñarla" {
        val world = StrengthWorld()
        world.link.reachable = false
        world.sessions.put(openSession("s"))
        world.files.put("s.lfz", size = 2_000, frames = 3)
        val vm = world.stoppedViewModel()

        vm.bind("s")

        val state = vm.uiState.awaitValue { it.upload is UploadLine.NoPc }
        world.sessions.row("s").endReason shouldBe StrengthEndReason.INTERRUPTED_PROCESS
        val ready = state.content as StoppedContent.Ready
        ready.endReason shouldBe StrengthEndReason.INTERRUPTED_PROCESS
        withClue("tiene fotogramas: falta subirla, y el PC no responde") {
            ready.uploadState shouldBe StrengthUploadState.PENDING
            state.upload shouldBe UploadLine.NoPc(PcState.Unreachable)
        }
    }

    "una sesión que no está lo dice" {
        val vm = StrengthWorld().stoppedViewModel()
        vm.bind("no-esta")
        vm.uiState.awaitValue { it.content == StoppedContent.Missing }
    }
})

/** El estado de la subida de la sesión enseñada; null mientras no hay sesión que enseñar. */
private val StoppedContent.uploadState: StrengthUploadState?
    get() = (this as? StoppedContent.Ready)?.uploadState
