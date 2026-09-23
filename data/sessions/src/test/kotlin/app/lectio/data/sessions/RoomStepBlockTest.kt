package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.database.TimingDatabase
import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.PresentationSampleRecord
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
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El fragmento de un paso con la sesión al día (`RecordStepBlock`, fase 6): los agregados del paso y los
 * de su sesión con plan se escriben en la misma transacción que el fragmento, y una sesión de un texto
 * no entra por aquí, porque su paso 0 es su espejo.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomStepBlockTest {
    private lateinit var db: LectioDatabase
    private lateinit var timingDb: TimingDatabase
    private lateinit var repository: RoomSessionRepository

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        timingDb = Room.inMemoryDatabaseBuilder(context, TimingDatabase::class.java).allowMainThreadQueries().build()
        repository = RoomSessionRepository(
            db.sessionDao(),
            db.blockDao(),
            timingDb.timingDao(),
            Clock.fixed(Instant.ofEpochMilli(77_000), ZoneOffset.UTC),
        )
    }

    @After
    fun close() {
        db.close()
        timingDb.close()
    }

    @Test
    fun conLaSesionElFragmentoDeUnPasoLaPoneAlDiaALaVez() = runTest {
        repository.createWithSteps(full, listOf(warmup, reading))
        val read = reading.copy(startedAt = Instant.ofEpochMilli(1_200), wordsPresented = 10, activeMillis = 2_010)
        val summed = full.copy(wordsPresented = 10, activeMillis = 2_010)
        repository.saveStepBlock(read, fragment, emptyList(), listOf(sample), emptyList(), session = summed)
        repository.get("f") shouldBe summed
        repository.step("f", 1) shouldBe read
        repository.blocksOf("f") shouldContainExactly listOf(fragment)
        timingDb.timingDao().samplesOf("fb").single().recordedAt shouldBe fragment.endedAt

        // el mismo fragmento otra vez: la clave repetida deshace también la sesión, que se escribe la primera
        runCatching {
            repository.saveStepBlock(
                read,
                fragment,
                emptyList(),
                emptyList(),
                emptyList(),
                summed.copy(wordsPresented = 99),
            )
        }.isFailure shouldBe true
        repository.get("f") shouldBe summed
    }

    @Test
    fun unFragmentoQueLlegaTardeNoReabreNiElPasoNiLaSesion() = runTest {
        // RecordStepBlock lee el paso y la sesión antes de la transacción y los escribe enteros
        repository.createWithSteps(full, listOf(warmup, reading))
        val read = reading.copy(startedAt = Instant.ofEpochMilli(1_200), wordsPresented = 10, activeMillis = 2_010)
        val summed = full.copy(wordsPresented = 10, activeMillis = 2_010)

        // «he terminado» cerró el paso antes de que llegara el último guardado
        val done = reading.copy(status = StepStatus.DONE, completed = true, completedAt = Instant.ofEpochMilli(5_000))
        repository.updateStep(done)
        shouldThrow<IllegalStateException> {
            repository.saveStepBlock(read, fragment, emptyList(), listOf(sample), emptyList(), session = summed)
        }
        repository.step("f", 1) shouldBe done
        repository.get("f") shouldBe full

        // «Salir» cerró la sesión: el guardado no la reabre (el barrido la sumaría otra vez al perfil)
        val other = full.copy(id = "g")
        repository.createWithSteps(other, listOf(warmup.copy(sessionId = "g"), reading.copy(sessionId = "g")))
        val closed = other.copy(endedAt = Instant.ofEpochMilli(9_000))
        repository.update(closed)
        shouldThrow<IllegalStateException> {
            repository.saveStepBlock(
                read.copy(sessionId = "g"),
                fragment.copy(id = "gb", sessionId = "g"),
                emptyList(),
                emptyList(),
                emptyList(),
                session = summed.copy(id = "g"),
            )
        }
        repository.get("g") shouldBe closed
        repository.step("g", 1) shouldBe reading.copy(sessionId = "g")
        repository.blocksOf("f").shouldBeEmpty()
        repository.blocksOf("g").shouldBeEmpty()
        timingDb.timingDao().samplesOf("fb").shouldBeEmpty()
    }

    @Test
    fun unaSesionDeUnTextoNoGuardaSusFragmentosPorPasos() = runTest {
        // su paso 0 es su espejo: sus fragmentos van por saveBlock, que lo escribe desde ella
        val single = full.copy(id = "s1", textId = "t1", planKind = SessionPlanKind.READING)
        repository.create(single)
        shouldThrow<IllegalArgumentException> {
            repository.saveStepBlock(
                SessionStepRecord.mirrorOf(single),
                fragment.copy(id = "sb", sessionId = "s1", stepIndex = 0),
                emptyList(),
                emptyList(),
                emptyList(),
                single.copy(wordsPresented = 3),
            )
        }
        repository.get("s1") shouldBe single
        repository.blocksOf("s1").shouldBeEmpty()
    }

    private val snapshot = SessionConfigSnapshot.of(UserPreferences(), lexiconId = "NONE", orpAbSeed = null)

    private val full = SessionRecord(
        id = "f", profileId = "local", startedAt = Instant.ofEpochMilli(1_000), endedAt = null,
        mode = ReadingMode.ADAPTIVE, textId = null, segmentId = null, levelId = null, plannedBy = SessionOrigin.FREE,
        role = SessionRole.STANDARD.name, experimentRunId = null, experimentArm = null,
        textGenre = TextGenre.DIVULGACION, textDifficultyScore = 0.4, difficultyFormulaId = "DIFFICULTY_1",
        wordsPresented = 0, charsPresented = 0, syllablesPresented = 0, activeMillis = 0,
        nominalWpm = 0, nominalMillis = 0, achievedWpm = 0.0, comprehension = null, comprehensionCorrected = null,
        effectiveWpm = null, scoreFormulaId = "NONE", retentionImmediate = null, backtrackCount = 0, pauseCount = 0,
        speedAdjustCount = 0, completed = false, timingValid = true, extractionQualityLow = false,
        powerSaveActive = false, excludedFromAnalysis = true, timingJitterP95Nanos = 0, displayRefreshHz = 120f,
        deviceModel = "test", appVersionCode = 1, config = snapshot, planKind = SessionPlanKind.FULL,
    )

    private val warmup = SessionStepRecord("f", 0, BlockKind.WARMUP, ReadingMode.PERIPHERAL_DRILL, config = snapshot)

    private val reading = SessionStepRecord(
        "f",
        1,
        BlockKind.RSVP,
        ReadingMode.RSVP,
        textId = "t1",
        segmentId = "c1",
        targetWpm = 300,
        config = snapshot,
    )

    private val fragment = BlockRecord(
        id = "fb", sessionId = "f", orderIndex = 0, kind = BlockKind.RSVP, mode = ReadingMode.RSVP,
        startedAt = Instant.ofEpochMilli(1_200), endedAt = Instant.ofEpochMilli(3_400), nominalWpm = 300,
        achievedWpm = 298.0, wordsPresented = 10, charsPresented = 47, syllablesPresented = 16, itemsPresented = 13,
        activeMillis = 2_010, nominalMillis = 2_000, backtrackCount = 0, timingErrorMeanNanos = 2_000_000,
        timingJitterP95Nanos = 4_000_000, timingValid = true, timingErrorSignedNanos = 500_000,
        timingEventCount = 12, comprehension = null, comprehensionCorrected = null, accuracy = null,
        startWordIndex = 0, endWordIndex = 9, stepIndex = 1,
    )

    private val sample = PresentationSampleRecord(
        blockId = "fb", segmentIndex = 0, itemIndex = 3, wordIndex = 2, itemChars = 4, itemWords = 1,
        nominalDurationNanos = 200_000_000, actualDurationNanos = null, nominalOnsetNanos = 600_000_000,
        onsetOffsetNanos = 600_000_000, orpIndex = null, orpStrategyId = null, anchorRelaxed = false,
    )
}
