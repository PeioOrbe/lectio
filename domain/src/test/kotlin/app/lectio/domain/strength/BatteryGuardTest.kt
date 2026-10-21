package app.lectio.domain.strength

import app.lectio.core.model.StrengthEndReason
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * La batería durante una grabación (contrato de la capa B, §4.1 y §8.2): con el 2 % o menos y sin cargar, se para la
 * sesión como `INTERRUPTED_BATTERY`, en orden; se mira cada 30 s 🟦 mientras se graba. Y los avisos de antes de grabar,
 * que no impiden nada: menos de 4 GB libres y menos del 40 % de batería.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BatteryGuardTest : StringSpec({

    "el límite: el 2 % o menos y sin cargar; sin dato de batería, no" {
        listOf(
            Triple(2, false, true),
            Triple(1, false, true),
            Triple(0, false, true),
            Triple(3, false, false),
            Triple(2, true, false),
            Triple(0, true, false),
            Triple(null, false, false),
        ).forEach { (battery, charging, critical) ->
            val device = FakeDevice(battery = battery, charging = charging)
            val guard = BatteryGuard(device, StrengthWorld().stop, TestTimer())
            withClue("$battery % cargando=$charging") { guard.isCritical() shouldBe critical }
        }
    }

    "mira cada 30 s mientras se graba y, al llegar al límite, para la sesión por la batería" {
        runTest {
            val world = StrengthWorld()
            world.liveChannel()
            val device = FakeDevice(battery = 10)
            val guard = BatteryGuard(device, world.stop, world.timer)
            val recording = world.start(DEVICE, backgroundScope)
            world.camera.config()
            world.camera.frame(0, key = true)
            val watching = async { guard.watch(recording) }
            runCurrent()
            device.battery = 2
            world.timer.elapse(29_999)
            runCurrent()
            watching.isCompleted.shouldBeFalse()
            world.camera.stops shouldBe 0
            world.timer.elapse(1)
            runCurrent()
            val stopped = watching.await().shouldNotBeNull()
            stopped.endReason shouldBe StrengthEndReason.INTERRUPTED_BATTERY
            world.sessions.row("s1").endReason shouldBe StrengthEndReason.INTERRUPTED_BATTERY
            world.sessions.row("s1").recordedDurationMicros shouldBe 0
            world.camera.stops shouldBe 1
            val waits = world.timer.requested.filter { it != StrengthRecorder.OPEN_WAIT_MILLIS }
            withClue("la guarda espera 30 s; los 10 s de detrás son de la parada, que espera lo último del PC") {
                waits shouldContainExactly listOf(30_000L, EventRelay.DRAIN_WAIT_MILLIS)
            }
        }
    }

    "si ya está en el límite al empezar a mirar, para en el acto" {
        runTest {
            val world = StrengthWorld(pairing = null)
            val recording = world.start(DEVICE, backgroundScope)
            val guard = BatteryGuard(FakeDevice(battery = 1), world.stop, world.timer)
            guard.watch(recording).shouldNotBeNull().endReason shouldBe StrengthEndReason.INTERRUPTED_BATTERY
        }
    }

    "cargando no se para nunca, por baja que esté" {
        runTest {
            val world = StrengthWorld(pairing = null)
            val recording = world.start(DEVICE, backgroundScope)
            val guard = BatteryGuard(FakeDevice(battery = 1, charging = true), world.stop, world.timer)
            val watching = async { guard.watch(recording) }
            repeat(10) {
                runCurrent()
                world.timer.elapse(30_000)
            }
            runCurrent()
            watching.isCompleted.shouldBeFalse()
            world.camera.stops shouldBe 0
            world.stop(recording)
            world.timer.elapse(30_000)
            runCurrent()
            withClue("parada por otra cosa, la guarda acaba sin parar nada") { watching.await().shouldBeNull() }
            world.camera.stops shouldBe 1
        }
    }

    "antes de grabar: aviso con menos de 4 GB libres o menos del 40 % de batería, y sin impedir nada" {
        listOf(
            Triple(FakeDevice(battery = 40, freeBytes = 4_000_000_000L), false, false),
            Triple(FakeDevice(battery = 39, freeBytes = 4_000_000_000L), false, true),
            Triple(FakeDevice(battery = 80, freeBytes = 3_999_999_999L), true, false),
            Triple(FakeDevice(battery = null, freeBytes = 0), true, false),
            Triple(FakeDevice(battery = 5, charging = true, freeBytes = 50_000_000_000L), false, true),
        ).forEach { (device, lowStorage, lowBattery) ->
            val warnings = StrengthPreflight(device)()
            withClue("${device.battery} % y ${device.freeBytes} bytes") {
                warnings.lowStorage shouldBe lowStorage
                warnings.lowBattery shouldBe lowBattery
                warnings.charging shouldBe device.charging
            }
        }
    }

    "los números de §4.1, en un solo sitio" {
        BatteryGuard.CRITICAL_PERCENT shouldBe 2
        StrengthPreflight.MIN_FREE_BYTES shouldBe 4_000_000_000L
        StrengthPreflight.LOW_BATTERY_PERCENT shouldBe 40
        LiveSender.MAX_QUEUED_BYTES shouldBe 4L * 1024 * 1024
        LiveRecording.RECONNECT_INTERVAL_MILLIS shouldBe 10_000L
        StopStrengthSession.FINAL_ACK_TIMEOUT_MILLIS shouldBe 10_000L
    }
})
