package app.lectio.feature.strength

import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.strength.CameraUnavailableException
import app.lectio.domain.strength.FilePassResult
import app.lectio.domain.strength.PcState
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/**
 * La sección de la fuerza (G807; contrato de la capa B §4.3, §4.4 y §6.1), con los casos de uso de verdad
 * ([StrengthWorld]): lo que hace al pasar a primer plano —cerrar las interrumpidas, preguntar al PC, mirar la batería y
 * subir lo pendiente—, «Grabar» y el encuadre.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StrengthViewModelTest : StringSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    "al abrir la sección cierra la que dejó el proceso, pregunta al PC y mira la batería" {
        val world = StrengthWorld()
        world.link.reachable = false
        world.sessions.put(openSession("vieja"))
        world.files.put("vieja.lfz", size = 4_000, frames = 3)
        world.device.battery = 31
        val vm = world.strengthViewModel()

        vm.onResume()

        val state = vm.uiState.awaitValue { it.pc != null }
        world.sessions.row("vieja").also {
            withClue("una sesión no se cierra nunca sola: la cierra la sección al abrirse (§4.1)") {
                it.endReason shouldBe StrengthEndReason.INTERRUPTED_PROCESS
            }
            withClue("su fichero tiene fotogramas: queda pendiente de subir") {
                it.uploadState shouldBe StrengthUploadState.PENDING
            }
        }
        state.pc shouldBe PcState.Unreachable
        state.battery shouldBe BatteryView(percent = 31, charging = false, low = true)
        withClue("sin PC no se sube nada") { world.link.uploads.shouldBeEmpty() }
    }

    "con el PC respondiendo sube lo pendiente, de la más vieja a la más nueva, y la lista lo dice recibido" {
        val world = StrengthWorld()
        world.sessions.put(
            closedSession("nueva", minutes = 120),
            closedSession("vieja", minutes = 0),
            closedSession("hecha", minutes = 60, uploadState = StrengthUploadState.DONE),
        )
        world.files.put("nueva.lfz", size = 3_000)
        world.files.put("vieja.lfz", size = 2_000)
        world.files.put("hecha.lfz", size = 1_000)
        val vm = world.strengthViewModel()

        vm.onResume()

        withClue("por orden de llegada, y la que ya estaba subida no se toca") {
            world.link.uploads shouldContainExactly listOf("vieja", "nueva")
        }
        world.sessions.row("vieja").uploadState shouldBe StrengthUploadState.DONE
        world.sessions.row("nueva").uploadState shouldBe StrengthUploadState.DONE
        val state = vm.uiState.awaitValue { now ->
            val rows = (now.recent as? RecentSessions.Ready)?.rows.orEmpty()
            rows.size == 3 && rows.all { it.status == RowStatus.Received }
        }
        state.pc shouldBe PcState.Responds
        (state.recent as RecentSessions.Ready).rows.map { it.id } shouldContainExactly listOf("nueva", "hecha", "vieja")
    }

    "sin PC no se sube nada, y la lista dice cuánto ocupa lo pendiente" {
        val world = StrengthWorld()
        world.link.reachable = false
        world.sessions.put(closedSession("s"))
        world.files.put("s.lfz", size = 2_000)
        val vm = world.strengthViewModel()

        vm.onResume()

        val state = vm.uiState.awaitValue { (it.recent as? RecentSessions.Ready)?.rows?.isNotEmpty() == true }
        world.link.uploads.shouldBeEmpty()
        val row = (state.recent as RecentSessions.Ready).rows.single()
        row.status shouldBe RowStatus.Pending(2_000)
        withClue("lo que se enseña de una sesión es su duración, sin analizar: ni series ni cargas") {
            row.durationMicros shouldBe 2_460_000_000L
        }
    }

    "con el PC sin responder, la sección le vuelve a preguntar sola a los 30 s, y si ya responde sube lo pendiente" {
        // 22-10-2026: enchufar el cable, o abrir el servicio en el PC, con Fuerza ya abierta dejaba «El PC no responde»
        // hasta tocar «Volver a probar».
        val world = StrengthWorld()
        world.link.reachable = false
        world.sessions.put(closedSession("s"))
        world.files.put("s.lfz", size = 2_000)
        val vm = world.strengthViewModel()

        vm.onResume()

        vm.uiState.awaitValue { it.pc == PcState.Unreachable }
        val asked = world.link.hellos.size
        withClue("queda un reintento esperando, y solo uno") { world.timer.pending shouldBe 1 }
        world.link.reachable = true
        world.timer.elapse(StrengthViewModel.RETRY_MILLIS)

        vm.uiState.awaitValue { it.pc == PcState.Responds }
        world.link.hellos.size shouldBeGreaterThan asked
        withClue("y con el PC ya respondiendo, sube lo pendiente sin que nadie toque nada") {
            world.link.uploads shouldContainExactly listOf("s")
        }
    }

    "el reintento al PC se cancela al salir de primer plano: fuera de ella no se le pregunta nada" {
        // Al tocar «Grabar» también se cancela, pero ahí el directo registra sus propias esperas en el mismo
        // temporizador —reconectar, mirar la batería— y no hay forma de contarlas aparte: lo que lo vigila es la guarda
        // de `retryLater`, que no pregunta con una grabación en curso.
        val world = StrengthWorld()
        world.link.reachable = false
        val vm = world.strengthViewModel()

        vm.onResume()
        vm.uiState.awaitValue { it.pc == PcState.Unreachable }
        world.timer.pending shouldBe 1
        val asked = world.link.hellos.size
        vm.onPause()

        withClue("fuera de primer plano no queda nada esperando") { world.timer.pending shouldBe 0 }
        world.timer.elapse(StrengthViewModel.RETRY_MILLIS)
        withClue("y aunque pase el plazo, al PC no se le pregunta") { world.link.hellos.size shouldBe asked }
    }

    "con una subida que el PC todavía analiza, vuelve a pedir su análisis a los 30 s hasta que el PC dice algo" {
        // 22-10-2026: el registro de una grabación analizada no llegaba hasta salir de Fuerza y volver a entrar.
        val world = StrengthWorld()
        world.sessions.put(closedSession("s", uploadState = StrengthUploadState.DONE))
        world.link.analyses["s"] = FilePassResult.Queued
        val vm = world.strengthViewModel()

        vm.onResume()

        vm.uiState.awaitValue { it.pc == PcState.Responds }
        world.link.analysisAsked shouldContainExactly listOf("s")
        withClue("el PC la tiene en la cola: se le volverá a pedir") { world.timer.pending shouldBe 1 }
        world.link.analyses["s"] = FilePassResult.Unavailable
        world.timer.elapse(StrengthViewModel.RETRY_MILLIS)

        world.link.analysisAsked shouldContainExactly listOf("s", "s")
        withClue("el PC ya dijo que no analiza: no queda nada que esperar") { world.timer.pending shouldBe 0 }
    }

    "«Grabar» empieza la sesión, lleva a la grabación, y al salir de la pantalla suelta el encuadre sin parar nada" {
        val world = StrengthWorld(pairing = null)
        val vm = world.strengthViewModel()
        vm.onCameraAccess(CameraAccess.GRANTED)
        vm.onResume()
        world.viewfinder.opens shouldBe 1

        vm.start(DEVICE)

        val sessionId = vm.recordingSession.awaitValue { it != null }.shouldNotBeNull()
        world.host.active.value?.sessionId shouldBe sessionId
        world.sessions.row(sessionId).also {
            it.deviceModel shouldBe DEVICE.deviceModel
            withClue("sin PC emparejado, sin directo (§4.3)") { it.linkMode shouldBe StrengthLinkMode.OFFLINE }
        }
        vm.onPause()
        withClue("ya no se quiere el encuadre: el controlador lo apunta y lo cumple al parar, sin tocar la grabación") {
            world.viewfinder.closes shouldBe 1
            world.host.active.value?.sessionId shouldBe sessionId
        }
        vm.onRecordingHandled()
        vm.recordingSession.value.shouldBeNull()
    }

    "sin permiso de cámara, «Grabar» no hace nada" {
        val world = StrengthWorld()
        val vm = world.strengthViewModel()
        vm.onCameraAccess(CameraAccess.DENIED)
        vm.onResume()

        vm.start(DEVICE)

        vm.uiState.awaitValue { it.viewfinder == ViewfinderState.PERMISSION_NEEDED }.canRecord shouldBe false
        vm.recordingSession.value.shouldBeNull()
        world.host.active.value.shouldBeNull()
        world.sessions.all().shouldBeEmpty()
    }

    "si la cámara no se deja preparar, se dice por qué, no se va a ninguna parte y el encuadre vuelve" {
        val world = StrengthWorld()
        world.camera.prepareFailure = CameraUnavailableException("sin cámara frontal")
        val vm = world.strengthViewModel()
        vm.onCameraAccess(CameraAccess.GRANTED)
        vm.onResume()

        vm.start(DEVICE)

        val state = vm.uiState.awaitValue { it.startFailure != null }
        state.startFailure shouldBe StartFailure.CAMERA
        state.starting shouldBe false
        vm.recordingSession.value.shouldBeNull()
        world.sessions.all().shouldBeEmpty()
        world.viewfinder.opens shouldBe 2
    }

    "volver a la sección con una grabación en curso lleva a ella y no la toma por interrumpida" {
        val world = StrengthWorld(pairing = null)
        val recording = world.host.start(DEVICE)
        val vm = world.strengthViewModel()
        vm.onCameraAccess(CameraAccess.GRANTED)

        vm.onResume()

        vm.recordingSession.value shouldBe recording.sessionId
        world.sessions.row(recording.sessionId).endedAt.shouldBeNull()
        withClue("con una grabación en curso no se pide el encuadre: se va a ella") {
            world.viewfinder.wishes.shouldBeEmpty()
        }
    }

    "«Grabar» corta la subida en marcha: el directo necesita la Wi-Fi, y lo cortado no se cuenta como intento" {
        val world = StrengthWorld()
        world.sessions.put(closedSession("vieja"))
        world.files.put("vieja.lfz", size = 2_000)
        world.link.putGate = CompletableDeferred()
        world.liveChannel()
        val vm = world.strengthViewModel()
        vm.onCameraAccess(CameraAccess.GRANTED)
        vm.onResume()
        world.uploads.progress.awaitValue { it != null }?.sessionId shouldBe "vieja"

        vm.start(DEVICE)

        world.uploads.progress.awaitValue { it == null }.shouldBeNull()
        world.sessions.row("vieja").also {
            it.uploadState shouldBe StrengthUploadState.PENDING
            it.uploadAttempts shouldBe 0
        }
        val sessionId = vm.recordingSession.awaitValue { it != null }.shouldNotBeNull()
        withClue("el PC respondía: la sesión nueva empieza con directo") {
            world.sessions.row(sessionId).linkMode shouldBe StrengthLinkMode.LIVE
        }
    }

    "el encuadre se abre en primer plano con el permiso y se suelta al salir de él o sin permiso" {
        val world = StrengthWorld()
        val vm = world.strengthViewModel()
        vm.onCameraAccess(CameraAccess.GRANTED)
        withClue("fuera de primer plano no se abre") { world.viewfinder.opens shouldBe 0 }
        vm.onResume()
        world.viewfinder.opens shouldBe 1
        vm.onPause()
        world.viewfinder.closes shouldBe 1

        vm.onCameraAccess(CameraAccess.BLOCKED)
        vm.onResume()
        world.viewfinder.opens shouldBe 1
        vm.uiState.awaitValue { it.viewfinder == ViewfinderState.BLOCKED }
    }
})
