package app.lectio.core.database

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.entity.HighlightEntity
import app.lectio.core.model.HighlightColor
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
 * Los subrayados del lector cómodo (v12, G594): se crean, se les cambia el color y la nota, se quitan, se
 * ven por libro en el orden del libro, cuelgan del texto y se vuelcan y restauran sin pisar nada.
 *
 * Lo que de verdad prueba cada caso: que cambiar el color o la nota **apunte cuándo** —`updatedAt`, que es
 * lo que dice que ese día hubo actividad— y **no toque** el tramo, la cita ni `createdAt`; que la lista sea
 * la de este libro y en su orden; que un subrayado no sobreviva a su texto ni entre sin él; que restaurar
 * no devuelva un color o una nota a como estaban en la copia; y que el SQL de la migración cree la misma
 * tabla que Room crea desde la entidad.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class HighlightDaoTest {
    private lateinit var db: LectioDatabase
    private val dao get() = db.highlightDao()

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    @Test
    fun losSubrayadosDeUnLibroSalenEnElOrdenDelLibroYSoloLosSuyos() = runTest {
        insertTwoTexts()
        dao.observeOf(LIBRO).first().shouldBeEmpty()

        dao.insert(subrayado("lejos", start = 5_000, end = 5_080))
        dao.insert(subrayado("largo", start = 100, end = 400))
        dao.insert(subrayado("corto", start = 100, end = 160))
        dao.insert(subrayado("de-otro", textId = OTRO))

        withClue("por dónde empiezan y, si empiezan en el mismo sitio, por dónde acaban") {
            dao.observeOf(LIBRO).first().map { it.id } shouldContainExactly listOf("corto", "largo", "lejos")
        }
        withClue("cada uno vuelve tal cual: el color por su nombre y la nota nula como nula") {
            dao.observeOf(OTRO).first() shouldContainExactly listOf(subrayado("de-otro", textId = OTRO))
        }
        withClue("el volcado los lleva todos, por libro y en su orden") {
            dao.allForExport().map { it.id } shouldContainExactly listOf("corto", "largo", "lejos", "de-otro")
        }
    }

    @Test
    fun cambiarElColorOLaNotaApuntaCuandoYNoTocaElTramo() = runTest {
        insertTwoTexts()
        val original = subrayado("s1", start = 100, end = 160)
        dao.insert(original)

        dao.updateColorAndNote("s1", HighlightColor.GREEN, note = "Vuelve en el capítulo 7.", EN_MARZO) shouldBe 1
        withClue("cambian el color, la nota y updatedAt; el tramo, la cita y createdAt, no") {
            dao.observeOf(LIBRO).first() shouldContainExactly listOf(
                original.copy(color = HighlightColor.GREEN, note = "Vuelve en el capítulo 7.", updatedAt = EN_MARZO),
            )
        }

        dao.updateColorAndNote("s1", HighlightColor.GREEN, note = null, EN_MAYO) shouldBe 1
        withClue("quitar la nota la deja nula, no vacía, y también apunta cuándo") {
            dao.observeOf(LIBRO).first() shouldContainExactly listOf(
                original.copy(color = HighlightColor.GREEN, note = null, updatedAt = EN_MAYO),
            )
        }

        dao.updateColorAndNote("no-existe", HighlightColor.PINK, note = null, EN_MAYO) shouldBe 0
    }

    @Test
    fun quitarUnSubrayadoLoBorraYDiceSiEstaba() = runTest {
        insertTwoTexts()
        dao.insert(subrayado("s1"))
        dao.insert(subrayado("s2", start = 900, end = 950))

        dao.delete("s1") shouldBe 1
        dao.delete("s1") shouldBe 0

        dao.observeOf(LIBRO).first().map { it.id } shouldContainExactly listOf("s2")
    }

    @Test
    fun unSubrayadoRepetidoOSinSuTextoNoEntra() = runTest {
        insertTwoTexts()
        dao.insert(subrayado("s1"))

        withClue("el mismo id: aborta, y el que había se queda") {
            shouldThrow<SQLiteConstraintException> { dao.insert(subrayado("s1", start = 700, end = 720)) }
            dao.observeOf(LIBRO).first() shouldContainExactly listOf(subrayado("s1"))
        }
        withClue("de un texto que no existe: la clave ajena lo rechaza") {
            shouldThrow<SQLiteConstraintException> { dao.insert(subrayado("huerfano", textId = "no-existe")) }
        }
    }

    /** Cuelgan del texto con CASCADE (G594): si el texto se borra de verdad, se van con él, nota incluida. */
    @Test
    fun seVanConSuTextoSiSeBorra() = runTest {
        insertTwoTexts()
        dao.insert(subrayado("s1").copy(note = "Una nota que se va con su libro."))
        dao.insert(subrayado("de-otro", textId = OTRO))

        db.textDao().delete(LIBRO) shouldBe 1

        dao.observeOf(LIBRO).first().shouldBeEmpty()
        dao.allForExport().map { it.id } shouldContainExactly listOf("de-otro")
    }

    /**
     * Regla 3: una fila que vuelve de una copia es más vieja que la que hay. Un color y una nota cambiados
     * aquí después de hacer la copia no vuelven a como estaban en ella.
     */
    @Test
    fun laRestauracionNoDevuelveUnSubrayadoAComoEstabaEnLaCopia() = runTest {
        insertTwoTexts()
        val inTheCopy = subrayado("s1")
        dao.insert(inTheCopy)
        dao.updateColorAndNote("s1", HighlightColor.BLUE, note = "Escrita después de la copia.", EN_MAYO) shouldBe 1

        val written = dao.restoreHighlights(listOf(inTheCopy, subrayado("s2", start = 900, end = 950)))

        written[0] shouldBe IGNORADA
        written[1] shouldNotBe IGNORADA
        dao.observeOf(LIBRO).first() shouldContainExactly listOf(
            inTheCopy.copy(color = HighlightColor.BLUE, note = "Escrita después de la copia.", updatedAt = EN_MAYO),
            subrayado("s2", start = 900, end = 950),
        )
    }

    /**
     * Lo que lee la copia diaria (docs/10 §24c): un día en que solo se cambió una nota también es actividad, así
     * que cuenta `updatedAt` y no solo `createdAt`. Y las dos, porque el esquema no obliga a que `updatedAt`
     * sea la mayor: una fila restaurada trae lo que trajera.
     */
    @Test
    fun loUltimoEscritoEsElCambioMasRecienteOElSubrayadoMasNuevoYSinNingunoEsNull() = runTest {
        insertTwoTexts()
        dao.lastWrittenAt() shouldBe null

        dao.insert(subrayado("s1"))
        dao.lastWrittenAt() shouldBe EN_ENERO

        dao.updateColorAndNote("s1", HighlightColor.GREEN, note = "Cambiada en mayo.", EN_MAYO) shouldBe 1
        withClue("cambiar la nota es actividad: cuenta su updatedAt") {
            dao.lastWrittenAt() shouldBe EN_MAYO
        }

        withClue("y una fila con createdAt posterior a su updatedAt cuenta por su createdAt") {
            val alReves = Instant.parse("2026-07-01T12:00:00Z")
            dao.restoreHighlights(
                listOf(subrayado("de-otro", textId = OTRO).copy(createdAt = alReves, updatedAt = EN_ENERO)),
            )
            dao.lastWrittenAt() shouldBe alReves
        }
    }

    /** Un `IGNORE` no alcanza a las claves ajenas: quien restaura tiene que escribir antes los textos. */
    @Test
    fun unSubrayadoSinSuTextoNoSeRestaura() = runTest {
        insertTwoTexts()

        shouldThrow<SQLiteConstraintException> {
            dao.restoreHighlights(listOf(subrayado("huerfano", textId = "no-existe")))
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
                expected.indices["index_highlight_textId"] shouldBe listOf("0", "c", "textId")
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

    /** Un subrayado amarillo sin nota, recién hecho: `updatedAt` es su `createdAt`. */
    private fun subrayado(
        id: String,
        textId: String = LIBRO,
        start: Int = 100,
        end: Int = 160,
    ) = HighlightEntity(
        id = id,
        textId = textId,
        startOffset = start,
        endOffset = end,
        quote = "«la marea no vuelve dos veces al mismo sitio»",
        color = HighlightColor.YELLOW,
        note = null,
        createdAt = EN_ENERO,
        updatedAt = EN_ENERO,
    )

    private companion object {
        /** Lo que devuelve un `INSERT … ON CONFLICT IGNORE` por la fila que no escribió. */
        const val IGNORADA = -1L

        const val LIBRO = "libro-1"
        const val OTRO = "libro-2"

        const val TABLE = "highlight"

        /** Las nueve columnas de `HighlightEntity`. */
        const val COLUMNS = 9

        val EN_ENERO: Instant = Instant.parse("2026-01-15T10:00:00Z")
        val EN_MARZO: Instant = Instant.parse("2026-03-01T18:30:00Z")
        val EN_MAYO: Instant = Instant.parse("2026-05-20T09:00:00Z")
    }
}
