package app.lectio.data.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * La portada tal como viene en el libro (G593): `saveCoverImage` la reduce con [CoverThumbnails] y la guarda
 * como `saveCover`, y con una imagen que no sirve dice false **sin lanzar**, que es lo que deja importar un
 * libro con la portada rota. Con los gráficos nativos de Robolectric, como [CoverThumbnailsTest]: la imagen se
 * descodifica y se codifica de verdad. Va en su clase porque el resto de [FileTextAssetRepositoryTest] no
 * necesita gráficos.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FileTextAssetRepositoryCoverImageTest {
    private lateinit var db: LectioDatabase
    private lateinit var dir: File
    private lateinit var temporary: File
    private lateinit var texts: FileTextRepository
    private lateinit var assets: FileTextAssetRepository

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        dir = File(context.cacheDir, "cover-image-test").also {
            it.deleteRecursively()
            it.mkdirs()
        }
        temporary = File(context.cacheDir, "cover-image-test-no-backup").also { it.deleteRecursively() }
        texts = FileTextRepository(dir, db.textDao(), UnconfinedTestDispatcher())
        assets = FileTextAssetRepository(dir, temporary, db.textDao(), UnconfinedTestDispatcher())
    }

    @After
    fun close() = db.close()

    /** Una portada grande se guarda ya reducida: un JPEG entero, de 240 × 360 y dentro del tope de bytes. */
    @Test
    fun unaPortadaGrandeSeGuardaComoMiniatura() = runTest {
        texts.save(record("t1"), CONTENT)

        assets.saveCoverImage("hash-t1", png(960, 1_440)).shouldBeTrue()

        val saved = File(assets.coverPath("hash-t1").shouldNotBeNull()).readBytes()
        isWholeJpeg(saved).shouldBeTrue()
        saved.size shouldBeLessThanOrEqual CoverThumbnails.MAX_BYTES
        sizeOf(saved) shouldBe (240 to 360)
        File(dir, "covers/hash-t1.jpg").exists().shouldBeTrue()
        temporary.list().orEmpty().toList().shouldBeEmpty()
    }

    /** Sustituye a la que hubiera, como `saveCover`. */
    @Test
    fun sustituyeALaQueHubiera() = runTest {
        texts.save(record("t1"), CONTENT)
        assets.saveCover("hash-t1", OLD_JPEG)

        assets.saveCoverImage("hash-t1", png(120, 180)).shouldBeTrue()

        val saved = File(assets.coverPath("hash-t1").shouldNotBeNull()).readBytes()
        saved.contentEquals(OLD_JPEG).shouldBeFalse()
        sizeOf(saved) shouldBe (120 to 180)
    }

    /**
     * Lo que no es una imagen —vacío, texto, un PNG sin su cabecera— da false sin lanzar y sin escribir: el
     * libro se queda sin portada. Y la que ya había no se toca.
     */
    @Test
    fun loQueNoEsUnaImagenDaFalseSinLanzarNiEscribir() = runTest {
        texts.save(record("t1"), CONTENT)
        // un PNG sin su firma de ocho bytes ya no es un PNG para nadie
        val unsigned = png(50, 50).let { it.copyOfRange(PNG_SIGNATURE_BYTES, it.size) }
        val notImages = listOf(ByteArray(0), "no soy una portada".toByteArray(), unsigned)
        notImages.forEach { assets.saveCoverImage("hash-t1", it).shouldBeFalse() }
        assets.coverPath("hash-t1").shouldBeNull()
        File(dir, "covers/hash-t1.jpg").exists().shouldBeFalse()

        assets.saveCover("hash-t1", OLD_JPEG)
        notImages.forEach { assets.saveCoverImage("hash-t1", it).shouldBeFalse() }
        File(assets.coverPath("hash-t1").shouldNotBeNull()).readBytes() shouldBe OLD_JPEG
    }

    /** Sin un texto con ese contenido falla siempre, como `saveCover`: es un error de quien llama, no de la imagen. */
    @Test
    fun sinTextoConEseContenidoFallaSeaCualSeaLaImagen() = runTest {
        shouldThrow<IllegalStateException> { assets.saveCoverImage("hash-nadie", png(120, 180)) }
        shouldThrow<IllegalStateException> { assets.saveCoverImage("hash-nadie", ByteArray(0)) }
        File(dir, "covers/hash-nadie.jpg").exists().shouldBeFalse()
    }

    private fun record(id: String) = TextRecord(
        id = id, title = "Prueba", author = null, source = TextSource.EPUB, originalUri = null,
        contentPath = "texts/$id.txt", contentHash = "hash-$id", language = "es", genre = TextGenre.LITERATURA,
        genreAssignedBy = AssignedBy.USER, wordCount = 4, charCount = 25, syllableCount = 9, sentenceCount = 2,
        paragraphCount = 2, inflesz = 80.0, fernandezHuerta = 85.0, meanWordLength = 6.25, meanSentenceLength = 2.0,
        rareWordRatio = null, lexiconId = "NONE", difficultyScore = 0.2, ocrUsed = false, extractionQuality = 1.0,
        importedAt = Instant.ofEpochMilli(500), lastOpenedAt = null, isCurated = false,
    )

    private fun png(
        width: Int,
        height: Int,
    ): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(40, 90, 160))
        }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private fun sizeOf(image: ByteArray): Pair<Int, Int> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(image, 0, image.size, bounds)
        return bounds.outWidth to bounds.outHeight
    }

    private companion object {
        const val CONTENT = "Capítulo 1. Era una «noche» oscura y ñoña, y nadie dijo nada."

        const val PNG_SIGNATURE_BYTES = 8

        /** Una miniatura ya guardada: el repositorio solo mira que empiece por SOI y otra marca y acabe en EOI. */
        val OLD_JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 1, 2, 3, 0xFF.toByte(), 0xD9.toByte())
    }
}
