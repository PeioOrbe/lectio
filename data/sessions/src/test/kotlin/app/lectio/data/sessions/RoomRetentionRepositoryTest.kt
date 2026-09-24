package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.RetentionProbeRecord
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Las sondas de retención sobre Room (docs/03 §2.5, docs/06 §7).
 *
 * Lo que se vigila aquí es **que ninguna de las tres escrituras pise un dato medido**. Las tres
 * consultas llevan su guarda (`ABORT`, `IS NULL`, `IS NULL`) y las tres guardan lo mismo: una
 * respuesta que ya está no se reescribe, porque la segunda no mediría retención sino la prueba
 * anterior. Y a la vez, que repetir la operación **no sea un error**: el cierre de una sesión se
 * repite de verdad —la app puede morir entre escribir la fila y volver—.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomRetentionRepositoryTest {
    private lateinit var db: LectioDatabase
    private lateinit var repo: RoomRetentionRepository

    private val cita = Instant.parse("2026-09-25T18:00:00Z")

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        repo = RoomRetentionRepository(db.retentionDao())
    }

    @After
    fun close() = db.close()

    @Test
    fun programarDosVecesLaMismaCitaNoFallaYNoPisaLaQueYaEstaba() = runTest {
        repo.save(probe("p1"))
        repo.markCompleted("p1", at = cita.plusSeconds(600), score = 0.75)

        // El segundo cierre de la sesión llega con otro identificador: es una sonda nueva para el
        // mismo par (sesión, ventana), y el índice único la rechaza. Eso NO es un error de la app.
        repo.save(probe("p2"))

        repo.probesOf("s1").map { it.id } shouldContainExactly listOf("p1")
        withClue("y la respuesta que ya había sigue ahí: un REPLACE la habría borrado") {
            repo.get("p1")?.score shouldBe 0.75
        }
    }

    @Test
    fun unaRespuestaNoSePisaConOtra() = runTest {
        repo.save(probe("p1"))
        repo.markCompleted("p1", at = cita.plusSeconds(600), score = 0.5)

        repo.markCompleted("p1", at = cita.plusSeconds(99_999), score = 1.0)

        val sonda = repo.get("p1")
        sonda?.score shouldBe 0.5
        withClue("ni el instante: el retraso real de docs/06 §7 sale de este campo") {
            sonda?.completedAt shouldBe cita.plusSeconds(600)
        }
    }

    @Test
    fun avisarDosVecesNoMueveLaMarcaDelPrimerAviso() = runTest {
        // `notifiedAt` separa la sonda que avisó y no se contestó de la que nunca llegó a avisar; si
        // el segundo aviso la moviera, esa distinción mediría el último intento y no el primero.
        repo.save(probe("p1"))
        repo.markNotified("p1", at = cita)

        repo.markNotified("p1", at = cita.plusSeconds(3_600))

        repo.get("p1")?.notifiedAt shouldBe cita
    }

    @Test
    fun pendienteEsSinResponderAunqueYaSeHayaAvisado() = runTest {
        repo.save(probe("p1"))
        repo.save(probe("p2", session = "s2", bucket = DelayBucket.DAYS_7))
        repo.markNotified("p1", at = cita)

        withClue("avisar no cierra nada: las dos siguen pendientes") {
            repo.pending().map { it.id } shouldContainExactly listOf("p1", "p2")
        }

        repo.markCompleted("p1", at = cita.plusSeconds(60), score = null)

        withClue("responder sí, y sin puntuación sigue siendo responder: «sin medir» no es «sin hacer»") {
            repo.pending().map { it.id } shouldContainExactly listOf("p2")
        }
    }

    @Test
    fun vencidasSonLasPendientesCuyaCitaYaPaso() = runTest {
        repo.save(probe("p1"))
        repo.save(probe("p2", session = "s2", at = cita.plusSeconds(86_400)))

        repo.due(cita.plusSeconds(1)).map { it.id } shouldContainExactly listOf("p1")
        withClue("justo antes de la cita todavía no toca") {
            repo.due(cita.minusSeconds(1)).shouldBeEmpty()
        }
    }

    private fun probe(
        id: String,
        session: String = "s1",
        bucket: DelayBucket = DelayBucket.HOURS_24,
        at: Instant = cita,
    ) = RetentionProbeRecord(
        id = id,
        originSessionId = session,
        originBlockId = null,
        scheduledFor = at,
        completedAt = null,
        delayBucket = bucket,
        score = null,
        questionSetId = "qs-$id",
        notifiedAt = null,
    )
}
