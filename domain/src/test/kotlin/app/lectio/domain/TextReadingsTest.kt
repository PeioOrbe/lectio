package app.lectio.domain

import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.SessionPlanKind
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/**
 * Las lecturas de un texto para su ficha (fase 6): los pasos que lo leyeron, de cualquier sesión, y no
 * las filas de sesión que lo nombran —una sesión con plan no nombra texto en su fila—, con la clase de su
 * sesión, cuántos pasos tiene su plan y las respuestas inmediatas que puntuaron.
 */
class TextReadingsTest : StringSpec({

    "una lectura libre y los pasos de una completa que leyeron el texto, el más reciente primero" {
        runTest {
            val world = World()
            world.free(startedAtMillis = 1_000, comprehension = 0.83)
            world.plan()
            world.started(StepPlans.RSVP, atMillis = 2_000, comprehension = 0.66)
            world.started(StepPlans.RSVP_ORP, atMillis = 3_000, comprehension = null)

            val readings = world.readings("a")

            readings.map { it.step.sessionId to it.step.stepIndex } shouldBe listOf(
                StepPlans.SESSION to StepPlans.RSVP_ORP,
                StepPlans.SESSION to StepPlans.RSVP,
                "libre" to 0,
            )
            readings.map { it.planKind } shouldBe
                listOf(SessionPlanKind.FULL, SessionPlanKind.FULL, SessionPlanKind.READING)
            readings.map { it.stepCount } shouldBe listOf(StepPlans.steps().size, StepPlans.steps().size, 1)
            readings.last().step.comprehension shouldBe 0.83
        }
    }

    "las respuestas que puntúan se cuentan sin la trampa, y solo las de una lectura con comprensión" {
        runTest {
            val world = World()
            world.plan()
            world.started(StepPlans.RSVP, atMillis = 2_000, comprehension = 0.66)
            world.started(StepPlans.RSVP_ORP, atMillis = 3_000, comprehension = null)
            // tres que puntúan, dos acertadas, y la trampa acertada, que no cuenta
            world.answer(StepPlans.RSVP, correct = listOf(true, false, true), trapCorrect = true)
            world.answer(StepPlans.RSVP_ORP, correct = listOf(true, true, true), trapCorrect = true)

            val readings = world.readings("a").associateBy { it.step.stepIndex }

            readings.getValue(StepPlans.RSVP).scoredItems shouldBe 3
            readings.getValue(StepPlans.RSVP).correctItems shouldBe 2
            // sin comprensión escrita la lectura está «sin medir», tenga las respuestas que tenga
            readings.getValue(StepPlans.RSVP_ORP).scoredItems shouldBe 0
        }
    }

    "un paso que no empezó no es una lectura, y un texto que nadie leyó no tiene ninguna" {
        runTest {
            val world = World()
            world.plan()
            world.readings("a").shouldBeEmpty()
            world.readings("b").shouldBeEmpty()
        }
    }
}) {
    /** Las sesiones y las preguntas en memoria, con la completa de [StepPlans] sobre los textos a y b. */
    private class World {
        private val questions = FakeQuestionRepository()
        private val sessions = FakeSessionRepository(questions = questions)
        private var setCount = 0

        suspend fun free(
            startedAtMillis: Long,
            comprehension: Double,
        ) {
            val open = TestRecords.session("libre", "a", "a1", startedAtMillis, completed = false, open = true)
            sessions.create(open)
            sessions.update(
                open.copy(
                    endedAt = Instant.ofEpochMilli(startedAtMillis + 60_000),
                    completed = true,
                    comprehension = comprehension,
                ),
            )
        }

        suspend fun plan() = sessions.createWithSteps(StepPlans.session(), StepPlans.steps())

        suspend fun started(
            index: Int,
            atMillis: Long,
            comprehension: Double?,
        ) {
            val step = checkNotNull(sessions.step(StepPlans.SESSION, index))
            sessions.updateStep(
                step.copy(startedAt = Instant.ofEpochMilli(atMillis), completed = true, comprehension = comprehension),
            )
        }

        /** Las inmediatas de la lectura [index]: una por ítem que puntúa, con [correct], y la trampa. */
        suspend fun answer(
            index: Int,
            correct: List<Boolean>,
            trapCorrect: Boolean,
        ) {
            val stored = questions.persist(StepPlans.questionSet("h${setCount++}", scoring = correct.size), null)
            val outcomes = correct + trapCorrect
            questions.saveAnswers(
                stored.questions.zip(outcomes) { question, right ->
                    AnswerRecord(
                        sessionId = StepPlans.SESSION,
                        blockId = null,
                        questionId = question.id,
                        selectedIndex = 0,
                        isCorrect = right,
                        responseMillis = 1_000,
                        confidence = null,
                        delayBucket = DelayBucket.IMMEDIATE,
                        stepIndex = index,
                    )
                },
            )
        }

        suspend fun readings(textId: String): List<TextReading> =
            ObserveTextReadings(sessions, questions)(textId).first()
    }
}
