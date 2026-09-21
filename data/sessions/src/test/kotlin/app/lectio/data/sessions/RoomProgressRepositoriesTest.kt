package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.model.LevelProgressRecord
import app.lectio.core.model.UserProfileRecord
import io.kotest.assertions.throwables.shouldThrow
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

/**
 * Los niveles y el perfil (docs/03 §2.8) sobre una base que nace con sus filas
 * (`LectioDatabase.seed`): los dos repositorios solo leen y actualizan, y se niegan a actualizar
 * una fila que no existe en vez de callar.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomProgressRepositoriesTest {
    private lateinit var db: LectioDatabase
    private lateinit var levels: RoomLevelRepository
    private lateinit var profiles: RoomProfileRepository

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java)
            .allowMainThreadQueries()
            .addCallback(LectioDatabase.seed(Clock.fixed(CREATED_AT, ZoneOffset.UTC)))
            .build()
        levels = RoomLevelRepository(db.levelDao())
        profiles = RoomProfileRepository(db.profileDao())
    }

    @After
    fun close() = db.close()

    @Test
    fun losNueveNivelesEstanDesdeElPrincipioYSeActualizan() = runTest {
        levels.observeAll().first().map { it.levelId } shouldContainExactly (1..9).toList()
        levels.get(1) shouldBe LevelProgressRecord(
            levelId = 1,
            unlockedAt = CREATED_AT,
            completedAt = null,
            sessionsCompleted = 0,
            bestComprehension = null,
            bestSustainableWpm = null,
        )
        levels.get(2)!!.unlockedAt.shouldBeNull()
        levels.get(10).shouldBeNull()
        val unlocked = levels.get(2)!!.copy(unlockedAt = Instant.ofEpochMilli(9_000), sessionsCompleted = 1)
        levels.update(unlocked)
        levels.get(2) shouldBe unlocked
        // un nivel sin fila no se actualiza en silencio
        shouldThrow<IllegalStateException> { levels.update(unlocked.copy(levelId = 10)) }
    }

    @Test
    fun elPerfilLocalExisteDesdeElPrincipioYSeActualiza() = runTest {
        profiles.observe("local").first() shouldBe UserProfileRecord(
            id = "local", createdAt = CREATED_AT, displayName = null, baselineWpm = null, baselineComprehension = null,
            baselineMeasuredAt = null, currentLevel = 1, maxWpmEverRecorded = 0, bestComprehension = null,
            totalSessions = 0, totalActiveMillis = 0, totalWordsProcessed = 0,
            preferredWordsPerFixation = UserProfileRecord.WORDS_PER_FIXATION_NOT_ASKED,
            fatigueStreak = 0,
        )
        val measured = profiles.get("local")!!.copy(
            baselineWpm = 240,
            baselineComprehension = 0.9,
            baselineMeasuredAt = Instant.ofEpochMilli(8_000),
            totalSessions = 1,
            totalActiveMillis = 180_000,
            totalWordsProcessed = 812,
            maxWpmEverRecorded = 271,
            bestComprehension = 0.85,
            fatigueStreak = 3,
        )
        profiles.update(measured)
        profiles.get("local") shouldBe measured
        profiles.get("otro").shouldBeNull()
        profiles.observe("otro").first().shouldBeNull()
        shouldThrow<IllegalStateException> { profiles.update(measured.copy(id = "otro")) }
    }

    private companion object {
        val CREATED_AT: Instant = Instant.ofEpochMilli(1_758_400_000_000)
    }
}
