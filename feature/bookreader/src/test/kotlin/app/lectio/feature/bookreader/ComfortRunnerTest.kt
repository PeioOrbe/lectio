package app.lectio.feature.bookreader

import app.lectio.core.model.ComfortPreferences
import app.lectio.core.ui.reading.ReadingStopwatch
import app.lectio.domain.ComfortEffect
import app.lectio.domain.ComfortPresentation
import app.lectio.domain.SessionLifecycle
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async

/**
 * El ejecutor de la sesión cómoda ([ComfortRunner]) y el tiempo activo del lector ([ReadingClock]), con la tanda de
 * verdad (`ComfortSitting`) sobre los dobles de [ComfortReaderRig] (capas-cd §3 «El ejecutor» y «Sin tracker»):
 *
 * - lo pedido se escribe en orden, y [ComfortRunner.drain] no vuelve hasta que está escrito: con una base que tarda
 *   (`RigSessions.gate`), porque con los dobles en memoria todo queda escrito antes de mirar, y un `drain` que no
 *   esperase nada pasaría igual;
 * - una sesión que caducó estando fuera se dice una sola vez, como run perdido;
 * - cerrado, no admite más tareas y no se queda esperando;
 * - las ausencias son un conjunto: el cronómetro se para con la primera y vuelve con la última (G585).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ComfortRunnerTest : StringSpec({
    "lo pedido se escribe en orden, y drain no vuelve hasta que está escrito" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val reports = mutableListOf<RunnerReport>()
            val runner = rig.runnerFor(text.id, reports)
            // la base tarda: guardar el fragmento espera a que el test la deje seguir
            val gate = CompletableDeferred<Unit>()
            rig.sessions.gate = gate

            runner.submit(
                listOf(
                    ComfortEffect.Open(RUN, 0, 0),
                    ComfortEffect.Save(RUN, 0, 0, LAST_WORD, NANOS),
                    ComfortEffect.Finish(RUN, completed = false, continuedToEnd = false),
                ),
                PRESENTATION,
                rig.device,
            )
            val drained = async { runner.drain() }
            rig.sessions.all.shouldBeEmpty()
            rig.settle()

            withClue("con el fragmento a medio escribir, drain sigue esperando y la sesión sigue abierta") {
                drained.isCompleted shouldBe false
                rig.sessions.blocks.shouldBeEmpty()
                rig.sessions.all.single().isOpen shouldBe true
            }
            gate.complete(Unit)
            rig.settle()

            drained.isCompleted shouldBe true
            val session = rig.sessions.all.single()
            session.isOpen shouldBe false
            rig.sessions.blocks.single().endWordIndex shouldBe LAST_WORD
            val report = reports.single()
            report.lapsed.shouldBeEmpty()
            report.saved shouldBe true
            report.sittingId shouldBe session.id
            report.openSessionId shouldBe null
        }
    }

    "una sesión que caducó estando fuera se dice una vez como run perdido, y la tanda la olvida" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val reports = mutableListOf<RunnerReport>()
            val runner = rig.runnerFor(text.id, reports)
            runner.submit(
                listOf(ComfortEffect.Open(RUN, 0, 0), ComfortEffect.Save(RUN, 0, 0, LAST_WORD, NANOS)),
                PRESENTATION,
                rig.device,
            )
            rig.settle()
            reports.single().openSessionId.shouldNotBeNull()

            rig.clock.advance(SessionLifecycle.RESUME_WINDOW.plus(Duration.ofMinutes(1)))
            runner.checkStillOpen()
            runner.checkStillOpen()
            rig.settle()

            reports.drop(1).map { it.lapsed } shouldContainExactly listOf(listOf(RUN), emptyList())
            reports.last().openSessionId shouldBe null
            rig.sessions.all.single().isOpen shouldBe false
        }
    }

    "cerrado, no admite más tareas ni se queda esperando a nada" {
        comfortReaderTest { rig ->
            val text = rig.importBook()
            val reports = mutableListOf<RunnerReport>()
            val runner = rig.runnerFor(text.id, reports)

            runner.close()
            runner.submit(
                listOf(ComfortEffect.Open(RUN, 0, 0), ComfortEffect.Save(RUN, 0, 0, LAST_WORD, NANOS)),
                PRESENTATION,
                rig.device,
            )
            val drained = async { runner.drain() }
            rig.settle()

            drained.isCompleted shouldBe true
            reports.shouldBeEmpty()
            rig.sessions.all.shouldBeEmpty()
        }
    }

    "las ausencias son un conjunto: el cronómetro se para con la primera y vuelve a contar con la última" {
        var now = START
        val clock = ReadingClock(ReadingStopwatch { now })
        clock.now() shouldBe 0L

        clock.away(Absence.BACKGROUND)
        clock.startOnce()
        now += SECOND
        withClue("se aterrizó ausente: no cuenta") { clock.now() shouldBe 0L }

        clock.away(Absence.SHEET)
        clock.back(Absence.BACKGROUND)
        now += SECOND
        withClue("queda un panel abierto: sigue sin contar") { clock.now() shouldBe 0L }

        clock.back(Absence.SHEET)
        now += SECOND
        clock.now() shouldBe SECOND

        clock.away(Absence.UNFOCUSED)
        clock.away(Absence.UNFOCUSED)
        now += SECOND
        clock.back(Absence.UNFOCUSED)
        now += SECOND
        clock.now() shouldBe 2 * SECOND

        clock.startOnce()
        withClue("arrancar otra vez no lo pone a cero") { clock.now() shouldBe 2 * SECOND }
    }
})

/** Un ejecutor sobre una tanda nueva del texto [textId], con el despachador del test; apunta lo que dice. */
private suspend fun ComfortReaderRig.runnerFor(
    textId: String,
    reports: MutableList<RunnerReport>,
): ComfortRunner {
    val sitting = comfort.sittingFor(textId, book(textId).words, null)
    return ComfortRunner(sitting, testDispatcher()) { reports += it }
}

private const val RUN = 1L
private const val LAST_WORD = 9
private const val NANOS = 5_000_000_000L
private const val START = 7_000_000_000L
private const val SECOND = 1_000_000_000L

private val PRESENTATION = ComfortPresentation(ComfortPreferences(), ComfortReaderRig.MARGIN_DP)
