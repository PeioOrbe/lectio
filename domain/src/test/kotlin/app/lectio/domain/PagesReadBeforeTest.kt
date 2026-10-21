package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant

/**
 * La sexta causa de exclusión (G676): una lectura medida de un trozo del que ya se habían leído palabras en páginas
 * antes de empezarla se guarda, pero queda fuera del análisis y del adaptativo. Aquí, la regla en sus dos cierres —el
 * de una sesión de un texto (`SessionLifecycle.finish`) y el de un paso de una sesión con plan (`closedIn`), con la
 * fila de la sesión detrás— y lo que deduce el paquete de investigación. Las puertas con las consultas de verdad, en
 * `PagesReadBeforeGatesTest` (`:data:sessions`).
 */
class PagesReadBeforeTest : StringSpec({

    "una lectura libre de un trozo ya empezado en páginas queda fuera del análisis y del adaptativo; las otras, no" {
        val sessions = FakeSessionRepository()
        val lifecycle = SessionLifecycle(sessions, fixedClock(2 * HOUR), CountingIds(), installedVersionCode = 1)
        // en páginas: «c1» antes de medirlo y «c3» después de empezar a medirlo
        sessions.pagesRead("pag1", segmentId = "c1", endedAtMillis = 10 * MINUTE)
        val before = sessions.opened("antes", segmentId = "c1")
        val elsewhere = sessions.opened("otro", segmentId = "c2")
        val after = sessions.opened("despues", segmentId = "c3")
        sessions.pagesRead("pag3", "c3", endedAtMillis = HOUR + 10 * MINUTE, startedAtMillis = HOUR + MINUTE)

        val closedBefore = lifecycle.finish(before, completed = true)
        val closedElsewhere = lifecycle.finish(elsewhere, completed = true)
        val closedAfter = lifecycle.finish(after, completed = true)

        withClue("la sexta causa, con las otras cinco en regla: completa, timing válido, bien extraída, sin ahorro") {
            closedBefore.excludedFromAnalysis shouldBe true
            sessions.step("antes", 0).shouldNotBeNull().excludedFromAnalysis shouldBe true
        }
        withClue("controles: otro trozo del libro, y el mismo trozo leído en páginas después de empezar a medirlo") {
            closedElsewhere.excludedFromAnalysis shouldBe false
            closedAfter.excludedFromAnalysis shouldBe false
        }
        withClue("el adaptativo no la observa aunque llegue con comprensión; la de control, sí") {
            sessions.measuredStep(closedBefore).isMeasuredIn(closedBefore) shouldBe false
            sessions.measuredStep(closedElsewhere).isMeasuredIn(closedElsewhere) shouldBe true
        }
        withClue("el paquete de investigación deduce lo mismo, solo de los pasos y los fragmentos") {
            val steps = listOf("pag1", "antes", "otro", "despues", "pag3").flatMap { sessions.stepsOf(it) }
            readInPagesBeforeAmong(steps, sessions.blocks) shouldBe setOf("antes" to 0)
        }
    }

    "en una sesión con plan queda fuera el paso del trozo ya empezado, y con él la fila de la sesión" {
        val sessions = FakeSessionRepository()
        val clock = fixedClock(2 * HOUR)
        sessions.pagesRead("pag1", segmentId = "c1", endedAtMillis = 10 * MINUTE)
        val plan = TestRecords.session(PLAN, "t1", null, HOUR, completed = false, open = true)
            .copy(planKind = SessionPlanKind.FULL, textId = null)
        sessions.createWithSteps(plan, listOf(planStep(0, segmentId = "c1"), planStep(1, segmentId = "c2")))
        val complete = CompleteReadingStep(sessions, FakeTextRepository(), clock)

        val started = complete(PLAN, 0, completed = true)
        val fresh = complete(PLAN, 1, completed = true)
        val closed =
            SessionLifecycle(sessions, clock, CountingIds(), installedVersionCode = 1).finish(plan, completed = true)

        started.excludedFromAnalysis shouldBe true
        withClue("control: el paso de un trozo sin leer en páginas entra") {
            fresh.excludedFromAnalysis shouldBe false
        }
        withClue("la fila de la sesión, completa y válida, queda fuera por uno de sus pasos, como con la extracción") {
            closed.completed shouldBe true
            closed.excludedFromAnalysis shouldBe true
        }
    }
}) {
    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val PLAN = "plan"

        /** Una lectura en páginas de [segmentId] de «t1», abierta, con un fragmento de 12 palabras. */
        suspend fun FakeSessionRepository.pagesRead(
            id: String,
            segmentId: String,
            endedAtMillis: Long,
            startedAtMillis: Long = 0,
        ) {
            create(
                TestRecords.session(id, "t1", segmentId, startedAtMillis, completed = false, open = true)
                    .copy(mode = ReadingMode.COMFORT),
            )
            blocks += BlockRecord(
                id = "b-$id", sessionId = id, orderIndex = 0, kind = BlockKind.REAL_TEXT, mode = ReadingMode.COMFORT,
                startedAt = Instant.ofEpochMilli(startedAtMillis), endedAt = Instant.ofEpochMilli(endedAtMillis),
                nominalWpm = 0, achievedWpm = 0.0, wordsPresented = 12, charsPresented = 60, syllablesPresented = 24,
                itemsPresented = 0, activeMillis = 60_000, nominalMillis = 0, backtrackCount = 0,
                timingErrorMeanNanos = 0, timingJitterP95Nanos = 0, timingValid = true, timingErrorSignedNanos = 0,
                timingEventCount = 0, comprehension = null, comprehensionCorrected = null, accuracy = null,
                startWordIndex = 0, endWordIndex = 11, stepIndex = SessionStepRecord.MIRROR_STEP,
            )
        }

        /** Una lectura libre en RSVP de [segmentId] de «t1», abierta a la hora. */
        suspend fun FakeSessionRepository.opened(
            id: String,
            segmentId: String,
        ): SessionRecord = TestRecords.session(id, "t1", segmentId, HOUR, completed = false, open = true)
            .also { create(it) }

        /** El paso 0 de [session] con la comprensión que le pondrían sus preguntas. */
        suspend fun FakeSessionRepository.measuredStep(session: SessionRecord): SessionStepRecord =
            step(session.id, 0).shouldNotBeNull().copy(comprehension = 0.8, comprehensionCorrected = 0.7)

        /** Un paso de lectura en RSVP de [segmentId] de «t1», empezado a la hora y sin cerrar. */
        fun planStep(
            index: Int,
            segmentId: String,
        ) = SessionStepRecord(
            sessionId = PLAN,
            stepIndex = index,
            kind = BlockKind.RSVP,
            mode = ReadingMode.RSVP,
            textId = "t1",
            segmentId = segmentId,
            config = TestRecords.session(PLAN, "t1", segmentId, HOUR, completed = false).config,
            startedAt = Instant.ofEpochMilli(HOUR),
        )
    }
}
