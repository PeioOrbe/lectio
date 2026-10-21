package app.lectio.domain.strength

import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthSetRecord
import app.lectio.core.model.StrengthUploadState
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * Ordenar lo de una sesión definitiva (contrato de la capa E, §3.3; G824), paso a paso: los clips —también los de las
 * que no eran una serie—, el borrado en el PC solo con todos, el de la tableta solo después; con `NoRecording` o algún
 * `missing`, nada borrado y la sesión a `PENDING`; nada mientras se graba, ni al empezar ni a mitad; «Grabar» la
 * cancela; y un fallo a mitad no deshace nada. Y lo que no se ordena nunca (revisión de la fase): una definitiva sin
 * ninguna serie (L1-3), ni nada con el modo de prueba delante (L4-2).
 *
 * El PC de mentira corta lo que se le pide salvo que se le diga otra cosa, y la base es la misma por los dos puertos.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TidyDefinitiveSessionsTest : StringSpec({

    /** Una tableta con la sesión definitiva `d1`, su grabación y las series que se le den. */
    fun world(
        vararg sets: StrengthSetRecord,
        upload: StrengthUploadState = StrengthUploadState.NOT_NEEDED,
    ): StrengthWorld = StrengthWorld().apply {
        sessions.put(definitiveSession("d1", upload))
        files.put("d1.lfz", lfzRecording("d1", listOf(0, 33_333)))
        sets.forEach(liveStore::seedSet)
    }

    fun StrengthWorld.row() = sessions.row("d1")

    fun StrengthWorld.set(orderIndex: Int) = liveStore.set("d1-$orderIndex")

    /** Nada borrado en ningún lado: ni la grabación del PC, ni la de la tableta, ni su marca. */
    fun StrengthWorld.nothingDeleted() {
        link.recordingDeletes.shouldBeEmpty()
        files.deletes.shouldBeEmpty()
        files.bytesOf("d1.lfz").shouldNotBeNull()
        row().videoDeletedAt.shouldBeNull()
    }

    // Cambia con la revisión de la fase (L1-3): la que no era una serie se quedaba sin clip, y su grabación se borraba;
    // pero «no era una serie» se corrige después desde el registro, y esa serie volvía a contar sin vídeo en ningún
    // sitio. Ahora se pide el suyo como el de cualquier otra.
    "los clips de las que no tienen, también la que no era una serie; el PC borra la suya, y después la tableta" {
        val world = world(
            strengthSet("d1", 0, clip = true),
            strengthSet("d1", 1),
            strengthSet("d1", 2, notASet = true),
            strengthSet("d1", 3),
        )
        world.clock.advance(Duration.ofDays(1))
        world.tidy() shouldBe TidyOutcome.Ran(mapOf("d1" to SessionTidy.DELETED))
        val asked = world.link.clipRequests.single()
        asked.first shouldBe "d1"
        asked.second.map { it.setId } shouldContainExactly listOf("d1-1", "d1-2", "d1-3")
        asked.second[2] shouldBe
            ClipRequest("d1-3", orderIndex = 3, startMicros = 360 * SECOND, endMicros = 380 * SECOND)
        world.set(1).clipName shouldBe "20261016_200000-serie-02.mp4"
        world.set(3).clipSha256 shouldBe clipFor(asked.second[2]).sha256
        withClue("la que no era una serie, con su clip: si se corrige después, tiene su vídeo") {
            world.set(2).clipName shouldBe "20261016_200000-serie-03.mp4"
        }
        world.link.recordingDeletes shouldContainExactly listOf("d1")
        world.files.deletes shouldContainExactly listOf("d1.lfz")
        world.files.bytesOf("d1.lfz").shouldBeNull()
        world.row().videoDeletedAt shouldBe T0.plus(Duration.ofDays(1))
        world.row().videoFileName shouldBe "d1.lfz"
        // Hecho: la próxima no tiene nada que ordenar, y no le pregunta nada al PC.
        world.link.hellos.clear()
        world.tidy() shouldBe TidyOutcome.NotRun(TidySkip.NOTHING_TO_DO)
        world.link.hellos.shouldBeEmpty()
    }

    "nunca borra la grabación de la tableta sin todos los clips: con cualquiera que falte, nada en ningún lado" {
        val all = listOf("d1-0", "d1-1", "d1-2")
        for (mask in 0 until 7) {
            val arrived = all.filterIndexed { index, _ -> mask and (1 shl index) != 0 }
            val world = world(strengthSet("d1", 0), strengthSet("d1", 1), strengthSet("d1", 2))
            world.link.clipsScript += ClipsResult.Cut(
                clips = cutAll(world.liveStore.setsOfSession("d1").map { ClipRequest(it.id, it.orderIndex, 0, 0) })
                    .clips
                    .filter { it.setId in arrived },
                missing = emptyList(),
            )
            withClue("llegaron $arrived") {
                world.tidy() shouldBe TidyOutcome.Ran(mapOf("d1" to SessionTidy.INCOMPLETE))
                world.nothingDeleted()
                world.row().uploadState shouldBe StrengthUploadState.NOT_NEEDED
                // Lo que llegó se queda: la próxima pide solo lo que falta.
                all.filter { world.liveStore.set(it).clipName != null } shouldContainExactly arrived
            }
        }
    }

    "manda lo escrito: si las series cambian mientras el PC corta, sus clips no están y no se borra nada" {
        val world = world(strengthSet("d1", 0), strengthSet("d1", 1))
        // La pasada del fichero sustituye las series a mitad del corte: los clips llegan para unas que ya no están.
        world.link.whileCutting = {
            world.liveStore.replaceSetsOf("d1", listOf(strengthSet("d1", 0).copy(id = "d1-0-nueva")))
        }
        world.tidy() shouldBe TidyOutcome.Ran(mapOf("d1" to SessionTidy.INCOMPLETE))
        world.nothingDeleted()

        world.link.whileCutting = {}
        world.tidy() shouldBe TidyOutcome.Ran(mapOf("d1" to SessionTidy.DELETED))
        world.link.clipRequests.last().second.map { it.setId } shouldContainExactly listOf("d1-0-nueva")
    }

    "el PC no confirma el borrado de la suya: la tableta guarda la suya, y la próxima lo vuelve a pedir" {
        val world = world(strengthSet("d1", 0))
        world.link.deletesRecording = false
        world.tidy() shouldBe TidyOutcome.Ran(mapOf("d1" to SessionTidy.FAILED))
        world.link.recordingDeletes shouldContainExactly listOf("d1")
        world.files.deletes.shouldBeEmpty()
        world.row().videoDeletedAt.shouldBeNull()

        world.link.deletesRecording = true
        world.tidy() shouldBe TidyOutcome.Ran(mapOf("d1" to SessionTidy.DELETED))
        world.link.clipRequests.size shouldBe 1
    }

    "NoRecording: nada borrado, y vuelve a PENDING con sus intentos como estaban; espera a la subida y luego corta" {
        val world = world(strengthSet("d1", 0), strengthSet("d1", 1), upload = StrengthUploadState.DONE)
        world.sessions.update("d1") { it.copy(uploadAttempts = 2, uploadLastAttemptAt = T0.plusSeconds(60)) }
        world.link.clipsScript += ClipsResult.NoRecording
        world.tidy() shouldBe TidyOutcome.Ran(mapOf("d1" to SessionTidy.REQUEUED))
        world.nothingDeleted()
        world.row().uploadState shouldBe StrengthUploadState.PENDING
        world.row().uploadAttempts shouldBe 2
        world.row().uploadLastAttemptAt shouldBe T0.plusSeconds(60)
        world.row().uploadLastError.shouldBeNull()

        // Mientras espera su subida no se vuelve a cortar: daría missing otra vez.
        world.tidy() shouldBe TidyOutcome.NotRun(TidySkip.NOTHING_TO_DO)
        world.link.clipRequests.size shouldBe 1

        // Subida y confirmada: la siguiente corta de ella y lo borra todo.
        world.sessions.setUpload("d1", StrengthUploadState.DONE, 3, null, T0.plusSeconds(120))
        world.tidy() shouldBe TidyOutcome.Ran(mapOf("d1" to SessionTidy.DELETED))
        world.files.bytesOf("d1.lfz").shouldBeNull()
    }

    "algún clip missing: los que llegaron se guardan, nada se borra y la sesión vuelve a PENDING" {
        val world = world(strengthSet("d1", 0), strengthSet("d1", 1), strengthSet("d1", 2))
        val requests = world.liveStore.setsOfSession("d1").map { ClipRequest(it.id, it.orderIndex, 0, 0) }
        world.link.clipsScript += ClipsResult.Cut(
            clips = cutAll(requests).clips.filter { it.setId != "d1-1" },
            missing = listOf("d1-1"),
        )
        world.tidy() shouldBe TidyOutcome.Ran(mapOf("d1" to SessionTidy.REQUEUED))
        world.nothingDeleted()
        world.row().uploadState shouldBe StrengthUploadState.PENDING
        world.set(0).clipName.shouldNotBeNull()
        world.set(1).clipName.shouldBeNull()
        world.set(2).clipName.shouldNotBeNull()
    }

    // Cambia de sentido con la revisión de la fase (L1-3). Una definitiva sin ninguna serie iba directa al borrado, y
    // una con solo las que no lo eran, sin pedir clips. Pero si el detector no vio nada —el usuario fuera de cuadro, la
    // cámara movida—, su grabación es lo único que queda de la sesión, y ninguna corrección puede añadirle series: no
    // se ordena. Y las que no eran una serie se pueden volver series desde el registro: piden su clip antes de borrar.
    "una definitiva sin ninguna serie no se ordena; una con solo las que no lo eran pide sus clips y después borra" {
        val empty = world()
        empty.tidy() shouldBe TidyOutcome.NotRun(TidySkip.NOTHING_TO_DO)
        withClue("ni se le pregunta al PC: no hay nada que ordenar") { empty.link.hellos.shouldBeEmpty() }
        empty.link.clipRequests.shouldBeEmpty()
        empty.nothingDeleted()

        val notSets = world(strengthSet("d1", 0, notASet = true))
        notSets.tidy() shouldBe TidyOutcome.Ran(mapOf("d1" to SessionTidy.DELETED))
        notSets.link.clipRequests.single().second.map { it.setId } shouldContainExactly listOf("d1-0")
        notSets.set(0).clipName shouldBe "20261016_200000-serie-01.mp4"
        notSets.files.bytesOf("d1.lfz").shouldBeNull()
    }

    "con el PC de pega delante no se pide ningún clip ni se borra nada, aunque lo pida quien no lo miró (L4-2)" {
        val world = world(strengthSet("d1", 0))
        world.link.helloAnswer = REPLAY_PC_HELLO
        world.tidy() shouldBe TidyOutcome.NotRun(TidySkip.REPLAY)
        world.link.clipRequests.shouldBeEmpty()
        world.nothingDeleted()
        world.set(0).clipName.shouldBeNull()

        withClue("con el de verdad, sí") {
            world.link.helloAnswer = REAL_PC_HELLO
            world.tidy() shouldBe TidyOutcome.Ran(mapOf("d1" to SessionTidy.DELETED))
        }
    }

    "no corre mientras se graba o se empieza a grabar: ni empieza, ni sigue" {
        val idle = world(strengthSet("d1", 0))
        idle.recorder.reserve("se-abre")
        idle.tidy() shouldBe TidyOutcome.NotRun(TidySkip.RECORDING)
        idle.link.hellos.shouldBeEmpty()
        idle.link.clipRequests.shouldBeEmpty()
        idle.nothingDeleted()

        // «Grabar» a mitad del corte: lo que llegó se guarda, y no se borra nada.
        val busy = world(strengthSet("d1", 0))
        busy.link.whileCutting = { busy.recorder.reserve("se-abre") }
        busy.tidy() shouldBe TidyOutcome.Cancelled
        busy.set(0).clipName.shouldNotBeNull()
        busy.nothingDeleted()

        busy.recorder.unreserve("se-abre")
        busy.tidy() shouldBe TidyOutcome.Ran(mapOf("d1" to SessionTidy.DELETED))
    }

    "«Grabar» la cancela: la pasada en curso se para donde está y la que esperaba no empieza; la siguiente, sí" {
        runTest {
            val world = world(strengthSet("d1", 0))
            val gate = CompletableDeferred<Unit>()
            world.link.whileCutting = { gate.await() }
            val running = async { world.tidy() }
            runCurrent()
            val waiting = async { world.tidy() }
            runCurrent()
            world.link.clipRequests.size shouldBe 1

            world.tidy.cancel()
            running.await() shouldBe TidyOutcome.Cancelled
            waiting.await() shouldBe TidyOutcome.Cancelled
            world.link.clipRequests.size shouldBe 1
            world.nothingDeleted()

            world.link.whileCutting = {}
            world.tidy() shouldBe TidyOutcome.Ran(mapOf("d1" to SessionTidy.DELETED))
        }
    }

    "un fallo a mitad no deshace nada, y la siguiente sigue desde ahí" {
        val world = world(strengthSet("d1", 0), strengthSet("d1", 1), strengthSet("d1", 2))
        world.history.failingSetClip = 2
        world.tidy() shouldBe TidyOutcome.Ran(mapOf("d1" to SessionTidy.FAILED))
        world.set(0).clipName.shouldNotBeNull()
        world.set(1).clipName.shouldBeNull()
        world.nothingDeleted()

        // Borrada en el PC y en la tableta, y la marca no se deja escribir: el borrado se queda hecho.
        world.history.failingSetClip = null
        world.history.failing = setOf("markVideoDeleted")
        world.tidy() shouldBe TidyOutcome.Ran(mapOf("d1" to SessionTidy.FAILED))
        world.link.clipRequests.last().second.map { it.setId } shouldContainExactly listOf("d1-1", "d1-2")
        world.files.bytesOf("d1.lfz").shouldBeNull()
        world.row().videoDeletedAt.shouldBeNull()

        // La siguiente no pide nada, el PC y la tableta dan por borrado lo que ya no está, y se apunta.
        world.history.failing = emptySet()
        world.tidy() shouldBe TidyOutcome.Ran(mapOf("d1" to SessionTidy.DELETED))
        world.link.clipRequests.size shouldBe 2
        world.row().videoDeletedAt.shouldNotBeNull()
    }

    "solo las definitivas con la subida hecha o sin hacer falta; sin PC que responda, nada" {
        val world = StrengthWorld()
        world.sessions.put(closedSession("provisional").copy(uploadState = StrengthUploadState.NOT_NEEDED))
        world.sessions.put(definitiveSession("pendiente", StrengthUploadState.PENDING))
        world.sessions.put(definitiveSession("perdida", StrengthUploadState.LOST))
        world.sessions.put(definitiveSession("borrada").copy(videoDeletedAt = T0))
        world.tidy() shouldBe TidyOutcome.NotRun(TidySkip.NOTHING_TO_DO)
        world.link.hellos.shouldBeEmpty()
        world.sessions.row("provisional").registryState shouldBe StrengthRegistryState.PROVISIONAL

        val unreachable = world(strengthSet("d1", 0))
        unreachable.link.helloAnswer = PcHello.Unreachable
        unreachable.tidy() shouldBe TidyOutcome.NotRun(TidySkip.PC_UNAVAILABLE)
        unreachable.link.clipRequests.shouldBeEmpty()
        unreachable.nothingDeleted()

        val unpaired = world(strengthSet("d1", 0)).apply { pairings.pairing = null }
        unpaired.tidy() shouldBe TidyOutcome.NotRun(TidySkip.NOT_PAIRED)
        unpaired.nothingDeleted()
    }
})
