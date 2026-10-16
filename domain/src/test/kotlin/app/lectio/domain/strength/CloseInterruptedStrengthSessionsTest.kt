package app.lectio.domain.strength

import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.fixedClock
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant

/**
 * Las sesiones que dejó abiertas la muerte del proceso (contrato de la capa B, §4.3 y §8.2): se cierran todas menos la
 * activa, como `INTERRUPTED_PROCESS`, con `endedAt` el momento en que se descubre, la duración del último fotograma
 * entero del fichero, y `PENDING` si el fichero tiene fotogramas, `NOT_NEEDED` si se lee y no tiene ninguno, o `LOST`
 * si no hay fichero o no se puede leer.
 */
class CloseInterruptedStrengthSessionsTest : StringSpec({
    val now = Instant.parse("2026-10-17T09:30:00Z")

    fun world(): Pair<FakeStrengthSessions, FakeFiles> = FakeStrengthSessions() to FakeFiles()

    fun close(
        sessions: FakeStrengthSessions,
        files: FakeFiles,
    ) = CloseInterruptedStrengthSessions(sessions, files, fixedClock(now.toEpochMilli()))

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

    "las cerradas no se tocan, y sin abiertas no hace nada" {
        val (sessions, files) = world()
        val closed = closedSession("cerrada")
        sessions.put(closed)
        close(sessions, files)(activeSessionId = null).shouldBeEmpty()
        sessions.row("cerrada") shouldBe closed
        sessions.finishes.shouldBeEmpty()
    }
})
