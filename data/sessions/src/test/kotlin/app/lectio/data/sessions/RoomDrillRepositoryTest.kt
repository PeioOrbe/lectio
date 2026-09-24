package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.database.TimingDatabase
import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillTrialRecord
import app.lectio.core.model.DrillType
import app.lectio.core.model.EyeDistanceMethod
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Los ejercicios sobre Room (docs/fase-6-diseno.md §6): una pasada entera o nada, un paso que no se
 * guarda dos veces, lo que no cuadra no entra, y el historial por tipo.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomDrillRepositoryTest {
    private lateinit var db: LectioDatabase
    private lateinit var timingDb: TimingDatabase
    private lateinit var drills: RoomDrillRepository
    private lateinit var sessions: RoomSessionRepository

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        timingDb = Room.inMemoryDatabaseBuilder(context, TimingDatabase::class.java).allowMainThreadQueries().build()
        drills = RoomDrillRepository(db.drillDao())
        sessions = RoomSessionRepository(db.sessionDao(), db.blockDao(), timingDb.timingDao())
    }

    @After
    fun close() {
        db.close()
        timingDb.close()
    }

    @Test
    fun unaPasadaLibreVaYVuelveConSusEnsayos() = runTest {
        drills.saveRun(result("r1"), trials("r1")).shouldBeTrue()
        drills.get("r1") shouldBe result("r1")
        drills.trialsOf("r1") shouldContainExactly trials("r1")
        drills.get("nadie").shouldBeNull()
    }

    @Test
    fun unaPasadaDeUnPasoGuardaSuFragmentoYElPasoHechoUnaSolaVez() = runTest {
        sessions.createWithSteps(full, listOf(step))
        val run = result("r1").copy(sessionId = "f", stepIndex = 0)
        drills.saveRun(run, trials("r1"), fragment, done).shouldBeTrue()
        sessions.step("f", 0) shouldBe done
        sessions.blocksOf("f") shouldContainExactly listOf(fragment)
        drills.ofSession("f") shouldContainExactly listOf(run)

        drills.saveRun(run.copy(id = "r2"), trials("r2"), fragment.copy(id = "otro"), done).shouldBeFalse()
        drills.get("r2").shouldBeNull()
        sessions.blocksOf("f").size shouldBe 1
    }

    @Test
    fun loQueNoCuadraNoEntra() = runTest {
        sessions.createWithSteps(full, listOf(step))
        val run = result("r1").copy(sessionId = "f", stepIndex = 0)
        listOf(
            // ensayos de otra pasada
            suspend { drills.saveRun(result("r1"), trials("otra")) },
            // el fragmento sin su paso, y el paso sin su fragmento
            suspend { drills.saveRun(run, trials("r1"), fragment, null) },
            suspend { drills.saveRun(run, trials("r1"), null, done) },
            // una pasada libre con paso, y una de sesión sin él
            suspend { drills.saveRun(result("r1"), trials("r1"), fragment, done) },
            suspend { drills.saveRun(run, trials("r1")) },
            // de otro paso, un fragmento de otro paso, un paso sin terminar
            suspend { drills.saveRun(run.copy(stepIndex = 1), trials("r1"), fragment, done) },
            suspend { drills.saveRun(run, trials("r1"), fragment.copy(stepIndex = 1), done) },
            suspend { drills.saveRun(run, trials("r1"), fragment, done.copy(status = StepStatus.PENDING)) },
            // recuentos que no cuadran con los ensayos: trialCount son todos, marcados incluidos
            suspend { drills.saveRun(run.copy(trialCount = 2), trials("r1"), fragment, done) },
            suspend { drills.saveRun(run.copy(flaggedCount = 0), trials("r1"), fragment, done) },
            suspend { drills.saveRun(run.copy(correctCount = 3), trials("r1"), fragment, done) },
            // y los de la escalera son los que no fueron a la izquierda
            suspend { drills.saveRun(run.copy(staircaseTrialCount = 2), trials("r1"), fragment, done) },
            suspend { drills.saveRun(run.copy(staircaseCorrectCount = 0), trials("r1"), fragment, done) },
        ).forEach { attempt -> shouldThrow<IllegalArgumentException> { attempt() } }
        drills.get("r1").shouldBeNull()
        sessions.step("f", 0) shouldBe step
        sessions.blocksOf("f").shouldBeEmpty()
    }

    @Test
    fun elHistorialDeUnEjercicioVaDelMasAntiguoAlMasRecienteYSeObserva() = runTest {
        drills.saveRun(result("tarde").copy(completedAt = Instant.ofEpochMilli(9_000)), trials("tarde"))
        drills.saveRun(result("pronto").copy(completedAt = Instant.ofEpochMilli(2_000)), trials("pronto"))
        drills.saveRun(result("otro").copy(drillType = DrillType.ODD_ONE_OUT), trials("otro"))
        drills.history(DrillType.VISUAL_FIELD).map { it.id } shouldContainExactly listOf("pronto", "tarde")
        drills.observeHistory(DrillType.VISUAL_FIELD).first().map { it.id } shouldContainExactly
            listOf("pronto", "tarde")
        drills.history(DrillType.ODD_ONE_OUT).map { it.id } shouldContainExactly listOf("otro")
        drills.history(DrillType.COUNTING).shouldBeEmpty()
    }

    /** Una pasada «sin umbral» (pocas reversiones) que paró quien entrenaba, con los recuentos de [trials]. */
    private fun result(id: String) = DrillResultRecord(
        id = id, sessionId = null, stepIndex = null, drillType = DrillType.VISUAL_FIELD, level = 1, seed = 7L,
        wordPoolId = "FREQUENCYWORDS_ES_2018@50000", configJson = """{"staircaseTarget":0.8}""",
        frameNanos = 8_333_333L, displayRefreshHz = 120f, deviceModel = "test", appVersionCode = 1,
        fixationFrames = 60, maskFrames = 12, trialCount = 3, correctCount = 2, staircaseTrialCount = 1,
        staircaseCorrectCount = 1, flaggedCount = 1,
        meanResponseMillis = 640.0, thresholdEstimate = null, thresholdUnit = "DEGREES", thresholdMillis = null,
        thresholdCensoring = "NONE", censoredAtHardEnd = false, countedReversals = 1, stopReason = "STOPPED_EARLY",
        accuracy = 1.0, timingValid = true, powerSaveActive = false, eccentricityDeg = 9.5,
        eyeDistanceMethod = EyeDistanceMethod.USER_ENTERED,
        eyeDistanceCm = 35.0, startedAt = Instant.ofEpochMilli(1_000), completedAt = Instant.ofEpochMilli(5_000),
    )

    /** Tres ensayos: dos aciertos que cuentan y uno marcado, que se repitió. */
    private fun trials(resultId: String) = (0 until 3).map { i ->
        DrillTrialRecord(
            drillResultId = resultId, trialIndex = i, parameterValue = 8.0 + i, stimulus = "«año» a ${8 + i}°",
            expected = "año", given = "año", isCorrect = i != 2, responseMillis = 600L, plannedStimulusFrames = 6,
            shownStimulusFrames = if (i == 2) 7 else 6, stimulusNanos = 50_000_000L, maskNanos = 100_000_000L,
            flagged = i == 2, flagReason = if (i == 2) "STIMULUS_FRAMES" else null, eccentricityDeg = 8.0 + i,
            side = if (i == 0) "RIGHT" else "LEFT", drivesStaircase = i == 0,
        )
    }

    private val snapshot = SessionConfigSnapshot.of(UserPreferences(), "NONE", null)

    /** Una sesión completa sin texto propio. */
    private val full = SessionRecord(
        id = "f", profileId = "local", startedAt = Instant.ofEpochMilli(500), endedAt = null,
        mode = ReadingMode.PERIPHERAL_DRILL, textId = null, segmentId = null, levelId = 1,
        plannedBy = SessionOrigin.LEVEL_PROGRAM, role = SessionRole.STANDARD.name, experimentRunId = null,
        experimentArm = null, textGenre = TextGenre.DIVULGACION, textDifficultyScore = 0.4,
        difficultyFormulaId = "DIFFICULTY_1", wordsPresented = 0, charsPresented = 0, syllablesPresented = 0,
        activeMillis = 0, nominalWpm = 0, nominalMillis = 0, achievedWpm = 0.0, comprehension = null,
        comprehensionCorrected = null, effectiveWpm = null, scoreFormulaId = "NONE", retentionImmediate = null,
        backtrackCount = 0, pauseCount = 0, speedAdjustCount = 0, completed = false, timingValid = true,
        extractionQualityLow = false, powerSaveActive = false, excludedFromAnalysis = true,
        timingJitterP95Nanos = 0, displayRefreshHz = 120f, deviceModel = "test", appVersionCode = 1,
        config = snapshot, planKind = SessionPlanKind.FULL,
    )

    /** Su único paso: el campo visual, sin empezar. */
    private val step = SessionStepRecord(
        sessionId = "f",
        stepIndex = 0,
        kind = BlockKind.VISUAL_FIELD,
        mode = ReadingMode.PERIPHERAL_DRILL,
        drillType = DrillType.VISUAL_FIELD,
        config = snapshot,
    )

    private val done = step.copy(
        status = StepStatus.DONE,
        startedAt = Instant.ofEpochMilli(1_000),
        completedAt = Instant.ofEpochMilli(5_000),
        completed = true,
        accuracy = 0.8,
    )

    /** El fragmento que deja: sin palabras. */
    private val fragment = BlockRecord(
        id = "fb", sessionId = "f", orderIndex = 0, kind = BlockKind.VISUAL_FIELD, mode = ReadingMode.PERIPHERAL_DRILL,
        startedAt = Instant.ofEpochMilli(1_000), endedAt = Instant.ofEpochMilli(5_000), nominalWpm = 0,
        achievedWpm = 0.0, wordsPresented = 0, charsPresented = 0, syllablesPresented = 0, itemsPresented = 0,
        activeMillis = 4_000, nominalMillis = 0, backtrackCount = 0, timingErrorMeanNanos = 0,
        timingJitterP95Nanos = 0, timingValid = true, timingErrorSignedNanos = 0,
        timingEventCount = 0, framePeriodNanos = null,
        comprehension = null, comprehensionCorrected = null, accuracy = 0.8, startWordIndex = -1, endWordIndex = -1,
        stepIndex = 0,
    )
}
