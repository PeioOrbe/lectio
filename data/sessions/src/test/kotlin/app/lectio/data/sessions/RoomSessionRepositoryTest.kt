package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.database.TimingDatabase
import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.InteractionType
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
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

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomSessionRepositoryTest {
    private lateinit var db: LectioDatabase
    private lateinit var timingDb: TimingDatabase
    private lateinit var repository: RoomSessionRepository

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        timingDb = Room.inMemoryDatabaseBuilder(context, TimingDatabase::class.java).allowMainThreadQueries().build()
        repository = RoomSessionRepository(db.sessionDao(), db.blockDao(), timingDb.timingDao())
    }

    @After
    fun close() {
        db.close()
        timingDb.close()
    }

    @Test
    fun idaYVueltaDeLaSesionConSuSnapshotYSusBloques() = runTest {
        repository.create(session)
        repository.get("s1") shouldBe session
        repository.saveBlock(session.copy(wordsPresented = 10), block, listOf(segment), listOf(sample), listOf(event))
        repository.get("s1")!!.wordsPresented shouldBe 10
        repository.blocksOf("s1") shouldContainExactly listOf(block)
        repository.segmentsOf("b1") shouldContainExactly listOf(segment)
        db.blockDao().eventsOf("b1").single().type shouldBe InteractionType.SPEED_UP
        repository.observeAll().first().map { it.id } shouldContainExactly listOf("s1")
    }

    @Test
    fun lasMuestrasVanATimingDbConLaFechaDeCierreDelBloque() = runTest {
        repository.create(session)
        repository.saveBlock(session, block, listOf(segment), listOf(sample), listOf(event))
        timingDb.timingDao().samplesOf("b1").single().let {
            it.recordedAt shouldBe block.endedAt
            it.itemIndex shouldBe 3
            it.orpIndex shouldBe 1
            it.orpStrategyId shouldBe "PROPORTIONAL"
            it.segmentIndex shouldBe 0
            it.actualDurationNanos.shouldBeNull() // no se midió: la cortó un salto
        }
        // La poda de timing.db no toca el histórico de lectio.db.
        timingDb.timingDao().pruneRecordedBefore(block.endedAt.plusMillis(1)) shouldBe 1
        repository.blocksOf("s1") shouldContainExactly listOf(block)
    }

    @Test
    fun siElBloqueNoSeGuardaSusMuestrasTampoco() = runTest {
        repository.create(session)
        repository.saveBlock(session, block, listOf(segment), emptyList(), listOf(event))
        // El mismo bloque otra vez: la clave repetida aborta la transacción de lectio.db antes de timing.db.
        runCatching { repository.saveBlock(session, block, listOf(segment), listOf(sample), listOf(event)) }
            .isFailure shouldBe true
        timingDb.timingDao().samplesOf("b1").shouldBeEmpty()
    }

    @Test
    fun abiertasRecientesYAntiguas() = runTest {
        repository.create(session)
        repository.latestOpenSince(Instant.ofEpochMilli(0))!!.id shouldBe "s1"
        repository.latestOpenSince(Instant.ofEpochMilli(2_000)).shouldBeNull()
        repository.openBefore(Instant.ofEpochMilli(2_000)).map { it.id } shouldContainExactly listOf("s1")
        repository.update(session.copy(endedAt = Instant.ofEpochMilli(3_000), completed = false))
        repository.latestOpenSince(Instant.ofEpochMilli(0)).shouldBeNull()
        repository.openBefore(Instant.ofEpochMilli(9_000)).shouldBe(emptyList())
    }

    private val snapshot = SessionConfigSnapshot.of(
        UserPreferences(readerTheme = ReaderTheme.LIGHT, orpEnabled = true),
        lexiconId = "NONE",
        orpAbSeed = 7L,
    )

    private val session = SessionRecord(
        id = "s1", profileId = "local", startedAt = Instant.ofEpochMilli(1_000), endedAt = null,
        mode = ReadingMode.RSVP_ORP, textId = null, segmentId = null, levelId = null, plannedBy = SessionOrigin.FREE,
        experimentRunId = null, experimentArm = null, textGenre = TextGenre.NARRATIVA_SENCILLA,
        textDifficultyScore = 0.35, wordsPresented = 0, charsPresented = 0, syllablesPresented = 0, activeMillis = 0,
        nominalWpm = 300, nominalMillis = 0, achievedWpm = 0.0, comprehension = null, comprehensionCorrected = null,
        effectiveWpm = null, scoreFormulaId = "NONE", retentionImmediate = null, backtrackCount = 0, pauseCount = 0,
        speedAdjustCount = 0, completed = false, timingValid = true, extractionQualityLow = false,
        powerSaveActive = false, excludedFromAnalysis = true, timingJitterP95Nanos = 0, displayRefreshHz = 120f,
        deviceModel = "test", appVersionCode = 1, config = snapshot,
    )

    private val block = BlockRecord(
        id = "b1", sessionId = "s1", orderIndex = 0, kind = BlockKind.RSVP_ORP, mode = ReadingMode.RSVP_ORP,
        startedAt = Instant.ofEpochMilli(1_200), endedAt = Instant.ofEpochMilli(3_400), nominalWpm = 300,
        achievedWpm = 298.0, wordsPresented = 10, charsPresented = 47, syllablesPresented = 16, itemsPresented = 13,
        activeMillis = 2_010, nominalMillis = 2_000, backtrackCount = 0, timingErrorMeanNanos = 2_000_000,
        timingJitterP95Nanos = 4_000_000, timingValid = true, timingErrorSignedNanos = 500_000,
        timingEventCount = 12, comprehension = null, comprehensionCorrected = null, accuracy = null,
        startWordIndex = 0, endWordIndex = 9,
    )

    private val segment = BlockSegmentRecord(
        blockId = "b1",
        segmentIndex = 0,
        nominalWpm = 300,
        startItem = 0,
        wordsPresented = 10,
        activeMillis = 2_010,
        nominalMillis = 2_000,
        timingErrorMeanNanos = 2_000_000,
        timingJitterP95Nanos = 4_000_000,
    )

    private val sample = PresentationSampleRecord(
        blockId = "b1", segmentIndex = 0, itemIndex = 3, wordIndex = 2, itemChars = 4, itemWords = 1,
        nominalDurationNanos = 200_000_000, actualDurationNanos = null, nominalOnsetNanos = 600_000_000,
        onsetOffsetNanos = 600_000_000, orpIndex = 1, orpStrategyId = "PROPORTIONAL", anchorRelaxed = false,
    )

    private val event =
        InteractionRecord("b1", 0, 900_000_000, InteractionType.SPEED_UP, wordIndex = 4, valueAfter = 325)
}
