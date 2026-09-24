package app.lectio.core.database

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.entity.DrillResultEntity
import app.lectio.core.database.entity.DrillTrialEntity
import app.lectio.core.database.entity.SessionBlockEntity
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DrillType
import app.lectio.core.model.EyeDistanceMethod
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.StepStatus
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
 * Los ejercicios (v7, docs/fase-6-diseno.md §6): una pasada se guarda entera al terminar —resultado,
 * ensayos y, si es un paso, su fragmento y el paso—, o no se guarda, y no se guarda dos veces.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DrillDaoTest {
    private lateinit var db: LectioDatabase
    private val dao get() = db.drillDao()

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    @Test
    fun unaPasadaLibreSeGuardaConSusEnsayos() = runTest {
        dao.saveRun(result("r1"), trials("r1"), block = null, step = null).shouldBeTrue()
        dao.get("r1") shouldBe result("r1")
        dao.trialsOf("r1") shouldContainExactly trials("r1")
        // la misma pasada dos veces no entra: el id es suyo
        shouldThrow<SQLiteConstraintException> { dao.saveRun(result("r1"), emptyList(), block = null, step = null) }
        dao.trialsOf("r1").size shouldBe 3
    }

    @Test
    fun unaPasadaDeUnaSesionGuardaSuFragmentoYSuPasoUnaSolaVez() = runTest {
        db.sessionDao().insertWithSteps(fullSessionEntity("f"), listOf(stepEntity("f", 2, textId = null)))
        val done = db.sessionDao().step("f", 2)!!.copy(
            status = StepStatus.DONE,
            startedAt = ms(1_000),
            completedAt = ms(90_000),
            completed = true,
            accuracy = 0.8,
        )
        val run = result("r1").copy(sessionId = "f", stepIndex = 2)
        dao.saveRun(run, trials("r1"), fragment, done).shouldBeTrue()
        db.sessionDao().step("f", 2) shouldBe done
        db.blockDao().blocksOf("f") shouldContainExactly listOf(fragment)
        dao.resultsOfSession("f") shouldContainExactly listOf(run)

        // guardarla otra vez —la app murió antes de seguir— no deja dos resultados de un ejercicio
        dao.saveRun(run.copy(id = "r2"), trials("r2"), fragment.copy(id = "otro"), done).shouldBeFalse()
        dao.get("r2").shouldBeNull()
        db.blockDao().blocksOf("f").size shouldBe 1
    }

    @Test
    fun unaPasadaDeUnPasoQueNoExisteNoDejaNada() = runTest {
        db.sessionDao().insertWithSteps(fullSessionEntity("f"), listOf(stepEntity("f", 0, textId = null)))
        shouldThrow<IllegalStateException> {
            dao.saveRun(result("r1"), trials("r1"), fragment, stepEntity("f", 7, textId = null))
        }
        dao.get("r1").shouldBeNull()
        dao.trialsOf("r1").shouldBeEmpty()
        db.blockDao().blocksOf("f").shouldBeEmpty()
    }

    /**
     * Si una escritura falla después de guardar el resultado —un ensayo repetido, o el fragmento de un
     * reintento que ya existe—, no queda nada: sin la transacción quedaría un resultado huérfano con el
     * paso todavía pendiente, y el reintento guardaría un segundo resultado del mismo ejercicio.
     */
    @Test
    fun unaPasadaQueFallaAMitadNoDejaNada() = runTest {
        shouldThrow<SQLiteConstraintException> {
            dao.saveRun(result("r1"), trials("r1") + trials("r1").first(), block = null, step = null)
        }
        dao.get("r1").shouldBeNull()
        dao.trialsOf("r1").shouldBeEmpty()

        db.sessionDao().insertWithSteps(fullSessionEntity("f"), listOf(stepEntity("f", 2, textId = null)))
        db.sessionDao().insertBlock(fragment)
        val done = db.sessionDao().step("f", 2)!!.copy(status = StepStatus.DONE, completedAt = ms(90_000))
        shouldThrow<SQLiteConstraintException> {
            dao.saveRun(result("r2").copy(sessionId = "f", stepIndex = 2), trials("r2"), fragment, done)
        }
        dao.get("r2").shouldBeNull()
        dao.trialsOf("r2").shouldBeEmpty()
        db.sessionDao().step("f", 2)!!.status shouldBe StepStatus.PENDING
    }

    @Test
    fun elHistorialDeUnEjercicioVaDelMasAntiguoAlMasReciente() = runTest {
        dao.saveRun(result("tarde").copy(completedAt = ms(9_000)), emptyList(), null, null)
        dao.saveRun(result("pronto").copy(completedAt = ms(2_000)), emptyList(), null, null)
        dao.saveRun(result("otro").copy(drillType = DrillType.COUNTING), emptyList(), null, null)
        dao.historyOf(DrillType.VISUAL_FIELD).map { it.id } shouldContainExactly listOf("pronto", "tarde")
        dao.observeHistoryOf(DrillType.VISUAL_FIELD).first().map { it.id } shouldContainExactly
            listOf("pronto", "tarde")
        dao.historyOf(DrillType.COUNTING).map { it.id } shouldContainExactly listOf("otro")
        dao.historyOf(DrillType.ODD_ONE_OUT).shouldBeEmpty()
    }

    private fun ms(millis: Long): Instant = Instant.ofEpochMilli(millis)

    /**
     * Una pasada del campo visual que se quedó contra el tope de la pantalla, 12,5°: su umbral es
     * «≥ 12,5°», censurado en el extremo difícil, y no un 12,5 medido. Tres ensayos, uno marcado.
     */
    private fun result(id: String) = DrillResultEntity(
        id = id, sessionId = null, stepIndex = null, drillType = DrillType.VISUAL_FIELD, level = 2, seed = 42L,
        wordPoolId = "FREQUENCYWORDS_ES_2018@5000", configJson = "{}", frameNanos = 16_666_667L,
        displayRefreshHz = 60f, deviceModel = "Pixel 8", appVersionCode = 7, fixationFrames = 30, maskFrames = 6,
        trialCount = 3, correctCount = 1, staircaseTrialCount = 2, staircaseCorrectCount = 1, flaggedCount = 1,
        meanResponseMillis = 812.5, thresholdEstimate = 12.5,
        thresholdUnit = "DEGREES", thresholdMillis = null, thresholdCensoring = "AT_CEILING",
        censoredAtHardEnd = true, countedReversals = 2, stopReason = "MAX_TRIALS", accuracy = 0.5,
        timingValid = true, powerSaveActive = false, eccentricityDeg = 12.5,
        eyeDistanceMethod = EyeDistanceMethod.USER_ENTERED,
        eyeDistanceCm = 40.0, startedAt = ms(1_000), completedAt = ms(5_000),
    )

    private fun trials(resultId: String) = (0 until 3).map { i ->
        DrillTrialEntity(
            drillResultId = resultId, trialIndex = i, parameterValue = 10.0 + i, stimulus = "casa@${10 + i}°",
            expected = "casa", given = if (i == 1) null else "casa", isCorrect = i != 1, responseMillis = 700L + i,
            plannedStimulusFrames = 3, shownStimulusFrames = if (i == 2) 4 else 3, stimulusNanos = 50_000_000L,
            maskNanos = 100_000_000L, flagged = i == 2, flagReason = if (i == 2) "STIMULUS_FRAMES" else null,
            eccentricityDeg = 10.0 + i, side = "RIGHT", drivesStaircase = true,
        )
    }

    /** El fragmento que deja en su sesión el paso 2 de un ejercicio: sin palabras. */
    private val fragment = SessionBlockEntity(
        id = "fb", sessionId = "f", orderIndex = 0, kind = BlockKind.VISUAL_FIELD, mode = ReadingMode.PERIPHERAL_DRILL,
        startedAt = ms(1_000), endedAt = ms(90_000), nominalWpm = 0, achievedWpm = 0.0, wordsPresented = 0,
        charsPresented = 0, syllablesPresented = 0, itemsPresented = 0, activeMillis = 89_000, nominalMillis = 0,
        backtrackCount = 0, timingErrorMeanNanos = 0, timingJitterP95Nanos = 0, timingValid = true,
        timingErrorSignedNanos = 0, timingEventCount = 0, framePeriodNanos = null,
        comprehension = null, comprehensionCorrected = null,
        accuracy = 0.8, startWordIndex = -1, endWordIndex = -1, stepIndex = 2,
    )
}
