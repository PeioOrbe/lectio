package app.lectio.domain.strength

import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.CountingIds
import app.lectio.domain.fixedClock
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * Las sesiones que dejó abiertas la muerte del proceso (contrato de la capa B, §4.3 y §8.2): se cierran todas menos la
 * activa, como `INTERRUPTED_PROCESS`, con `endedAt` el momento en que se descubre, la duración del último fotograma
 * entero del fichero, y `PENDING` si el fichero tiene fotogramas, `NOT_NEEDED` si se lee y no tiene ninguno, o `LOST`
 * si no hay fichero o no se puede leer. Y las dudas que ya nadie va a preguntar (capa D, §4.3): las de las que cierra y
 * las de cualquier otra terminada que no sea la que todavía pregunta, a `UNANSWERED`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CloseInterruptedStrengthSessionsTest : StringSpec({
    val now = Instant.parse("2026-10-17T09:30:00Z")

    fun world(): Pair<FakeStrengthSessions, FakeFiles> = FakeStrengthSessions() to FakeFiles()

    /** El caso de uso sobre [sessions] y [files], sin ninguna grabación en el proceso y con la hora fija de [now]. */
    fun close(
        sessions: FakeStrengthSessions,
        files: FakeFiles,
    ): CloseInterruptedStrengthSessions {
        val recorder = StrengthRecorder(
            camera = FakeCamera(files),
            sessions = sessions,
            pairings = FakePairings(),
            link = FakePcLink(),
            monotonic = FakeMonotonic(),
            timer = TestTimer(),
            liveStore = FakeStrengthLiveStore(sessions),
            bodyWeights = FakeBodyWeights(),
            clock = fixedClock(now.toEpochMilli()),
            ids = CountingIds("id"),
        )
        return CloseInterruptedStrengthSessions(recorder, files, fixedClock(now.toEpochMilli()))
    }

    "una con fotogramas: interrumpida por el proceso, ahora, con la duración de su último fotograma y pendiente" {
        val (sessions, files) = world()
        sessions.put(baseSession("a"))
        files.put("a.lfz", lfzRecording("a", listOf(0, 33_333, 66_667, 100_000)))
        close(sessions, files)(activeSessionId = null) shouldContainExactly listOf("a")
        val row = sessions.row("a")
        row.endedAt shouldBe now
        row.endReason shouldBe StrengthEndReason.INTERRUPTED_PROCESS
        row.recordedDurationMicros shouldBe 100_000
        row.uploadState shouldBe StrengthUploadState.PENDING
    }

    "la activa no se toca: se está grabando, no está interrumpida" {
        val (sessions, files) = world()
        sessions.put(baseSession("activa"))
        sessions.put(baseSession("vieja"))
        files.put("activa.lfz", lfzRecording("activa", listOf(0, 33_333)))
        files.put("vieja.lfz", lfzRecording("vieja", listOf(0)))
        close(sessions, files)(activeSessionId = "activa") shouldContainExactly listOf("vieja")
        sessions.row("activa").endedAt.shouldBeNull()
        sessions.row("vieja").endedAt shouldBe now
    }

    "un fichero cortado a mitad de un registro vale hasta el último fotograma entero" {
        val (sessions, files) = world()
        sessions.put(baseSession("a"))
        val whole = lfzRecording("a", listOf(0, 33_333, 66_667))
        files.put("a.lfz", whole.copyOf(whole.size - 5) + ByteArray(300))
        close(sessions, files)(activeSessionId = null)
        sessions.row("a").recordedDurationMicros shouldBe 33_333
        sessions.row("a").uploadState shouldBe StrengthUploadState.PENDING
    }

    "sin fichero no hay grabación que subir: LOST, sin duración" {
        val (sessions, files) = world()
        sessions.put(baseSession("sin-fichero"))
        sessions.put(baseSession("sin-nombre").copy(videoFileName = null))
        close(sessions, files)(activeSessionId = null) shouldContainExactly listOf("sin-fichero", "sin-nombre")
        listOf("sin-fichero", "sin-nombre").forEach { id ->
            withClue(id) {
                sessions.row(id).uploadState shouldBe StrengthUploadState.LOST
                sessions.row(id).recordedDurationMicros.shouldBeNull()
                sessions.row(id).endReason shouldBe StrengthEndReason.INTERRUPTED_PROCESS
            }
        }
    }

    "un fichero que se lee y no tiene fotogramas no tiene nada que subir; uno con la cabecera rota está perdido" {
        val (sessions, files) = world()
        sessions.put(baseSession("solo-cabecera"))
        sessions.put(baseSession("rota"))
        files.put("solo-cabecera.lfz", lfzRecording("solo-cabecera", emptyList()))
        files.put("rota.lfz", "LFZ9".toByteArray() + lfzRecording("rota", listOf(0, 33_333)).drop(4))
        close(sessions, files)(activeSessionId = null)
        withClue("solo la cabecera: no se grabó nada, y nada se perdió") {
            sessions.row("solo-cabecera").uploadState shouldBe StrengthUploadState.NOT_NEEDED
            sessions.row("solo-cabecera").recordedDurationMicros.shouldBeNull()
        }
        withClue("la cabecera rota: lo que hubiera ya no se puede leer ni subir") {
            sessions.row("rota").uploadState shouldBe StrengthUploadState.LOST
            sessions.row("rota").recordedDurationMicros.shouldBeNull()
        }
    }

    // Desde la revisión de la fase (L5-3), la cerrada lleva su grabación: sin ella, pendiente de subir, pasaría a LOST.
    "las cerradas con su grabación no se tocan, y sin abiertas no hace nada" {
        val (sessions, files) = world()
        val closed = closedSession("cerrada")
        sessions.put(closed)
        files.put("cerrada.lfz", lfzRecording("cerrada", listOf(0, 33_333)))
        close(sessions, files)(activeSessionId = null).shouldBeEmpty()
        sessions.row("cerrada") shouldBe closed
        sessions.finishes.shouldBeEmpty()
    }

    "una cerrada pendiente de subir cuya grabación no está pasa a LOST, sin PC ni emparejamiento (L5-3)" {
        val (sessions, files) = world()
        // Restaurada en otra tableta: la copia trae la fila, y no la grabación ni el token.
        val restored = closedSession("restaurada").copy(
            uploadAttempts = 2,
            uploadLastError = UploadErrors.NETWORK,
            uploadLastAttemptAt = T0.plusSeconds(4_000),
        )
        val unnamed = closedSession("sin-nombre").copy(videoFileName = null)
        val withFile = closedSession("con-fichero")
        val uploaded = closedSession("subida").copy(uploadState = StrengthUploadState.DONE)
        val recording = baseSession("se-graba")
        listOf(restored, unnamed, withFile, uploaded, recording).forEach(sessions::put)
        files.put("con-fichero.lfz", lfzRecording("con-fichero", listOf(0, 33_333)))

        withClue("no cierra ninguna: las que pasan a perdidas ya estaban cerradas") {
            close(sessions, files)(activeSessionId = "se-graba").shouldBeEmpty()
        }

        withClue("como la subida sin fichero: los intentos como estaban, no_file y la hora de ahora") {
            sessions.row("restaurada") shouldBe restored.copy(
                uploadState = StrengthUploadState.LOST,
                uploadLastError = UploadErrors.NO_FILE,
                uploadLastAttemptAt = now,
            )
            sessions.row("sin-nombre").uploadState shouldBe StrengthUploadState.LOST
        }
        withClue("la que tiene su grabación, la que ya no espera subida y la que se graba, no se tocan") {
            sessions.row("con-fichero") shouldBe withFile
            sessions.row("subida") shouldBe uploaded
            sessions.row("se-graba") shouldBe recording
        }
    }

    "las dudas pendientes de las que cierra y de las terminadas, a UNANSWERED; las de la activa y la que pregunta, no" {
        runTest {
            val world = StrengthWorld()
            // La que todavía pregunta: una grabación de verdad, parada con sus dudas del final pendientes.
            val rig = liveRig(world)
            rig.pc(rep(4_000_000, confidence = 0.5))
            runCurrent()
            world.stop(rig.recording)
            world.recorder.lastStopped.value shouldBe rig.live
            val asking = rig.doubts()
            asking.map { it.outcome }.distinct() shouldContainExactly listOf(DoubtOutcome.PENDING)

            world.sessions.put(baseSession("interrumpida"))
            world.sessions.put(closedSession("vieja"))
            world.sessions.put(baseSession("activa"))
            world.files.put("interrumpida.lfz", lfzRecording("interrumpida", listOf(0, 33_333)))
            listOf("interrumpida", "vieja", "activa").forEach { world.liveStore.seedDoubt(pendingDoubt("d-$it", it)) }
            val answered = pendingDoubt("d-contestada", "vieja").copy(
                answer = "5",
                outcome = DoubtOutcome.CONFIRMED,
                askedAt = T0,
                answeredAt = T0,
            )
            world.liveStore.seedDoubt(answered)

            world.closeInterrupted(activeSessionId = "activa") shouldContainExactly listOf("interrumpida")

            withClue("la que se cerró y la que ya estaba terminada: nadie las va a preguntar") {
                listOf("d-interrumpida", "d-vieja").forEach { id ->
                    world.liveStore.doubt(id).outcome shouldBe DoubtOutcome.UNANSWERED
                    world.liveStore.doubt(id).answeredAt.shouldBeNull()
                }
            }
            withClue("la activa las pregunta en sus descansos, y la última parada al terminar") {
                world.liveStore.doubt("d-activa").outcome shouldBe DoubtOutcome.PENDING
                rig.doubts() shouldBe asking
            }
            withClue("una contestada no cambia nunca") { world.liveStore.doubt("d-contestada") shouldBe answered }
        }
    }

    "si la sesión en vivo que preguntaba ya no está, las dudas de su sesión ya no esperan a nadie" {
        runTest {
            val world = StrengthWorld()
            val rig = liveRig(world)
            rig.pc(rep(4_000_000, confidence = 0.5))
            runCurrent()
            world.stop(rig.recording)
            world.recorder.lastStopped.value?.cancel()
            runCurrent()
            world.recorder.lastStopped.value.shouldBeNull()
            world.closeInterrupted().shouldBeEmpty()
            rig.doubts().map { it.outcome }.distinct() shouldContainExactly listOf(DoubtOutcome.UNANSWERED)
        }
    }
})

/** Una duda del detector de la sesión [sessionId], pendiente y sin enseñar, de una serie que empezó a los 4 s. */
private fun pendingDoubt(
    id: String,
    sessionId: String,
): StrengthDoubtRecord = StrengthDoubtRecord(
    id = id,
    sessionId = sessionId,
    setId = "serie-de-$sessionId",
    setStartMicros = 4_000_000,
    kind = DoubtKind.REPS,
    raisedBy = DoubtRaisedBy.DETECTOR,
    moment = DoubtMoment.END,
    confidence = 0.55,
    detected = "5",
    answer = null,
    outcome = DoubtOutcome.PENDING,
    askedAt = null,
    answeredAt = null,
    reaskOf = null,
)
