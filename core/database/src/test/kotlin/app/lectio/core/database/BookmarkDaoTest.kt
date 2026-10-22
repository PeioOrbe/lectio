package app.lectio.core.database

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.entity.BookmarkEntity
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Los marcadores del lector cómodo (v12, G594): se ponen y se quitan, se ven por libro en el orden del
 * libro, cuelgan del texto —se van con él si se borra de verdad, y no si solo se quita de la biblioteca— y
 * se vuelcan y restauran sin pisar nada.
 *
 * Lo que de verdad prueba cada caso: que la lista sea la de **este** libro y en el orden en que se lee, que
 * un marcador **no sobreviva a su texto** ni entre sin él, que restaurar una copia **no reescriba** lo que ya
 * hay, y que el SQL de la migración cree la misma tabla que Room crea desde la entidad.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class BookmarkDaoTest {
    private lateinit var db: LectioDatabase
    private val dao get() = db.bookmarkDao()

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    @Test
    fun losMarcadoresDeUnLibroSalenEnElOrdenDelLibroYSoloLosSuyos() = runTest {
        insertTwoTexts()
        dao.observeOf(LIBRO).first().shouldBeEmpty()

        dao.insert(marcador("al-final", bodyOffset = 9_000))
        dao.insert(marcador("al-principio", bodyOffset = 120))
        dao.insert(marcador("en-el-mismo-sitio-despues", bodyOffset = 120, createdAt = EN_MARZO))
        dao.insert(marcador("de-otro", textId = OTRO, bodyOffset = 0))

        withClue("por dónde caen en el libro y, en el mismo sitio, por cuándo se pusieron") {
            dao.observeOf(LIBRO).first().map { it.id } shouldContainExactly
                listOf("al-principio", "en-el-mismo-sitio-despues", "al-final")
        }
        withClue("cada uno vuelve tal cual, la cita incluida") {
            dao.observeOf(OTRO).first() shouldContainExactly listOf(marcador("de-otro", textId = OTRO, bodyOffset = 0))
        }
        withClue("el volcado los lleva todos, por libro y en su orden") {
            dao.allForExport().map { it.id } shouldContainExactly
                listOf("al-principio", "en-el-mismo-sitio-despues", "al-final", "de-otro")
        }
    }

    @Test
    fun quitarUnMarcadorLoBorraYDiceSiEstaba() = runTest {
        insertTwoTexts()
        dao.insert(marcador("m1"))
        dao.insert(marcador("m2", bodyOffset = 500))

        dao.delete("m1") shouldBe 1
        dao.delete("m1") shouldBe 0
        dao.delete("no-existe") shouldBe 0

        dao.observeOf(LIBRO).first().map { it.id } shouldContainExactly listOf("m2")
    }

    @Test
    fun unMarcadorRepetidoOSinSuTextoNoEntra() = runTest {
        insertTwoTexts()
        dao.insert(marcador("m1"))

        withClue("el mismo id: aborta, y el que había se queda") {
            shouldThrow<SQLiteConstraintException> { dao.insert(marcador("m1", bodyOffset = 700)) }
            dao.observeOf(LIBRO).first() shouldContainExactly listOf(marcador("m1"))
        }
        withClue("de un texto que no existe: la clave ajena lo rechaza") {
            shouldThrow<SQLiteConstraintException> { dao.insert(marcador("huerfano", textId = "no-existe")) }
        }
    }

    /**
     * Cuelgan del texto con CASCADE (G594): sin su texto no señalan nada. Pero quitar un texto de la
     * biblioteca no borra su fila —lo marca—, y entonces sus marcas se quedan, para cuando vuelva.
     */
    @Test
    fun seVanConSuTextoSiSeBorraYNoSiSoloSeQuitaDeLaBiblioteca() = runTest {
        insertTwoTexts()
        dao.insert(marcador("m1"))
        dao.insert(marcador("de-otro", textId = OTRO))

        db.textDao().markRemoved(LIBRO, EN_MARZO) shouldBe 1
        withClue("quitado de la biblioteca, la fila sigue y sus marcas también") {
            dao.observeOf(LIBRO).first().map { it.id } shouldContainExactly listOf("m1")
        }

        db.textDao().delete(LIBRO) shouldBe 1
        dao.observeOf(LIBRO).first().shouldBeEmpty()
        withClue("y las del otro libro no se tocan") {
            dao.observeOf(OTRO).first().map { it.id } shouldContainExactly listOf("de-otro")
        }
    }

    /**
     * Regla 3: una fila que vuelve de una copia no es más reciente que la que hay, es más vieja. La que ya
     * estaba se queda —su cita no cambia aunque la de la copia diga otra cosa— y cuenta como saltada (-1).
     */
    @Test
    fun laRestauracionNoPisaLoQueYaEstaba() = runTest {
        insertTwoTexts()
        dao.insert(marcador("m1"))

        val written = dao.restoreBookmarks(
            listOf(marcador("m1").copy(quote = "De la copia."), marcador("m2", bodyOffset = 800)),
        )

        written[0] shouldBe IGNORADA
        written[1] shouldNotBe IGNORADA
        dao.observeOf(LIBRO).first() shouldContainExactly listOf(marcador("m1"), marcador("m2", bodyOffset = 800))
    }

    /**
     * Lo que lee la copia diaria (docs/10 §24c): el último marcador puesto, de cualquier libro. Sin ninguno es
     * null, que es «no hay ningún dato» y no el epoch; y es el más reciente aunque no sea el último insertado.
     */
    @Test
    fun elUltimoMarcadorEsElMasRecienteDeCualquierLibroYSinNingunoEsNull() = runTest {
        insertTwoTexts()
        dao.lastWrittenAt() shouldBe null

        dao.insert(marcador("de-otro", textId = OTRO, createdAt = EN_MARZO))
        dao.insert(marcador("m1", createdAt = EN_ENERO))

        dao.lastWrittenAt() shouldBe EN_MARZO
        withClue("quitar el más reciente no deja fecha: el que queda es el de antes") {
            dao.delete("de-otro") shouldBe 1
            dao.lastWrittenAt() shouldBe EN_ENERO
        }
    }

    /** Un `IGNORE` no alcanza a las claves ajenas: quien restaura tiene que escribir antes los textos. */
    @Test
    fun unMarcadorSinSuTextoNoSeRestaura() = runTest {
        insertTwoTexts()

        shouldThrow<SQLiteConstraintException> {
            dao.restoreBookmarks(listOf(marcador("huerfano", textId = "no-existe")))
        }
        dao.allForExport().shouldBeEmpty()
    }

    /**
     * `MIGRATION_11_12` crea la tabla con el SQL escrito a mano de `AnnotationSchema.kt`, y una base nueva la
     * crea Room desde la entidad: tienen que ser la misma tabla, columnas, índices y clave ajena incluidos.
     */
    @Test
    fun elSqlDeLaMigracionCreaLaMismaTablaQueLaEntidad() {
        val fromRoom = db.openHelper.writableDatabase
        val byHand = SQLiteDatabase.create(null)
        try {
            (CREATE_V12_ANNOTATIONS + INDEX_V12_ANNOTATIONS).forEach(byHand::execSQL)

            val expected = TableSchema.of(TABLE) { fromRoom.query(it) }
            withClue("sin la tabla de Room delante este test no compara nada") {
                expected.columns.size shouldBe COLUMNS
                expected.indices["index_bookmark_textId"] shouldBe listOf("0", "c", "textId")
                expected.foreignKeys.size shouldBe 1
            }
            TableSchema.of(TABLE) { byHand.rawQuery(it, null) } shouldBe expected
        } finally {
            byHand.close()
        }
    }

    /** Los dos libros de estas pruebas: el de casi todos los casos y otro, para ver que no se mezclan. */
    private suspend fun insertTwoTexts() {
        db.textDao().insert(textEntity(id = LIBRO, contentHash = "hash-libro"))
        db.textDao().insert(textEntity(id = OTRO, contentHash = "hash-otro"))
    }

    private fun marcador(
        id: String,
        textId: String = LIBRO,
        bodyOffset: Int = 120,
        createdAt: Instant = EN_ENERO,
    ) = BookmarkEntity(
        id = id,
        textId = textId,
        bodyOffset = bodyOffset,
        quote = "—¿Y si la marea no vuelve? —preguntó el niño.",
        createdAt = createdAt,
    )

    private companion object {
        /** Lo que devuelve un `INSERT … ON CONFLICT IGNORE` por la fila que no escribió. */
        const val IGNORADA = -1L

        const val LIBRO = "libro-1"
        const val OTRO = "libro-2"

        const val TABLE = "bookmark"

        /** Las cinco columnas de `BookmarkEntity`. */
        const val COLUMNS = 5

        val EN_ENERO: Instant = Instant.parse("2026-01-15T10:00:00Z")
        val EN_MARZO: Instant = Instant.parse("2026-03-01T18:30:00Z")
    }
}
