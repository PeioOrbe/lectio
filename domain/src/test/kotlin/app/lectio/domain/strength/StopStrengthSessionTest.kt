package app.lectio.domain.strength

import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthUploadState
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * Parar (contrato de la capa B, §4.3; G746): `NOT_NEEDED` **solo** con una sola conexión, ningún hueco y el `ack` final
 * a tiempo con el SHA-256 del fichero de la tableta; `PENDING` en cualquier otro caso. Y parar una sola vez, entera,
 * con su motivo.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StopStrengthSessionTest : StringSpec({

    /** Graba con directo la configuración y tres fotogramas, el primero clave. */
    suspend fun TestScope.recorded(world: StrengthWorld): Pair<LiveRecording, FakeLiveChannel> {
        val channel = world.liveChannel()
        val recording = world.start(DEVICE, backgroundScope)
        world.camera.config()
        world.camera.frame(0, key = true)
        world.camera.frame(33_333)
        world.camera.frame(66_667)
        return recording to channel
    }

    "una conexión, ningún hueco y el ack final con el SHA-256 del fichero: el PC la tiene entera, NOT_NEEDED" {
        runTest {
            val world = StrengthWorld()
            val (recording, channel) = recorded(world)
            world.clock.advance(java.time.Duration.ofMinutes(42))
            val stopped = world.stop(recording)
            stopped.uploadState shouldBe StrengthUploadState.NOT_NEEDED
            stopped.endReason shouldBe StrengthEndReason.USER_STOPPED
            stopped.recordedDurationMicros shouldBe 66_667
            stopped.liveGapCount shouldBe 0
            val row = world.sessions.row("s1")
            row.endedAt shouldBe T0.plusSeconds(42 * 60)
            row.endReason shouldBe StrengthEndReason.USER_STOPPED
            row.recordedDurationMicros shouldBe 66_667
            row.uploadState shouldBe StrengthUploadState.NOT_NEEDED
            val file = world.files.bytesOf("s1.lfz")!!
            withClue("stop lleva la duración y los recuentos del fichero de la tableta, y espera 10 s") {
                channel.stops shouldContainExactly listOf(StopCall(66_667, 4, file.size.toLong(), 10_000))
            }
            channel.cancelled.shouldBeTrue()
            world.recorder.active.value.shouldBeNull()
            recording.isRecording.shouldBeFalse()
            world.camera.stops shouldBe 1
        }
    }

    "un hueco, aunque el canal siga abierto y el ack llegue, deja la subida pendiente" {
        runTest {
            val world = StrengthWorld()
            val (recording, channel) = recorded(world)
            channel.queued = 5L * 1024 * 1024
            world.camera.frame(100_000)
            channel.queued = 0
            world.camera.frame(1_000_000, key = true)
            val stopped = world.stop(recording)
            stopped.uploadState shouldBe StrengthUploadState.PENDING
            stopped.liveGapCount shouldBe 1
            world.sessions.row("s1").liveGapCount shouldBe 1
            withClue("al PC se le dice que para igual: es su registro") { channel.stops.size shouldBe 1 }
        }
    }

    "una reconexión es otra conexión: el PC tiene dos ficheros y ninguno es el de la tableta, PENDING" {
        runTest {
            val world = StrengthWorld()
            val (recording, channel) = recorded(world)
            val second = world.liveChannel()
            channel.state.value = LiveState.Closed(1006, "corte")
            runCurrent()
            world.timer.elapse(10_000)
            runCurrent()
            world.camera.frame(1_000_000, key = true)
            world.stop(recording).uploadState shouldBe StrengthUploadState.PENDING
            second.stops.size shouldBe 1
            channel.stops.shouldBeEmpty()
        }
    }

    "sin ack final a tiempo, PENDING" {
        runTest {
            val world = StrengthWorld()
            val (recording, channel) = recorded(world)
            channel.finalAck = { null }
            world.stop(recording).uploadState shouldBe StrengthUploadState.PENDING
        }
    }

    "un ack que no es el final, o con otro SHA-256, no demuestra nada: PENDING; el mismo en mayúsculas sí vale" {
        listOf<Pair<(FakeLiveChannel) -> LiveAck?, StrengthUploadState>>(
            { c: FakeLiveChannel -> c.echoAck().copy(final = false) } to StrengthUploadState.PENDING,
            { c: FakeLiveChannel -> c.echoAck().copy(sha256 = null) } to StrengthUploadState.PENDING,
            { c: FakeLiveChannel -> c.echoAck().copy(sha256 = "0".repeat(64)) } to StrengthUploadState.PENDING,
            { c: FakeLiveChannel -> c.echoAck().let { it.copy(sha256 = it.sha256!!.uppercase()) } } to
                StrengthUploadState.NOT_NEEDED,
        ).forEachIndexed { index, (ack, expected) ->
            runTest {
                val world = StrengthWorld()
                val (recording, channel) = recorded(world)
                channel.finalAck = ack
                withClue("caso $index") { world.stop(recording).uploadState shouldBe expected }
            }
        }
    }

    "sin directo, PENDING, y no hay stop que mandar" {
        runTest {
            val world = StrengthWorld(pairing = null)
            val recording = world.start(DEVICE, backgroundScope)
            world.camera.config()
            world.camera.frame(0, key = true)
            val stopped = world.stop(recording)
            stopped.uploadState shouldBe StrengthUploadState.PENDING
            stopped.recordedDurationMicros shouldBe 0
            world.link.opened.shouldBeEmpty()
        }
    }

    "con el canal ya caído al parar no se le pide stop, y es PENDING" {
        runTest {
            val world = StrengthWorld()
            val (recording, channel) = recorded(world)
            channel.state.value = LiveState.Failed("se fue", storageFull = false)
            world.stop(recording).uploadState shouldBe StrengthUploadState.PENDING
            channel.stops.shouldBeEmpty()
        }
    }

    "sin ningún fotograma escrito, la duración es nula y no hay nada que subir" {
        runTest {
            val world = StrengthWorld()
            world.liveChannel()
            val recording = world.start(DEVICE, backgroundScope)
            val stopped = world.stop(recording)
            stopped.recordedDurationMicros.shouldBeNull()
            world.sessions.row("s1").recordedDurationMicros.shouldBeNull()
            withClue("solo la cabecera: subirla sería un intento sin nada que analizar") {
                stopped.uploadState shouldBe StrengthUploadState.NOT_NEEDED
                world.sessions.row("s1").uploadState shouldBe StrengthUploadState.NOT_NEEDED
            }
        }
    }

    "parar dos veces —el usuario y la batería a la vez— para una sola: la cámara una vez, y los dos ven lo mismo" {
        runTest {
            val world = StrengthWorld()
            val (recording, _) = recorded(world)
            val byUser = async { world.stop(recording) }
            val byBattery = async { world.stop(recording, StrengthEndReason.INTERRUPTED_BATTERY) }
            val first = byUser.await()
            byBattery.await() shouldBe first
            first.endReason shouldBe StrengthEndReason.USER_STOPPED
            world.camera.stops shouldBe 1
            world.sessions.finishes shouldContainExactly listOf("s1")
            world.stop(recording) shouldBe first
        }
    }

    "un fallo de la cámara para la sesión con su motivo: el almacenamiento o la cámara" {
        listOf(
            CaptureFailure.Storage to StrengthEndReason.INTERRUPTED_STORAGE,
            CaptureFailure.Camera to StrengthEndReason.INTERRUPTED_CAMERA,
        ).forEach { (failure, reason) ->
            runTest {
                val world = StrengthWorld()
                val (recording, _) = recorded(world)
                val watching = async { world.stop.onCaptureFailure(recording) }
                runCurrent()
                watching.isCompleted.shouldBeFalse()
                world.camera.failures.tryEmit(failure)
                val stopped = watching.await()
                withClue("$failure") {
                    stopped?.endReason shouldBe reason
                    world.sessions.row("s1").endReason shouldBe reason
                }
            }
        }
    }

    "si la grabación se paró antes, quien espera un fallo de la cámara no para nada" {
        runTest {
            val world = StrengthWorld()
            val (recording, _) = recorded(world)
            val watching = async { world.stop.onCaptureFailure(recording) }
            runCurrent()
            world.stop(recording)
            watching.await().shouldBeNull()
            world.camera.stops shouldBe 1
        }
    }

    "el recuento de huecos final se guarda al parar, aunque el de en el acto fuera por detrás" {
        runTest {
            val world = StrengthWorld()
            val (recording, channel) = recorded(world)
            channel.accepts = false
            world.camera.frame(100_000)
            world.stop(recording)
            world.sessions.gapWrites.last() shouldBe ("s1" to 1)
            world.sessions.row("s1").liveGapCount shouldBe 1
        }
    }

    "si camera.stop falla, el fallo sube y la sesión queda abierta, ya no activa: la cierra el de las interrumpidas" {
        runTest {
            val world = StrengthWorld()
            val (recording, channel) = recorded(world)
            world.camera.stopFailure = IOException("el códec no se dejó vaciar")
            shouldThrow<IOException> { world.stop(recording) }
            withClue("parar otra vez da el mismo fallo, sin volver a tocar la cámara") {
                shouldThrow<IOException> { world.stop(recording) }
                world.camera.stops shouldBe 1
            }
            channel.cancelled.shouldBeTrue()
            world.recorder.active.value.shouldBeNull()
            world.sessions.row("s1").endedAt.shouldBeNull()
            val closed = CloseInterruptedStrengthSessions(world.sessions, world.files, world.clock)(
                world.recorder.activeSessionId,
            )
            closed shouldContainExactly listOf("s1")
            world.sessions.row("s1").recordedDurationMicros shouldBe 66_667
        }
    }

    "la regla de G746, fila a fila: solo una conexión limpia con su copia exacta se ahorra la subida" {
        val outcome = RecordingOutcome(recordedDurationMicros = 66_667, records = 4, bytes = 382, sha256 = SHA)
        val exact = LiveAck(records = 4, bytes = 382, lastPtsMicros = 66_667, sha256 = SHA, final = true)
        val notNeeded = StrengthUploadState.NOT_NEEDED
        val pending = StrengthUploadState.PENDING
        listOf(
            Row(connections = 1, gaps = 0, ack = exact, expected = notNeeded),
            Row(connections = 1, gaps = 0, ack = exact.copy(sha256 = SHA.uppercase()), expected = notNeeded),
            Row(connections = 0, gaps = 0, ack = null, expected = pending),
            Row(connections = 2, gaps = 0, ack = exact, expected = pending),
            Row(connections = 1, gaps = 1, ack = exact, expected = pending),
            Row(connections = 1, gaps = 0, ack = null, expected = pending),
            Row(connections = 1, gaps = 0, ack = exact.copy(final = false), expected = pending),
            Row(connections = 1, gaps = 0, ack = exact.copy(sha256 = null), expected = pending),
            Row(connections = 1, gaps = 0, ack = exact.copy(sha256 = SHA.replace('1', '2')), expected = pending),
        ).forEach { row ->
            val link = LinkSummary(channel = null, connections = row.connections, gaps = row.gaps, headerSent = true)
            withClue("$row") { uploadStateAfterStop(link, row.ack, outcome) shouldBe row.expected }
        }
        withClue("sin ningún fotograma no hay nada que subir, con directo o sin él") {
            val nothing = outcome.copy(recordedDurationMicros = null, records = 0, bytes = 207)
            listOf(0 to null, 2 to null, 1 to exact).forEach { (connections, ack) ->
                val link = LinkSummary(channel = null, connections = connections, gaps = 1, headerSent = true)
                uploadStateAfterStop(link, ack, nothing) shouldBe notNeeded
            }
        }
    }
}) {
    private data class Row(
        val connections: Int,
        val gaps: Int,
        val ack: LiveAck?,
        val expected: StrengthUploadState,
    )

    private companion object {
        const val SHA = "1bed46b7322bab3964b60b6c64337f3bbc7f9b56bf556c29e8f21607bacb8261"
    }
}
