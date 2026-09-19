package app.lectio.core.database

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.SegmentKind
import io.kotest.assertions.throwables.shouldThrow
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

/**
 * El texto y sus segmentos (docs/03 §2.1, v2): el borrado lógico, que saca el texto de la
 * biblioteca y deja la fila, y la tabla `text_segment`, con su CASCADE y su clave única por
 * `(textId, kind, orderIndex)`.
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
        dao.replaceSegments("t1", after)
        dao.segmentsOf("t1", SegmentKind.CHUNK) shouldContainExactly after
        dao.deleteSegmentsOf("t1") shouldBe 2
        dao.observeSegmentsOf("t1").first().shouldBeEmpty()
    }
}
