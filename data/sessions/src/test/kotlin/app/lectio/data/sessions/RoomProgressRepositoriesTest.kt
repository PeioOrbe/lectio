package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.model.LevelProgressRecord
import app.lectio.core.model.UserProfileRecord
import app.lectio.domain.LevelUnlock
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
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
 * (`LectioDatabase.seed`): los dos repositorios leen y escriben lo suyo —el nivel con el siguiente y
 * el vigente en una transacción, el perfil por columnas—, y se niegan a escribir una fila que no
 * existe en vez de callar.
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
        val counted = levels.get(2)!!.copy(sessionsCompleted = 1, bestComprehension = 0.9)
        levels.commitProgress(counted, unlock = null).shouldBeFalse()
        levels.get(2) shouldBe counted
        // un nivel sin fila no se actualiza en silencio
        shouldThrow<IllegalStateException> { levels.commitProgress(counted.copy(levelId = 10), unlock = null) }
    }

    @Test
    fun abrirElSiguienteContarLaSesionYSubirElVigenteVanJuntos() = runTest {
        val at = Instant.ofEpochMilli(9_000)
        val first = levels.get(1)!!.copy(sessionsCompleted = 3, bestComprehension = 0.86, completedAt = at)
        levels.commitProgress(first, LevelUnlock(2, at, "local")).shouldBeTrue()
        levels.get(1) shouldBe first
        levels.get(2)!!.unlockedAt shouldBe at
        profiles.get("local")!!.currentLevel shouldBe 2

        // el lector baja a mano (docs/10 §91b) y el cierre se repite: el 2 ya estaba abierto, no se vuelve a subir
        profiles.setCurrentLevel("local", 1)
        levels.commitProgress(first, LevelUnlock(2, at, "local")).shouldBeFalse()
        profiles.get("local")!!.currentLevel shouldBe 1

        withClue("abrir un nivel sube el vigente solo si seguía en el de la sesión") {
            profiles.setCurrentLevel("local", 2)
            val second = levels.get(2)!!.copy(sessionsCompleted = 3, completedAt = at)
            levels.commitProgress(second, LevelUnlock(3, at, "local")).shouldBeTrue()
            profiles.get("local")!!.currentLevel shouldBe 3
            profiles.setCurrentLevel("local", 1)
            levels.commitProgress(levels.get(3)!!, LevelUnlock(4, at, "local")).shouldBeTrue()
            levels.get(4)!!.unlockedAt shouldBe at
            profiles.get("local")!!.currentLevel shouldBe 1
        }
    }

    @Test
    fun siLaFilaDelNivelFallaNoSeAbreElSiguienteNiSubeElVigente() = runTest {
        // entero o nada: abrir el 2 y subir el vigente se deshacen si la fila del nivel no se escribe
        val missing = levels.get(1)!!.copy(levelId = 10)
        shouldThrow<IllegalStateException> {
            levels.commitProgress(missing, LevelUnlock(2, Instant.ofEpochMilli(9_000), "local"))
        }
        levels.get(2)!!.unlockedAt.shouldBeNull()
        profiles.get("local")!!.currentLevel shouldBe 1
    }

    @Test
    fun elPerfilLocalExisteDesdeElPrincipioYSeEscribePorColumnas() = runTest {
        val fresh = UserProfileRecord(
            id = "local", createdAt = CREATED_AT, displayName = null, baselineWpm = null, baselineComprehension = null,
            baselineMeasuredAt = null, currentLevel = 1, maxWpmEverRecorded = 0, bestComprehension = null,
            totalSessions = 0, totalActiveMillis = 0, totalWordsProcessed = 0,
            preferredWordsPerFixation = UserProfileRecord.WORDS_PER_FIXATION_NOT_ASKED,
            fatigueStreak = 0,
        )
        profiles.observe("local").first() shouldBe fresh
        profiles.setCurrentLevel("local", 3)
        profiles.setFatigueStreak("local", 2)
        profiles.recordResult("local", achievedWpm = 271, comprehension = 0.85)
        withClue("los máximos no bajan: una sesión peor no los mueve y una mejor sube solo el suyo") {
            profiles.recordResult("local", achievedWpm = 250, comprehension = 0.95)
        }
        profiles.get("local") shouldBe fresh.copy(
            currentLevel = 3,
            fatigueStreak = 2,
            maxWpmEverRecorded = 271,
            bestComprehension = 0.95,
        )
        profiles.get("otro").shouldBeNull()
        profiles.observe("otro").first().shouldBeNull()
        // un perfil sin fila no se escribe en silencio
        shouldThrow<IllegalStateException> { profiles.setCurrentLevel("otro", 2) }
        shouldThrow<IllegalStateException> { profiles.setFatigueStreak("otro", 1) }
        shouldThrow<IllegalStateException> { profiles.recordResult("otro", 300, 0.9) }
    }

    /**
     * La línea base la escribe la **sentencia** y solo si no había ninguna (`WHERE baselineMeasuredAt IS
     * NULL`, docs/10 §85b): la primera ronda es la referencia y la segunda no la sustituye, y así dos
     * cierres a la vez tampoco. Quien llama no decide nada, así que la regla se prueba aquí.
     */
    @Test
    fun laLineaBaseSeEscribeUnaVezYLaSegundaRondaNoLaSustituye() = runTest {
        val at = Instant.ofEpochMilli(9_000)
        profiles.recordBaseline("local", wpm = 230, comprehension = 0.8, measuredAt = at).shouldBeTrue()
        val first = profiles.get("local").shouldNotBeNull()
        first.baselineWpm shouldBe 230
        first.baselineComprehension shouldBe 0.8
        first.baselineMeasuredAt shouldBe at

        val later = at.plusMillis(1_000)
        withClue("la segunda ronda mide el efecto de práctica y vive en sus pasos, no en el perfil") {
            profiles.recordBaseline("local", wpm = 300, comprehension = 0.7, measuredAt = later).shouldBeFalse()
            profiles.get("local") shouldBe first
        }
        withClue("0 filas por «ya había una» es false; por «no hay perfil», un fallo ruidoso") {
            shouldThrow<IllegalStateException> { profiles.recordBaseline("otro", 230, 0.8, at) }
        }
    }

    private companion object {
        val CREATED_AT: Instant = Instant.ofEpochMilli(1_758_400_000_000)
    }
}
