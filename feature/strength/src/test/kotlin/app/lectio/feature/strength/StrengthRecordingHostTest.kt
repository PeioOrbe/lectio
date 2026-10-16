package app.lectio.feature.strength

import app.lectio.core.model.StrengthEndReason
import app.lectio.domain.strength.BatteryGuard
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.matchers.types.shouldBeSameInstanceAs

/**
 * Lo que de una grabación vive en el proceso (G750; contrato de la capa B §8.2): empezar pone los dos vigilantes una
 * sola vez, cerrar las interrumpidas respeta la que se graba, y una parada que falla se dice y deja la sesión para el
 * cierre de las interrumpidas.
 */
class StrengthRecordingHostTest : StringSpec({

    "«Grabar» dos veces da la misma grabación, con un solo par de vigilantes" {
        val world = StrengthWorld(pairing = null)
        val first = world.host.start(DEVICE)
        val second = world.host.start(DEVICE)
        second shouldBeSameInstanceAs first
        withClue("un solo vigilante de la batería esperando su próxima mirada: el segundo «Grabar» no puso otro") {
            world.timer.pending shouldBe 1
        }

        world.device.battery = BatteryGuard.CRITICAL_PERCENT
        world.timer.elapse(BatteryGuard.CHECK_EVERY_MILLIS)

        withClue("la batería la paró una vez, y con su motivo") {
            world.camera.stops shouldBe 1
            world.sessions.row(first.sessionId).endReason shouldBe StrengthEndReason.INTERRUPTED_BATTERY
        }
        world.host.ending(first.sessionId).awaitValue { it != null }.shouldBeInstanceOf<RecordingEnd.Stopped>()
            .session.endReason shouldBe StrengthEndReason.INTERRUPTED_BATTERY
    }

    "cerrar las interrumpidas respeta la que se graba y cierra la que dejó el proceso" {
        val world = StrengthWorld(pairing = null)
        val recording = world.host.start(DEVICE)
        world.sessions.put(openSession("vieja", minutes = -60))
        world.files.put("vieja.lfz", size = 1_000)

        world.host.closeInterrupted() shouldContainExactly listOf("vieja")

        world.sessions.row(recording.sessionId).endedAt.shouldBeNull()
        world.sessions.row("vieja").endReason shouldBe StrengthEndReason.INTERRUPTED_PROCESS
    }

    "si la cámara no se deja parar, se dice, y la sesión queda abierta para cerrarla como interrumpida" {
        val world = StrengthWorld(pairing = null)
        val recording = world.host.start(DEVICE)
        world.camera.firstFrame()
        world.camera.stopFailure = IllegalStateException("la cámara no suelta la superficie")

        world.host.stop(recording)

        world.host.ending(recording.sessionId).awaitValue { it != null } shouldBe RecordingEnd.Failed
        world.host.active.value.shouldBeNull()
        world.sessions.row(recording.sessionId).endedAt.shouldBeNull()

        world.host.closeInterrupted() shouldContainExactly listOf(recording.sessionId)
        world.sessions.row(recording.sessionId).endReason.shouldNotBeNull() shouldBe
            StrengthEndReason.INTERRUPTED_PROCESS
    }
})
