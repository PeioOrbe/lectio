package app.lectio.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.dao.TextReadingRow
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El progreso de un libro que se lee de corrido (v11, fase 9; `docs/fase-9-contratos/lectura.md` D10 y
 * D11). Dos cosas:
 *
 * - Un trozo queda **leído** si un paso lo vio entero (`completed`) o si una continuación —una lectura
 *   que empezó a mitad, retomada otro día— llegó a su final (`continuedToEnd`). Sin lo segundo, cada
 *   tanda dejaría para siempre un trozo sin leer, y los planes lo leerían como si fuera virgen.
 * - El marcador de «Seguir leyendo» no es una columna: es la última palabra del fragmento más reciente
 *   del trozo, lo lea el paso que lo lea.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChunkProgressDaoTest {
    private lateinit var db: LectioDatabase
    private val sessions get() = db.sessionDao()
    private val blocks get() = db.blockDao()

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    /**
     * A, completado en una sesión de un texto; B, terminado por una continuación en el paso de una sesión
     * con plan, cuya fila no nombra ningún trozo; C, a medias y el más reciente. Leídos, A y B; el último
     * leído, B, aunque C sea la última lectura.
     */
    @Test
    fun unaContinuacionTerminadaDejaElTrozoLeidoComoUnoCompletado() = runTest {
        sessions.insertReading(sessionEntity(id = "a", segmentId = A, completed = true, startedAt = at(1)))
        sessions.insertWithSteps(
            fullSessionEntity("plan", startedAt = at(2)),
            listOf(
                stepEntity("plan", 0, textId = null, startedAt = at(2)),
                stepEntity("plan", 4, segmentId = B, startedAt = at(3), completedAt = at(4), continuedToEnd = true),
            ),
        )
        sessions.insertReading(sessionEntity(id = "c", segmentId = C, startedAt = at(5)))

        sessions.completedSegmentIds("t1") shouldContainExactlyInAnyOrder listOf(A, B)
        sessions.observeCompletedSegmentIds("t1").first() shouldContainExactlyInAnyOrder listOf(A, B)
        sessions.latestCompletedOfText("t1")!!.segmentId shouldBe B
        sessions.observeReadingSummaries().first() shouldBe listOf(
            // terminar trozos no es haber leído el texto entero sin trozo, como en la fase 1
            TextReadingRow("t1", lastReadAt = at(5), completedSegments = 2, readWholeBeforeChunks = false),
        )
    }

    /** Las dos columnas de la v11 salen como entraron, en la sesión y en su paso 0, y un `update` las conserva. */
    @Test
    fun laContinuacionYLaTandaSeGuardanEnLaSesionYEnSuPaso() = runTest {
        val session = sessionEntity(id = "s", segmentId = C, continuedToEnd = true, sittingId = "tanda-1")
        sessions.insertReading(session)
        sessions.get("s") shouldBe session
        sessions.step("s", 0)!!.continuedToEnd shouldBe true
        sessions.step("s", 0)!!.sittingId shouldBe "tanda-1"
        sessions.update(session.copy(wordsPresented = 40)) shouldBe 1
        sessions.get("s")!!.continuedToEnd shouldBe true
        sessions.get("s")!!.sittingId shouldBe "tanda-1"
        // lo que no se leyó encadenado queda nulo, que es «no hubo tanda»
        sessions.insertReading(sessionEntity(id = "suelta", segmentId = A))
        sessions.get("suelta")!!.sittingId.shouldBeNull()
        sessions.step("suelta", 0)!!.continuedToEnd shouldBe false
    }

    /** El último trozo leído es el del paso más reciente, sea completado o continuado. */
    @Test
    fun elUltimoLeidoEsElMasRecienteDeLosDos() = runTest {
        sessions.insertReading(sessionEntity(id = "b", segmentId = B, continuedToEnd = true, startedAt = at(1)))
        sessions.insertReading(sessionEntity(id = "a", segmentId = A, completed = true, startedAt = at(2)))
        sessions.latestCompletedOfText("t1")!!.segmentId shouldBe A
        sessions.insertReading(sessionEntity(id = "b2", segmentId = B, continuedToEnd = true, startedAt = at(3)))
        sessions.latestCompletedOfText("t1")!!.segmentId shouldBe B
        // leer B dos veces no lo cuenta dos veces
        sessions.completedSegmentIds("t1") shouldContainExactlyInAnyOrder listOf(A, B)
    }

    /**
     * La propiedad, con semilla (CLAUDE.md): con lecturas al azar de cuatro trozos, completadas,
     * continuadas hasta el final o a medias, los trozos leídos son exactamente los de las dos primeras,
     * sin repetir, y el último leído es el de la más reciente de ellas.
     */
    @Test
    fun losTrozosLeidosSonLosCompletadosYLosContinuadosHastaElFinal() = runTest {
        val readingArb = Arb.bind(Arb.int(0..3), Arb.enum<Reading>()) { chunk, reading -> chunk to reading }
        var run = 0
        checkAll(PropTestConfig(seed = 20_260_930, iterations = 30), Arb.list(readingArb, 0..8)) { readings ->
            run++
            val textId = "t-$run"
            readings.forEachIndexed { i, (chunk, reading) ->
                val session = sessionEntity(
                    id = "$run-$i",
                    textId = textId,
                    segmentId = "$textId-chunk-$chunk",
                    completed = reading == Reading.COMPLETED,
                    continuedToEnd = reading == Reading.CONTINUED_TO_END,
                    startedAt = at(i + 1L),
                )
                sessions.insertReading(session.copy(endedAt = at(i + 1L).plusMillis(500)))
            }
            val finished = readings.filter { it.second != Reading.UNFINISHED }.map { "$textId-chunk-${it.first}" }
            val expected = finished.distinct()

            sessions.completedSegmentIds(textId) shouldContainExactlyInAnyOrder expected
            sessions.observeCompletedSegmentIds(textId).first() shouldContainExactlyInAnyOrder expected
            sessions.latestCompletedOfText(textId)?.segmentId shouldBe finished.lastOrNull()
            val summary = sessions.observeReadingSummaries().first().singleOrNull { it.textId == textId }
            summary?.completedSegments shouldBe if (readings.isEmpty()) null else expected.size
        }
    }

    /**
     * Manda el cierre y no el orden de escritura ni la palabra mayor: la lectura más reciente de C volvió
     * al principio y se quedó en la 120, y el marcador es esa, no la 300 de antes.
     */
    @Test
    fun elMarcadorEsLaUltimaPalabraDelFragmentoMasRecienteDelTrozo() = runTest {
        blocks.lastEndWordOfSegment(C).shouldBeNull()
        sessions.insertReading(sessionEntity(id = "antes", segmentId = C, startedAt = at(1)))
        sessions.insertReading(sessionEntity(id = "despues", segmentId = C, startedAt = at(5)))
        // dos lecturas del trozo sin ningún fragmento guardado todavía: no hay marcador
        blocks.lastEndWordOfSegment(C).shouldBeNull()
        sessions.insertBlock(blockEntity("despues", endedAt = at(6), endWordIndex = 120))
        sessions.insertBlock(blockEntity("antes", endedAt = at(2), endWordIndex = 300))
        blocks.lastEndWordOfSegment(C) shouldBe 120
    }

    /** Con el mismo cierre, el de orden mayor dentro de su sesión: el último que se guardó. */
    @Test
    fun conElMismoCierreGanaElFragmentoDeOrdenMayor() = runTest {
        sessions.insertReading(sessionEntity(id = "r", segmentId = C, startedAt = at(1)))
        sessions.insertBlock(blockEntity("r", orderIndex = 1, endedAt = at(2), startWordIndex = 80, endWordIndex = 150))
        sessions.insertBlock(blockEntity("r", orderIndex = 0, endedAt = at(2), endWordIndex = 79))
        blocks.lastEndWordOfSegment(C) shouldBe 150
    }

    /**
     * Un fragmento sin palabra (`RecordBlock.NO_WORD`, -1) no dice dónde se quedó nadie, y el de otro
     * trozo tampoco, aunque los dos sean más recientes.
     */
    @Test
    fun elMarcadorIgnoraLosFragmentosSinPalabraYLosDeOtroTrozo() = runTest {
        sessions.insertReading(sessionEntity(id = "r", segmentId = C, startedAt = at(1)))
        sessions.insertBlock(blockEntity("r", orderIndex = 0, endedAt = at(2), endWordIndex = 150))
        sessions.insertBlock(
            blockEntity("r", orderIndex = 1, endedAt = at(5), startWordIndex = NO_WORD, endWordIndex = NO_WORD),
        )
        sessions.insertReading(sessionEntity(id = "otro", segmentId = A, startedAt = at(6)))
        sessions.insertBlock(blockEntity("otro", endedAt = at(9), endWordIndex = 400))

        blocks.lastEndWordOfSegment(C) shouldBe 150
        blocks.lastEndWordOfSegment(A) shouldBe 400
        blocks.lastEndWordOfSegment("t1-chunk-9").shouldBeNull()
    }

    /**
     * El trozo es el del **paso**: el paso 3 de una sesión completa, cuya fila no nombra ningún trozo,
     * leyó C después de la sesión de un texto, y su fragmento es el marcador. Uno más reciente del paso 0
     * de ese mismo plan, que no lee C, no cuenta.
     */
    @Test
    fun elMarcadorEncuentraElFragmentoDeUnPasoDeUnPlan() = runTest {
        sessions.insertReading(sessionEntity(id = "r", segmentId = C, startedAt = at(1)))
        sessions.insertBlock(blockEntity("r", endedAt = at(2), endWordIndex = 80))
        sessions.insertWithSteps(
            fullSessionEntity("plan", startedAt = at(5)),
            listOf(
                stepEntity("plan", 0, textId = null, startedAt = at(5)),
                stepEntity("plan", 3, segmentId = C, startedAt = at(6)),
            ),
        )
        sessions.insertBlock(blockEntity("plan", stepIndex = 3, orderIndex = 1, endedAt = at(7), endWordIndex = 333))
        sessions.insertBlock(blockEntity("plan", stepIndex = 0, orderIndex = 0, endedAt = at(8), endWordIndex = 999))
        blocks.lastEndWordOfSegment(C) shouldBe 333
    }

    /** Cómo acabó una lectura en [losTrozosLeidosSonLosCompletadosYLosContinuadosHastaElFinal]. */
    private enum class Reading { COMPLETED, CONTINUED_TO_END, UNFINISHED }

    private companion object {
        const val A = "t1-chunk-0"
        const val B = "t1-chunk-1"
        const val C = "t1-chunk-2"

        /** `RecordBlock.NO_WORD`: `:core:database` no ve `:domain`. */
        const val NO_WORD = -1

        fun at(seconds: Long): Instant = Instant.ofEpochMilli(seconds * 1_000)
    }
}
