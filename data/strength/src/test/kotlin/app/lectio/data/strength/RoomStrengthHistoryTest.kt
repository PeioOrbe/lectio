package app.lectio.data.strength

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.StrengthDatabase
import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.CaptureFormat
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthPreferences
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthRepRecord
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.core.model.StrengthUploadState
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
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
 * Lo que queda de las sesiones sobre una `strength.db` de verdad (capa E, G826), por los traductores de
 * `StrengthMappers`: el registro de una sesión llega con sus series por su puesto, las reps de cada una en su orden y
 * las dudas en el de `doubtsOf`, aunque se escribieran desordenadas y Room las dé sin orden; y los pesos corporales se
 * apuntan sin reescribir ninguno y se ven al día. Las consultas en sí, y que se refrescan enteras, las prueba
 * `StrengthDaoTest`, en `:core:database`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomStrengthHistoryTest {
    private lateinit var db: StrengthDatabase
    private lateinit var history: RoomStrengthHistory
    private lateinit var weights: RoomBodyWeights

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, StrengthDatabase::class.java).allowMainThreadQueries().build()
        history = RoomStrengthHistory(db.strengthDao())
        weights = RoomBodyWeights(db.strengthDao())
    }

    @After
    fun close() = db.close()

    @Test
    fun elRegistroDeUnaSesionLlegaEnOrdenConSusRepsYSusDudas() = runTest {
        val dao = db.strengthDao()
        listOf(session("lunes", at(0)), session("martes", at(DAY))).forEach { dao.insertSession(it.toEntity()) }
        val first = set("lunes", 0)
        val second = set("lunes", 1)
        // Escritas al revés: las series, las reps y las dudas.
        val reps = reps(second, 2).reversed() + reps(first, 3).reversed()
        dao.replaceSets("lunes", listOf(second, first).map { it.toEntity() }, reps.map { it.toEntity() })
        val shownLater = doubt("d1", second, askedAt = at(300))
        val shownEarlier = doubt("d2", first, askedAt = at(200))
        val notShown = doubt("d3", second, askedAt = null)
        listOf(shownLater, shownEarlier, notShown).forEach { dao.insertDoubt(it.toEntity()) }

        val detail = history.observeSession("lunes").first().shouldNotBeNull()

        detail.records.session shouldBe session("lunes", at(0))
        detail.records.sets shouldContainExactly listOf(first, second)
        withClue("las reps de cada serie, en su orden, serie tras serie") {
            detail.records.reps shouldContainExactly reps(first, 3) + reps(second, 2)
        }
        withClue("las dudas, como doubtsOf: delante la que no se ha enseñado, y después por cuándo") {
            detail.doubts shouldContainExactly listOf(notShown, shownEarlier, shownLater)
        }
        history.observeSession("nadie").first().shouldBeNull()
        withClue("desde el martes, el martes, sin series; y todas, de la más nueva a la más vieja") {
            history.observeSince(at(DAY)).first().map { it.session.id } shouldContainExactly listOf("martes")
            history.observeSince(at(DAY)).first().single().sets.shouldBeEmpty()
            history.observeAll().first().map { it.id } shouldContainExactly listOf("martes", "lunes")
        }
    }

    @Test
    fun losPesosSeApuntanSinReescribirNingunoYSeVenAlDia() = runTest {
        weights.observe().first().shouldBeEmpty()
        val older = BodyWeightRecord(id = "p1", recordedAt = at(0), kg = 78.4)
        val newer = BodyWeightRecord(id = "p2", recordedAt = at(9 * DAY), kg = 77.9)

        weights.record(older)
        weights.record(newer)

        weights.observe().first() shouldContainExactly listOf(newer, older)
        withClue("el mismo lector para las dominadas") { weights.entries() shouldContainExactly listOf(newer, older) }
        withClue("uno con un id que ya está no reescribe el que había: lanza, y no cambia nada") {
            shouldThrow<SQLiteConstraintException> { weights.record(older.copy(kg = 90.0)) }
            weights.observe().first() shouldContainExactly listOf(newer, older)
        }
    }
}

/** Un día, en segundos. */
private const val DAY = 86_400L

private val T0: Instant = Instant.parse("2026-10-17T18:00:00Z")

private fun at(seconds: Long): Instant = T0.plusSeconds(seconds)

/** Una sesión cerrada y provisional, como la deja el directo. */
private fun session(
    id: String,
    startedAt: Instant,
) = StrengthSessionRecord(
    id = id, startedAt = startedAt, endedAt = startedAt.plusSeconds(3_600), endReason = StrengthEndReason.USER_STOPPED,
    recordedDurationMicros = null, linkMode = StrengthLinkMode.LIVE, liveGapCount = 0,
    registryState = StrengthRegistryState.PROVISIONAL, definitiveAt = null, analyzerId = null,
    analyzerThresholdsHash = null, unreliable = false, uploadState = StrengthUploadState.NOT_NEEDED,
    uploadAttempts = 0, uploadLastError = null, uploadLastAttemptAt = null, videoFileName = "$id.lfz",
    videoDeletedAt = null, deviceModel = "samsung SM-X620", appVersionCode = 3,
    config = StrengthPreferences().snapshot(CaptureFormat(1080, 1920, 30, 8_000_000, StrengthPreferences.FRONT_LENS)),
)

/** La serie [orderIndex] de [sessionId]: cinco sentadillas con 80 kg, todo dado por seguro. */
private fun set(
    sessionId: String,
    orderIndex: Int,
) = StrengthSetRecord(
    id = "$sessionId-$orderIndex", sessionId = sessionId, orderIndex = orderIndex, exercise = StrengthExercise.SQUAT,
    exerciseOrigin = FieldOrigin.DETECTED, exerciseConfidence = 0.97,
    startMicros = 4_000_000L + orderIndex * 41_000_000L, endMicros = 17_600_000L + orderIndex * 41_000_000L,
    detectedRepCount = 5, repCount = 5, repCountOrigin = FieldOrigin.DETECTED, repCountConfidence = 0.95,
    loadKg = 80.0, loadOrigin = LoadOrigin.DETECTED, detectedLoadKg = 80.0, loadConfidence = 0.93,
    discsRead = null, clipName = null, clipSha256 = null,
)

/** Las [count] reps de [set], cada 2,8 s desde su inicio. */
private fun reps(
    set: StrengthSetRecord,
    count: Int,
): List<StrengthRepRecord> = (0 until count).map { k ->
    val start = set.startMicros + k * 2_800_000L
    StrengthRepRecord(
        setId = set.id, repIndex = k, startMicros = start, turnMicros = start + 1_200_000L,
        endMicros = start + 2_400_000L, confidence = 0.95, bottomReached = null, topReached = true,
        meanConcentricVelocityCmPerS = 41.5, rangeOfMotionCm = null,
    )
}

/** Una duda del detector sobre las reps de [set], enseñada en [askedAt] o todavía no. */
private fun doubt(
    id: String,
    set: StrengthSetRecord,
    askedAt: Instant?,
) = StrengthDoubtRecord(
    id = id, sessionId = set.sessionId, setId = set.id, setStartMicros = set.startMicros, kind = DoubtKind.REPS,
    raisedBy = DoubtRaisedBy.DETECTOR, moment = DoubtMoment.REST, confidence = 0.55, detected = "5", answer = null,
    outcome = DoubtOutcome.PENDING, askedAt = askedAt, answeredAt = null, reaskOf = null,
)
