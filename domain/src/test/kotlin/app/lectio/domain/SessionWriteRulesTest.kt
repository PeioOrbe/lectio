package app.lectio.domain

import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillTrialRecord
import app.lectio.core.model.DrillType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.UserPreferences
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant

/**
 * Lo que las escrituras de pasos y de pasadas tienen que cumplir ([SessionWriteRules]) y que los dobles
 * lo exigen igual que Room: si fueran más permisivos, un plan mal escrito en `:domain` pasaría sus tests
 * en verde y fallaría en el móvil al pulsar «Entrenar» (revisión de la tarea B, fase 6).
 */
class SessionWriteRulesTest : StringSpec({
    val config = SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null)
    val reading = TestRecords.session("s1", "t1", "g1", startedAtMillis = 1_000, completed = false, open = true)
    val full = reading.copy(id = "f", textId = null, segmentId = null, planKind = SessionPlanKind.FULL)

    // una lectura, sus dos preguntas inmediatas, la retención de una tercera y un ejercicio
    val plan = listOf(
        SessionStepRecord("f", 0, BlockKind.RSVP, ReadingMode.RSVP, textId = "t1", segmentId = "g1", config = config),
        SessionStepRecord(
            sessionId = "f", stepIndex = 1, kind = BlockKind.TEST, mode = ReadingMode.COMPREHENSION_TEST,
            aboutStepIndex = 0, delayBucket = DelayBucket.IMMEDIATE, questionCount = 2, questionSetId = "q",
            questionIds = listOf("q#0", "q#2"), config = config,
        ),
        SessionStepRecord(
            sessionId = "f",
            stepIndex = 2,
            kind = BlockKind.TEST,
            mode = ReadingMode.COMPREHENSION_TEST,
            aboutStepIndex = 0,
            delayBucket = DelayBucket.MIN_10,
            questionCount = 1,
            config = config,
        ),
        SessionStepRecord(
            sessionId = "f",
            stepIndex = 3,
            kind = BlockKind.VISUAL_FIELD,
            mode = ReadingMode.PERIPHERAL_DRILL,
            drillType = DrillType.VISUAL_FIELD,
            config = config,
        ),
    )
    val test = plan[1].copy(status = StepStatus.DONE, completedAt = Instant.ofEpochMilli(5_000))
    val read = plan[0].copy(comprehension = 0.5)
    val retention = plan[2].copy(questionSetId = "q", questionIds = listOf("q#1"))
    val drillDone = plan[3].copy(status = StepStatus.DONE, completed = true, accuracy = 0.5)

    fun answer(
        questionId: String,
        stepIndex: Int? = 0,
        delay: DelayBucket = DelayBucket.IMMEDIATE,
    ) = AnswerRecord("f", null, questionId, 0, true, 1_000, null, delay, stepIndex = stepIndex)

    fun block(
        id: String,
        sessionId: String,
        stepIndex: Int,
    ) = BlockRecord(
        id = id, sessionId = sessionId, orderIndex = 0, kind = BlockKind.RSVP, mode = ReadingMode.RSVP,
        startedAt = Instant.ofEpochMilli(1_000), endedAt = Instant.ofEpochMilli(2_000), nominalWpm = 300,
        achievedWpm = 290.0, wordsPresented = 10, charsPresented = 50, syllablesPresented = 20, itemsPresented = 10,
        activeMillis = 1_000, nominalMillis = 1_000, backtrackCount = 0, timingErrorMeanNanos = 0,
        timingJitterP95Nanos = 0, timingValid = true, timingErrorSignedNanos = 0, timingEventCount = 9,
        comprehension = null, comprehensionCorrected = null, accuracy = null, startWordIndex = 0, endWordIndex = 9,
        stepIndex = stepIndex,
    )

    /**
     * Tres ensayos del campo visual: el 0 a la izquierda, acertado —cuenta para la pasada y no mueve la
     * escalera, y lo dice su `drivesStaircase`—; el 1 a la derecha, fallado; y el 2 marcado (acertado, pero
     * no cuenta).
     */
    fun trials(resultId: String) = (0 until 3).map { i ->
        DrillTrialRecord(
            drillResultId = resultId, trialIndex = i, parameterValue = 8.0, stimulus = "s$i", expected = "a",
            given = "a", isCorrect = i != 1, responseMillis = 600L, plannedStimulusFrames = 6,
            shownStimulusFrames = if (i == 2) 7 else 6, stimulusNanos = 50_000_000L, maskNanos = 100_000_000L,
            flagged = i == 2, flagReason = if (i == 2) "STIMULUS_FRAMES" else null, eccentricityDeg = 8.0,
            side = if (i == 0) "LEFT" else "RIGHT", drivesStaircase = i != 0,
        )
    }

    /**
     * Sus recuentos, como los escribe `:engine:drills`: los tres ensayos, uno marcado, un acierto que cuenta
     * —el de la izquierda— y un solo ensayo que mueve la escalera, fallado.
     */
    fun result(id: String) = DrillResultRecord(
        id = id, sessionId = "f", stepIndex = 3, drillType = DrillType.VISUAL_FIELD, level = 1, seed = 7L,
        wordPoolId = "FREQUENCYWORDS_ES_2018@50000", configJson = "{}", frameNanos = 16_666_667L,
        displayRefreshHz = 60f, deviceModel = "test", appVersionCode = 1, fixationFrames = 30, maskFrames = 6,
        trialCount = 3, correctCount = 1, staircaseTrialCount = 1, staircaseCorrectCount = 0, flaggedCount = 1,
        meanResponseMillis = 600.0, thresholdEstimate = 8.0,
        thresholdUnit = "DEGREES", thresholdMillis = null, thresholdCensoring = "NONE", censoredAtHardEnd = false,
        countedReversals = 4, stopReason = "MAX_TRIALS", accuracy = 0.5, timingValid = true,
        powerSaveActive = false, eccentricityDeg = 14.0,
        eyeDistanceMethod = null, eyeDistanceCm = null, startedAt = Instant.ofEpochMilli(1_000),
        completedAt = Instant.ofEpochMilli(5_000),
    )

    "cada clase de sesión se crea por su vía: la de un texto sin plan, la de plan con todos sus pasos" {
        val sessions = FakeSessionRepository()
        shouldThrow<IllegalArgumentException> { sessions.create(full) }
        shouldThrow<IllegalArgumentException> { sessions.createWithSteps(reading, emptyList()) }
        shouldThrow<IllegalArgumentException> { sessions.createWithSteps(full, plan.drop(1)) }
        sessions.get("f").shouldBeNull()
        sessions.get("s1").shouldBeNull()
        sessions.stepsOf("f").shouldBeEmpty()
    }

    "un fragmento es de su paso: el 0 en una sesión de un texto, el suyo en una con plan" {
        val sessions = FakeSessionRepository()
        sessions.create(reading)
        shouldThrow<IllegalArgumentException> {
            sessions.saveBlock(reading, block("b1", "s1", stepIndex = 1), emptyList(), emptyList(), emptyList())
        }
        sessions.createWithSteps(full, plan)
        shouldThrow<IllegalArgumentException> {
            sessions.saveStepBlock(plan[0], block("fb", "f", stepIndex = 2), emptyList(), emptyList(), emptyList())
        }
        sessions.blocks.shouldBeEmpty()
    }

    "con la sesión, el fragmento de un paso la pone al día a la vez, si es la suya y tiene plan" {
        val sessions = FakeSessionRepository()
        sessions.create(reading)
        sessions.createWithSteps(full, plan)
        val fragment = block("fb", "f", stepIndex = 0)
        // la de otro paso no; una sesión de un texto tampoco: su paso 0 es su espejo y va por saveBlock
        shouldThrow<IllegalArgumentException> {
            sessions.saveStepBlock(plan[0], fragment, emptyList(), emptyList(), emptyList(), session = reading)
        }
        shouldThrow<IllegalArgumentException> {
            SessionWriteRules.requireStepBlock(plan[0].copy(sessionId = "s1"), fragment.copy(sessionId = "s1"), reading)
        }
        sessions.blocks.shouldBeEmpty()
        sessions.get("f") shouldBe full

        val updated = full.copy(wordsPresented = 10, activeMillis = 1_000)
        sessions.saveStepBlock(plan[0], fragment, emptyList(), emptyList(), emptyList(), session = updated)
        sessions.get("f") shouldBe updated
        sessions.blocks.single().id shouldBe "fb"
    }

    "un paso de preguntas se completa hecho y con las respuestas de la lectura por la que pregunta" {
        val sessions = FakeSessionRepository()
        sessions.createWithSteps(full, plan)
        val answers = listOf(answer("q#0"), answer("q#2"))
        listOf(
            // llega pendiente: seguiría pendiente y retomar lo puntuaría otra vez
            suspend { sessions.completeQuestionStep(test.copy(status = StepStatus.PENDING), answers, read) },
            // el 0 por defecto de AnswerRecord no es la lectura cuando la lectura es otro paso
            suspend {
                sessions.completeQuestionStep(
                    test.copy(aboutStepIndex = 3),
                    answers.map { it.copy(stepIndex = 0) },
                    null,
                )
            },
            // respuestas colgadas del paso de preguntas y no de la lectura
            suspend { sessions.completeQuestionStep(test, answers.map { it.copy(stepIndex = 1) }, read) },
            // la lectura que no es, un retraso que no es y una pregunta que el paso no enseñó
            suspend { sessions.completeQuestionStep(test, answers, plan[3]) },
            suspend { sessions.completeQuestionStep(test, answers + answer("q#4"), read) },
            suspend { sessions.completeQuestionStep(test, listOf(answer("q#0", delay = DelayBucket.MIN_10)), read) },
            // una retención que pregunta por otra lectura
            suspend { sessions.completeQuestionStep(test, answers, read, retention.copy(aboutStepIndex = 3)) },
        ).forEach { attempt -> shouldThrow<IllegalArgumentException> { attempt() } }
        sessions.answers.shouldBeEmpty()
        sessions.stepsOf("f") shouldBe plan

        sessions.completeQuestionStep(test, answers, read, retention).shouldBeTrue()
        sessions.stepsOf("f") shouldBe listOf(read, test, retention, plan[3])
        sessions.completeQuestionStep(test, answers, read, retention).shouldBeFalse()
        sessions.answers.size shouldBe 2
    }

    "la retención no reescribe la lectura: su comprensión es la de las inmediatas (docs/fase-6-diseno.md §3.4)" {
        val sessions = FakeSessionRepository()
        sessions.createWithSteps(full, plan)
        sessions.completeQuestionStep(test, listOf(answer("q#0"), answer("q#2")), read, retention).shouldBeTrue()
        val done = retention.copy(status = StepStatus.DONE, completedAt = Instant.ofEpochMilli(9_000))
        val later = listOf(answer("q#1", delay = DelayBucket.MIN_10))
        // lo que quedó a los diez minutos, escrito en la lectura, pasaría por su comprensión inmediata
        shouldThrow<IllegalArgumentException> {
            sessions.completeQuestionStep(done, later, read.copy(comprehension = 0.0, comprehensionCorrected = 0.0))
        }
        sessions.stepsOf("f")[0] shouldBe read
        sessions.answers.size shouldBe 2

        sessions.completeQuestionStep(done, later, readingStep = null).shouldBeTrue()
        sessions.stepsOf("f")[0] shouldBe read
        sessions.stepsOf("f")[2] shouldBe done
        sessions.answers.size shouldBe 3
    }

    "los recuentos de una pasada cuadran con sus ensayos: trialCount son todos, marcados incluidos" {
        val sessions = FakeSessionRepository()
        sessions.createWithSteps(full, plan)
        val drills = FakeDrillRepository(sessions)
        val run = result("r1")
        listOf(
            // los que cuentan en trialCount, que es lo que docs/03 decía antes: no cuadra con las filas
            run.copy(trialCount = 2),
            run.copy(flaggedCount = 0),
            run.copy(correctCount = 2),
            // los de la izquierda no mueven la escalera: contarlos en los suyos no cuadra con las filas
            run.copy(staircaseTrialCount = 2),
            run.copy(staircaseCorrectCount = 1),
        ).forEach { wrong ->
            shouldThrow<IllegalArgumentException> {
                drills.saveRun(wrong, trials("r1"), block("fb", "f", 3), drillDone)
            }
        }
        shouldThrow<IllegalArgumentException> {
            drills.saveRun(run, trials("r1"), block("fb", "f", 3), drillDone.copy(status = StepStatus.PENDING))
        }
        drills.get("r1").shouldBeNull()
        sessions.step("f", 3) shouldBe plan[3]
    }

    "un ensayo que no mueve la escalera y tampoco fue a la izquierda cuadra: la marca se guarda" {
        val sessions = FakeSessionRepository()
        sessions.createWithSteps(full, plan)
        val drills = FakeDrillRepository(sessions)
        // el ensayo 2, sin marcar, sobre el punto de fijación (`CENTER`, el nivel C del campo visual): cuenta
        // para la pasada y no mueve la escalera. Deducirlo de `side != 'LEFT'` lo contaría entre los suyos, no
        // cuadraría con el recuento del motor y tiraría al guardar una pasada ya terminada
        val withCenter = trials("r1").map { trial ->
            if (trial.trialIndex == 2) {
                trial.copy(side = "CENTER", flagged = false, flagReason = null, drivesStaircase = false)
            } else {
                trial
            }
        }
        val run = result("r1").copy(
            trialCount = 3,
            flaggedCount = 0,
            correctCount = 2,
            staircaseTrialCount = 1,
            staircaseCorrectCount = 0,
            accuracy = 2.0 / 3,
        )
        drills.saveRun(run, withCenter, block("fb", "f", 3), drillDone).shouldBeTrue()
        drills.trialsOf("r1").count { it.drivesStaircase } shouldBe 1
    }

    "reintentar la pasada de un paso ya hecho devuelve false, como Room, y no deja otra" {
        val sessions = FakeSessionRepository()
        sessions.createWithSteps(full, plan)
        val drills = FakeDrillRepository(sessions)
        drills.saveRun(result("r1"), trials("r1"), block("fb", "f", 3), drillDone).shouldBeTrue()
        drills.saveRun(result("r1"), trials("r1"), block("fb", "f", 3), drillDone).shouldBeFalse()
        drills.ofSession("f").size shouldBe 1
        drills.trialsOf("r1").size shouldBe 3
        sessions.blocks.size shouldBe 1
    }
})
