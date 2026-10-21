package app.lectio.domain.strength

import app.lectio.core.model.CaptureFormat
import app.lectio.core.model.RemoteEndpoint
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthPreferences
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthUploadState
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * «Grabar» (contrato de la capa B, §8.2 y §4.3): la fila con los ajustes coherentes y lo que dio la cámara de verdad
 * (G721, regla 6), el móvil y la versión de la pantalla, `LIVE` solo con el directo abierto al empezar, `PROVISIONAL` y
 * `PENDING` hasta saber; la fila antes que el fichero; y nada colgando si algo falla.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StartStrengthSessionTest : StringSpec({

    "la fila: id nuevo, startedAt, el dispositivo de la pantalla, LIVE, provisional y pendiente de saber si se sube" {
        runTest {
            val world = StrengthWorld()
            world.liveChannel()
            val recording = world.start(DEVICE, backgroundScope)
            recording.sessionId shouldBe "s1"
            val row = world.sessions.row("s1")
            row.startedAt shouldBe T0
            row.endedAt.shouldBeNull()
            row.endReason.shouldBeNull()
            row.recordedDurationMicros.shouldBeNull()
            row.deviceModel shouldBe "samsung SM-X620"
            row.appVersionCode shouldBe 3
            row.linkMode shouldBe StrengthLinkMode.LIVE
            row.registryState shouldBe StrengthRegistryState.PROVISIONAL
            row.definitiveAt.shouldBeNull()
            row.analyzerId.shouldBeNull()
            row.uploadState shouldBe StrengthUploadState.PENDING
            row.uploadAttempts shouldBe 0
            row.liveGapCount shouldBe 0
            row.unreliable.shouldBeFalse()
            row.videoFileName shouldBe "s1.lfz"
            row.videoDeletedAt.shouldBeNull()
        }
    }

    "a la cámara se le pide lo de los ajustes coherentes, y la sesión congela lo que dio ella, no lo pedido" {
        runTest {
            val world = StrengthWorld()
            world.settings.state.value = StrengthPreferences(
                repDoubtThreshold = 5.0,
                maxRestDoubts = 40,
                videoLongSidePx = 720,
                videoShortSidePx = 1920,
                videoFps = 1_000,
                videoBitrateBps = 6_000_000,
            )
            world.camera.capture =
                CaptureFormat(widthPx = 720, heightPx = 1280, fps = 24, bitrateBps = 5_000_000, lens = "FRONT")
            world.start(DEVICE, backgroundScope)
            withClue("los lados cruzados se ordenan y los fps se acotan a 15–60 (StrengthLimits)") {
                world.camera.requests shouldContainExactly listOf(VideoRequest(1920, 720, 60, 6_000_000))
            }
            val config = world.sessions.row("s1").config
            config.repDoubtThreshold shouldBe 0.99
            config.maxRestDoubts shouldBe 10
            config.videoWidth shouldBe 720
            config.videoHeight shouldBe 1280
            config.videoFps shouldBe 24
            config.videoBitrateBps shouldBe 5_000_000
            config.cameraLens shouldBe "FRONT"
        }
    }

    "begin recibe la sesión, su fichero, su startedAt, sus discos congelados y la grabación; la cabecera, primero" {
        runTest {
            val world = StrengthWorld()
            val channel = world.liveChannel()
            val recording = world.start(DEVICE, backgroundScope)
            val begin = world.camera.begins.single()
            begin.sessionId shouldBe "s1"
            begin.fileName shouldBe "s1.lfz"
            begin.startedAt shouldBe world.sessions.row("s1").startedAt
            begin.rig shouldBe BarRig.of(world.sessions.row("s1").config)
            begin.listener shouldBeSameInstanceAs recording
            channel.sent.single().toList() shouldContainExactly world.files.bytesOf("s1.lfz").shouldNotBeNull().toList()
            world.recorder.active.value shouldBeSameInstanceAs recording
            world.recorder.activeSessionId shouldBe "s1"
            world.link.openedFor.single() shouldBe (LAN_PAIRING to "s1")
        }
    }

    "sin PC emparejado, o con una dirección que no es http de la red local, OFFLINE y sin abrir nada" {
        listOf(
            null,
            PcPairing(RemoteEndpoint("https", "192.168.1.20", 443), "t"),
            PcPairing(RemoteEndpoint("http", "8.8.8.8", 11435), "t"),
        ).forEach { pairing ->
            runTest {
                val world = StrengthWorld(pairing)
                val recording = world.start(DEVICE, backgroundScope)
                withClue("$pairing") {
                    world.sessions.row("s1").linkMode shouldBe StrengthLinkMode.OFFLINE
                    world.link.openedFor.shouldBeEmpty()
                    recording.status.value.link shouldBe LiveLinkState.OFFLINE
                }
            }
        }
    }

    "un PC que no saluda como el servicio de Lectio de esta versión con el token bueno no abre el directo (L4-4)" {
        listOf(
            REAL_PC_HELLO.copy(protocol = 2),
            REAL_PC_HELLO.copy(authorized = false),
            PcHello.NotLectio,
            PcHello.Unreachable,
            PcHello.NetworkRejected,
        ).forEach { hello ->
            runTest {
                val world = StrengthWorld()
                world.link.helloAnswer = hello
                world.liveChannel()
                val recording = world.start(DEVICE, backgroundScope)
                withClue("$hello: se graba sin directo, sin abrir nada") {
                    world.link.hellos shouldContainExactly listOf(LAN_PAIRING.endpoint to LAN_PAIRING.token)
                    world.link.openedFor.shouldBeEmpty()
                    world.sessions.row("s1").linkMode shouldBe StrengthLinkMode.OFFLINE
                    recording.status.value.link shouldBe LiveLinkState.OFFLINE
                }
                withClue("$hello: como con el PC apagado, lo vuelve a intentar cada 10 s, y saluda antes de cada uno") {
                    // Que el reintento llegue a esperar antes de mover el reloj: si no, su espera empieza ya pasada.
                    runCurrent()
                    world.timer.elapse(LiveRecording.RECONNECT_INTERVAL_MILLIS)
                    runCurrent()
                    world.link.hellos.size shouldBe 2
                    world.link.openedFor.shouldBeEmpty()
                    world.link.helloAnswer = REAL_PC_HELLO
                    world.timer.elapse(LiveRecording.RECONNECT_INTERVAL_MILLIS)
                    runCurrent()
                    world.link.openedFor.single() shouldBe (LAN_PAIRING to "s1")
                    world.camera.keyFrameRequests shouldBe 1
                }
            }
        }
    }

    "con el PC de pega se graba con directo, que es para lo que existe (L4-2, L4-4)" {
        runTest {
            val world = StrengthWorld()
            world.link.helloAnswer = REPLAY_PC_HELLO
            world.liveChannel()
            val recording = world.start(DEVICE, backgroundScope)
            world.link.openedFor.single() shouldBe (LAN_PAIRING to "s1")
            world.sessions.row("s1").linkMode shouldBe StrengthLinkMode.LIVE
            recording.status.value.link shouldBe LiveLinkState.SENDING
        }
    }

    "un directo que no se abre es OFFLINE, y su canal se cancela" {
        runTest {
            val world = StrengthWorld()
            val refused = world.liveChannel(LiveState.Failed("401", storageFull = false))
            world.start(DEVICE, backgroundScope)
            world.sessions.row("s1").linkMode shouldBe StrengthLinkMode.OFFLINE
            refused.cancelled.shouldBeTrue()
        }
    }

    "un directo que no se abre en 5 s tampoco cuelga «Grabar»: OFFLINE pasado ese tiempo, y se cancela" {
        runTest {
            val world = StrengthWorld()
            val slow = world.liveChannel(LiveState.Connecting)
            val started = async { world.start(DEVICE, backgroundScope) }
            runCurrent()
            world.timer.elapse(4_999)
            runCurrent()
            // Lo que espera no se cancela: si algo de aquí falla, el plazo tiene que vencer igual, o el test se cuelga.
            try {
                started.isCompleted.shouldBeFalse()
                world.recorder.activeSessionId shouldBe "s1"
                world.timer.elapse(1)
                runCurrent()
                withClue("a los 5 s justos ya ha empezado") { started.isCompleted.shouldBeTrue() }
            } finally {
                world.timer.elapse(600_000)
                runCurrent()
            }
            started.await().status.value.link shouldBe LiveLinkState.OFFLINE
            world.sessions.row("s1").linkMode shouldBe StrengthLinkMode.OFFLINE
            slow.cancelled.shouldBeTrue()
        }
    }

    "dos toques en «Grabar» dan la misma grabación: la cámara se prepara una vez y hay una sola fila" {
        runTest {
            val world = StrengthWorld()
            world.liveChannel()
            val first = world.start(DEVICE, backgroundScope)
            val second = world.start(DEVICE, backgroundScope)
            second shouldBeSameInstanceAs first
            world.camera.requests shouldHaveSize 1
            world.sessions.all() shouldHaveSize 1
        }
    }

    "la fila va antes que el fichero: mientras begin no vuelve, la sesión ya está y no se toma por interrumpida" {
        runTest {
            val world = StrengthWorld()
            world.liveChannel()
            val gate = CompletableDeferred<Unit>()
            world.camera.beginGate = gate
            val started = async { world.start(DEVICE, backgroundScope) }
            runCurrent()
            // begin espera sin poder cancelarse: si algo de aquí falla, hay que soltarlo igual, o el test se cuelga.
            try {
                world.sessions.row("s1").endedAt.shouldBeNull()
                world.recorder.active.value.shouldBeNull()
                world.recorder.activeSessionId shouldBe "s1"
                world.closeInterrupted(world.recorder.activeSessionId).shouldBeEmpty()
            } finally {
                gate.complete(Unit)
            }
            started.await()
            world.recorder.active.value.shouldNotBeNull()
        }
    }

    "si begin no puede escribir, se cierra en el acto, interrumpida por el almacenamiento y sin nada que subir" {
        runTest {
            val world = StrengthWorld()
            val channel = world.liveChannel()
            world.camera.beginFailure = IOException("no queda espacio")
            shouldThrow<IOException> { world.start(DEVICE, backgroundScope) }
            val row = world.sessions.row("s1")
            row.endedAt shouldBe T0
            row.endReason shouldBe StrengthEndReason.INTERRUPTED_STORAGE
            row.uploadState shouldBe StrengthUploadState.NOT_NEEDED
            row.recordedDurationMicros.shouldBeNull()
            channel.cancelled.shouldBeTrue()
            world.recorder.active.value.shouldBeNull()
            world.recorder.activeSessionId.shouldBeNull()
        }
    }

    "si en begin falla la cámara, la sesión se cierra como interrumpida por la cámara" {
        runTest {
            val world = StrengthWorld(pairing = null)
            world.camera.beginFailure = CameraUnavailableException("la frontal se desconectó")
            shouldThrow<CameraUnavailableException> { world.start(DEVICE, backgroundScope) }
            world.sessions.row("s1").endReason shouldBe StrengthEndReason.INTERRUPTED_CAMERA
            world.sessions.row("s1").uploadState shouldBe StrengthUploadState.NOT_NEEDED
        }
    }

    "si la cámara no se deja preparar, no se abre nada ni se escribe nada" {
        runTest {
            val world = StrengthWorld()
            world.camera.prepareFailure = CameraUnavailableException("sin cámara frontal")
            shouldThrow<CameraUnavailableException> { world.start(DEVICE, backgroundScope) }
            world.sessions.all().shouldBeEmpty()
            world.link.openedFor.shouldBeEmpty()
            world.camera.begins.shouldBeEmpty()
            world.recorder.activeSessionId.shouldBeNull()
        }
    }

    "si la fila no se puede escribir, no se empieza a grabar y el directo se cierra" {
        runTest {
            val world = StrengthWorld()
            val channel = world.liveChannel()
            world.sessions.createFailure = IOException("la base no se deja")
            shouldThrow<IOException> { world.start(DEVICE, backgroundScope) }
            world.camera.begins.shouldBeEmpty()
            channel.cancelled.shouldBeTrue()
            world.recorder.activeSessionId.shouldBeNull()
            withClue("la cámara desiste de lo preparado: si no, el encuadre se queda en negro hasta otro intento") {
                world.camera.abandons shouldBe 1
            }
        }
    }
})
