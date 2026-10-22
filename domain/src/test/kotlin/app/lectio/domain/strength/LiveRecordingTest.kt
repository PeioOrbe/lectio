package app.lectio.domain.strength

import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthUploadState
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * El dueño de los huecos del directo (contrato de la capa B, §8.2; G808): qué sale por el canal y cuándo se tira, un
 * hueco por transición y guardado en el acto, el `gap` al PC si el canal sigue abierto, los reintentos cada 10 s —y
 * ninguno tras `storage`—, el fotograma clave que se pide al volver y el tiempo grabado desde el primer fotograma.
 * Desde la capa D (§4.3), los reintentos también para una sesión que empezó sin directo, si hay un PC emparejado.
 *
 * Los plazos pasan con [TestTimer.elapse] y las corrutinas corren con `runCurrent()`: nada espera tiempo de verdad.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveRecordingTest : StringSpec({

    /** Empieza a grabar con un canal abierto, y la cámara da la configuración y el primer fotograma, clave. */
    suspend fun TestScope.live(world: StrengthWorld): Pair<LiveRecording, FakeLiveChannel> {
        val channel = world.liveChannel()
        val recording = world.start(DEVICE, backgroundScope)
        world.camera.config()
        world.camera.frame(0, key = true)
        return recording to channel
    }

    "sin cortes, por el canal sale la cabecera y después cada registro: el fichero de la tableta, byte a byte" {
        runTest {
            val world = StrengthWorld()
            val (recording, channel) = live(world)
            world.camera.frame(33_333)
            world.camera.frame(66_667)
            channel.received().toList() shouldContainExactly world.files.bytesOf("s1.lfz").shouldNotBeNull().toList()
            recording.status.value.link shouldBe LiveLinkState.SENDING
            recording.status.value.liveGapCount shouldBe 0
            channel.gapMessages.shouldBeEmpty()
        }
    }

    "lo que da el códec antes de que begin vuelva sale detrás de la cabecera, en orden y sin hueco" {
        runTest {
            val world = StrengthWorld()
            val channel = world.liveChannel()
            world.camera.duringBegin = {
                it.config()
                it.frame(0, key = true)
            }
            val recording = world.start(DEVICE, backgroundScope)
            world.camera.frame(33_333)
            channel.sent.size shouldBe 4
            channel.received().toList() shouldContainExactly world.files.bytesOf("s1.lfz").shouldNotBeNull().toList()
            recording.status.value.liveGapCount shouldBe 0
        }
    }

    "con más de 4 MiB en cola se tira ese registro y los siguientes hasta un fotograma clave: un hueco, guardado" {
        runTest {
            val world = StrengthWorld()
            val (recording, channel) = live(world)
            world.camera.frame(33_333)
            channel.queued = 4L * 1024 * 1024 + 1
            world.camera.frame(66_667)
            world.camera.frame(100_000)
            world.camera.frame(133_333)
            channel.sent.size shouldBe 4
            recording.status.value.liveGapCount shouldBe 1
            recording.status.value.link shouldBe LiveLinkState.DROPPING
            withClue("el gap dice después de qué fotograma falta lo que falta") {
                channel.gapMessages shouldContainExactly listOf(33_333L)
            }
            runCurrent()
            withClue("guardado en el acto, sin esperar a parar") {
                world.sessions.gapWrites shouldContainExactly listOf("s1" to 1)
                world.sessions.row("s1").liveGapCount shouldBe 1
            }

            channel.queued = 0
            world.camera.frame(166_667)
            withClue("con la cola vacía, un fotograma que no es clave sigue sin poder salir") {
                channel.sent.size shouldBe 4
            }
            val key = world.camera.frame(1_000_000, key = true)
            channel.sent.size shouldBe 6
            channel.sent[4].toList() shouldContainExactly configRecord().toList()
            channel.sent[5].toList() shouldContainExactly key.toList()
            recording.status.value.link shouldBe LiveLinkState.SENDING
            recording.status.value.liveGapCount shouldBe 1

            channel.queued = 5L * 1024 * 1024
            world.camera.frame(1_033_333)
            recording.status.value.liveGapCount shouldBe 2
            channel.gapMessages shouldContainExactly listOf(33_333L, 1_000_000L)
            runCurrent()
            world.sessions.row("s1").liveGapCount shouldBe 2
        }
    }

    "con 4 MiB justos en cola todavía se manda" {
        runTest {
            val world = StrengthWorld()
            val (recording, channel) = live(world)
            channel.queued = 4L * 1024 * 1024
            world.camera.frame(33_333)
            channel.sent.size shouldBe 4
            recording.status.value.liveGapCount shouldBe 0
        }
    }

    "un send que dice que no tira ese registro: un hueco, y el gap porque el canal sigue abierto" {
        runTest {
            val world = StrengthWorld()
            val (recording, channel) = live(world)
            channel.accepts = false
            world.camera.frame(33_333)
            channel.sent.size shouldBe 3
            recording.status.value.liveGapCount shouldBe 1
            channel.gapMessages shouldContainExactly listOf(0L)

            channel.accepts = true
            world.camera.frame(66_667)
            channel.sent.size shouldBe 3
            world.camera.frame(1_000_000, key = true)
            channel.sent.size shouldBe 5
            recording.status.value.link shouldBe LiveLinkState.SENDING
            recording.status.value.liveGapCount shouldBe 1
        }
    }

    "un canal que cae es un hueco: uno por la transición, ninguno por registro tirado ni por reintento, y sin gap" {
        runTest {
            val world = StrengthWorld()
            val (recording, channel) = live(world)
            channel.state.value = LiveState.Closed(1006, "la Wi-Fi")
            runCurrent()
            recording.status.value.liveGapCount shouldBe 1
            recording.status.value.link shouldBe LiveLinkState.DROPPING
            channel.cancelled.shouldBeTrue()
            withClue("a un canal cerrado ni se le intenta mandar el gap") { channel.gapCalls.shouldBeEmpty() }
            repeat(30) { world.camera.frame(33_333L * (it + 1), key = it % 30 == 29) }
            repeat(3) {
                world.timer.elapse(10_000)
                runCurrent()
            }
            withClue("el primero y tres reintentos que no abren") { world.link.openedFor.size shouldBe 4 }
            recording.status.value.liveGapCount shouldBe 1
            world.sessions.gapWrites shouldContainExactly listOf("s1" to 1)
        }
    }

    "si el códec ve el canal cerrado antes que quien lo vigila, sigue siendo un solo hueco" {
        runTest {
            val world = StrengthWorld()
            val (recording, channel) = live(world)
            channel.state.value = LiveState.Closed(1006, "la Wi-Fi")
            world.camera.frame(33_333)
            recording.status.value.liveGapCount shouldBe 1
            runCurrent()
            recording.status.value.liveGapCount shouldBe 1
            world.sessions.gapWrites shouldContainExactly listOf("s1" to 1)
            withClue("cerrado, no se intenta el gap") { channel.gapCalls.shouldBeEmpty() }
        }
    }

    "un canal que cae cuando ya se tiraba por la cola llena no es otro hueco: no hubo vuelta a mandar entre los dos" {
        runTest {
            val world = StrengthWorld()
            val (recording, channel) = live(world)
            channel.queued = 5L * 1024 * 1024
            world.camera.frame(33_333)
            recording.status.value.liveGapCount shouldBe 1
            channel.state.value = LiveState.Failed("se fue", storageFull = false)
            runCurrent()
            recording.status.value.liveGapCount shouldBe 1
            world.timer.elapse(10_000)
            runCurrent()
            recording.status.value.liveGapCount shouldBe 1
        }
    }

    "reintenta cada 10 s, ni uno antes, con el mismo emparejamiento y la misma sesión" {
        runTest {
            val world = StrengthWorld()
            val (_, channel) = live(world)
            channel.state.value = LiveState.Failed("se fue", storageFull = false)
            runCurrent()
            world.timer.elapse(9_999)
            runCurrent()
            world.link.openedFor.size shouldBe 1
            world.timer.elapse(1)
            runCurrent()
            world.link.openedFor.size shouldBe 2
            world.timer.elapse(9_999)
            runCurrent()
            world.link.openedFor.size shouldBe 2
            world.timer.elapse(1)
            runCurrent()
            world.link.openedFor.size shouldBe 3
            world.link.openedFor.forEach { (pairing, sessionId) ->
                pairing shouldBe LAN_PAIRING
                sessionId shouldBe "s1"
            }
            world.timer.requested.filter { it != StrengthRecorder.OPEN_WAIT_MILLIS } shouldContainExactly
                listOf(10_000L, 10_000L, 10_000L)
        }
    }

    "al volver pide un fotograma clave, y la conexión nueva recibe la cabecera, la configuración y ese fotograma" {
        runTest {
            val world = StrengthWorld()
            val (recording, channel) = live(world)
            val second = world.liveChannel()
            channel.state.value = LiveState.Closed(1001, "replaced")
            runCurrent()
            world.camera.frame(33_333)
            world.timer.elapse(10_000)
            runCurrent()
            world.camera.keyFrameRequests shouldBe 1
            recording.status.value.link shouldBe LiveLinkState.DROPPING
            world.camera.frame(66_667)
            withClue("sin fotograma clave no hay desde dónde seguir") { second.sent.shouldBeEmpty() }
            val key = world.camera.frame(1_000_000, key = true)
            second.sent.size shouldBe 3
            withClue("la misma cabecera, byte a byte") {
                second.sent[0].toList() shouldContainExactly channel.sent[0].toList()
            }
            second.sent[1].toList() shouldContainExactly configRecord().toList()
            second.sent[2].toList() shouldContainExactly key.toList()
            world.camera.frame(1_033_333)
            second.sent.size shouldBe 4
            recording.status.value.link shouldBe LiveLinkState.SENDING
            recording.status.value.liveGapCount shouldBe 1
        }
    }

    "tras storage no se reintenta nunca, y el enlace lo dice" {
        runTest {
            val world = StrengthWorld()
            val (recording, channel) = live(world)
            channel.state.value = LiveState.Failed("storage", storageFull = true)
            runCurrent()
            world.timer.elapse(600_000)
            runCurrent()
            world.link.openedFor.size shouldBe 1
            recording.status.value.link shouldBe LiveLinkState.PC_STORAGE_FULL
            recording.status.value.liveGapCount shouldBe 1
            world.timer.pending shouldBe 0
        }
    }

    "un reintento al que el PC dice storage también acaba con los reintentos" {
        runTest {
            val world = StrengthWorld()
            val (recording, channel) = live(world)
            world.link.liveChannels += FakeLiveChannel(LiveState.Failed("storage", storageFull = true))
            channel.state.value = LiveState.Closed(1006, "corte")
            runCurrent()
            world.timer.elapse(10_000)
            runCurrent()
            world.timer.elapse(600_000)
            runCurrent()
            world.link.openedFor.size shouldBe 2
            recording.status.value.link shouldBe LiveLinkState.PC_STORAGE_FULL
            recording.status.value.liveGapCount shouldBe 1
        }
    }

    "un reintento que no se abre en 5 s se cancela, y el siguiente va 10 s después" {
        runTest {
            val world = StrengthWorld()
            val (_, channel) = live(world)
            val stuck = FakeLiveChannel(LiveState.Connecting)
            world.link.liveChannels += stuck
            channel.state.value = LiveState.Closed(1006, "corte")
            runCurrent()
            world.timer.elapse(10_000)
            runCurrent()
            world.link.openedFor.size shouldBe 2
            world.timer.elapse(4_999)
            runCurrent()
            stuck.cancelled.shouldBeFalse()
            world.timer.elapse(1)
            runCurrent()
            stuck.cancelled.shouldBeTrue()
            world.timer.elapse(9_999)
            runCurrent()
            world.link.openedFor.size shouldBe 2
            world.timer.elapse(1)
            runCurrent()
            world.link.openedFor.size shouldBe 3
        }
    }

    "el tiempo grabado corre con el reloj monótono desde que llega el primer fotograma, no la configuración" {
        runTest {
            val world = StrengthWorld()
            world.liveChannel()
            world.monotonic.now = 5_000_000_000
            val recording = world.start(DEVICE, backgroundScope)
            recording.elapsedMicros().shouldBeNull()
            world.camera.config()
            recording.elapsedMicros().shouldBeNull()
            world.camera.frame(0, key = true)
            recording.status.value.anchorNanos shouldBe 5_000_000_000
            world.monotonic.now += 2_500_000_000
            recording.elapsedMicros() shouldBe 2_500_000
            world.camera.frame(33_333)
            world.monotonic.now += 500_000_000
            recording.elapsedMicros() shouldBe 3_000_000
            recording.status.value.anchorNanos shouldBe 5_000_000_000
        }
    }

    "sin PC emparejado no se intenta nada mientras se graba, y el tiempo corre igual" {
        runTest {
            val world = StrengthWorld(pairing = null)
            val recording = world.start(DEVICE, backgroundScope)
            recording.status.value.link shouldBe LiveLinkState.OFFLINE
            world.camera.config()
            world.camera.frame(0, key = true)
            world.timer.elapse(600_000)
            runCurrent()
            world.link.openedFor.shouldBeEmpty()
            recording.status.value.liveGapCount shouldBe 0
            recording.elapsedMicros() shouldBe 0
        }
    }

    // Cambia con la capa D (contrato §4.3): en la B, una sesión que empezaba sin directo no lo intentaba nunca. Ahora,
    // con un PC emparejado, lo intenta cada 10 s, porque si vuelve a responder el recuento sigue desde ahí.
    "sin directo al empezar y con un PC emparejado, lo intenta cada 10 s; si abre, manda y cuenta, y sigue OFFLINE" {
        runTest {
            val world = StrengthWorld()
            world.liveChannel(LiveState.Failed("el PC no responde", storageFull = false))
            val recording = world.start(DEVICE, backgroundScope)
            runCurrent()
            recording.status.value.link shouldBe LiveLinkState.OFFLINE
            recording.live.view.value.linkDown.shouldBeTrue()
            world.camera.config()
            world.camera.frame(0, key = true)
            world.camera.frame(33_333)
            world.timer.elapse(9_999)
            runCurrent()
            world.link.openedFor.size shouldBe 1
            val late = world.liveChannel()
            world.timer.elapse(1)
            runCurrent()
            world.link.openedFor.size shouldBe 2
            world.camera.keyFrameRequests shouldBe 1
            withClue("sin fotograma clave no hay desde dónde empezar") { late.sent.shouldBeEmpty() }
            val key = world.camera.frame(1_000_000, key = true)
            withClue("la cabecera, la configuración que llegó antes de tener canal y el fotograma clave") {
                late.sent.map { it.toList() } shouldContainExactly listOf(
                    world.files.bytesOf("s1.lfz").shouldNotBeNull().copyOf(late.sent[0].size).toList(),
                    configRecord().toList(),
                    key.toList(),
                )
            }
            recording.status.value.link shouldBe LiveLinkState.SENDING
            withClue("no tener directo al empezar no es un corte") { recording.status.value.liveGapCount shouldBe 0 }

            late.pcSends(ANALYZER, rep(2_000_000))
            runCurrent()
            recording.live.view.value.linkDown.shouldBeFalse()
            (recording.live.view.value.phase as LivePhase.InSet).reps.size shouldBe 1
            world.sessions.row("s1").linkMode shouldBe StrengthLinkMode.OFFLINE

            val stopped = world.stop(recording)
            withClue("el PC no tiene el principio: hay que subirla, y lo de en vivo no es completo") {
                stopped.uploadState shouldBe StrengthUploadState.PENDING
                stopped.definitive.shouldBeFalse()
            }
            stopped.sets.single().reps.size shouldBe 1
            late.stops.size shouldBe 1
        }
    }

    "sin directo al empezar porque el PC no tiene espacio, no se vuelve a intentar" {
        runTest {
            val world = StrengthWorld()
            world.liveChannel(LiveState.Failed("storage", storageFull = true))
            val recording = world.start(DEVICE, backgroundScope)
            runCurrent()
            world.timer.elapse(600_000)
            runCurrent()
            world.link.openedFor.size shouldBe 1
            recording.status.value.link shouldBe LiveLinkState.OFFLINE
            world.timer.pending shouldBe 0
        }
    }

    "un fallo de la cámara llega al estado, y el primero no lo tapa el segundo" {
        runTest {
            val world = StrengthWorld()
            val (recording, _) = live(world)
            recording.status.value.failure.shouldBeNull()
            world.camera.failures.tryEmit(CaptureFailure.Storage)
            world.camera.failures.tryEmit(CaptureFailure.Camera)
            runCurrent()
            recording.status.value.failure shouldBe CaptureFailure.Storage
        }
    }

    "más de 4 MiB antes de que begin vuelva es un hueco, y se sigue desde el siguiente fotograma clave" {
        runTest {
            val world = StrengthWorld()
            val channel = world.liveChannel()
            world.camera.duringBegin = { camera ->
                camera.config()
                camera.frame(0, key = true, size = 3 * 1024 * 1024)
                camera.frame(33_333, size = 2 * 1024 * 1024)
            }
            val recording = world.start(DEVICE, backgroundScope)
            recording.status.value.liveGapCount shouldBe 1
            withClue("la cabecera sí sale, y nada de lo retenido") { channel.sent.size shouldBe 1 }
            world.camera.frame(66_667)
            channel.sent.size shouldBe 1
            world.camera.frame(1_000_000, key = true)
            channel.sent.size shouldBe 3
            recording.status.value.link shouldBe LiveLinkState.SENDING
        }
    }

    "sean cuales sean los atascos, los huecos son los pasos de mandar a tirar, y cada vuelta lleva su configuración" {
        runTest {
            checkAll(200, EVENTS) { events ->
                val world = StrengthWorld()
                val (recording, channel) = live(world)
                val model = GapModel()
                events.forEachIndexed { index, event ->
                    val pts = 33_333L * (index + 1)
                    when (event) {
                        is Event.Queue -> channel.queued = event.bytes
                        is Event.Accepts -> channel.accepts = event.accepts
                        is Event.Frame -> {
                            val bytes = world.camera.frame(pts, key = event.key)
                            model.frame(bytes, event.key, channel.queued, channel.accepts)
                        }
                    }
                }
                recording.status.value.liveGapCount shouldBe model.gaps
                channel.gapMessages.size shouldBe model.gaps
                channel.sent.drop(3).map { it.toList() } shouldContainExactly model.expectedSent.map { it.toList() }
            }
        }
    }
}) {
    /** Lo que pasa en el canal mientras se graba, para la prueba de propiedad. */
    private sealed interface Event {
        class Frame(
            val key: Boolean,
        ) : Event

        class Queue(
            val bytes: Long,
        ) : Event

        class Accepts(
            val accepts: Boolean,
        ) : Event
    }

    /**
     * La regla escrita del contrato, a mano y sin mirar el código: mandando, un registro sale si la cola está en el
     * tope o por debajo y el canal lo acepta, y si no empieza un hueco; tirando, solo un fotograma clave en esas mismas
     * condiciones vuelve, y vuelve con la configuración delante.
     */
    private class GapModel {
        var gaps = 0
        val expectedSent = mutableListOf<ByteArray>()
        private var sending = true

        fun frame(
            bytes: ByteArray,
            key: Boolean,
            queued: Long,
            accepts: Boolean,
        ) {
            val fits = queued <= 4L * 1024 * 1024 && accepts
            when {
                sending && fits -> expectedSent += bytes
                sending -> {
                    sending = false
                    gaps++
                }
                key && fits -> {
                    sending = true
                    expectedSent += configRecord()
                    expectedSent += bytes
                }
            }
        }
    }

    private companion object {
        /** Colas vacías, en el tope justo, un byte por encima y muy por encima. */
        val QUEUES = listOf(0L, 4L * 1024 * 1024, 4L * 1024 * 1024 + 1, 9L * 1024 * 1024)

        val EVENTS = arbitrary { rs ->
            val random = rs.random
            List(random.nextInt(0, 60)) {
                when (random.nextInt(10)) {
                    0 -> Event.Queue(QUEUES.random(random))
                    1 -> Event.Accepts(random.nextInt(4) != 0)
                    else -> Event.Frame(key = random.nextInt(6) == 0)
                }
            }
        }
    }
}
