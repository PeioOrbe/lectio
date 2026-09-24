package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.model.FatigueReportRecord
import io.kotest.assertions.withClue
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

/** La fatiga declarada (docs/03 §2.6): una por sesión, y las últimas por cuándo se rellenaron. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomFatigueRepositoryTest {
    private lateinit var db: LectioDatabase
    private lateinit var repository: RoomFatigueRepository

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        repository = RoomFatigueRepository(db.fatigueDao())
    }

    @After
    fun close() = db.close()

    @Test
    fun idaYVueltaYUnaPorSesion() = runTest {
        repository.get("s1").shouldBeNull()
        repository.save(report)
        repository.get("s1") shouldBe report
        // volver a guardar la de la misma sesión la sustituye: no hay dos por sesión
        repository.save(report.copy(visualFatigue = 8, secondsSinceSessionEnd = 90))
        repository.get("s1")!!.visualFatigue shouldBe 8
        repository.observeAll().first().map { it.sessionId } shouldContainExactly listOf("s1")
    }

    @Test
    fun laSesionCortaGuardaSoloDosEscalasYLasOtrasDosVuelvenComoNoPreguntadas() = runTest {
        // la corta pregunta la visual y la mental (docs/07 §7.2, docs/10 §135d); las otras dos no se
        // preguntaron, y null es lo único honesto con deslizadores que nadie tocó
        val short = report.copy(sessionId = "corta", perceivedDifficulty = null, concentration = null)
        repository.save(short)
        repository.get("corta") shouldBe short
        repository.get("corta")!!.perceivedDifficulty.shouldBeNull()
        repository.get("corta")!!.concentration.shouldBeNull()
    }

    @Test
    fun lasUltimasSalenPorCuandoSeRellenaronLaMasRecientePrimero() = runTest {
        val end = Instant.ofEpochMilli(4_000)
        repository.latest(3, upTo = end).shouldBeEmpty()
        repository.save(report.copy(sessionId = "a", recordedAt = Instant.ofEpochMilli(1_000)))
        repository.save(report.copy(sessionId = "c", recordedAt = Instant.ofEpochMilli(3_000)))
        repository.save(report.copy(sessionId = "b", recordedAt = Instant.ofEpochMilli(2_000)))
        repository.save(report.copy(sessionId = "d", recordedAt = end))
        // las tres que mira la modulación por fatiga (docs/04 §6.4)
        repository.latest(3, upTo = end).map { it.sessionId } shouldContainExactly listOf("d", "c", "b")
        repository.observeAll().first().map { it.sessionId } shouldContainExactly listOf("d", "c", "b", "a")
    }

    @Test
    fun lasUltimasSonLasQueHabiaAlCorteNoLasRellenadasDespues() = runTest {
        // una sesión aplicada tarde: los informes de las de después ya están, y no cuentan para ella
        listOf("a" to 1_000L, "b" to 2_000L, "c" to 3_000L, "d" to 4_000L).forEach { (id, at) ->
            repository.save(report.copy(sessionId = id, recordedAt = Instant.ofEpochMilli(at)))
        }
        withClue("el corte es inclusivo: el informe de la sesión que se cierra entra") {
            repository.latest(3, upTo = Instant.ofEpochMilli(2_000)).map { it.sessionId } shouldContainExactly
                listOf("b", "a")
        }
        repository.latest(3, upTo = Instant.ofEpochMilli(3_500)).map { it.sessionId } shouldContainExactly
            listOf("c", "b", "a")
    }

    private val report = FatigueReportRecord(
        sessionId = "s1", visualFatigue = 3, mentalFatigue = 5, perceivedDifficulty = 6, concentration = 7,
        subvocalization = null, note = "bien", recordedAt = Instant.ofEpochMilli(5_000), secondsSinceSessionEnd = 12,
    )
}
