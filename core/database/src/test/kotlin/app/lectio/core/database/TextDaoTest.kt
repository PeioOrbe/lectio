package app.lectio.core.database

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.entity.SessionBlockEntity
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.BlockKind
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextSource
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.orNull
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
 * El texto y sus segmentos (docs/03 §2.1, v2): el borrado lógico, que saca el texto de la
 * biblioteca y deja la fila, y la tabla `text_segment`, con su CASCADE, su clave única por
 * `(textId, kind, orderIndex)` y la negativa a volver a trocear un texto con algún trozo leído.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TextDaoTest {
    private lateinit var db: LectioDatabase
    private val dao get() = db.textDao()

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    @Test
    fun unTextoQuitadoSaleDeLaBibliotecaPeroSeSigueEncontrando() = runTest {
        dao.insert(textEntity("t1", "h1"))
        dao.insert(textEntity("t2", "h2", importedAt = Instant.ofEpochMilli(600)))
        dao.markRemoved("t1", Instant.ofEpochMilli(7_000)) shouldBe 1
        dao.observeAll().first().map { it.id } shouldContainExactly listOf("t2")
        // una sesión antigua sigue sabiendo qué leyó, y reimportarlo lo encuentra
        dao.get("t1")!!.removedAt shouldBe Instant.ofEpochMilli(7_000)
        dao.findByHash("h1")!!.id shouldBe "t1"
        dao.restore("t1") shouldBe 1
        dao.get("t1")!!.removedAt.shouldBeNull()
        dao.observeAll().first().map { it.id } shouldContainExactly listOf("t2", "t1")
    }

    @Test
    fun unTextoCuradoNoSeQuitaNiSeBorra() = runTest {
        dao.insert(textEntity(isCurated = true))
        dao.markRemoved("t1", Instant.ofEpochMilli(7_000)) shouldBe 0
        dao.delete("t1") shouldBe 0
        dao.get("t1")!!.removedAt.shouldBeNull()
        dao.observeAll().first().map { it.id } shouldContainExactly listOf("t1")
    }

    @Test
    fun unTextoConSesionesNoSeBorraAunqueSePida() = runTest {
        dao.insert(textEntity())
        dao.insertSegments(listOf(segmentEntity("t1", SegmentKind.CHUNK, 0)))
        db.sessionDao().insert(sessionEntity(textId = "t1"))
        dao.delete("t1") shouldBe 0
        dao.get("t1")!!.id shouldBe "t1"
        dao.segmentsOf("t1", SegmentKind.CHUNK).map { it.id } shouldContainExactly listOf("t1-chunk-0")
    }

    @Test
    fun borrarUnTextoSinSesionesBorraSusSegmentos() = runTest {
        dao.insertWithSegments(
            textEntity("t1", "h1"),
            listOf(segmentEntity("t1", SegmentKind.CHAPTER, 0), segmentEntity("t1", SegmentKind.CHUNK, 0)),
        )
        dao.insertWithSegments(textEntity("t2", "h2"), listOf(segmentEntity("t2", SegmentKind.CHUNK, 0)))
        dao.delete("t1") shouldBe 1
        dao.get("t1").shouldBeNull()
        dao.getSegment("t1-chunk-0").shouldBeNull()
        dao.observeSegmentsOf("t1").first().shouldBeEmpty()
        // los del otro texto no se tocan
        dao.getSegment("t2-chunk-0")!!.textId shouldBe "t2"
    }

    @Test
    fun losSegmentosSeLeenPorTipoYEnOrden() = runTest {
        dao.insert(textEntity())
        val chunks = (0 until 4).map { segmentEntity("t1", SegmentKind.CHUNK, it) }
        val chapters = (0 until 2).map { segmentEntity("t1", SegmentKind.CHAPTER, it) }
        dao.insertSegments((chunks + chapters).shuffled(kotlin.random.Random(20_260_918)))
        dao.segmentsOf("t1", SegmentKind.CHUNK) shouldContainExactly chunks
        dao.segmentsOf("t1", SegmentKind.CHAPTER) shouldContainExactly chapters
        dao.observeSegmentsOf("t1").first() shouldContainExactly chapters + chunks
        dao.getSegment("t1-chunk-1") shouldBe chunks[1]
        dao.segmentsOf("t2", SegmentKind.CHUNK).shouldBeEmpty()
    }

    @Test
    fun elTipoSeGuardaPorSuNombre() = runTest {
        dao.insertWithSegments(textEntity(), listOf(segmentEntity("t1", SegmentKind.CHAPTER, 0)))
        db.query("SELECT kind FROM text_segment", null).use { cursor ->
            cursor.moveToFirst() shouldBe true
            cursor.getString(0) shouldBe "CHAPTER"
        }
    }

    @Test
    fun dosSegmentosDelMismoTipoNoPuedenTenerElMismoOrden() = runTest {
        dao.insert(textEntity())
        shouldThrow<SQLiteConstraintException> {
            dao.insertSegments(
                listOf(
                    segmentEntity("t1", SegmentKind.CHUNK, 0),
                    segmentEntity("t1", SegmentKind.CHUNK, 0, id = "otro"),
                ),
            )
        }
        // la inserción es entera o nada
        dao.segmentsOf("t1", SegmentKind.CHUNK).shouldBeEmpty()
        // el mismo orden en otro tipo sí vale: capítulos y trozos se numeran por separado
        dao.insertSegments(
            listOf(segmentEntity("t1", SegmentKind.CHUNK, 0), segmentEntity("t1", SegmentKind.CHAPTER, 0)),
        )
        dao.observeSegmentsOf("t1").first().size shouldBe 2
    }

    @Test
    fun unSegmentoSinSuTextoNoEntra() = runTest {
        shouldThrow<SQLiteConstraintException> {
            dao.insertSegments(listOf(segmentEntity("nadie", SegmentKind.CHUNK, 0)))
        }
    }

    @Test
    fun unTextoConSegmentosRepetidosNoSeImportaAMedias() = runTest {
        shouldThrow<SQLiteConstraintException> {
            dao.insertWithSegments(
                textEntity(),
                listOf(
                    segmentEntity("t1", SegmentKind.CHUNK, 0),
                    segmentEntity("t1", SegmentKind.CHUNK, 0, id = "otro"),
                ),
            )
        }
        dao.get("t1").shouldBeNull()
    }

    @Test
    fun volverATrocearCambiaTodosLosSegmentosONinguno() = runTest {
        val before = (0 until 3).map { segmentEntity("t1", SegmentKind.CHUNK, it) }
        dao.insertWithSegments(textEntity(), before)
        // una lista nueva con un repetido no entra, y quedan los de antes
        shouldThrow<SQLiteConstraintException> {
            dao.replaceSegments(
                "t1",
                listOf(
                    segmentEntity("t1", SegmentKind.CHUNK, 0, id = "a"),
                    segmentEntity("t1", SegmentKind.CHUNK, 0, id = "b"),
                ),
            )
        }
        dao.segmentsOf("t1", SegmentKind.CHUNK) shouldContainExactly before
        val after = (0 until 2).map { segmentEntity("t1", SegmentKind.CHUNK, it, id = "nuevo-$it") }
        dao.replaceSegments("t1", after) shouldBe true
        dao.segmentsOf("t1", SegmentKind.CHUNK) shouldContainExactly after
        dao.deleteSegmentsOf("t1") shouldBe 2
        dao.observeSegmentsOf("t1").first().shouldBeEmpty()
    }

    @Test
    fun unTextoConUnTrozoLeidoNoSeVuelveATrocear() = runTest {
        val chunks = (0 until 3).map { segmentEntity("t1", SegmentKind.CHUNK, it) }
        val chapter = segmentEntity("t1", SegmentKind.CHAPTER, 0)
        dao.insertWithSegments(textEntity(), chunks + chapter)
        val again = (0 until 5).map { segmentEntity("t1", SegmentKind.CHUNK, it, id = "nuevo-$it") }
        // una sesión de la fase 1, sobre el texto entero, no apunta a ningún segmento: no lo impide
        db.sessionDao().insert(sessionEntity(id = "entero", segmentId = null))
        dao.hasReadSegments("t1") shouldBe false
        // una sesión abandonada a medias sí: también leyó parte de su trozo
        db.sessionDao().insert(sessionEntity(id = "a-medias", segmentId = "t1-chunk-1", completed = false))
        dao.hasReadSegments("t1") shouldBe true
        dao.replaceSegments("t1", again) shouldBe false
        dao.deleteSegmentsOf("t1") shouldBe 0
        // los segmentos siguen como estaban, y la sesión sigue sabiendo qué leyó
        dao.observeSegmentsOf("t1").first() shouldContainExactly listOf(chapter) + chunks
        dao.getSegment("t1-chunk-1")!!.wordCount shouldBe 501
        // los de otro texto sin trozos leídos sí se cambian
        dao.insertWithSegments(textEntity("t2", "h2"), listOf(segmentEntity("t2", SegmentKind.CHUNK, 0)))
        dao.replaceSegments("t2", listOf(segmentEntity("t2", SegmentKind.CHUNK, 0, id = "t2-nuevo"))) shouldBe true
        dao.segmentsOf("t2", SegmentKind.CHUNK).map { it.id } shouldContainExactly listOf("t2-nuevo")
    }

    @Test
    fun unCapituloLeidoTambienImpideVolverATrocear() = runTest {
        dao.insertWithSegments(
            textEntity(),
            listOf(segmentEntity("t1", SegmentKind.CHAPTER, 0), segmentEntity("t1", SegmentKind.CHUNK, 0)),
        )
        db.sessionDao().insert(sessionEntity(segmentId = "t1-chapter-0", completed = true))
        dao.replaceSegments("t1", listOf(segmentEntity("t1", SegmentKind.CHUNK, 0, id = "nuevo"))) shouldBe false
        dao.getSegment("t1-chunk-0").shouldNotBeNull()
    }

    // v7 (docs/03 §2.4): una sesión con plan lee varios textos y varios trozos en sus pasos,
    // y un paso pendiente es lo que se leerá al retomar. Sus textos y sus trozos se protegen igual.
    @Test
    fun unTextoOUnTrozoQueNombraUnPasoDeUnPlanNoSeBorraNiSeVuelveATrocear() = runTest {
        dao.insertWithSegments(textEntity(), (0 until 3).map { segmentEntity("t1", SegmentKind.CHUNK, it) })
        dao.insertWithSegments(textEntity("t2", "h2"), listOf(segmentEntity("t2", SegmentKind.CHUNK, 0)))
        // una sesión completa sin texto propio; su paso 5, sin empezar, leerá el trozo 1 de t1
        db.sessionDao().insertWithSteps(
            fullSessionEntity("f"),
            listOf(stepEntity("f", 0, textId = null), stepEntity("f", 5, segmentId = "t1-chunk-1")),
        )
        dao.hasReadSegments("t1") shouldBe true
        dao.replaceSegments("t1", listOf(segmentEntity("t1", SegmentKind.CHUNK, 0, id = "nuevo"))) shouldBe false
        dao.deleteSegmentsOf("t1") shouldBe 0
        dao.delete("t1") shouldBe 0
        dao.segmentsOf("t1", SegmentKind.CHUNK).size shouldBe 3

        // un paso que lee t2 entero, sin trozo, impide borrarlo pero no volver a trocearlo
        db.sessionDao().insertWithSteps(fullSessionEntity("g"), listOf(stepEntity("g", 0, textId = "t2")))
        dao.delete("t2") shouldBe 0
        dao.hasReadSegments("t2") shouldBe false
        dao.replaceSegments("t2", listOf(segmentEntity("t2", SegmentKind.CHUNK, 0, id = "t2-nuevo"))) shouldBe true
    }

    /**
     * Un plan se escribe entero al crear la sesión. Si se cierra antes de llegar a un paso —salir en el
     * calentamiento, o el barrido de los 30 minutos—, ese paso no se leerá nunca: no protege su texto ni
     * su trozo, que se pueden borrar y volver a trocear. Sí los protege si empezó (su `startedAt` o un
     * fragmento suyo) o mientras su sesión siga abierta.
     */
    @Test
    fun unPasoQueNoEmpezoDeUnaSesionCerradaNoProtegeSuTexto() = runTest {
        val sessions = db.sessionDao()
        listOf("t1", "t2", "t3", "t4").forEach { id ->
            dao.insertWithSegments(textEntity(id, "h-$id"), listOf(segmentEntity(id, SegmentKind.CHUNK, 0)))
        }
        val closed = fullSessionEntity("c").copy(endedAt = Instant.ofEpochMilli(5_000))
        sessions.insertWithSteps(
            closed,
            listOf(
                stepEntity("c", 0, textId = null, startedAt = Instant.ofEpochMilli(1_000)),
                // sin empezar: t1 no se leyó nunca
                stepEntity("c", 1, textId = "t1", segmentId = "t1-chunk-0"),
                // empezado, aunque la sesión se cerrara después
                stepEntity("c", 2, textId = "t2", segmentId = "t2-chunk-0", startedAt = Instant.ofEpochMilli(2_000)),
                // sin startedAt, pero con un fragmento guardado: se leyó
                stepEntity("c", 3, textId = "t3", segmentId = "t3-chunk-0"),
            ),
        )
        sessions.insertBlock(blockOf("c", stepIndex = 3))
        // sin empezar, pero de una sesión abierta: se leerá al retomar
        sessions.insertWithSteps(fullSessionEntity("o"), listOf(stepEntity("o", 0, "t4", "t4-chunk-0")))

        mapOf("t1" to false, "t2" to true, "t3" to true, "t4" to true).forEach { (textId, protected) ->
            withClue(textId) {
                sessions.hasSessions(textId) shouldBe protected
                dao.hasReadSegments(textId) shouldBe protected
            }
        }
        dao.replaceSegments("t1", listOf(segmentEntity("t1", SegmentKind.CHUNK, 0, id = "t1-nuevo"))) shouldBe true
        dao.deleteSegmentsOf("t2") shouldBe 0
        dao.deleteSegmentsOf("t3") shouldBe 0
        dao.deleteSegmentsOf("t4") shouldBe 0
        dao.delete("t1") shouldBe 1
        listOf("t2", "t3", "t4").forEach { dao.delete(it) shouldBe 0 }
    }

    /** Un fragmento vacío del paso [stepIndex] de [sessionId]. */
    private fun blockOf(
        sessionId: String,
        stepIndex: Int,
    ) = SessionBlockEntity(
        id = "$sessionId-$stepIndex", sessionId = sessionId, orderIndex = 0, kind = BlockKind.RSVP,
        mode = ReadingMode.RSVP, startedAt = Instant.ofEpochMilli(1_000), endedAt = Instant.ofEpochMilli(2_000),
        nominalWpm = 300, achievedWpm = 290.0, wordsPresented = 10, charsPresented = 50, syllablesPresented = 20,
        itemsPresented = 10, activeMillis = 1_000, nominalMillis = 1_000, backtrackCount = 0, timingErrorMeanNanos = 0,
        timingJitterP95Nanos = 0, timingValid = true, timingErrorSignedNanos = 0,
        timingEventCount = 9, framePeriodNanos = null,
        comprehension = null, comprehensionCorrected = null, accuracy = null, startWordIndex = 0, endWordIndex = 9,
        stepIndex = stepIndex,
    )

    /**
     * v11 (fase 9): el mapa de páginas sale igual que entró por todas las lecturas, en sus tres estados
     * —nulo en lo que no tiene páginas, `"UNKNOWN"` en un PDF anterior a la v11 y `"pm1:…"`, también
     * vacío—. La base no lo interpreta: es texto, y lo que dice lo decide `PageMap`.
     */
    @Test
    fun elMapaDePaginasSaleIgualQueEntroEnSusTresEstados() = runTest {
        val maps = mapOf(
            "pegado" to null,
            "pdf-viejo" to "UNKNOWN",
            "pdf" to "pm1:0,0;1,212;3,640",
            "pdf-sin-anclas" to "pm1:",
        )
        maps.forEach { (id, pageMap) ->
            val pdf = pageMap != null
            dao.insert(
                textEntity(id, "h-$id").copy(
                    source = if (pdf) TextSource.PDF else TextSource.PASTED,
                    sourcePageCount = if (pdf) 4 else null,
                    pageMap = pageMap,
                ),
            )
        }
        maps.forEach { (id, pageMap) ->
            withClue(id) {
                dao.get(id)!!.pageMap shouldBe pageMap
                dao.observe(id).first()!!.pageMap shouldBe pageMap
                dao.findByHash("h-$id")!!.pageMap shouldBe pageMap
            }
        }
        dao.observeAll().first().associate { it.id to it.pageMap } shouldBe maps
        dao.allForExport().associate { it.id to it.pageMap } shouldBe maps
        // y restaurar desde una copia lo trae tal cual, sin sesiones que impidan borrar antes
        val copy = dao.allForExport()
        maps.keys.forEach { dao.delete(it) shouldBe 1 }
        dao.restoreTexts(copy).count { it == -1L } shouldBe 0
        dao.allForExport().associate { it.id to it.pageMap } shouldBe maps
    }

    @Test
    fun unTextoSeObservaAlDiaAunqueEsteQuitado() = runTest {
        dao.observe("t1").first().shouldBeNull()
        dao.insert(textEntity())
        dao.observe("t1").first()!!.removedAt.shouldBeNull()
        // la ficha de una sesión antigua sigue viendo su texto
        dao.markRemoved("t1", Instant.ofEpochMilli(7_000))
        dao.observe("t1").first()!!.removedAt shouldBe Instant.ofEpochMilli(7_000)
    }

    @Test
    fun unGeneroPuestoAManoCambiaTambienQuienLoAsigno() = runTest {
        // docs/05 §6: se guarda quién puso el género, porque uno puesto a mano vale más que uno adivinado
        dao.insert(textEntity().copy(genreAssignedBy = AssignedBy.HEURISTIC))
        dao.insert(textEntity("t2", "h2").copy(genreAssignedBy = AssignedBy.HEURISTIC))
        dao.setGenre("t1", TextGenre.ENSAYO, AssignedBy.USER) shouldBe 1
        dao.get("t1")!!.genre shouldBe TextGenre.ENSAYO
        dao.get("t1")!!.genreAssignedBy shouldBe AssignedBy.USER
        // el otro no se toca
        dao.get("t2")!!.genre shouldBe TextGenre.DIVULGACION
        dao.get("t2")!!.genreAssignedBy shouldBe AssignedBy.HEURISTIC
        dao.setGenre("nadie", TextGenre.ENSAYO, AssignedBy.USER) shouldBe 0
    }

    @Test
    fun losSegmentosDeCadaTextoSeCuentanPorTipo() = runTest {
        dao.insertWithSegments(
            textEntity("t1", "h1"),
            (0 until 3).map { segmentEntity("t1", SegmentKind.CHUNK, it) } +
                (0 until 2).map { segmentEntity("t1", SegmentKind.CHAPTER, it) },
        )
        dao.insertWithSegments(textEntity("t2", "h2"), listOf(segmentEntity("t2", SegmentKind.CHUNK, 0)))
        dao.insert(textEntity("t3", "h3"))
        dao.observeSegmentCounts(SegmentKind.CHUNK).first().associate { it.textId to it.count } shouldBe
            mapOf("t1" to 3, "t2" to 1)
        dao.observeSegmentCounts(SegmentKind.CHAPTER).first().associate { it.textId to it.count } shouldBe
            mapOf("t1" to 2)
    }

    @Test
    fun losRecuentosDeSegmentosCoincidenConLosCalculadosAMano() = runTest {
        // Textos al azar, con semilla (CLAUDE.md), con 0 a 6 trozos y 0 a 3 capítulos cada uno
        val shapeArb = Arb.bind(Arb.int(0..6), Arb.int(0..3)) { chunks, chapters -> chunks to chapters }
        var run = 0
        checkAll(PropTestConfig(seed = 20_260_919, iterations = 30), Arb.list(shapeArb, 0..5)) { shapes ->
            run++
            val ids = shapes.indices.map { "r$run-t$it" }
            shapes.forEachIndexed { i, (chunks, chapters) ->
                dao.insertWithSegments(
                    textEntity(ids[i], "h-${ids[i]}"),
                    (0 until chunks).map { segmentEntity(ids[i], SegmentKind.CHUNK, it) } +
                        (0 until chapters).map { segmentEntity(ids[i], SegmentKind.CHAPTER, it) },
                )
            }
            val counted = dao.observeSegmentCounts(SegmentKind.CHUNK).first()
                .filter { it.textId in ids }
                .associate { it.textId to it.count }
            counted shouldBe
                shapes.withIndex().filter { it.value.first > 0 }.associate { ids[it.index] to it.value.first }
        }
    }

    @Test
    fun volverATrocearSoloSeNiegaSiAlgunaSesionApuntaAUnSegmentoDelTexto() = runTest {
        // Sesiones al azar, con semilla (CLAUDE.md), entre dos textos de tres trozos: sin trozo, con
        // un trozo de su texto o con un id que no es de ningún segmento
        val sessionArb = Arb.bind(
            Arb.element("t1", "t2"),
            Arb.element("chunk-0", "chunk-1", "chunk-2", "fantasma").orNull(0.3),
            Arb.boolean(),
        ) { textId, segment, completed -> Triple(textId, segment, completed) }
        var run = 0
        checkAll(PropTestConfig(seed = 20_260_919, iterations = 30), Arb.list(sessionArb, 0..6)) { sessions ->
            run++
            val textIds = mapOf("t1" to "t1-$run", "t2" to "t2-$run")
            textIds.values.forEach { textId ->
                dao.insertWithSegments(
                    textEntity(textId, "h-$textId"),
                    (0 until 3).map { segmentEntity(textId, SegmentKind.CHUNK, it, id = "$textId-chunk-$it") },
                )
            }
            sessions.forEachIndexed { i, (text, segment, completed) ->
                val textId = textIds.getValue(text)
                db.sessionDao().insert(
                    sessionEntity(
                        id = "$run-$i",
                        textId = textId,
                        segmentId = segment?.let { "$textId-$it" },
                        completed = completed,
                    ),
                )
            }
            val read = sessions.any { it.first == "t1" && it.second != null && it.second != "fantasma" }
            val before = dao.segmentsOf("t1-$run", SegmentKind.CHUNK)
            val again = listOf(segmentEntity("t1-$run", SegmentKind.CHUNK, 0, id = "t1-$run-nuevo"))
            dao.replaceSegments("t1-$run", again) shouldBe !read
            dao.segmentsOf("t1-$run", SegmentKind.CHUNK) shouldContainExactly if (read) before else again
        }
    }
}
