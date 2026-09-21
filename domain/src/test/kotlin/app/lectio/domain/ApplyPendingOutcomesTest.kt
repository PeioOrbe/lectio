package app.lectio.domain

import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.FatigueReportRecord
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
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

/**
 * El barrido de pendientes (docs/04 §6, fase 5): en orden de `startedAt`, idempotente, con el límite
 * de `before`, y sin las sesiones que no tienen bucket ni las abiertas. Se detiene en la que falla y
 * dice cuál, y no parte una sesión si cancelan a quien barre. Y lo que lo obliga a correr solo donde
 * ningún cierre está en curso: lo que aplica ya no se rehace.
 */
class ApplyPendingOutcomesTest : StringSpec({

    /** [gate] detiene el cierre entre el ajuste y el perfil, que es la ventana que la cancelación no parte. */
    class Harness(gate: CommitGate? = null) {
        val adaptive = FakeAdaptiveRepository()
        val sessions = FakeSessionRepository(adaptive)
        val fatigue = FakeFatigueRepository()
        val profiles = FakeProfileRepository()
        val apply = ApplySessionOutcome(
            sessions, FakeQuestionRepository(), gate?.over(adaptive) ?: adaptive, fatigue, FakeLevelRepository(),
            profiles, FakeSettingsRepository(), fixedClock(2_000_000_000), CountingIds("u"),
        )
        val pending = ApplyPendingOutcomes(sessions, apply)

        /** El informe de fatiga de [sessionId], con la visual en [visual]: por encima de 7 suma a la racha. */
        suspend fun fatigued(
            sessionId: String,
            visual: Int,
        ) = fatigue.save(FatigueReportRecord(sessionId, visual, 5, null, null, null, null, Instant.EPOCH, 10))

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

    "upTo con la propia abierta falla como ApplySessionOutcome, y las anteriores quedan aplicadas" {
        runTest {
            val h = Harness()
            h.closed("anterior", 1_000)
            h.closed("abierta", 2_000, open = true)

            shouldThrow<IllegalStateException> { h.pending.upTo("abierta") }
            withClue("el barrido de las anteriores corre antes que la propia, y lo aplicado no se deshace") {
                h.applied() shouldContainExactly listOf("anterior")
            }
        }
    }

    "si una falla, el barrido se detiene en ella y dice cuál; las siguientes esperan, en orden" {
        runTest {
            val h = Harness()
            h.closed("primera", 1_000)
            // un perfil sin fila hace fallar a ApplySessionOutcome: un fallo determinista, como los de verdad
            val broken = h.closed("segunda", 2_000).copy(profileId = "sin-fila").also { h.sessions.update(it) }
            h.closed("tercera", 3_000)

            val failure = shouldThrow<PendingOutcomeException> { h.pending() }
            failure.sessionId shouldBe "segunda"
            failure.cause.shouldBeInstanceOf<IllegalStateException>()
            withClue("aplicar la tercera saltándose la segunda desordenaría el historial") {
                h.applied() shouldContainExactly listOf("primera")
            }

            h.sessions.update(broken.copy(profileId = SessionLifecycle.LOCAL_PROFILE))
            h.pending() shouldContainExactly listOf("segunda", "tercera")
        }
    }

    "upTo dice cuál de las anteriores lo bloquea, y no aplica la propia" {
        runTest {
            val h = Harness()
            h.closed("bloqueo", 1_000).copy(profileId = "sin-fila").also { h.sessions.update(it) }
            val own = h.closed("propia", 2_000)

            shouldThrow<PendingOutcomeException> { h.pending.upTo(own.id) }.sessionId shouldBe "bloqueo"
            h.applied().shouldBeEmpty()
        }
    }

    "cancelar a quien barre no parte una sesión: la que estaba en curso acaba con su perfil, la siguiente espera" {
        runTest {
            val gate = CommitGate()
            val h = Harness(gate)
            h.closed("a", 1_000)
            h.fatigued("a", visual = 9)
            h.closed("b", 2_000)

            val sweep = launch { h.pending() }
            gate.committed.await()
            sweep.cancel()
            gate.release.complete(Unit)
            sweep.join()

            withClue("el ajuste de «a» se guardó antes de cancelar; su racha va al perfil después, y no se pierde") {
                h.profiles.local().fatigueStreak shouldBe 1
            }
            h.applied() shouldContainExactly listOf("a")
            withClue("entre sesiones sí se atiende la cancelación: «b» espera al barrido siguiente") {
                h.pending() shouldContainExactly listOf("b")
            }
        }
    }

    "con la fatiga guardada, upTo aplica la sesión con ella: la racha se mueve" {
        runTest {
            val h = Harness()
            val own = h.closed("propia", 1_000)
            h.fatigued(own.id, visual = 9)

            h.pending.upTo(own.id).profile.fatigueStreak shouldBe 1
        }
    }

    "un barrido con el cierre en curso aplica la sesión sin su fatiga, y el resumen ya no la recoge" {
        // Por eso el barrido no corre al arrancar la app (KDoc de ApplyPendingOutcomes): tras una muerte
        // del proceso en la pantalla de fatiga, lo que se guarda después de un barrido llega tarde para siempre.
        runTest {
            val h = Harness()
            val own = h.closed("propia", 1_000)
            h.pending() shouldContainExactly listOf("propia")
            h.fatigued(own.id, visual = 9)

            val outcome = h.pending.upTo(own.id)
            withClue("upTo devuelve la fila guardada, sin recalcular: la fatiga no entra en la racha") {
                outcome.profile.fatigueStreak shouldBe 0
                h.applied() shouldContainExactly listOf("propia")
            }
        }
    }
})

/**
 * Un [AdaptiveRepository] que se para justo después de guardar el ajuste y el estado, antes de que
 * [ApplySessionOutcome] actualice el perfil: avisa en [committed] y espera a [release].
 */
private class CommitGate {
    val committed = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()

    fun over(inner: FakeAdaptiveRepository): AdaptiveRepository = object : AdaptiveRepository by inner {
        override suspend fun commit(
            state: AdaptiveStateRecord,
            update: AdaptiveUpdateRecord,
        ) {
            inner.commit(state, update)
            committed.complete(Unit)
            release.await()
        }
    }
}
