package app.lectio.domain.strength

import app.lectio.core.model.RemoteEndpoint
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.MutableClock
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import java.io.ByteArrayOutputStream
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * Subir la grabación entera (contrato de la capa B, §4.4; G747; `pc/fuerza/protocol.md` §2.3): reanudar desde lo que
 * tiene el PC, en trozos con su `offset`; el `409` que se resuelve y el que persiste; el `422`, que deja el PC a 0 y la
 * subida para empezar de nuevo; `DONE` con el `200`; los intentos contados; una subida a la vez con un solo progreso.
 *
 * El PC de mentira guarda lo que recibe como el de verdad, así que «subida» quiere decir que tiene el fichero entero.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UploadPendingRecordingTest : StringSpec({

    /** Una sesión cerrada y pendiente, `u1`, con su grabación: cabecera, configuración y cuatro fotogramas. */
    class Rig(
        chunkBytes: Int = 64,
        pairing: PcPairing? = LAN_PAIRING,
    ) {
        val sessions = FakeStrengthSessions()
        val files = FakeFiles()
        val link = FakePcLink()
        val clock = MutableClock(T0)
        val upload = UploadPendingRecording(sessions, files, FakePairings(pairing), link, clock, chunkBytes)
        val file = lfzRecording("u1", listOf(0, 33_333, 66_667, 100_000))

        init {
            sessions.put(closedSession("u1"))
            files.put("u1.lfz", file)
        }

        val row get() = sessions.row("u1")

        /** Lo que el PC ya tiene de `u1`: los [count] primeros bytes del fichero. */
        fun pcHas(count: Int) {
            link.stored["u1"] = ByteArrayOutputStream().apply { write(file, 0, count) }
        }
    }

    "de cero, en trozos del tamaño pedido, y con complete el tamaño y el SHA-256 del fichero: DONE" {
        val rig = Rig(chunkBytes = 100)
        rig.clock.advance(Duration.ofHours(2))
        rig.upload("u1") shouldBe UploadOutcome.Uploaded
        rig.link.storedBytes("u1").toList() shouldContainExactly rig.file.toList()
        val offsets = (0 until rig.file.size step 100).map { it.toLong() }
        rig.link.puts.map { it.offset } shouldContainExactly offsets
        rig.link.puts.map { it.size } shouldContainExactly offsets.map { minOf(100L, rig.file.size - it).toInt() }
        rig.link.completes shouldContainExactly listOf(rig.file.size.toLong() to sha256Hex(rig.file))
        rig.row.uploadState shouldBe StrengthUploadState.DONE
        rig.row.uploadAttempts shouldBe 1
        rig.row.uploadLastError.shouldBeNull()
        rig.row.uploadLastAttemptAt shouldBe T0.plus(Duration.ofHours(2))
    }

    "cualquier tamaño de trozo deja en el PC el fichero entero, byte a byte, sin pasarse del trozo" {
        checkAll(100, Arb.int(1..600)) { chunk ->
            val rig = Rig(chunkBytes = chunk)
            rig.upload("u1") shouldBe UploadOutcome.Uploaded
            rig.link.storedBytes("u1").toList() shouldContainExactly rig.file.toList()
            rig.link.puts.all { it.size <= chunk } shouldBe true
        }
    }

    "se reanuda desde lo que dice tener el PC, sin volver a mandar nada de eso" {
        val rig = Rig(chunkBytes = 64)
        rig.pcHas(150)
        rig.upload("u1") shouldBe UploadOutcome.Uploaded
        rig.link.puts.first().offset shouldBe 150
        rig.files.reads.first() shouldBe (150L to 64)
        rig.link.storedBytes("u1").toList() shouldContainExactly rig.file.toList()
    }

    "un 409 dice lo que tiene el PC de verdad, y se sigue desde ahí" {
        val rig = Rig(chunkBytes = 64)
        rig.pcHas(200)
        rig.link.staleAnswer = 100
        rig.upload("u1") shouldBe UploadOutcome.Uploaded
        rig.link.puts.map { it.offset }.take(3) shouldContainExactly listOf(100L, 200L, 264L)
        rig.link.storedBytes("u1").toList() shouldContainExactly rig.file.toList()
        rig.row.uploadAttempts shouldBe 1
    }

    "un 409 que repite lo mismo es persistente: el intento acaba PENDING con su código, sin complete" {
        val rig = Rig(chunkBytes = 64)
        rig.link.putScript += UploadResult.Conflict(received = 128)
        rig.link.putScript += UploadResult.Conflict(received = 128)
        rig.upload("u1") shouldBe UploadOutcome.Failed(UploadErrors.CONFLICT)
        rig.link.puts.map { it.offset } shouldContainExactly listOf(0L, 128L)
        rig.link.completes.shouldBeEmpty()
        rig.row.uploadState shouldBe StrengthUploadState.PENDING
        rig.row.uploadAttempts shouldBe 1
        rig.row.uploadLastError shouldBe "conflict"
    }

    "un 200 que no avanza no se repite para siempre: es un conflicto" {
        val rig = Rig(chunkBytes = 64)
        rig.link.putScript += UploadResult.Received(bytes = 0)
        rig.upload("u1") shouldBe UploadOutcome.Failed(UploadErrors.CONFLICT)
        rig.link.puts.size shouldBe 1
    }

    "un 422: el PC truncó, el intento cuenta con su código, y el siguiente empieza de 0 y acaba DONE" {
        val rig = Rig(chunkBytes = 128)
        // El PC tiene un principio que no es el de este fichero: el tamaño acabará cuadrando, el SHA-256 no.
        rig.link.stored["u1"] = ByteArrayOutputStream().apply { write(ByteArray(100) { 7 }) }
        rig.upload("u1") shouldBe UploadOutcome.Failed(UploadErrors.MISMATCH)
        rig.row.uploadState shouldBe StrengthUploadState.PENDING
        rig.row.uploadAttempts shouldBe 1
        rig.row.uploadLastError shouldBe "mismatch"
        rig.link.storedBytes("u1").size shouldBe 0
        rig.link.puts.clear()

        rig.upload("u1") shouldBe UploadOutcome.Uploaded
        rig.link.puts.first().offset shouldBe 0
        rig.link.storedBytes("u1").toList() shouldContainExactly rig.file.toList()
        rig.row.uploadState shouldBe StrengthUploadState.DONE
        rig.row.uploadAttempts shouldBe 2
        rig.row.uploadLastError.shouldBeNull()
    }

    "sin red al preguntar: PENDING, el intento contado y nada mandado" {
        val rig = Rig()
        rig.link.unreachable = true
        rig.upload("u1") shouldBe UploadOutcome.Failed(UploadErrors.NETWORK)
        rig.link.puts.shouldBeEmpty()
        rig.row.uploadState shouldBe StrengthUploadState.PENDING
        rig.row.uploadAttempts shouldBe 1
        rig.row.uploadLastError shouldBe "network"
        rig.row.uploadLastAttemptAt shouldBe T0
    }

    "un corte a mitad: PENDING, y la siguiente vuelve a preguntar y sigue desde lo que llegó" {
        val rig = Rig(chunkBytes = 64)
        rig.pcHas(64)
        rig.link.putScript += UploadResult.Failed("se cortó")
        rig.upload("u1") shouldBe UploadOutcome.Failed(UploadErrors.NETWORK)
        rig.row.uploadAttempts shouldBe 1

        rig.upload("u1") shouldBe UploadOutcome.Uploaded
        val offsets = (64 until rig.file.size step 64).map { it.toLong() }
        rig.link.puts.map { it.offset } shouldContainExactly listOf(64L) + offsets
        rig.row.uploadAttempts shouldBe 2
    }

    "complete sin red: PENDING con el intento contado, y el PC no trunca nada" {
        val rig = Rig(chunkBytes = 1_000)
        rig.link.completeFails = true
        rig.upload("u1") shouldBe UploadOutcome.Failed(UploadErrors.NETWORK)
        rig.row.uploadState shouldBe StrengthUploadState.PENDING
        rig.row.uploadAttempts shouldBe 1
        rig.link.storedBytes("u1").size shouldBe rig.file.size
    }

    "una subida a la vez: la segunda espera a la primera, la encuentra hecha y no manda nada; un solo progreso" {
        runTest {
            val rig = Rig(chunkBytes = 100)
            val gate = CompletableDeferred<Unit>()
            rig.link.putGate = gate
            val first = async { rig.upload("u1") }
            runCurrent()
            rig.upload.progress.value shouldBe UploadProgress("u1", sentBytes = 0, totalBytes = rig.file.size.toLong())
            val second = async { rig.upload("u1") }
            runCurrent()
            rig.link.puts.size shouldBe 1
            second.isCompleted.shouldBeFalse()
            gate.complete(Unit)
            first.await() shouldBe UploadOutcome.Uploaded
            second.await() shouldBe UploadOutcome.NotAttempted(UploadSkip.NOT_PENDING)
            rig.link.puts.size shouldBe (rig.file.size + 99) / 100
            rig.row.uploadAttempts shouldBe 1
            rig.upload.progress.value.shouldBeNull()
        }
    }

    "el progreso dice cuánto tiene el PC de cuánto, y vuelve a nada al acabar" {
        runTest {
            val rig = Rig(chunkBytes = 200)
            rig.pcHas(50)
            val gate = CompletableDeferred<Unit>()
            rig.link.putGate = gate
            val running = async { rig.upload("u1") }
            runCurrent()
            rig.upload.progress.value shouldBe UploadProgress("u1", 50, rig.file.size.toLong())
            gate.complete(Unit)
            running.await()
            rig.upload.progress.value.shouldBeNull()
        }
    }

    "sin fichero no hay nada que subir: LOST, sin intento y sin red" {
        val rig = Rig()
        rig.sessions.put(closedSession("sin-fichero"))
        rig.upload("sin-fichero") shouldBe UploadOutcome.Lost
        val row = rig.sessions.row("sin-fichero")
        row.uploadState shouldBe StrengthUploadState.LOST
        row.uploadAttempts shouldBe 0
        row.uploadLastError shouldBe "no_file"
        rig.link.puts.shouldBeEmpty()
        rig.link.completes.shouldBeEmpty()
    }

    "no se intenta, ni se escribe nada, sin PC en la red local, con la sesión abierta o si no está pendiente" {
        val notLocal = PcPairing(RemoteEndpoint("http", "8.8.8.8", 11435), "t")
        listOf(
            Triple(Rig(pairing = null), "u1", UploadSkip.NOT_PAIRED),
            Triple(Rig(pairing = notLocal), "u1", UploadSkip.NOT_PAIRED),
            Triple(Rig().apply { sessions.put(baseSession("abierta")) }, "abierta", UploadSkip.STILL_OPEN),
            Triple(
                Rig().apply { sessions.put(closedSession("hecha").copy(uploadState = StrengthUploadState.DONE)) },
                "hecha",
                UploadSkip.NOT_PENDING,
            ),
            Triple(
                Rig().apply { sessions.put(closedSession("ok").copy(uploadState = StrengthUploadState.NOT_NEEDED)) },
                "ok",
                UploadSkip.NOT_PENDING,
            ),
            Triple(Rig(), "no-existe", UploadSkip.NO_SESSION),
        ).forEach { (rig, id, reason) ->
            withClue("$id: $reason") {
                val before = rig.sessions.all()
                rig.upload(id) shouldBe UploadOutcome.NotAttempted(reason)
                rig.sessions.all() shouldBe before
                rig.link.puts.shouldBeEmpty()
            }
        }
    }

    "al PC de pega no se le sube nada aunque se lo pidan, ni a uno que no contesta como el de verdad (L4-2)" {
        listOf(
            REPLAY_PC_HELLO to UploadSkip.REPLAY,
            REAL_PC_HELLO.copy(authorized = false) to UploadSkip.PC_UNAVAILABLE,
            REAL_PC_HELLO.copy(protocol = 2) to UploadSkip.PC_UNAVAILABLE,
            PcHello.NotLectio to UploadSkip.PC_UNAVAILABLE,
            PcHello.Unreachable to UploadSkip.PC_UNAVAILABLE,
            PcHello.NetworkRejected to UploadSkip.PC_UNAVAILABLE,
        ).forEach { (hello, reason) ->
            val rig = Rig()
            rig.link.helloAnswer = hello
            withClue("$hello") {
                val before = rig.sessions.all()
                rig.upload("u1") shouldBe UploadOutcome.NotAttempted(reason)
                withClue("ni un intento contado, ni la sesión DONE en la carpeta del modo de prueba") {
                    rig.sessions.all() shouldBe before
                }
                rig.link.puts.shouldBeEmpty()
                rig.link.completes.shouldBeEmpty()
                rig.link.hellos.size shouldBe 1
            }
        }
        withClue("con el de verdad, sí: el saludo va antes que nada") {
            val rig = Rig()
            rig.upload("u1") shouldBe UploadOutcome.Uploaded
            rig.link.hellos shouldContainExactly listOf(LAN_PAIRING.endpoint to LAN_PAIRING.token)
            rig.row.uploadState shouldBe StrengthUploadState.DONE
        }
    }

    "el tamaño de un trozo, de fábrica, es 8 MiB: por debajo de los 64 que admite el protocolo" {
        UploadPendingRecording.CHUNK_BYTES shouldBe 8 * 1024 * 1024
    }
})
