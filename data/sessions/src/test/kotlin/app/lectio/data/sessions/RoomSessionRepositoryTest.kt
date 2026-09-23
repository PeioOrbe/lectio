package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.database.TimingDatabase
import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.InteractionType
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.domain.TextReadingSummary
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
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
    fun cerrarSumaAlPerfilUnaVezEnLaMismaTransaccionYSinPerfilNoTocaNada() = runTest {
        // esta base nace sin el perfil sembrado: cerrar falla y la sesión se queda abierta
        repository.create(session)
        val closed = session.copy(endedAt = Instant.ofEpochMilli(9_000), activeMillis = 90_000, wordsPresented = 500)
        runCatching { repository.close(closed) }.isFailure.shouldBeTrue()
        repository.get("s1")!!.isOpen.shouldBeTrue()

        val context: Context = ApplicationProvider.getApplicationContext()
        val seeded = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java)
            .allowMainThreadQueries()
            .addCallback(LectioDatabase.seed(Clock.fixed(Instant.ofEpochMilli(0), ZoneOffset.UTC)))
            .build()
        try {
            val sessions = RoomSessionRepository(seeded.sessionDao(), seeded.blockDao(), timingDb.timingDao())
            sessions.create(session)
            sessions.close(closed).shouldBeTrue()
            sessions.get("s1") shouldBe closed
            seeded.profileDao().get("local")!!.let {
                it.totalSessions shouldBe 1
                it.totalActiveMillis shouldBe 90_000
                it.totalWordsProcessed shouldBe 500
            }
            // otra vez, y con el registro de antes del cierre: lo decide la fila, que ya está cerrada
            sessions.close(closed).shouldBeFalse()
            sessions.close(session.copy(endedAt = Instant.ofEpochMilli(9_500))).shouldBeFalse()
            seeded.profileDao().get("local")!!.totalSessions shouldBe 1
        } finally {
            seeded.close()
        }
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

    @Test
    fun lasSesionesDeUnTextoLaMasRecientePrimero() = runTest {
        repository.hasSessions("t1").shouldBeFalse()
        repository.observeOfText("t1").first().shouldBeEmpty()
        repository.create(ofText("a", "t1", startedAt = 1_000))
        repository.create(ofText("b", "t1", startedAt = 3_000))
        repository.create(ofText("c", "t1", startedAt = 2_000))
        repository.create(ofText("otro", "t2", startedAt = 9_000))
        repository.create(session.copy(id = "drill", startedAt = Instant.ofEpochMilli(9_500)))
        repository.hasSessions("t1").shouldBeTrue()
        repository.hasSessions("t3").shouldBeFalse()
        repository.observeOfText("t1").first().map { it.id } shouldContainExactly listOf("b", "c", "a")
    }

    @Test
    fun losTrozosLeidosEnterosSonUnConjuntoAlDia() = runTest {
        repository.observeCompletedSegmentIds("t1").first().shouldBeEmpty()
        repository.create(ofText("1", "t1", segmentId = "c0", completed = true))
        repository.create(ofText("2", "t1", segmentId = "c0", completed = true))
        // a medias no está leído; sin trozo (fase 1) no es un trozo; de otro texto no cuenta
        repository.create(ofText("3", "t1", segmentId = "c1", completed = false))
        repository.create(ofText("4", "t1", segmentId = null, completed = true))
        repository.create(ofText("5", "t2", segmentId = "c2", completed = true))
        repository.observeCompletedSegmentIds("t1").first() shouldBe setOf("c0")
        // acabar la de a medias la añade
        repository.update(ofText("3", "t1", segmentId = "c1", completed = true))
        repository.observeCompletedSegmentIds("t1").first() shouldBe setOf("c0", "c1")
    }

    @Test
    fun laBibliotecaSabeLaUltimaLecturaYLosTrozosLeidosDeCadaTexto() = runTest {
        repository.observeReadingSummaries().first() shouldBe emptyMap()
        repository.create(ofText("a", "t1", segmentId = "c0", completed = true, startedAt = 1_000))
        repository.create(ofText("b", "t1", segmentId = "c1", completed = true, startedAt = 2_000))
        repository.create(ofText("c", "t1", segmentId = "c0", completed = true, startedAt = 3_000))
        // la última lectura es la última empezada, aunque se quedara a medias
        repository.create(ofText("d", "t1", segmentId = "c2", completed = false, startedAt = 4_000))
        repository.create(ofText("e", "t2", segmentId = null, completed = true, startedAt = 5_000))
        // un drill puro no es de ningún texto
        repository.create(session.copy(id = "drill", startedAt = Instant.ofEpochMilli(9_000)))
        repository.observeReadingSummaries().first() shouldBe mapOf(
            "t1" to TextReadingSummary(lastReadAt = Instant.ofEpochMilli(4_000), completedChunks = 2),
            // «e» leyó t2 entero sin trozo: ningún trozo leído, pero el texto se leyó (fase 1)
            "t2" to TextReadingSummary(
                lastReadAt = Instant.ofEpochMilli(5_000),
                completedChunks = 0,
                readWholeBeforeChunks = true,
            ),
        )
    }

    @Test
    fun laPodaBorraSoloLasMuestrasAnterioresYDejaLosBloques() = runTest {
        // docs/10 §29b: las muestras se podan; los agregados de timing de cada bloque se quedan
        repository.create(session)
        val old = block
        val recent = block.copy(
            id = "b2",
            orderIndex = 1,
            startedAt = Instant.ofEpochMilli(5_000),
            endedAt = Instant.ofEpochMilli(8_000),
        )
        repository.saveBlock(session, old, listOf(segment), listOf(sample, sample.copy(itemIndex = 4)), listOf(event))
        repository.saveBlock(
            session,
            recent,
            listOf(segment.copy(blockId = "b2")),
            listOf(sample.copy(blockId = "b2")),
            listOf(event.copy(blockId = "b2")),
        )
        // antes del cierre del primer bloque no hay nada que podar
        repository.pruneSamplesRecordedBefore(old.endedAt) shouldBe 0
        repository.pruneSamplesRecordedBefore(recent.endedAt) shouldBe 2
        timingDb.timingDao().samplesOf("b1").shouldBeEmpty()
        timingDb.timingDao().samplesOf("b2").map { it.blockId } shouldContainExactly listOf("b2")
        repository.blocksOf("s1") shouldContainExactly listOf(old, recent)
    }

    @Test
    fun lasObservacionesSonLasCerradasMedidasYDentroDelAnalisisDeAntiguaAReciente() = runTest {
        repository.measuredForAnalysis().shouldBeEmpty()
        val closed = session.copy(endedAt = Instant.ofEpochMilli(9_000), completed = true, excludedFromAnalysis = false)
        repository.create(closed.copy(id = "b", startedAt = Instant.ofEpochMilli(3_000), comprehension = 0.9))
        repository.create(closed.copy(id = "a", startedAt = Instant.ofEpochMilli(1_000), comprehension = 0.7))
        // sin medir no es una observación; excluida tampoco; abierta tampoco, aunque tenga comprensión
        repository.create(closed.copy(id = "sinMedir", startedAt = Instant.ofEpochMilli(2_000), comprehension = null))
        repository.create(closed.copy(id = "excluida", comprehension = 0.95, excludedFromAnalysis = true))
        repository.create(session.copy(id = "abierta", comprehension = 0.8, excludedFromAnalysis = false))
        repository.measuredForAnalysis().map { it.id } shouldContainExactly listOf("a", "b")
    }

    @Test
    fun lasSesionesDeUnNivelSonLasQuePlanificoSuProgramaDeAntiguaAReciente() = runTest {
        repository.ofLevel(1).shouldBeEmpty()
        val planned = session.copy(plannedBy = SessionOrigin.LEVEL_PROGRAM, levelId = 1)
        repository.create(planned.copy(id = "b", startedAt = Instant.ofEpochMilli(3_000)))
        repository.create(planned.copy(id = "a", startedAt = Instant.ofEpochMilli(1_000)))
        // otro nivel no; y una libre del mismo nivel tampoco cuenta para desbloquear (docs/07 §6)
        repository.create(planned.copy(id = "otroNivel", levelId = 2))
        repository.create(session.copy(id = "libre", levelId = 1))
        repository.ofLevel(1).map { it.id } shouldContainExactly listOf("a", "b")
        repository.ofLevel(2).map { it.id } shouldContainExactly listOf("otroNivel")
    }

    @Test
    fun lasCerradasSinAjusteSonLasQueElBarridoAplicaDeAntiguaAReciente() = runTest {
        repository.closedWithoutOutcome().shouldBeEmpty()
        val closed = session.copy(endedAt = Instant.ofEpochMilli(9_000), completed = true)
        repository.create(closed.copy(id = "b", startedAt = Instant.ofEpochMilli(3_000)))
        repository.create(closed.copy(id = "a", startedAt = Instant.ofEpochMilli(1_000)))
        // sin medir también: su fatiga cuenta para el adaptativo (docs/04 §6.4), y NOT_MEASURED es un ajuste
        repository.create(closed.copy(id = "sinMedir", startedAt = Instant.ofEpochMilli(2_000), comprehension = null))
        // abierta no: el adaptativo lee sesiones cerradas
        repository.create(session.copy(id = "abierta"))
        repository.closedWithoutOutcome().map { it.id } shouldContainExactly listOf("a", "sinMedir", "b")
        // la que ya dejó su ajuste en cualquier bucket sale de la lista
        db.adaptiveDao().insertUpdate(
            AdaptiveUpdateRecord(
                id = "u1", sessionId = "sinMedir",
                bucket = AdaptiveBucket("local", ModeFamily.WORD_BY_WORD, GenreFamily.NARRATIVE),
                observedWpm = null, observedComprehensionRaw = null, observedComprehensionCorrected = null,
                observationWeight = 0.0, reason = "NOT_MEASURED", targetBefore = 300, targetAfter = 300,
                sustainableWpm = null, sustainableWpmError = null, fitConfidence = 0.0, observationCount = 0,
                curveActive = false, plateauDetected = false, probeNext = false, probeWpm = null,
                fatigueAdvice = emptyList(), plateauAdvice = emptyList(), recordedAt = Instant.ofEpochMilli(9_500),
            ).toEntity(),
        )
        repository.closedWithoutOutcome().map { it.id } shouldContainExactly listOf("a", "b")
    }

    @Test
    fun elPapelSeGuardaPorSuNombre() = runTest {
        repository.create(session.copy(id = "sondeo", role = SessionRole.PROBE.name))
        repository.create(session)
        repository.get("sondeo")!!.role shouldBe "PROBE"
        repository.get("s1")!!.role shouldBe "STANDARD"
    }

    /** Una sesión de un texto, con su trozo; el resto como [session]. */
    private fun ofText(
        id: String,
        textId: String,
        segmentId: String? = null,
        completed: Boolean = false,
        startedAt: Long = 1_000,
    ) = session.copy(
        id = id,
        textId = textId,
        segmentId = segmentId,
        completed = completed,
        startedAt = Instant.ofEpochMilli(startedAt),
    )

    private val snapshot = SessionConfigSnapshot.of(
        UserPreferences(readerTheme = ReaderTheme.LIGHT, orpEnabled = true),
        lexiconId = "NONE",
        orpAbSeed = 7L,
    )

    private val session = SessionRecord(
        id = "s1", profileId = "local", startedAt = Instant.ofEpochMilli(1_000), endedAt = null,
        mode = ReadingMode.RSVP_ORP, textId = null, segmentId = null, levelId = null, plannedBy = SessionOrigin.FREE,
        role = SessionRole.STANDARD.name, experimentRunId = null, experimentArm = null,
        textGenre = TextGenre.NARRATIVA_SENCILLA,
        textDifficultyScore = 0.35, difficultyFormulaId = "DIFFICULTY_1",
        wordsPresented = 0, charsPresented = 0, syllablesPresented = 0, activeMillis = 0,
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
