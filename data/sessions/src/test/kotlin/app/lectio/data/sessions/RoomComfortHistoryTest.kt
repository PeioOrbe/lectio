package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.database.TimingDatabase
import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.domain.ComfortFragment
import app.lectio.domain.ComfortPaceSample
import app.lectio.domain.RecordComfortFragment
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.WordCounts
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El ritmo de un libro en páginas sobre Room (G608): lo que lee [RoomComfortHistory] es lo que escribe el lector
 * cómodo. Los fragmentos se guardan con `RecordComfortFragment` y `RoomSessionRepository` de verdad, no a mano: así
 * se ve que el productor deja el texto donde la consulta lo busca —en el paso 0 de la sesión, porque
 * `session_block` no lo guarda— y que el modo del fragmento es el que filtra.
 *
 * `ComfortSessionDaoTest` ya prueba la consulta; aquí se vigila lo que es de esta clase: la traducción a
 * [ComfortPaceSample] y que pedir ningún fragmento no los devuelva todos (en SQLite, `LIMIT -1` no tiene límite).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomComfortHistoryTest {
    private lateinit var db: LectioDatabase
    private lateinit var timingDb: TimingDatabase
    private lateinit var sessions: RoomSessionRepository
    private lateinit var record: RecordComfortFragment
    private lateinit var history: RoomComfortHistory
    private val clock = SteppedClock(Instant.parse("2026-10-17T09:00:00Z"))

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        timingDb = Room.inMemoryDatabaseBuilder(context, TimingDatabase::class.java).allowMainThreadQueries().build()
        sessions = RoomSessionRepository(db.sessionDao(), db.blockDao(), timingDb.timingDao(), clock)
        var n = 0
        record = RecordComfortFragment(sessions, { "b${++n}" }, clock)
        history = RoomComfortHistory(db.sessionDao())
    }

    @After
    fun close() {
        db.close()
        timingDb.close()
    }

    @Test
    fun losFragmentosEnPaginasDelLibroVuelvenElUltimoPrimeroConSusPalabrasYSuTiempo() = runTest {
        sessions.create(sessionOf("cerrada", "t1", "t1-k0", ReadingMode.COMFORT))
        read("cerrada", words = 100, seconds = 30)
        read("cerrada", words = 50, seconds = 20)
        val lifecycle = SessionLifecycle(sessions, clock, { "nunca" }, installedVersionCode = 1)
        lifecycle.finish(checkNotNull(sessions.get("cerrada")), completed = true)
        sessions.create(sessionOf("abierta", "t1", "t1-k1", ReadingMode.COMFORT))
        read("abierta", words = 80, seconds = 40)
        // ni una lectura en RSVP del mismo libro ni una en páginas de otro
        sessions.create(sessionOf("rsvp", "t1", "t1-k2", ReadingMode.RSVP))
        val rsvp = checkNotNull(sessions.get("rsvp"))
        sessions.saveBlock(rsvp, rsvpBlock("rsvp"), segments = emptyList(), samples = emptyList(), events = emptyList())
        sessions.create(sessionOf("otro", "t2", "t2-k0", ReadingMode.COMFORT))
        read("otro", words = 500, seconds = 60)

        withClue("de la cerrada y de la abierta, el más reciente primero") {
            history.recent("t1", limit = 10) shouldContainExactly listOf(
                ComfortPaceSample(words = 80, activeMillis = 40_000),
                ComfortPaceSample(words = 50, activeMillis = 20_000),
                ComfortPaceSample(words = 100, activeMillis = 30_000),
            )
        }
        history.recent("t1", limit = 2) shouldContainExactly listOf(
            ComfortPaceSample(words = 80, activeMillis = 40_000),
            ComfortPaceSample(words = 50, activeMillis = 20_000),
        )
        history.recent("t3", limit = 10).shouldBeEmpty()
    }

    @Test
    fun pedirNingunFragmentoNoLosDevuelveTodos() = runTest {
        sessions.create(sessionOf("abierta", "t1", "t1-k0", ReadingMode.COMFORT))
        read("abierta", words = 80, seconds = 40)

        history.recent("t1", limit = 0).shouldBeEmpty()
        history.recent("t1", limit = -1).shouldBeEmpty()
    }

    /** Un fragmento de [words] palabras pasadas con tiempo en [seconds] segundos, diez después del anterior. */
    private suspend fun read(
        sessionId: String,
        words: Int,
        seconds: Long,
    ) {
        clock.advance(Duration.ofSeconds(10))
        val counts = WordCounts(words = words, chars = words * 5, syllables = words * 2)
        checkNotNull(record(sessionId, ComfortFragment(0, words - 1, counts, seconds * 1_000_000_000L)))
    }

    private fun sessionOf(
        id: String,
        textId: String,
        segmentId: String,
        mode: ReadingMode,
    ) = SessionRecord(
        id = id, profileId = "local", startedAt = clock.instant(), endedAt = null, mode = mode, textId = textId,
        segmentId = segmentId, levelId = null, plannedBy = SessionOrigin.FREE, role = SessionRole.STANDARD.name,
        experimentRunId = null, experimentArm = null, textGenre = TextGenre.NARRATIVA_SENCILLA,
        textDifficultyScore = 0.35, difficultyFormulaId = "DIFFICULTY_1", wordsPresented = 0, charsPresented = 0,
        syllablesPresented = 0, activeMillis = 0, nominalWpm = 0, nominalMillis = 0, achievedWpm = 0.0,
        comprehension = null, comprehensionCorrected = null, effectiveWpm = null, scoreFormulaId = "NONE",
        retentionImmediate = null, backtrackCount = 0, pauseCount = 0, speedAdjustCount = 0, completed = false,
        timingValid = true, extractionQualityLow = false, powerSaveActive = false, excludedFromAnalysis = true,
        timingJitterP95Nanos = 0, displayRefreshHz = 60f, deviceModel = "test", appVersionCode = 1,
        config = SessionConfigSnapshot.of(UserPreferences(), lexiconId = "NONE", orpAbSeed = null),
    )

    /** Un fragmento de RSVP, el más reciente de todos: si el modo no filtrara, saldría el primero. */
    private fun rsvpBlock(sessionId: String) = BlockRecord(
        id = "rsvp-b", sessionId = sessionId, orderIndex = 0, kind = BlockKind.RSVP, mode = ReadingMode.RSVP,
        startedAt = clock.instant(), endedAt = clock.instant().plusSeconds(3_600), nominalWpm = 300,
        achievedWpm = 298.0, wordsPresented = 300, charsPresented = 1_400, syllablesPresented = 600,
        itemsPresented = 300, activeMillis = 60_000, nominalMillis = 60_000, backtrackCount = 0,
        timingErrorMeanNanos = 0, timingJitterP95Nanos = 0, timingValid = true, timingErrorSignedNanos = 0,
        timingEventCount = 299, comprehension = null, comprehensionCorrected = null, accuracy = null,
        startWordIndex = 0, endWordIndex = 299,
    )

    /** Un reloj de pared que avanza cuando el test lo dice. */
    private class SteppedClock(private var now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId?): Clock = this

        override fun instant(): Instant = now

        fun advance(by: Duration) {
            now = now.plus(by)
        }
    }
}
