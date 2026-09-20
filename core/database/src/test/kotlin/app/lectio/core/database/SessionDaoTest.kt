package app.lectio.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.dao.TextReadingRow
import app.lectio.core.database.entity.BlockSegmentEntity
import app.lectio.core.database.entity.InteractionEventEntity
import app.lectio.core.database.entity.SessionBlockEntity
import app.lectio.core.model.BlockKind
import app.lectio.core.model.InteractionType
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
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
    fun unBloqueSeGuardaConSusSegmentosYEventosYLaSesionAlDia() = runTest {
        val dao = db.sessionDao()
        dao.insert(session())
        dao.saveBlock(session().copy(wordsPresented = 10), block, listOf(segment), listOf(event))
        dao.get("s1")!!.wordsPresented shouldBe 10
        db.blockDao().blocksOf("s1") shouldContainExactly listOf(block)
        db.blockDao().segmentsOf("b1") shouldContainExactly listOf(segment)
        db.blockDao().eventsOf("b1").map { it.copy(rowId = 0) } shouldContainExactly listOf(event)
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
    fun deUnTextoSeSabenSusSesionesLaUltimaYSiTieneAlguna() = runTest {
        val dao = db.sessionDao()
        dao.hasSessions("t1").shouldBeFalse()
        dao.latestOfText("t1").shouldBeNull()
        dao.insert(sessionEntity(id = "a", startedAt = Instant.ofEpochMilli(1_000), completed = true))
        dao.insert(sessionEntity(id = "b", startedAt = Instant.ofEpochMilli(3_000)))
        dao.insert(sessionEntity(id = "c", startedAt = Instant.ofEpochMilli(2_000), completed = true))
        dao.insert(sessionEntity(id = "otro", textId = "t2", startedAt = Instant.ofEpochMilli(9_000)))
        dao.insert(sessionEntity(id = "drill", textId = null, startedAt = Instant.ofEpochMilli(9_500)))
        dao.hasSessions("t1").shouldBeTrue()
        dao.hasSessions("t3").shouldBeFalse()
        // la última lectura es la última empezada, acabada o no
        dao.latestOfText("t1")!!.id shouldBe "b"
        dao.observeOfText("t1").first().map { it.id } shouldContainExactly listOf("b", "c", "a")
    }

    @Test
    fun seRepiteElUltimoTrozoLeidoEnteroAunqueDespuesHayaUnoAMedias() = runTest {
        // docs/10 §70d: repetir es el último trozo completado; la última sesión, a medias, es seguir
        val dao = db.sessionDao()
        dao.latestCompletedOfText("t1").shouldBeNull()
        dao.insert(sessionEntity(id = "a", segmentId = "c0", completed = true, startedAt = Instant.ofEpochMilli(1_000)))
        dao.insert(sessionEntity(id = "b", segmentId = "c1", completed = true, startedAt = Instant.ofEpochMilli(2_000)))
        dao.insert(
            sessionEntity(id = "c", segmentId = "c2", completed = false, startedAt = Instant.ofEpochMilli(3_000)),
        )
        dao.latestCompletedOfText("t1")!!.segmentId shouldBe "c1"
        dao.latestOfText("t1")!!.segmentId shouldBe "c2"
        // una sesión completada sin trozo (fase 1, el texto entero) no es un trozo que repetir
        dao.insert(sessionEntity(id = "d", segmentId = null, completed = true, startedAt = Instant.ofEpochMilli(4_000)))
        dao.latestCompletedOfText("t1")!!.id shouldBe "b"
        dao.latestOfText("t1")!!.id shouldBe "d"
        // ni cuenta la de otro texto
        dao.insert(
            sessionEntity(
                id = "e",
                textId = "t2",
                segmentId = "c9",
                completed = true,
                startedAt = Instant.ofEpochMilli(5_000),
            ),
        )
        dao.latestCompletedOfText("t1")!!.id shouldBe "b"
        dao.latestCompletedOfText("t2")!!.id shouldBe "e"
    }

    @Test
    fun losTrozosLeidosSonLosDeSesionesCompletadasDelTextoSinRepetir() = runTest {
        val dao = db.sessionDao()
        dao.insert(sessionEntity(id = "1", segmentId = "c0", completed = true))
        dao.insert(sessionEntity(id = "2", segmentId = "c0", completed = true))
        dao.insert(sessionEntity(id = "3", segmentId = "c1", completed = true))
        dao.insert(sessionEntity(id = "4", segmentId = "c2", completed = false))
        dao.insert(sessionEntity(id = "5", segmentId = null, completed = true))
        dao.insert(sessionEntity(id = "6", textId = "t2", segmentId = "c3", completed = true))
        dao.completedSegmentIds("t1") shouldContainExactlyInAnyOrder listOf("c0", "c1")
        dao.observeCompletedSegmentIds("t1").first() shouldContainExactlyInAnyOrder listOf("c0", "c1")
        dao.completedSegmentIds("t9").shouldBeEmpty()
    }

    @Test
    fun losTrozosLeidosCoincidenConLosCalculadosAMano() = runTest {
        // Sesiones al azar, con semilla (CLAUDE.md), entre dos textos y cinco trozos
        val sessionArb = Arb.bind(
            Arb.element("t1", "t2"),
            Arb.element("c0", "c1", "c2", "c3", "c4").orNull(0.2),
            Arb.boolean(),
        ) { textId, segmentId, completed -> Triple(textId, segmentId, completed) }
        var run = 0
        checkAll(PropTestConfig(seed = 20_260_918, iterations = 30), Arb.list(sessionArb, 0..12)) { sessions ->
            run++
            val textIds = mapOf("t1" to "t1-$run", "t2" to "t2-$run")
            sessions.forEachIndexed { i, (textId, segmentId, completed) ->
                db.sessionDao().insert(
                    sessionEntity(
                        id = "$run-$i",
                        textId = textIds.getValue(textId),
                        segmentId = segmentId,
                        completed = completed,
                    ),
                )
            }
            val expected = sessions.filter { it.first == "t1" && it.third }.mapNotNull { it.second }.distinct()
            db.sessionDao().completedSegmentIds("t1-$run") shouldContainExactlyInAnyOrder expected
            db.sessionDao().hasSessions("t1-$run") shouldBe sessions.any { it.first == "t1" }
        }
    }

    @Test
    fun elResumenDeCadaTextoEsSuUltimaSesionYSusTrozosLeidosEnteros() = runTest {
        val dao = db.sessionDao()
        dao.observeReadingSummaries().first().shouldBeEmpty()
        dao.insert(sessionEntity(id = "a", segmentId = "c0", completed = true, startedAt = Instant.ofEpochMilli(1_000)))
        dao.insert(sessionEntity(id = "b", segmentId = "c0", completed = true, startedAt = Instant.ofEpochMilli(2_000)))
        // la última lectura cuenta aunque se quedara a medias, pero su trozo no está leído
        dao.insert(
            sessionEntity(id = "c", segmentId = "c1", completed = false, startedAt = Instant.ofEpochMilli(5_000)),
        )
        // una sesión completada sin trozo (fase 1, el texto entero) no es un trozo leído
        dao.insert(sessionEntity(id = "d", segmentId = null, completed = true, startedAt = Instant.ofEpochMilli(3_000)))
        dao.insert(
            sessionEntity(
                id = "e",
                textId = "t2",
                segmentId = "c9",
                completed = false,
                startedAt = Instant.ofEpochMilli(4_000),
            ),
        )
        // un drill puro no es de ningún texto
        dao.insert(
            sessionEntity(id = "drill", textId = null, completed = true, startedAt = Instant.ofEpochMilli(9_000)),
        )
        dao.observeReadingSummaries().first().associateBy { it.textId } shouldBe mapOf(
            // …pero sí que ese texto se leyó entero antes de los trozos: la sesión "d"
            "t1" to TextReadingRow(
                "t1",
                lastReadAt = Instant.ofEpochMilli(5_000),
                completedSegments = 1,
                readWholeBeforeChunks = true,
            ),
            "t2" to TextReadingRow(
                "t2",
                lastReadAt = Instant.ofEpochMilli(4_000),
                completedSegments = 0,
                readWholeBeforeChunks = false,
            ),
        )
    }

    @Test
    fun losResumenesCoincidenConLosCalculadosAMano() = runTest {
        // Sesiones al azar, con semilla (CLAUDE.md), entre dos textos, cinco trozos y diez instantes
        val sessionArb = Arb.bind(
            Arb.element("t1", "t2"),
            Arb.element("c0", "c1", "c2", "c3", "c4").orNull(0.2),
            Arb.boolean(),
            Arb.long(0L..9_000L),
        ) { textId, segmentId, completed, at -> Session(textId, segmentId, completed, Instant.ofEpochMilli(at)) }
        var run = 0
        checkAll(PropTestConfig(seed = 20_260_919, iterations = 30), Arb.list(sessionArb, 0..12)) { sessions ->
            run++
            val textIds = mapOf("t1" to "t1-$run", "t2" to "t2-$run")
            sessions.forEachIndexed { i, s ->
                db.sessionDao().insert(
                    sessionEntity(
                        id = "$run-$i",
                        textId = textIds.getValue(s.textId),
                        segmentId = s.segmentId,
                        completed = s.completed,
                        startedAt = s.startedAt,
                    ),
                )
            }
            val expected = sessions.groupBy { textIds.getValue(it.textId) }.mapValues { (textId, ofText) ->
                TextReadingRow(
                    textId = textId,
                    lastReadAt = ofText.maxOf { it.startedAt },
                    completedSegments = ofText.filter { it.completed }.mapNotNull { it.segmentId }.distinct().size,
                    readWholeBeforeChunks = ofText.any { it.completed && it.segmentId == null },
                )
            }
            db.sessionDao().observeReadingSummaries().first()
                .filter { it.textId in textIds.values }
                .associateBy { it.textId } shouldBe expected
        }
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

    private val text = textEntity()

    private fun session(snapshot: SessionConfigSnapshot = SessionConfigSnapshot.of(UserPreferences(), "NONE", null)) =
        sessionEntity().copy(config = snapshot)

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

    private val event = InteractionEventEntity(
        blockId = "b1",
        segmentIndex = 0,
        atOffsetNanos = 1_000_000_000,
        type = InteractionType.BACK,
        wordIndex = 4,
        valueAfter = null,
    )

    /** Una sesión generada al azar para [losResumenesCoincidenConLosCalculadosAMano]. */
    private data class Session(
        val textId: String,
        val segmentId: String?,
        val completed: Boolean,
        val startedAt: Instant,
    )
}
