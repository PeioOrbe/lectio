package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DrillType
import app.lectio.core.model.EyeDistanceMethod
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.UserPreferences
import app.lectio.engine.drills.StopReason
import app.lectio.engine.drills.field.Side
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * Grabar una pasada (docs/fase-6-diseno.md §2.1 y §6): el resultado del motor con lo que el motor no sabe
 * —dispositivo, versión, distancia y su método—, y en una sesión con plan su fragmento y el paso `DONE` en
 * la misma escritura, una sola vez.
 */
class RecordDrillRunTest : StringSpec({
    val clock = Clock.fixed(Instant.ofEpochMilli(90_000), ZoneOffset.UTC)
    val device =
        DeviceContext(deviceModel = "Pixel 9", appVersionCode = 7, displayRefreshHz = 60f, powerSaveActive = false)
    val config = SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null)
    val started = Instant.ofEpochMilli(10_000)

    fun ids(): IdSource {
        var next = 0
        return IdSource { "id${next++}" }
    }

    fun plan(sessions: FakeSessionRepository) = suspend {
        val full = TestRecords.session("f", "t1", "g1", startedAtMillis = 1_000, completed = false, open = true)
            .copy(textId = null, segmentId = null, planKind = SessionPlanKind.FULL)
        sessions.createWithSteps(
            full,
            listOf(
                SessionStepRecord("f", 0, BlockKind.WARMUP, ReadingMode.PERIPHERAL_DRILL, config = config),
                SessionStepRecord(
                    sessionId = "f",
                    stepIndex = 1,
                    kind = BlockKind.VISUAL_FIELD,
                    mode = ReadingMode.PERIPHERAL_DRILL,
                    drillType = DrillType.VISUAL_FIELD,
                    config = config,
                ),
            ),
        )
    }

    "una pasada libre guarda el resultado y todos sus ensayos, sin sesión ni paso" {
        val drills = FakeDrillRepository()
        val pass = DrillRuns.run(DrillType.ODD_ONE_OUT)
        val saved = RecordDrillRun(drills, FakeSessionRepository(), ids(), clock)(
            FinishedDrillRun(pass, started, activeNanos = 150_000_000_000L, device = device),
        ).shouldNotBeNull()

        saved.id shouldBe "id0"
        saved.sessionId.shouldBeNull()
        saved.stepIndex.shouldBeNull()
        saved.drillType shouldBe DrillType.ODD_ONE_OUT
        saved.deviceModel shouldBe "Pixel 9"
        saved.appVersionCode shouldBe 7
        saved.displayRefreshHz shouldBe 60f
        saved.seed shouldBe pass.seed
        saved.wordPoolId shouldBe "es-prueba-dominio-v1"
        saved.configJson shouldBe pass.configJson
        saved.thresholdCensoring shouldBe pass.threshold.censoring.name
        saved.stopReason shouldBe pass.stopReason.name
        saved.startedAt shouldBe started
        saved.completedAt shouldBe clock.instant()
        // sin geometría no hay distancia ni método
        saved.eyeDistanceCm.shouldBeNull()
        saved.eyeDistanceMethod.shouldBeNull()
        drills.get("id0") shouldBe saved
        drills.trialsOf("id0") shouldHaveSize pass.trialCount
        drills.trialsOf("id0").map { it.stimulus } shouldBe pass.trials.map { it.stimulus }
    }

    "el campo visual guarda la distancia a mano, y cuenta los aciertos a la izquierda como el contrato" {
        val drills = FakeDrillRepository()
        // se acierta la mitad, también a la izquierda: el contrato, el motor y la regla de escritura cuentan
        // todos los no marcados, de los dos lados
        val pass = DrillRuns.run(DrillType.VISUAL_FIELD) {
            if (it.index % 2 == 0) it.answer.expected else DrillRuns.wrong(it.answer)
        }
        val leftRight = pass.trials.count { it.side == Side.LEFT.name && it.isCorrect }
        leftRight shouldBeGreaterThan 0
        pass.correctCount shouldBe pass.trials.count { it.isCorrect && !it.flagged }
        val saved = RecordDrillRun(drills, FakeSessionRepository(), ids(), clock)(
            FinishedDrillRun(pass, started, activeNanos = 1L, device = device),
        ).shouldNotBeNull()
        saved.eyeDistanceCm shouldBe 35.0
        saved.eyeDistanceMethod shouldBe EyeDistanceMethod.USER_ENTERED
        saved.correctCount shouldBe pass.correctCount
        saved.accuracy shouldBe pass.accuracy
        saved.accuracy shouldBe saved.correctCount.toDouble() / (saved.trialCount - saved.flaggedCount)
        saved.eccentricityDeg shouldBe pass.eccentricityDeg
    }

    "en una sesión, el resultado, el fragmento y el paso hecho van juntos, y una segunda vez no guarda nada" {
        val sessions = FakeSessionRepository()
        plan(sessions)()
        val drills = FakeDrillRepository(sessions)
        val record = RecordDrillRun(drills, sessions, ids(), clock)
        val pass = DrillRuns.run(DrillType.VISUAL_FIELD)
        val run = FinishedDrillRun(pass, started, 170_000_000_000L, device, sessionId = "f", stepIndex = 1)

        val saved = record(run).shouldNotBeNull()
        saved.sessionId shouldBe "f"
        saved.stepIndex shouldBe 1
        val step = sessions.step("f", 1).shouldNotBeNull()
        step.status shouldBe StepStatus.DONE
        step.completed.shouldBeTrue()
        step.startedAt shouldBe started
        step.completedAt shouldBe clock.instant()
        step.activeMillis shouldBe 170_000L
        step.accuracy shouldBe saved.accuracy
        step.timingValid shouldBe pass.timingValid
        step.excludedFromAnalysis shouldBe !pass.timingValid
        val block = sessions.blocks.single()
        block.sessionId shouldBe "f"
        block.stepIndex shouldBe 1
        block.kind shouldBe BlockKind.VISUAL_FIELD
        block.mode shouldBe ReadingMode.PERIPHERAL_DRILL
        block.wordsPresented shouldBe 0
        block.itemsPresented shouldBe pass.trialCount
        block.accuracy shouldBe saved.accuracy
        block.activeMillis shouldBe 170_000L

        record(run).shouldBeNull()
        drills.ofSession("f") shouldHaveSize 1
        sessions.blocks shouldHaveSize 1
    }

    "lo que la regla de niveles no cuenta queda fuera del análisis del paso: el periodo equivocado o los marcados" {
        // a 120 Hz declarado a 60 ningún ensayo se marca, y la mediana de las fijaciones delata el periodo
        val wrongPeriod =
            DrillRuns.run(DrillType.VISUAL_FIELD, present = DrillRuns.presentedAt(DrillRuns.FRAME_NANOS / 2))
        wrongPeriod.timingValid.shouldBeFalse()
        wrongPeriod.flaggedCount shouldBe 0
        // con el periodo bueno, un ensayo detenido tras otro hasta que la pasada se para por marcados
        val stopped = DrillRuns.run(DrillType.VISUAL_FIELD, present = DrillRuns.PAUSED_AT_STIMULUS)
        stopped.timingValid.shouldBeTrue()
        stopped.stopReason shouldBe StopReason.TOO_MANY_FLAGGED
        listOf(wrongPeriod, stopped).forAll { pass ->
            val sessions = FakeSessionRepository()
            plan(sessions)()
            val saved = RecordDrillRun(FakeDrillRepository(sessions), sessions, ids(), clock)(
                FinishedDrillRun(pass, started, 1L, device, "f", 1),
            ).shouldNotBeNull()
            saved.timingValid shouldBe pass.timingValid
            saved.stopReason shouldBe pass.stopReason.name
            val step = sessions.step("f", 1).shouldNotBeNull()
            step.status shouldBe StepStatus.DONE
            step.timingValid shouldBe pass.timingValid
            step.excludedFromAnalysis.shouldBeTrue()
            sessions.blocks.single().timingValid shouldBe pass.timingValid
        }
    }

    "con el ahorro de batería el paso queda fuera del análisis, como una lectura, y la pasada lo guarda" {
        val sessions = FakeSessionRepository()
        plan(sessions)()
        val pass = DrillRuns.run(DrillType.VISUAL_FIELD)
        pass.timingValid.shouldBeTrue()
        val saved = RecordDrillRun(FakeDrillRepository(sessions), sessions, ids(), clock)(
            FinishedDrillRun(pass, started, 1L, device.copy(powerSaveActive = true), "f", 1),
        ).shouldNotBeNull()
        sessions.step("f", 1).shouldNotBeNull().excludedFromAnalysis.shouldBeTrue()
        saved.powerSaveActive.shouldBeTrue()
        withClue("y el paso dice además con qué se presentó: el refresco de esta pantalla y el ahorro") {
            val step = sessions.step("f", 1).shouldNotBeNull()
            step.displayRefreshHz shouldBe 60f
            step.powerSaveActive shouldBe true
        }
    }

    "una pasada de práctica libre guarda el ahorro de batería: no tiene paso que lo diga" {
        val drills = FakeDrillRepository()
        val pass = DrillRuns.run(DrillType.ODD_ONE_OUT)
        val record = RecordDrillRun(drills, FakeSessionRepository(), ids(), clock)

        record(FinishedDrillRun(pass, started, 1L, device)).shouldNotBeNull().powerSaveActive.shouldBeFalse()
        withClue("sin esto, una pasada con el ahorro puesto contaba para el nivel sin dejar rastro") {
            record(FinishedDrillRun(pass, started, 1L, device.copy(powerSaveActive = true)))
                .shouldNotBeNull().powerSaveActive.shouldBeTrue()
        }
    }

    "un paso de otro ejercicio o que no existe no se toca" {
        val sessions = FakeSessionRepository()
        plan(sessions)()
        val drills = FakeDrillRepository(sessions)
        val record = RecordDrillRun(drills, sessions, ids(), clock)
        val oddOne = DrillRuns.run(DrillType.ODD_ONE_OUT)
        shouldThrow<IllegalArgumentException> { record(FinishedDrillRun(oddOne, started, 1L, device, "f", 1)) }
        shouldThrow<IllegalArgumentException> { record(FinishedDrillRun(oddOne, started, 1L, device, "f", 5)) }
        shouldThrow<IllegalArgumentException> { FinishedDrillRun(oddOne, started, 1L, device, sessionId = "f") }
        drills.ofSession("f").shouldBeEmpty()
        sessions.step("f", 1).shouldNotBeNull().status shouldBe StepStatus.PENDING
    }

    "los ensayos guardados son los del motor, marcados incluidos, con su lado" {
        val drills = FakeDrillRepository()
        val pass = DrillRuns.run(DrillType.VISUAL_FIELD)
        RecordDrillRun(drills, FakeSessionRepository(), ids(), clock)(FinishedDrillRun(pass, started, 1L, device))
        val trials = drills.trialsOf("id0")
        trials.map { it.trialIndex } shouldBe pass.trials.map { it.trialIndex }
        trials.zip(pass.trials).forAll { (saved, engine) ->
            saved.side shouldBe engine.side
            saved.parameterValue shouldBe engine.parameterValue
            saved.responseMillis shouldBe engine.responseMillis
            saved.flagged shouldBe engine.flagged
        }
        trials.any { it.flagged }.shouldBeFalse()
    }
})
