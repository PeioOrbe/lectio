package app.lectio.feature.strength

import app.lectio.core.model.StrengthEndReason
import app.lectio.domain.strength.BatteryGuard
import app.lectio.domain.strength.CaptureFailure
import app.lectio.domain.strength.LiveLinkState
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/**
 * La pantalla de grabación (G750; contrato de la capa B §6.1): mira la grabación del proceso, no es su dueña. El tiempo
 * que corre sale del reloj monótono desde el primer fotograma; parar es mantener pulsado, y atrás no para; y acabe como
 * acabe —a mano, por la batería o por la cámara—, va a «Sesión terminada».
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RecordingViewModelTest : StringSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    "enseña el enlace y el tiempo grabado con el reloj monótono, desde el primer fotograma" {
        val world = StrengthWorld()
        world.liveChannel()
        val recording = world.host.start(DEVICE)
        val vm = world.recordingViewModel()

        vm.bind(recording.sessionId)

        vm.uiState.value.link shouldBe LiveLinkState.SENDING
        withClue("antes del primer fotograma no se ha grabado nada: el reloj marca 0:00") {
            vm.uiState.value.elapsedMicros.shouldBeNull()
        }
        world.camera.firstFrame()
        world.monotonic.now += 5_000_000_000L
        world.timer.elapse(RecordingViewModel.TICK_MILLIS)
        vm.uiState.awaitValue { it.elapsedMicros != null }.elapsedMicros shouldBe 5_000_000L
    }

    "mantener pulsado para parar la para a mano, una sola vez, y va a sesión terminada" {
        val world = StrengthWorld(pairing = null)
        val recording = world.host.start(DEVICE)
        world.camera.firstFrame()
        val vm = world.recordingViewModel()
        vm.bind(recording.sessionId)
        vm.uiState.value.link shouldBe LiveLinkState.OFFLINE

        vm.onIntent(RecordingIntent.Stop)
        vm.onIntent(RecordingIntent.Stop)

        vm.ended.awaitValue { it != null } shouldBe recording.sessionId
        vm.uiState.value.stopping shouldBe true
        world.camera.stops shouldBe 1
        world.sessions.row(recording.sessionId).endReason shouldBe StrengthEndReason.USER_STOPPED
        world.host.active.value.shouldBeNull()
        vm.onEndedHandled()
        vm.ended.value.shouldBeNull()
    }

    "atrás no para: dice cómo se para" {
        val world = StrengthWorld(pairing = null)
        val recording = world.host.start(DEVICE)
        val vm = world.recordingViewModel()
        vm.bind(recording.sessionId)

        vm.onIntent(RecordingIntent.Back)

        vm.uiState.value.backHint shouldBe true
        world.host.active.value.shouldNotBeNull()
        world.camera.stops shouldBe 0
        vm.ended.value.shouldBeNull()
    }

    "si la sesión ya no se graba —el proceso murió o paró sola—, va directamente a sesión terminada" {
        val world = StrengthWorld(pairing = null)
        val vm = world.recordingViewModel()

        vm.bind("de-otro-proceso")

        vm.ended.awaitValue { it != null } shouldBe "de-otro-proceso"
    }

    "con la batería al 2 % sin cargar la para el vigilante del proceso, y la pantalla va a sesión terminada" {
        val world = StrengthWorld(pairing = null)
        val recording = world.host.start(DEVICE)
        val vm = world.recordingViewModel()
        vm.bind(recording.sessionId)

        world.device.battery = BatteryGuard.CRITICAL_PERCENT
        world.timer.elapse(BatteryGuard.CHECK_EVERY_MILLIS)

        vm.ended.awaitValue { it != null } shouldBe recording.sessionId
        world.sessions.row(recording.sessionId).endReason shouldBe StrengthEndReason.INTERRUPTED_BATTERY
    }

    "un fallo de la cámara la para con su motivo, y la pantalla lo dice antes de irse" {
        val world = StrengthWorld(pairing = null)
        val recording = world.host.start(DEVICE)
        val vm = world.recordingViewModel()
        vm.bind(recording.sessionId)

        world.camera.failures.tryEmit(CaptureFailure.Camera)

        vm.ended.awaitValue { it != null } shouldBe recording.sessionId
        vm.uiState.value.failure shouldBe CaptureFailure.Camera
        world.sessions.row(recording.sessionId).endReason shouldBe StrengthEndReason.INTERRUPTED_CAMERA
    }
})
