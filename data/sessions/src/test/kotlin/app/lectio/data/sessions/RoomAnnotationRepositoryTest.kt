package app.lectio.data.sessions

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.BookmarkRecord
import app.lectio.core.model.HighlightColor
import app.lectio.core.model.HighlightRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.data.library.toEntity
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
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
 * Las marcas del lector cómodo sobre Room (`bookmark` y `highlight`, v12, G594), vistas desde los puertos
 * que usa `:domain`.
 *
 * `BookmarkDaoTest` y `HighlightDaoTest` ya prueban las consultas; aquí se vigila lo que es de estas dos
 * clases, y cada caso dice qué se rompería:
 * - **Los traductores son la única copia** (también los usan el volcado y la restauración): un campo
 *   cruzado aquí —los dos offsets, las dos fechas— se escribiría así en la copia de seguridad.
 * - **La nota nula es «sin nota»** y una vacía es otra cosa: si el repositorio convirtiera una en la otra,
 *   tras pasar por el volcado ya no se podrían distinguir.
 * - **Cambiar un subrayado solo cambia el color, la nota y `updatedAt`**, que es lo que la copia diaria
 *   mira para saber que ese día hubo actividad.
 * - **Un id repetido o un texto que no existe fallan**: tragarlo dejaría a la pantalla creyendo que marcó.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomAnnotationRepositoryTest {
    private lateinit var db: LectioDatabase
    private lateinit var bookmarks: RoomBookmarkRepository
    private lateinit var highlights: RoomHighlightRepository

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        bookmarks = RoomBookmarkRepository(db.bookmarkDao())
        highlights = RoomHighlightRepository(db.highlightDao())
    }

    @After
    fun close() = db.close()

    // --- marcadores ---

    @Test
    fun unMarcadorVaYVuelveTalCualYLaListaEsLaDeEseLibroEnSuOrden() = runTest {
        insertTexts()
        val alFinal = marcador("m-final", bodyOffset = 9_000)
        val alPrincipio = marcador("m-principio", bodyOffset = 120)

        bookmarks.add(alFinal)
        bookmarks.add(alPrincipio)
        bookmarks.add(marcador("m-otro", textId = OTRO))

        bookmarks.observeOf(LIBRO).first() shouldContainExactly listOf(alPrincipio, alFinal)
        withClue("el traductor es la única copia: lo que vuelve de la base es el registro entero") {
            db.bookmarkDao().allForExport().map { it.toRecord() } shouldContainExactly
                listOf(alPrincipio, alFinal, marcador("m-otro", textId = OTRO))
            alPrincipio.toEntity().toRecord() shouldBe alPrincipio
        }
    }

    @Test
    fun quitarUnMarcadorLoQuitaYQuitarloDosVecesNoEsUnError() = runTest {
        insertTexts()
        bookmarks.add(marcador("m1"))
        bookmarks.add(marcador("m2", bodyOffset = 500))

        bookmarks.remove("m1")
        bookmarks.remove("m1")
        bookmarks.remove("no-existe")

        bookmarks.observeOf(LIBRO).first().map { it.id } shouldContainExactly listOf("m2")
    }

    @Test
    fun unMarcadorRepetidoOSinSuTextoFallaYNoSeTraga() = runTest {
        insertTexts()
        bookmarks.add(marcador("m1"))

        shouldThrow<SQLiteConstraintException> { bookmarks.add(marcador("m1", bodyOffset = 700)) }
        shouldThrow<SQLiteConstraintException> { bookmarks.add(marcador("huerfano", textId = "no-existe")) }
        bookmarks.observeOf(LIBRO).first() shouldContainExactly listOf(marcador("m1"))
    }

    // --- subrayados ---

    @Test
    fun unSubrayadoVaYVuelveConSusDosOffsetsSusDosFechasYSuNota() = runTest {
        insertTexts()
        val conNota = subrayado("s1", start = 100, end = 160).copy(
            note = "Vuelve en el capítulo 7.",
            updatedAt = EN_MARZO,
        )
        val sinNota = subrayado("s2", start = 400, end = 480)

        highlights.add(sinNota)
        highlights.add(conNota)

        highlights.observeOf(LIBRO).first() shouldContainExactly listOf(conNota, sinNota)
        withClue("ida y vuelta por la entidad, con la nota nula como nula") {
            conNota.toEntity().toRecord() shouldBe conNota
            sinNota.toEntity().note shouldBe null
        }
    }

    @Test
    fun cambiarColorYNotaApuntaCuandoYNoTocaNiElTramoNiLaCita() = runTest {
        insertTexts()
        val original = subrayado("s1", start = 100, end = 160)
        highlights.add(original)

        highlights.update("s1", HighlightColor.BLUE, note = "Ojo con esto.", at = EN_MARZO)

        highlights.observeOf(LIBRO).first() shouldContainExactly listOf(
            original.copy(color = HighlightColor.BLUE, note = "Ojo con esto.", updatedAt = EN_MARZO),
        )
        withClue("una nota vacía se guarda vacía, no como «sin nota»") {
            highlights.update("s1", HighlightColor.BLUE, note = "", at = EN_MAYO)
            highlights.observeOf(LIBRO).first().single().note shouldBe ""
        }
        withClue("y quitarla la deja nula") {
            highlights.update("s1", HighlightColor.BLUE, note = null, at = EN_MAYO)
            highlights.observeOf(LIBRO).first().single().note shouldBe null
        }
        withClue("uno que ya no está no es un error: no hay nada que cambiar") {
            highlights.update("no-existe", HighlightColor.PINK, note = null, at = EN_MAYO)
        }
    }

    @Test
    fun quitarUnSubrayadoLoQuitaConSuNota() = runTest {
        insertTexts()
        highlights.add(subrayado("s1").copy(note = "Una nota."))

        highlights.remove("s1")
        highlights.remove("s1")

        highlights.observeOf(LIBRO).first().shouldBeEmpty()
    }

    @Test
    fun unSubrayadoSinSuTextoFallaYNoSeTraga() = runTest {
        insertTexts()

        shouldThrow<SQLiteConstraintException> { highlights.add(subrayado("huerfano", textId = "no-existe")) }
        db.highlightDao().allForExport().shouldBeEmpty()
    }

    /** Los dos libros de estas pruebas: el de casi todos los casos y otro, para ver que no se mezclan. */
    private suspend fun insertTexts() {
        db.textDao().insert(texto(LIBRO).toEntity())
        db.textDao().insert(texto(OTRO).toEntity())
    }

    private fun marcador(
        id: String,
        textId: String = LIBRO,
        bodyOffset: Int = 120,
    ) = BookmarkRecord(
        id = id,
        textId = textId,
        bodyOffset = bodyOffset,
        quote = "—¿Y si la marea no vuelve? —preguntó el niño.",
        createdAt = EN_ENERO,
    )

    /** Un subrayado amarillo sin nota, recién hecho: `updatedAt` es su `createdAt`. */
    private fun subrayado(
        id: String,
        textId: String = LIBRO,
        start: Int = 100,
        end: Int = 160,
    ) = HighlightRecord(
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

    private fun texto(id: String) = TextRecord(
        id = id,
        title = "Las mareas",
        author = null,
        source = TextSource.PASTED,
        originalUri = null,
        contentPath = "texts/$id.txt",
        contentHash = "hash-$id",
        language = "es",
        genre = TextGenre.DIVULGACION,
        genreAssignedBy = AssignedBy.USER,
        wordCount = 400,
        charCount = 2_000,
        syllableCount = 900,
        sentenceCount = 20,
        paragraphCount = 4,
        inflesz = null,
        fernandezHuerta = null,
        meanWordLength = 5.0,
        meanSentenceLength = 20.0,
        rareWordRatio = null,
        lexiconId = "lex-1",
        difficultyScore = 0.5,
        ocrUsed = false,
        extractionQuality = 1.0,
        importedAt = EN_ENERO,
        lastOpenedAt = null,
        isCurated = false,
    )

    private companion object {
        const val LIBRO = "libro-1"
        const val OTRO = "libro-2"

        val EN_ENERO: Instant = Instant.parse("2026-01-15T10:00:00Z")
        val EN_MARZO: Instant = Instant.parse("2026-03-01T18:30:00Z")
        val EN_MAYO: Instant = Instant.parse("2026-05-20T09:00:00Z")
    }
}
