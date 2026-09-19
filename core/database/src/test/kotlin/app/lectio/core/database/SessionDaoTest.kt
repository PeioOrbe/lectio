package app.lectio.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.entity.BlockSegmentEntity
import app.lectio.core.database.entity.InteractionEventEntity
import app.lectio.core.database.entity.PresentationSampleEntity
import app.lectio.core.database.entity.SessionBlockEntity
import app.lectio.core.database.entity.SessionEntity
import app.lectio.core.database.entity.TextEntity
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.BlockKind
import app.lectio.core.model.InteractionType
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextSource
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
class SessionDaoTest {
    private lateinit var db: LectioDatabase

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    @Test
    fun laSesionGuardaSuConfiguracionCongeladaEntera() = runTest {
        db.textDao().insert(text)
        val snapshot = SessionConfigSnapshot.of(
            UserPreferences(readerTheme = ReaderTheme.SEPIA, orpEnabled = true, pacerWpm = 300),
            lexiconId = "NONE",
            orpAbSeed = 42L,
        )
        db.sessionDao().insert(session(snapshot = snapshot))
        val read = db.sessionDao().get("s1")!!
        read.config shouldBe snapshot
        read.config.questionTypeWeights.getValue(QuestionType.MAIN_IDEA) shouldBe 1.5
        read.config.maxWpm shouldBe 900
        read.startedAt shouldBe Instant.ofEpochMilli(1_000)
        read.textGenre shouldBe TextGenre.DIVULGACION
        read.textDifficultyScore shouldBe 0.4
        db.sessionDao().observeAll().first().map { it.id } shouldContainExactly listOf("s1")
    }

    @Test
    fun unBloqueSeGuardaConSusMuestrasYEventosYSeBorraConLaSesion() = runTest {
        val dao = db.sessionDao()
        dao.insert(session())
        dao.saveBlock(session().copy(wordsPresented = 10), block, listOf(segment), listOf(sample), listOf(event))
        dao.get("s1")!!.wordsPresented shouldBe 10
        db.blockDao().blocksOf("s1") shouldContainExactly listOf(block)
        db.blockDao().segmentsOf("b1") shouldContainExactly listOf(segment)
        db.blockDao().samplesOf("b1").map { it.copy(rowId = 0) } shouldContainExactly listOf(sample)
        db.blockDao().eventsOf("b1").map { it.copy(rowId = 0) } shouldContainExactly listOf(event)
    }

    @Test
    fun laPodaBorraLasMuestrasViejasYConservaLosAgregados() = runTest {
        val dao = db.sessionDao()
        dao.insert(session())
        dao.saveBlock(session(), block, listOf(segment), listOf(sample), listOf(event))
        db.blockDao().pruneSamplesBefore(Instant.ofEpochMilli(500)) shouldBe 0
        db.blockDao().pruneSamplesBefore(Instant.ofEpochMilli(2_000)) shouldBe 1
        db.blockDao().samplesOf("b1").shouldBeEmpty()
        db.blockDao().blocksOf("s1") shouldContainExactly listOf(block)
        db.blockDao().eventsOf("b1").size shouldBe 1
    }

    @Test
    fun seOfreceRetomarSoloLaSesionAbiertaReciente() = runTest {
        val dao = db.sessionDao()
        dao.insert(session())
        dao.latestOpenSince(Instant.ofEpochMilli(0))!!.id shouldBe "s1"
        dao.latestOpenSince(Instant.ofEpochMilli(5_000)).shouldBeNull()
        dao.openBefore(Instant.ofEpochMilli(5_000)).map { it.id } shouldContainExactly listOf("s1")
        dao.update(session().copy(endedAt = Instant.ofEpochMilli(3_000)))
        dao.latestOpenSince(Instant.ofEpochMilli(0)).shouldBeNull()
    }

    @Test
    fun unTextoRepetidoSeEncuentraPorSuHash() = runTest {
        db.textDao().insert(text)
        db.textDao().findByHash("hash")!!.id shouldBe "t1"
        db.textDao().findByHash("otro").shouldBeNull()
        db.textDao().markOpened("t1", Instant.ofEpochMilli(9_000))
        db.textDao().get("t1")!!.lastOpenedAt shouldBe Instant.ofEpochMilli(9_000)
        db.textDao().observeAll().first().size shouldBe 1
    }

    private val text = TextEntity(
        id = "t1", title = "Prueba", author = null, source = TextSource.PASTED, originalUri = null,
        contentPath = "texts/t1.txt", contentHash = "hash", language = "es", genre = TextGenre.DIVULGACION,
        genreAssignedBy = AssignedBy.USER, wordCount = 100, charCount = 480, syllableCount = 200,
        sentenceCount = 6, paragraphCount = 2, inflesz = 62.0, fernandezHuerta = 70.0, meanWordLength = 4.8,
        meanSentenceLength = 16.7, rareWordRatio = null, lexiconId = "NONE", difficultyScore = 0.4, ocrUsed = false,
        extractionQuality = 1.0, importedAt = Instant.ofEpochMilli(500), lastOpenedAt = null, isCurated = false,
    )

    private fun session(snapshot: SessionConfigSnapshot = SessionConfigSnapshot.of(UserPreferences(), "NONE", null)) =
        SessionEntity(
            id = "s1", profileId = "local", startedAt = Instant.ofEpochMilli(1_000), endedAt = null,
            mode = ReadingMode.RSVP, textId = "t1", segmentId = null, levelId = null, plannedBy = SessionOrigin.FREE,
            experimentRunId = null, experimentArm = null, textGenre = TextGenre.DIVULGACION,
            textDifficultyScore = 0.4, wordsPresented = 0, charsPresented = 0, syllablesPresented = 0,
            activeMillis = 0, nominalWpm = 300, nominalMillis = 0, achievedWpm = 0.0, comprehension = null,
            comprehensionCorrected = null, effectiveWpm = null, scoreFormulaId = "NONE", retentionImmediate = null,
            backtrackCount = 0, pauseCount = 0, speedAdjustCount = 0, completed = false, timingValid = true,
            extractionQualityLow = false, powerSaveActive = false, excludedFromAnalysis = false,
            timingJitterP95Nanos = 0, displayRefreshHz = 60f, deviceModel = "test", appVersionCode = 1,
            config = snapshot,
        )

    private val block = SessionBlockEntity(
        id = "b1", sessionId = "s1", orderIndex = 0, kind = BlockKind.RSVP, mode = ReadingMode.RSVP,
        startedAt = Instant.ofEpochMilli(1_200), endedAt = Instant.ofEpochMilli(3_300), nominalWpm = 300,
        achievedWpm = 297.5, wordsPresented = 10, charsPresented = 48, syllablesPresented = 20, itemsPresented = 11,
        activeMillis = 2_016, nominalMillis = 2_000, backtrackCount = 1, timingErrorMeanNanos = 4_000_000,
        timingJitterP95Nanos = 8_000_000, timingValid = true, timingErrorSignedNanos = -1_500_000,
        timingEventCount = 10, comprehension = null, comprehensionCorrected = null, accuracy = null,
        startWordIndex = 0, endWordIndex = 9,
    )

    private val segment = BlockSegmentEntity(
        blockId = "b1",
        segmentIndex = 0,
        nominalWpm = 300,
        startItem = 0,
        wordsPresented = 10,
        activeMillis = 2_016,
        nominalMillis = 2_000,
        timingErrorMeanNanos = 4_000_000,
        timingJitterP95Nanos = 8_000_000,
    )

    /** Sin duración real: la aparición la cortó un salto. */
    private val sample = PresentationSampleEntity(
        blockId = "b1", segmentIndex = 0, itemIndex = 0, wordIndex = 0, itemChars = 5, itemWords = 1,
        nominalDurationNanos = 200_000_000, actualDurationNanos = null, nominalOnsetNanos = 0,
        onsetOffsetNanos = 0, orpIndex = 1, orpStrategyId = "PROPORTIONAL", anchorRelaxed = false,
    )

    private val event = InteractionEventEntity(
        blockId = "b1",
        segmentIndex = 0,
        atOffsetNanos = 1_000_000_000,
        type = InteractionType.BACK,
        wordIndex = 4,
        valueAfter = null,
    )
}
