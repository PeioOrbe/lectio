package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.database.TimingDatabase
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.data.export.SessionCsv
import app.lectio.data.export.StrengthBackup
import app.lectio.data.export.StrengthExport
import app.lectio.data.library.FileTextRepository
import app.lectio.domain.BaselineRounds
import app.lectio.domain.BodyWordMap
import app.lectio.domain.ComfortFragment
import app.lectio.domain.DashboardReading
import app.lectio.domain.DeviceContext
import app.lectio.domain.ExportFormat
import app.lectio.domain.ObserveTextReadings
import app.lectio.domain.PrepareReading
import app.lectio.domain.ReadingOmission
import app.lectio.domain.RecordComfortFragment
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SettingsRepository
import app.lectio.domain.dashboardReadingsOf
import app.lectio.domain.isMeasuredIn
import app.lectio.domain.trainingSessionsIn
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.engine.tokenizer.Tokenizer
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.ByteArrayOutputStream
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * La sexta causa de exclusión (G676) **sobre Room**, con las puertas juntas, al lado de `ComfortSessionGatesTest`: un
 * trozo empezado en páginas —su sesión la abren `SessionLifecycle` y su fragmento lo guarda `RecordComfortFragment`,
 * los productores de verdad— y después medido en RSVP desde la palabra 0, frente a otro trozo medido sin leer antes en
 * páginas. Lo que se mira son las consultas de verdad: la exclusión que deja el cierre es la que leen el panel y el
 * adaptativo, lo que la sexta no cambia —igual que las otras cinco— sigue igual, y el paquete lo marca.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PagesReadBeforeGatesTest {
    @get:Rule
    val files = TemporaryFolder()

    private lateinit var db: LectioDatabase
    private lateinit var timingDb: TimingDatabase
    private lateinit var sessions: RoomSessionRepository
    private lateinit var texts: FileTextRepository
    private lateinit var lifecycle: SessionLifecycle
    private lateinit var prepare: PrepareReading
    private lateinit var record: RecordComfortFragment
    private val clock = StepClock(Instant.parse("2026-10-17T09:00:00Z"))
    private val profile = SpanishProfile()
    private val chunks: List<TextSegmentRecord> = chunksOf(BODY)
    private val words = BodyWordMap(BODY, chunks, profile)

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java)
            .allowMainThreadQueries()
            .addCallback(LectioDatabase.seed(clock))
            .build()
        timingDb = Room.inMemoryDatabaseBuilder(context, TimingDatabase::class.java).allowMainThreadQueries().build()
        sessions = RoomSessionRepository(db.sessionDao(), db.blockDao(), timingDb.timingDao(), clock)
        texts = FileTextRepository(files.root, db.textDao())
        var sessionIds = 0
        var blockIds = 0
        lifecycle = SessionLifecycle(sessions, clock, { "s${++sessionIds}" }, installedVersionCode = 1)
        prepare = PrepareReading(texts, FixedSettings(), profile) { NO_SEED_EXPECTED }
        record = RecordComfortFragment(sessions, { "b${++blockIds}" }, clock)
    }

    @After
    fun close() {
        db.close()
        timingDb.close()
    }

    @Test
    fun unaLecturaMedidaDeUnTrozoYaEmpezadoEnPaginasQuedaFueraDelAnalisisEnTodasLasPuertas() = runTest {
        texts.save(book(), BODY, chunks)
        clock.advance(Duration.ofSeconds(1))
        val from = clock.instant()
        readInPages(chunk = 0)
        val afterPages = clock.instant()
        clock.advance(Duration.ofSeconds(1))
        val started = measured(chunk = 0)
        val afterStarted = clock.instant()
        val fresh = measured(chunk = 1)
        val all = sessions.observeAll().first()

        withClue("G676: fuera del análisis, ella y su espejo, con las otras cinco en regla; la de control, dentro") {
            started.excludedFromAnalysis shouldBe true
            sessions.step(started.id, 0).shouldNotBeNull().excludedFromAnalysis shouldBe true
            started.completed shouldBe true
            started.timingValid shouldBe true
            started.extractionQualityLow shouldBe false
            started.powerSaveActive shouldBe false
            started.mode shouldBe ReadingMode.RSVP
            fresh.excludedFromAnalysis shouldBe false
        }
        withClue("el panel, en SQL, la omite por estar fuera del análisis; la de control, por no tener preguntas") {
            val steps = RoomDashboardRepository(db.dashboardDao()).observeSteps().first()
            val readings = dashboardReadingsOf(all, steps).associateBy { it.context.sessionId }
            readings.getValue(started.id).shouldBeInstanceOf<DashboardReading.Omitted>().why shouldBe
                ReadingOmission.EXCLUDED_FROM_ANALYSIS
            readings.getValue(fresh.id).shouldBeInstanceOf<DashboardReading.Omitted>().why shouldBe
                ReadingOmission.NOT_MEASURED
        }
        withClue("el adaptativo: el barrido la recorre, como a las otras cinco, y no la observa con comprensión") {
            sessions.closedWithoutOutcome().map { it.id } shouldContainExactly listOf(started.id, fresh.id)
            measuredStepOf(started).isMeasuredIn(started) shouldBe false
            measuredStepOf(fresh).isMeasuredIn(fresh) shouldBe true
        }
        withClue("lo que la sexta no cambia, como las otras cinco: es entrenamiento y la ficha la lista") {
            trainingSessionsIn(all) shouldBe 2
            BaselineRounds(sessions).contaminatedBetween(afterPages, afterStarted) shouldBe true
            BaselineRounds(sessions).contaminatedBetween(from, afterPages) shouldBe false
            val questions = RoomQuestionRepository(db.questionDao(), db.answerDao(), clock)
            val listed = ObserveTextReadings(sessions, questions)(TEXT_ID).first().map { it.step.sessionId }
            listed shouldContainExactlyInAnyOrder listOf(started.id, fresh.id)
        }
        withClue("y el CSV de sesiones la marca en su última columna, deducida de los pasos y los fragmentos") {
            lastColumnOfSessionsCsv() shouldBe mapOf(
                all.single { it.mode == ReadingMode.COMFORT }.id to "0",
                started.id to "1",
                fresh.id to "0",
            )
        }
    }

    /**
     * Una apertura del lector cómodo sobre el trozo [chunk]: su sesión, un fragmento de sus cinco primeras palabras a
     * la vista cinco segundos y la salida, que la cierra a medias.
     */
    private suspend fun readInPages(chunk: Int) {
        val opened = lifecycle.start(prepare(TEXT_ID, chunks[chunk].id), ReadingMode.COMFORT, DEVICE, initialWpm = 0)
        clock.advance(Duration.ofSeconds(5))
        record(opened.id, ComfortFragment(0, 4, words.counts(chunk, 0, 4), activeNanos = 5_000_000_000L))
            .shouldNotBeNull()
        lifecycle.finish(sessions.get(opened.id).shouldNotBeNull(), completed = false)
        clock.advance(Duration.ofMinutes(1))
    }

    /** Una lectura libre en RSVP del trozo [chunk] desde su palabra 0, completa, abierta y cerrada como siempre. */
    private suspend fun measured(chunk: Int): SessionRecord {
        val opened = lifecycle.start(prepare(TEXT_ID, chunks[chunk].id), ReadingMode.RSVP, DEVICE, RSVP_WPM)
        clock.advance(Duration.ofMinutes(1))
        val closed = lifecycle.finish(opened, completed = true)
        clock.advance(Duration.ofMinutes(1))
        return closed
    }

    /** El paso 0 de [session] con la comprensión que le pondrían sus preguntas. */
    private suspend fun measuredStepOf(session: SessionRecord) =
        sessions.step(session.id, 0).shouldNotBeNull().copy(comprehension = 0.8, comprehensionCorrected = 0.7)

    /** `read_in_pages_before` de cada fila de `sessions.csv`, por su `session_id`, con el exportador de verdad. */
    private suspend fun lastColumnOfSessionsCsv(): Map<String, String> {
        val out = ByteArrayOutputStream()
        RoomDataExporter(db, timingDb, NoStrength, clock, appVersionCode = 1).writeTo(out, ExportFormat.SESSIONS_CSV)
        val lines = String(out.toByteArray(), Charsets.UTF_8).lines().filter { it.isNotEmpty() }
        val column = SessionCsv.HEADER.indexOf("read_in_pages_before")
        lines.first().split(',')[column] shouldBe "read_in_pages_before"
        // hasta esa columna ninguna celda lleva comas: el identificador, fechas, números, enums y banderas
        return lines.drop(1).associate { it.substringBefore(',') to it.split(',')[column] }
    }

    /** El libro guardado: un texto propio pegado, bien extraído, de narrativa. */
    private fun book() = TextRecord(
        id = TEXT_ID, title = "El puerto", author = null, source = TextSource.PASTED, originalUri = null,
        contentPath = "texts/$TEXT_ID.txt", contentHash = "hash-$TEXT_ID", language = "es",
        genre = TextGenre.NARRATIVA_SENCILLA, genreAssignedBy = AssignedBy.USER, wordCount = words.totalWords,
        charCount = 0, syllableCount = 0, sentenceCount = 0, paragraphCount = PARAGRAPHS.size, inflesz = null,
        fernandezHuerta = null, meanWordLength = 0.0, meanSentenceLength = 0.0, rareWordRatio = null,
        lexiconId = "NONE", difficultyScore = 0.5, ocrUsed = false, extractionQuality = 1.0,
        importedAt = Instant.EPOCH, lastOpenedAt = null, isCurated = false,
    )

    /** Los ajustes de fábrica, sin cambios. */
    private class FixedSettings : SettingsRepository {
        override val preferences: Flow<UserPreferences> = MutableStateFlow(UserPreferences())

        override suspend fun update(transform: (UserPreferences) -> UserPreferences) = Unit
    }

    /** Un reloj de pared que avanza cuando el test lo dice. */
    private class StepClock(
        private var now: Instant,
    ) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId?): Clock = this

        override fun instant(): Instant = now

        fun advance(by: Duration) {
            now = now.plus(by)
        }
    }

    private companion object {
        const val TEXT_ID = "puerto"
        const val RSVP_WPM = 300

        /** Con los ajustes de fábrica no se sortea nada; si alguien lo hiciera, esta semilla lo diría. */
        const val NO_SEED_EXPECTED = -1L

        val DEVICE = DeviceContext("test", 1, 60f, powerSaveActive = false)

        /** Dos párrafos, un trozo cada uno, con tildes, ñ, `¿`, raya y comillas latinas. */
        val PARAGRAPHS = listOf(
            "Al amanecer, el pescador revisó las redes en el muelle y miró el cielo gris sobre la bahía. " +
                "«Hoy no saldrá nadie», dijo la señora Ibáñez desde la puerta de la lonja.",
            "¿Quién iba a discutírselo? —respondió él, encogiéndose de hombros—. El viento del norte " +
                "llevaba tres días soplando, y las barcas seguían amarradas en fila junto al espigón.",
        )

        val BODY: String = PARAGRAPHS.joinToString("\n")

        /** Un trozo por párrafo, con sus palabras contadas por el tokenizador de verdad, como `SegmentPlanner`. */
        fun chunksOf(body: String): List<TextSegmentRecord> {
            val starts = PARAGRAPHS.runningFold(0) { at, paragraph -> at + paragraph.length + 1 }.dropLast(1)
            val tokenizer = Tokenizer(SpanishProfile())
            return starts.mapIndexed { i, start ->
                val end = starts.getOrNull(i + 1) ?: body.length
                val count = tokenizer.tokenize(body.substring(start, end).trim()).count { it.isWord }
                TextSegmentRecord(
                    id = "$TEXT_ID-k$i", textId = TEXT_ID, kind = SegmentKind.CHUNK, label = "", orderIndex = i,
                    charStart = start, charEnd = end, contentHash = "hash-$TEXT_ID-k$i", wordCount = count,
                    syllableCount = count * 2, difficultyScore = 0.5, genreOverride = null, hasQuestionSet = false,
                )
            }
        }
    }
}

/**
 * Sin fuerza: esta prueba lee `sessions.csv`, y el exportador pide de dónde sale la fuerza (fase 12) sin valor por
 * defecto.
 */
private object NoStrength : StrengthBackup {
    override suspend fun read() = StrengthExport()

    override suspend fun sessionIds() = emptySet<String>()

    override suspend fun latestActivityAt(): Instant? = null

    override suspend fun <R> withinTransaction(block: suspend () -> R): R = block()

    override suspend fun write(plan: StrengthExport): Map<String, Int> = error("esta prueba no restaura")
}
