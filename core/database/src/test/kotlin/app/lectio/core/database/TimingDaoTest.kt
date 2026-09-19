package app.lectio.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.entity.PresentationSampleEntity
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Las muestras de timing en `timing.db`, sin la base del histórico al lado. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TimingDaoTest {
    private lateinit var db: TimingDatabase

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, TimingDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    @Test
    fun lasMuestrasSeLeenPorBloqueEnOrdenDeSegmentoEItem() = runTest {
        val dao = db.timingDao()
        dao.insertSamples(
            listOf(
                sample("b1", segmentIndex = 1, itemIndex = 0),
                sample("b2", segmentIndex = 0, itemIndex = 0),
                sample("b1", segmentIndex = 0, itemIndex = 7),
                sample("b1", segmentIndex = 0, itemIndex = 2),
            ),
        )
        dao.samplesOf("b1").map { it.segmentIndex to it.itemIndex } shouldContainExactly
            listOf(0 to 2, 0 to 7, 1 to 0)
        dao.samplesOf("b2").single().let {
            it.recordedAt shouldBe Instant.ofEpochMilli(3_300)
            it.actualDurationNanos.shouldBeNull()
            it.orpStrategyId shouldBe "PROPORTIONAL"
        }
        dao.samplesOf("nada").shouldBeEmpty()
    }

    @Test
    fun laPodaBorraLoAnteriorAlCorteYConservaLoReciente() = runTest {
        val dao = db.timingDao()
        val old = Instant.parse("2026-01-10T10:00:00Z")
        val recent = Instant.parse("2026-08-01T10:00:00Z")
        dao.insertSamples(
            listOf(
                sample("viejo", itemIndex = 0, recordedAt = old),
                sample("viejo", itemIndex = 1, recordedAt = old),
                sample("reciente", itemIndex = 0, recordedAt = recent),
            ),
        )
        dao.pruneRecordedBefore(old) shouldBe 0 // el corte es estricto: lo del mismo instante se queda
        dao.pruneRecordedBefore(Instant.parse("2026-03-19T00:00:00Z")) shouldBe 2
        dao.samplesOf("viejo").shouldBeEmpty()
        dao.samplesOf("reciente").single().recordedAt shouldBe recent
        dao.pruneRecordedBefore(Instant.parse("2026-03-19T00:00:00Z")) shouldBe 0
    }

    /** Sin duración real: la aparición la cortó un salto. */
    private fun sample(
        blockId: String,
        segmentIndex: Int = 0,
        itemIndex: Int,
        recordedAt: Instant = Instant.ofEpochMilli(3_300),
    ) = PresentationSampleEntity(
        blockId = blockId, recordedAt = recordedAt, segmentIndex = segmentIndex, itemIndex = itemIndex,
        wordIndex = itemIndex, itemChars = 5, itemWords = 1, nominalDurationNanos = 200_000_000,
        actualDurationNanos = null, nominalOnsetNanos = 0, onsetOffsetNanos = 0, orpIndex = 1,
        orpStrategyId = "PROPORTIONAL", anchorRelaxed = false,
    )
}
