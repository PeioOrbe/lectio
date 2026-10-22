package app.lectio.data.strength

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.StrengthDatabase
import app.lectio.core.model.CaptureFormat
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthPreferences
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthUploadState
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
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
 * Las sesiones de la capa B sobre una `strength.db` de verdad (contrato de la capa B, §4.6): lo que se crea vuelve
 * igual por los traductores de `StrengthMappers`, las abiertas y las últimas salen en su orden, y la grabación y la
 * subida escriben sus columnas sin pisarse. Las consultas en sí las prueba `StrengthDaoTest`, en `:core:database`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomStrengthSessionsTest {
    private lateinit var db: StrengthDatabase
    private lateinit var sessions: RoomStrengthSessions

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, StrengthDatabase::class.java).allowMainThreadQueries().build()
        sessions = RoomStrengthSessions(db.strengthDao())
    }

    @After
    fun close() = db.close()

    @Test
    fun loQueSeCreaVuelveIgualYLasAbiertasYLasUltimasSalenEnSuOrden() = runTest {
        val monday = session("lunes", at(0))
        val tuesday = session("martes", at(DAY))
            .copy(endedAt = at(DAY + 3_600), endReason = StrengthEndReason.USER_STOPPED)
        val wednesday = session("miércoles", at(2 * DAY))
        listOf(monday, tuesday, wednesday).forEach { sessions.create(it) }

        sessions.session("martes") shouldBe tuesday
        sessions.session("nadie").shouldBeNull()
        sessions.openSessions() shouldContainExactly listOf(monday, wednesday)
        sessions.observeRecent(2).first() shouldContainExactly listOf(wednesday, tuesday)
    }

    @Test
    fun laGrabacionYLaSubidaEscribenSusColumnasSinPisarse() = runTest {
        val open = session("s1", at(0))
        sessions.create(open)

        sessions.setLiveGapCount("s1", 2)
        sessions.finish(
            id = "s1",
            endedAt = at(2_700),
            endReason = StrengthEndReason.INTERRUPTED_STORAGE,
            recordedDurationMicros = 2_699_966_667,
            uploadState = StrengthUploadState.PENDING,
        )
        sessions.setUpload("s1", StrengthUploadState.DONE, attempts = 1, lastError = null, lastAttemptAt = at(3_000))

        sessions.session("s1") shouldBe open.copy(
            liveGapCount = 2,
            endedAt = at(2_700),
            endReason = StrengthEndReason.INTERRUPTED_STORAGE,
            recordedDurationMicros = 2_699_966_667,
            uploadState = StrengthUploadState.DONE,
            uploadAttempts = 1,
            uploadLastAttemptAt = at(3_000),
        )
        withClue("una sesión que no está no cambia nada ni lanza") {
            sessions.setLiveGapCount("nadie", 1)
            sessions.session("nadie").shouldBeNull()
        }
    }

    /**
     * Las cerradas pendientes de subir, de la más antigua a la más reciente: las que se miran por si su grabación ya no
     * está en la tableta (L5-3). Ni la abierta, que es de la grabación, ni las que ya no esperan subida.
     */
    @Test
    fun lasCerradasPendientesDeSubirSalenEnSuOrdenYNingunaMas() = runTest {
        val closed = { id: String, start: Instant ->
            session(id, start).copy(endedAt = start.plusSeconds(3_600), endReason = StrengthEndReason.USER_STOPPED)
        }
        val tuesday = closed("martes", at(DAY))
        val monday = closed("lunes", at(0))
        listOf(
            tuesday,
            monday,
            session("abierta", at(2 * DAY)),
            closed("subida", at(3 * DAY)).copy(uploadState = StrengthUploadState.DONE),
            closed("perdida", at(4 * DAY)).copy(uploadState = StrengthUploadState.LOST),
        ).forEach { sessions.create(it) }

        sessions.closedPendingUploads() shouldContainExactly listOf(monday, tuesday)
    }

    @Test
    fun loQueNoTieneSentidoSeRechazaAntesDeLlegarALaBase() = runTest {
        sessions.create(session("s1", at(0)))

        withClue("en SQLite, un límite negativo no limita nada") {
            shouldThrow<IllegalArgumentException> { sessions.observeRecent(-1) }
        }
        shouldThrow<IllegalArgumentException> { sessions.setLiveGapCount("s1", -1) }
        withClue("crear dos veces la misma no la reescribe") {
            shouldThrow<SQLiteConstraintException> { sessions.create(session("s1", at(DAY))) }
            sessions.session("s1")?.startedAt shouldBe at(0)
        }
    }
}

/** Un día, en segundos. */
private const val DAY = 86_400L

private val T0: Instant = Instant.parse("2026-10-16T18:00:00Z")

private fun at(seconds: Long): Instant = T0.plusSeconds(seconds)

/** Una sesión recién abierta, en directo, como la escribe `StartStrengthSession`. */
private fun session(
    id: String,
    startedAt: Instant,
) = StrengthSessionRecord(
    id = id, startedAt = startedAt, endedAt = null, endReason = null, recordedDurationMicros = null,
    linkMode = StrengthLinkMode.LIVE, liveGapCount = 0, registryState = StrengthRegistryState.PROVISIONAL,
    definitiveAt = null, analyzerId = null, analyzerThresholdsHash = null, unreliable = false,
    uploadState = StrengthUploadState.PENDING, uploadAttempts = 0, uploadLastError = null, uploadLastAttemptAt = null,
    videoFileName = "$id.lfz", videoDeletedAt = null, deviceModel = "samsung SM-X620", appVersionCode = 3,
    config = StrengthPreferences().snapshot(CaptureFormat(1080, 1920, 30, 8_000_000, StrengthPreferences.FRONT_LENS)),
)
