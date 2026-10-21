package app.lectio.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.dao.ComfortFragmentRow
import app.lectio.core.model.BlockKind
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.StepStatus
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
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
 * Lo que `SessionDao` hace distinto con las sesiones del lector cómodo (v12, fase 11): leer en páginas no es
 * entrenar ni se mide (G578), pero es lectura del libro y cuenta como tal.
 *
 * Lo que de verdad prueba cada caso: que cerrar una sesión **sin sumar** al perfil sea una decisión de quien
 * cierra y no del modo de la fila; que el barrido de pendientes **no vea** las cómodas, que nunca dejan
 * ajuste; y que las dos lecturas del lector —el tiempo leído en páginas de la ficha y los fragmentos del
 * ritmo de un libro— sean las de **este** texto y **este** modo, y nada más.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ComfortSessionDaoTest {
    private lateinit var db: LectioDatabase

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    /**
     * Leer en páginas no es entrenar (G578): la sesión del lector cómodo se cierra igual —la sesión, su paso
     * 0 en `DONE`, de una vez— pero **sin sumar** su tiempo ni sus palabras a los totales del perfil. Quien
     * lo decide es quien cierra, con `addToTotals`, y no el modo de la fila: aquí la sesión que no suma es
     * una RSVP cualquiera, y suma o no según lo que se pida.
     */
    @Test
    fun unaSesionQueNoEntrenaSeCierraSinSumarAlPerfil() = runTest {
        val open = sessionEntity(segmentId = "c0")
        val closed = open.copy(endedAt = ms(9_000), completed = true, activeMillis = 90_000, wordsPresented = 400)

        // sin sumar no hace falta la fila del perfil: la base de estas pruebas nace sin ella
        db.sessionDao().insertReading(open)
        db.sessionDao().closeMirrored(closed, addToTotals = false) { stepZeroOf(closed) }.shouldBeTrue()
        db.sessionDao().get("s1") shouldBe closed

        val context: Context = ApplicationProvider.getApplicationContext()
        val seeded = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java)
            .allowMainThreadQueries()
            .addCallback(LectioDatabase.seed(Clock.fixed(ms(0), ZoneOffset.UTC)))
            .build()
        try {
            val dao = seeded.sessionDao()
            dao.insertReading(open)
            dao.closeMirrored(closed, addToTotals = false) { stepZeroOf(closed) }.shouldBeTrue()
            dao.get("s1") shouldBe closed
            dao.step("s1", 0)!!.status shouldBe StepStatus.DONE
            seeded.profileDao().get("local")!!.let {
                it.totalSessions shouldBe 0
                it.totalActiveMillis shouldBe 0
                it.totalWordsProcessed shouldBe 0
            }
            // y cerrarla otra vez dice que ya estaba cerrada, sume o no
            dao.closeMirrored(closed, addToTotals = true) { stepZeroOf(closed) }.shouldBeFalse()
            seeded.profileDao().get("local")!!.totalSessions shouldBe 0

            // otra igual, pidiendo sumar, sí suma: lo que decide es el parámetro, no la fila
            val other = closed.copy(id = "s2")
            dao.insertReading(open.copy(id = "s2"))
            dao.closeMirrored(other, addToTotals = true) { stepZeroOf(other) }.shouldBeTrue()
            seeded.profileDao().get("local")!!.let {
                it.totalSessions shouldBe 1
                it.totalActiveMillis shouldBe 90_000
                it.totalWordsProcessed shouldBe 400
            }

            // y el cierre de una sesión con plan, igual
            val plan = fullSessionEntity("f").copy(endedAt = ms(9_000), activeMillis = 5_000)
            dao.insertWithSteps(fullSessionEntity("f"), listOf(stepEntity("f", 0)))
            dao.close(plan, addToTotals = false).shouldBeTrue()
            seeded.profileDao().get("local")!!.totalActiveMillis shouldBe 90_000
        } finally {
            seeded.close()
        }
    }

    /**
     * El barrido de pendientes (`ApplyPendingOutcomes`) no ve las sesiones del lector cómodo (G578): nunca
     * dejan ajuste del adaptativo, así que sin el filtro las vería cerradas y sin ajuste para siempre.
     * Las demás cerradas sin ajuste siguen saliendo, también las de un modo sin familia, que filtra quien
     * llama; las abiertas, no.
     */
    @Test
    fun elBarridoDePendientesNoVeLasSesionesDelLectorComodo() = runTest {
        val dao = db.sessionDao()
        listOf(
            Triple("rsvp", ReadingMode.RSVP, ms(2_000)),
            Triple("paginas", ReadingMode.COMFORT, ms(4_000)),
            Triple("campo", ReadingMode.PERIPHERAL_DRILL, ms(6_000)),
            Triple("abierta", ReadingMode.RSVP, null),
        ).forEach { (id, mode, endedAt) ->
            val startedAt = (endedAt ?: ms(7_000)).minusMillis(1_000)
            dao.insertReading(sessionEntity(id = id, startedAt = startedAt).copy(mode = mode, endedAt = endedAt))
        }

        dao.closedWithoutOutcome().map { it.id } shouldContainExactly listOf("rsvp", "campo")
    }

    /**
     * El tiempo leído en páginas de un texto (G578, la ficha): la suma del tiempo activo de sus pasos
     * `COMFORT` cerrados. No entran la sesión cómoda que sigue abierta, las lecturas de otro modo ni las de
     * otro texto; sin ninguna, 0.
     */
    @Test
    fun elTiempoLeidoEnPaginasSumaLosPasosComodosCerradosDelTexto() = runTest {
        val dao = db.sessionDao()
        dao.comfortActiveMillisOf("t1").first() shouldBe 0L

        dao.insertReading(comfort("p1", activeMillis = 60_000, endedAt = ms(2_000)))
        dao.insertReading(comfort("p2", activeMillis = 30_000, endedAt = ms(4_000)))
        dao.insertReading(comfort("abierta", activeMillis = 10_000, endedAt = null))
        dao.insertReading(comfort("otro-texto", activeMillis = 5_000, endedAt = ms(4_000), textId = "t2"))
        dao.insertReading(sessionEntity(id = "rsvp").copy(activeMillis = 99_000, endedAt = ms(5_000)))

        dao.comfortActiveMillisOf("t1").first() shouldBe 90_000L
        dao.comfortActiveMillisOf("t2").first() shouldBe 5_000L
    }

    /**
     * Los fragmentos en páginas más recientes de un texto (G608), el último primero y de cualquier sesión,
     * también de la que sigue abierta: son los de su ritmo en páginas. No entran los de otro modo aunque sean
     * del mismo texto, ni los de otro texto.
     */
    @Test
    fun losFragmentosEnPaginasRecientesDeUnTextoSalenElUltimoPrimeroDeCualquierSesion() = runTest {
        val dao = db.sessionDao()
        dao.insertReading(comfort("cerrada", activeMillis = 120_000, endedAt = ms(5_000)))
        dao.insertReading(comfort("abierta", activeMillis = 60_000, endedAt = null))
        dao.insertReading(comfort("otro-texto", activeMillis = 60_000, endedAt = ms(9_000), textId = "t2"))
        dao.insertReading(sessionEntity(id = "rsvp"))
        dao.insertBlock(comfortBlock("cerrada", orderIndex = 0, endedAt = ms(2_000), words = 300))
        dao.insertBlock(comfortBlock("cerrada", orderIndex = 1, endedAt = ms(4_000), words = 250))
        dao.insertBlock(comfortBlock("abierta", orderIndex = 0, endedAt = ms(6_000), words = 400))
        dao.insertBlock(comfortBlock("otro-texto", orderIndex = 0, endedAt = ms(9_000), words = 500))
        dao.insertBlock(blockEntity("rsvp", endedAt = ms(8_000)))

        dao.recentComfortReadingOf("t1", limit = 2) shouldContainExactly listOf(
            ComfortFragmentRow("abierta", wordsPresented = 400, activeMillis = 60_000, endedAt = ms(6_000)),
            ComfortFragmentRow("cerrada", wordsPresented = 250, activeMillis = 60_000, endedAt = ms(4_000)),
        )
        dao.recentComfortReadingOf("t1", limit = 10).map { it.wordsPresented } shouldContainExactly
            listOf(400, 250, 300)
        dao.recentComfortReadingOf("t3", limit = 10).shouldBeEmpty()
    }

    private fun ms(millis: Long): Instant = Instant.ofEpochMilli(millis)

    /** Una sesión del lector cómodo (G580): una `READING` de un trozo de [textId], en páginas. */
    private fun comfort(
        id: String,
        activeMillis: Long,
        endedAt: Instant?,
        textId: String = "t1",
    ) = sessionEntity(id = id, textId = textId, segmentId = "$textId-chunk-0").copy(
        mode = ReadingMode.COMFORT,
        endedAt = endedAt,
        activeMillis = activeMillis,
        nominalWpm = 0,
        excludedFromAnalysis = true,
    )

    /** Un fragmento en páginas de [sessionId], con [words] palabras pasadas con tiempo en un minuto. */
    private fun comfortBlock(
        sessionId: String,
        orderIndex: Int,
        endedAt: Instant,
        words: Int,
    ) = blockEntity(sessionId, orderIndex = orderIndex, endedAt = endedAt).copy(
        kind = BlockKind.REAL_TEXT,
        mode = ReadingMode.COMFORT,
        nominalWpm = 0,
        wordsPresented = words,
        activeMillis = 60_000,
    )
}
