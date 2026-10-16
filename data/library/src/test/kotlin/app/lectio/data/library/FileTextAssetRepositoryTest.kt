package app.lectio.data.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.StyleKind
import app.lectio.core.model.StyleSpan
import app.lectio.core.model.StyledHeading
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.TextStyles
import app.lectio.core.model.TextStylesCodec
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.io.File
import java.time.Instant
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Los estilos y la portada de un texto (fase 11, G591 y G593), sobre `filesDir` y con la fila en Room:
 * dónde va cada fichero —los estilos junto al cuerpo, la portada fuera de `texts/`—, que reponer no
 * sobrescribe, que sin fila no se escribe nada y que una escritura no deja temporales.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FileTextAssetRepositoryTest {
    private lateinit var db: LectioDatabase
    private lateinit var dir: File
    private lateinit var texts: FileTextRepository
    private lateinit var assets: FileTextAssetRepository

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        dir = File(context.cacheDir, "assets-test").also {
            it.deleteRecursively()
            it.mkdirs()
        }
        texts = FileTextRepository(dir, db.textDao(), UnconfinedTestDispatcher())
        assets = FileTextAssetRepository(dir, db.textDao(), UnconfinedTestDispatcher())
    }

    @After
    fun close() = db.close()

    // --- estilos ---

    /** G591: `texts/{id}.styles`, al lado del cuerpo, que es lo que lo hace viajar con él. */
    @Test
    fun losEstilosVanJuntoAlCuerpoYVuelvenIguales() = runTest {
        texts.save(record("t1"), CONTENT)
        assets.saveStyles("t1", STYLES)

        val file = File(dir, "texts/t1.styles")
        file.parentFile shouldBe File(dir, "texts/t1.txt").parentFile
        file.readText(Charsets.UTF_8) shouldBe TextStylesCodec.encode(STYLES)
        assets.stylesOf("t1") shouldBe STYLES
    }

    /** Guardar sustituye; y unos estilos vacíos se guardan: «se buscaron y no había» no es «no hay fichero». */
    @Test
    fun guardarSustituyeYUnosEstilosVaciosTambienSeGuardan() = runTest {
        texts.save(record("t1"), CONTENT)
        assets.saveStyles("t1", STYLES)
        assets.saveStyles("t1", TextStyles.EMPTY)
        assets.stylesOf("t1") shouldBe TextStyles.EMPTY

        texts.save(record("t2"), "otro")
        assets.stylesOf("t2").shouldBeNull()
    }

    @Test
    fun sinFilaNoSeGuardanEstilos() = runTest {
        shouldThrow<IllegalStateException> { assets.saveStyles("nadie", STYLES) }
        File(dir, "texts/nadie.styles").exists().shouldBeFalse()
    }

    /** Un fichero que el códec no entiende se lee como un texto sin estilos: null, y no un fallo. */
    @Test
    fun unFicheroQueNoSeEntiendeEsComoNoTenerlo() = runTest {
        texts.save(record("t1"), CONTENT)
        File(dir, "texts/t1.styles").writeText("styles9\nI\t1\t2\n", Charsets.UTF_8)
        assets.stylesOf("t1").shouldBeNull()
    }

    /** Lo que hace reimportar (G591): repone si falta, también con el cuerpo ya ahí, y nunca sobrescribe. */
    @Test
    fun reponerEscribeSoloSiFaltan() = runTest {
        texts.save(record("t1"), CONTENT)
        assets.restoreStyles("t1", STYLES).shouldBeTrue()
        assets.stylesOf("t1") shouldBe STYLES
        texts.content("t1") shouldBe CONTENT

        val other = TextStyles(spans = emptyList(), headings = listOf(StyledHeading("Otro", 2, 3)))
        assets.restoreStyles("t1", other).shouldBeFalse()
        assets.stylesOf("t1") shouldBe STYLES
    }

    @Test
    fun sinFilaNoSeReponen() = runTest {
        assets.restoreStyles("nadie", STYLES).shouldBeFalse()
        File(dir, "texts/nadie.styles").exists().shouldBeFalse()
    }

    // --- portada ---

    /** G593: `covers/{contentHash}.jpg`, fuera de `texts/`, que la nube no se lleva. */
    @Test
    fun laPortadaVaPorContenidoYFueraDeTexts() = runTest {
        texts.save(record("t1"), CONTENT)
        assets.coverPath("hash-t1").shouldBeNull()
        assets.saveCover("hash-t1", JPEG)

        val path = assets.coverPath("hash-t1").shouldNotBeNull()
        File(path) shouldBe File(dir, "covers/hash-t1.jpg").absoluteFile
        File(path).isAbsolute.shouldBeTrue()
        File(path).readBytes() shouldBe JPEG
        File(dir, "texts").listFiles().orEmpty().filter { it.name.endsWith(".jpg") }.shouldBeEmpty()

        // guardar otra la sustituye
        assets.saveCover("hash-t1", byteArrayOf(9, 9))
        File(path).readBytes() shouldBe byteArrayOf(9, 9)
    }

    @Test
    fun sinTextoConEseContenidoNoSeGuardaPortadaNiVacia() = runTest {
        shouldThrow<IllegalStateException> { assets.saveCover("hash-nadie", JPEG) }
        File(dir, "covers/hash-nadie.jpg").exists().shouldBeFalse()

        texts.save(record("t1"), CONTENT)
        shouldThrow<IllegalArgumentException> { assets.saveCover("hash-t1", ByteArray(0)) }
        assets.coverPath("hash-t1").shouldBeNull()
    }

    // --- borrar y escribir ---

    @Test
    fun borrarSeLlevaLosDosYSoloLosSuyos() = runTest {
        texts.save(record("t1"), CONTENT)
        texts.save(record("t2"), "otro")
        assets.saveStyles("t1", STYLES)
        assets.saveCover("hash-t1", JPEG)
        assets.saveStyles("t2", STYLES)
        assets.saveCover("hash-t2", JPEG)

        assets.deleteAssets("t1", "hash-t1")
        assets.stylesOf("t1").shouldBeNull()
        assets.coverPath("hash-t1").shouldBeNull()
        // la fila y el cuerpo no son suyos: siguen
        texts.content("t1") shouldBe CONTENT
        assets.stylesOf("t2") shouldBe STYLES
        assets.coverPath("hash-t2").shouldNotBeNull()
        // borrar lo que ya no está no falla
        assets.deleteAssets("t1", "hash-t1")
    }

    /**
     * Cada escritura va a un temporal que se cambia de nombre al final: no queda ninguno, y uno que dejara
     * una escritura cortada antes del cambio de nombre no se lee ni estorba a la siguiente.
     */
    @Test
    fun escribirNoDejaTemporalesYUnoCortadoNoEstorba() = runTest {
        texts.save(record("t1"), CONTENT)
        File(dir, "texts").mkdirs()
        File(dir, "texts/t1.styles.tmp").writeText("styles1\nI\t7", Charsets.UTF_8)
        assets.stylesOf("t1").shouldBeNull()

        assets.saveStyles("t1", STYLES)
        assets.saveCover("hash-t1", JPEG)
        assets.stylesOf("t1") shouldBe STYLES
        File(dir, "texts").listFiles().orEmpty().map { it.name }.filter { it.endsWith(".tmp") }.shouldBeEmpty()
        File(dir, "covers").listFiles().orEmpty().map { it.name }.filter { it.endsWith(".tmp") }.shouldBeEmpty()
    }

    private fun record(id: String) = TextRecord(
        id = id, title = "Prueba", author = null, source = TextSource.PASTED, originalUri = null,
        contentPath = "texts/$id.txt", contentHash = "hash-$id", language = "es", genre = TextGenre.DIVULGACION,
        genreAssignedBy = AssignedBy.USER, wordCount = 4, charCount = 25, syllableCount = 9, sentenceCount = 2,
        paragraphCount = 2, inflesz = 80.0, fernandezHuerta = 85.0, meanWordLength = 6.25, meanSentenceLength = 2.0,
        rareWordRatio = null, lexiconId = "NONE", difficultyScore = 0.2, ocrUsed = false, extractionQuality = 1.0,
        importedAt = Instant.ofEpochMilli(500), lastOpenedAt = null, isCurated = false,
    )

    private companion object {
        const val CONTENT = "Capítulo 1. Era una «noche» oscura y ñoña, y nadie dijo nada."

        /** Un título, la cursiva de «noche» y una cita del párrafo entero, sobre [CONTENT]. */
        val STYLES = TextStyles(
            spans = listOf(StyleSpan(StyleKind.ITALIC, 20, 27), StyleSpan(StyleKind.QUOTE, 0, 61)),
            headings = listOf(StyledHeading("Capítulo 1", level = 1, bodyOffset = 0)),
        )

        /** Unos bytes que hacen de miniatura: el repositorio no la interpreta, la guarda tal cual. */
        val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 1, 2, 3)
    }
}
