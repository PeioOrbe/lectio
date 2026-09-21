package app.lectio.domain

import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionRecord
import app.lectio.engine.adaptive.AdjustmentReason
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant
import kotlinx.coroutines.test.runTest

/**
 * El barrido de pendientes (docs/04 §6, fase 5): en orden de `startedAt`, idempotente, con el límite
 * de `before`, y sin las sesiones que no tienen bucket ni las abiertas.
 */
class ApplyPendingOutcomesTest : StringSpec({

    class Harness {
        val adaptive = FakeAdaptiveRepository()
        val sessions = FakeSessionRepository(adaptive)
        val apply = ApplySessionOutcome(
            sessions, FakeQuestionRepository(), adaptive, FakeFatigueRepository(), FakeLevelRepository(),
            FakeProfileRepository(), FakeSettingsRepository(), fixedClock(2_000_000_000), CountingIds("u"),
        )
        val pending = ApplyPendingOutcomes(sessions, apply)

        /** Una sesión cerrada, sin medir, empezada en [startedAtMillis]; en [mode]. */
        suspend fun closed(
            id: String,
            startedAtMillis: Long,
            mode: ReadingMode = ReadingMode.RSVP,
            open: Boolean = false,
        ): SessionRecord = TestRecords.session(id, "t1", null, startedAtMillis, completed = true, open = open)
            .copy(mode = mode)
            .also { sessions.create(it) }

        /** Las sesiones que dejaron ajuste, en el orden en que lo dejaron. */
        fun applied(): List<String> = adaptive.allUpdates().map { it.sessionId }
    }

    "aplica las cerradas sin ajuste en orden de startedAt, no en el de creación" {
        runTest {
            val h = Harness()
            h.closed("tercera", 3_000)
            h.closed("primera", 1_000)
            h.closed("segunda", 2_000)

            h.pending() shouldContainExactly listOf("primera", "segunda", "tercera")
            h.applied() shouldContainExactly listOf("primera", "segunda", "tercera")
            withClue("cada una sin medir: NOT_MEASURED, y el objetivo parte de donde dejó la anterior") {
                h.adaptive.allUpdates().map { it.reason }.distinct() shouldContainExactly
                    listOf(AdjustmentReason.NOT_MEASURED.name)
            }
        }
    }

    "es idempotente: la segunda pasada no aplica nada y no deja un segundo ajuste" {
        runTest {
            val h = Harness()
            h.closed("a", 1_000)
            h.closed("b", 2_000)
            h.pending() shouldContainExactly listOf("a", "b")

            h.pending().shouldBeEmpty()
            h.applied() shouldContainExactly listOf("a", "b")
        }
    }

    "before deja fuera las empezadas en ese instante o después, y una pasada sin límite las recoge" {
        runTest {
            val h = Harness()
            h.closed("antes", 1_000)
            h.closed("enElLimite", 2_000)
            h.closed("despues", 3_000)

            h.pending(before = Instant.ofEpochMilli(2_000)) shouldContainExactly listOf("antes")
            h.applied() shouldContainExactly listOf("antes")
            h.pending() shouldContainExactly listOf("enElLimite", "despues")
        }
    }

    "una sesión sin familia de modo o abierta no entra: nunca dejará ajuste" {
        runTest {
            val h = Harness()
            h.closed("ejercicio", 1_000, mode = ReadingMode.PERIPHERAL_DRILL)
            h.closed("abierta", 2_000, open = true)
            h.closed("lectura", 3_000)

            h.pending() shouldContainExactly listOf("lectura")
            h.pending().shouldBeEmpty()
            h.applied() shouldContainExactly listOf("lectura")
        }
    }

    "upTo aplica las anteriores a la sesión, después ella, y devuelve lo suyo" {
        runTest {
            val h = Harness()
            h.closed("posterior", 4_000)
            h.closed("anterior", 1_000)
            val own = h.closed("propia", 3_000)

            val outcome = h.pending.upTo(own.id)

            outcome.adjustment.shouldNotBeNull().reason shouldBe AdjustmentReason.NOT_MEASURED
            withClue("la posterior espera: aplicarla antes que la propia desordenaría el historial") {
                h.applied() shouldContainExactly listOf("anterior", "propia")
            }
            h.pending() shouldContainExactly listOf("posterior")
        }
    }

    "upTo falla como ApplySessionOutcome con una sesión que no existe" {
        runTest {
            shouldThrow<IllegalArgumentException> { Harness().pending.upTo("no-existe") }
        }
    }
})
