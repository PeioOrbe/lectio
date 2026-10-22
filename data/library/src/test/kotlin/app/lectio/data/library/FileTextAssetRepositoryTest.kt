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
 * sobrescribe lo que se entiende y sí arregla lo roto, que sin fila no se escribe nada, y cómo se escribe
 * ([replaceDurably]): el temporal se vuelca al disco antes del cambio de nombre, vive fuera de lo que se
 * respalda y no se comparte entre dos escrituras, y los que deja una escritura cortada se acaban borrando.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FileTextAssetRepositoryTest {
    private lateinit var db: LectioDatabase
    private lateinit var dir: File
    private lateinit var temporary: File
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
        // fuera de `dir`, como `noBackupFilesDir` está fuera de `filesDir`
        temporary = File(context.cacheDir, "assets-test-no-backup").also { it.deleteRecursively() }
        texts = FileTextRepository(dir, db.textDao(), UnconfinedTestDispatcher())
        assets = FileTextAssetRepository(dir, temporary, db.textDao(), UnconfinedTestDispatcher())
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

    /**
     * Un `.styles` que existe pero no se entiende —vacío, como lo deja un apagón antes de que el sistema vuelque
     * los datos, con basura o cortado a media línea— se repone: darlo por bueno solo por existir dejaría el
     * libro sin cursivas ni títulos para siempre (A14). Y una vez arreglado, ya no se toca.
     */
    @Test
    fun reponerArreglaUnFicheroDeEstilosQueNoSeEntiende() = runTest {
        texts.save(record("t1"), CONTENT)
        val file = File(dir, "texts/t1.styles")
        listOf("", "styles9\nI\t1\t2\n", "styles1\nI\t7").forEach { broken ->
            file.writeText(broken, Charsets.UTF_8)
            assets.stylesOf("t1").shouldBeNull()

            assets.restoreStyles("t1", STYLES).shouldBeTrue()
            assets.stylesOf("t1") shouldBe STYLES
            assets.restoreStyles("t1", TextStyles.EMPTY).shouldBeFalse()
            assets.stylesOf("t1") shouldBe STYLES
        }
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
        assets.saveCover("hash-t1", OTHER_JPEG)
        File(path).readBytes() shouldBe OTHER_JPEG
    }

    @Test
    fun sinTextoConEseContenidoNoSeGuardaPortadaNiVacia() = runTest {
        shouldThrow<IllegalStateException> { assets.saveCover("hash-nadie", JPEG) }
        File(dir, "covers/hash-nadie.jpg").exists().shouldBeFalse()

        texts.save(record("t1"), CONTENT)
        shouldThrow<IllegalArgumentException> { assets.saveCover("hash-t1", ByteArray(0)) }
        assets.coverPath("hash-t1").shouldBeNull()
    }

    /**
     * Lo que no es un JPEG entero no se guarda, porque `coverPath` no lo reconocería; ni uno que pase del tope
     * de una miniatura, porque `covers/` cuenta en los 25 MB de la nube (A16). La que había se queda.
     */
    @Test
    fun unaPortadaQueNoEsUnJpegEnteroOPasaDelTopeNoSeGuarda() = runTest {
        texts.save(record("t1"), CONTENT)
        assets.saveCover("hash-t1", JPEG)
        val tooBig = jpegOfSize(CoverThumbnails.MAX_BYTES + 1)
        isWholeJpeg(tooBig).shouldBeTrue()
        listOf(byteArrayOf(9, 9), JPEG.copyOf(JPEG.size - 2), byteArrayOf(1, 2, 3) + JPEG, tooBig).forEach { bad ->
            shouldThrow<IllegalArgumentException> { assets.saveCover("hash-t1", bad) }
        }
        File(assets.coverPath("hash-t1").shouldNotBeNull()).readBytes() shouldBe JPEG

        // justo en el tope, sí
        val justFits = jpegOfSize(CoverThumbnails.MAX_BYTES)
        assets.saveCover("hash-t1", justFits)
        File(assets.coverPath("hash-t1").shouldNotBeNull()).readBytes() shouldBe justFits
    }

    /**
     * Una portada vacía o cortada cuenta como que **no está**, que es lo que mira reimportar para reponerla
     * (`TextImports.reimported`): dar por buena cualquiera que exista la dejaría rota para siempre (A14).
     */
    @Test
    fun unaPortadaVaciaOCortadaCuentaComoQueNoEsta() = runTest {
        texts.save(record("t1"), CONTENT)
        val file = File(dir, "covers/hash-t1.jpg").also { it.parentFile!!.mkdirs() }
        listOf(ByteArray(0), JPEG.copyOf(JPEG.size - 1), ByteArray(JPEG.size), byteArrayOf(9, 9)).forEach { broken ->
            file.writeBytes(broken)
            assets.coverPath("hash-t1").shouldBeNull()

            // lo que hace reimportar con una portada que «falta»: guardarla encima
            assets.saveCover("hash-t1", JPEG)
            File(assets.coverPath("hash-t1").shouldNotBeNull()).readBytes() shouldBe JPEG
        }
        // un directorio con su nombre tampoco es una portada
        file.delete()
        file.mkdirs()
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
        assets.saveCover("hash-t2", OTHER_JPEG)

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
     * Guardar deja en `texts/` y en `covers/` solo los ficheros finales, y en el directorio de los temporales,
     * nada (A18).
     */
    @Test
    fun escribirNoDejaTemporalesNiJuntoAlDestinoNiEnSuDirectorio() = runTest {
        texts.save(record("t1"), CONTENT)
        assets.saveStyles("t1", STYLES)
        assets.saveCover("hash-t1", JPEG)
        assets.restoreStyles("t1", STYLES).shouldBeFalse()

        assets.stylesOf("t1") shouldBe STYLES
        File(dir, "texts").list().orEmpty().toSet() shouldBe setOf("t1.txt", "t1.styles")
        File(dir, "covers").list().orEmpty().toSet() shouldBe setOf("hash-t1.jpg")
        temporary.list().orEmpty().toList().shouldBeEmpty()
    }

    // --- cómo se escribe (A14, A18) ---

    /**
     * El temporal está escrito entero y se vuelca al disco **antes** de sustituir al destino, y mientras tanto
     * vive en su directorio y no junto al destino: es lo que impide que un apagón deje el fichero con su nombre
     * y vacío, y que una escritura cortada deje un `.tmp` en una carpeta que viaja en las copias.
     */
    @Test
    fun elTemporalSeVuelcaAlDiscoAntesDelCambioDeNombreYFueraDeLoQueSeRespalda() {
        val target = File(dir, "covers/h.jpg").also {
            it.parentFile!!.mkdirs()
            it.writeBytes(JPEG)
        }
        var syncs = 0
        replaceDurably(target, OTHER_JPEG, temporary) { out ->
            syncs++
            out.channel.size() shouldBe OTHER_JPEG.size.toLong()
            target.readBytes() shouldBe JPEG
            File(dir, "covers").list().orEmpty().toList() shouldBe listOf("h.jpg")
            temporary.list().orEmpty().single().endsWith(".tmp").shouldBeTrue()
            out.fd.sync()
        }

        syncs shouldBe 1
        target.readBytes() shouldBe OTHER_JPEG
        temporary.list().orEmpty().toList().shouldBeEmpty()
    }

    /** Si la escritura falla antes del cambio de nombre, el destino queda como estaba y el temporal no se queda. */
    @Test
    fun unaEscrituraQueFallaNoTocaElDestinoNiDejaTemporal() {
        val target = File(dir, "texts/t1.styles").also {
            it.parentFile!!.mkdirs()
            it.writeText("viejo", Charsets.UTF_8)
        }
        shouldThrow<IllegalStateException> {
            replaceDurably(target, "nuevo".toByteArray(), temporary) { error("disco lleno") }
        }
        target.readText(Charsets.UTF_8) shouldBe "viejo"
        temporary.list().orEmpty().toList().shouldBeEmpty()
    }

    /**
     * Dos escrituras a la vez del mismo destino no comparten temporal: con un nombre fijo por destino, la
     * segunda en cambiarlo de nombre no lo encontraría. Gana la última en cambiar de nombre (A18).
     */
    @Test
    fun dosEscriturasALaVezDelMismoDestinoNoSePisanElTemporal() {
        val target = File(dir, "covers/h.jpg")
        replaceDurably(target, JPEG, temporary) { out ->
            // otra escritura del mismo destino, entera, mientras esta tiene su temporal abierto
            replaceDurably(target, OTHER_JPEG, temporary)
            target.readBytes() shouldBe OTHER_JPEG
            out.fd.sync()
        }
        target.readBytes() shouldBe JPEG
        temporary.list().orEmpty().toList().shouldBeEmpty()
    }

    /**
     * Los temporales que deja una escritura cortada —el proceso muerto entre crearlo y cambiarlo de nombre—
     * se borran en la siguiente escritura cuando llevan más de una hora; los recientes, que pueden ser de una
     * escritura en curso, no. Y lo que no es un temporal no se toca (A18).
     */
    @Test
    fun losTemporalesViejosSeBorranYLosRecientesNo() {
        temporary.mkdirs()
        val now = System.currentTimeMillis()
        val stale = File(temporary, "t1.styles123.tmp").also {
            it.writeText("cortado", Charsets.UTF_8)
            it.setLastModified(now - 2 * HOUR_MILLIS).shouldBeTrue()
        }
        val recent = File(temporary, "t2.styles456.tmp").also {
            it.writeText("en curso", Charsets.UTF_8)
            it.setLastModified(now - HOUR_MILLIS / 2).shouldBeTrue()
        }
        val notTemporary = File(temporary, "otro.txt").also {
            it.writeText("no es un temporal", Charsets.UTF_8)
            it.setLastModified(now - 2 * HOUR_MILLIS).shouldBeTrue()
        }

        replaceDurably(File(dir, "texts/t3.styles"), "styles1\n".toByteArray(), temporary, nowMillis = now)

        stale.exists().shouldBeFalse()
        recent.exists().shouldBeTrue()
        notTemporary.exists().shouldBeTrue()
        File(dir, "texts/t3.styles").readText(Charsets.UTF_8) shouldBe "styles1\n"
    }

    /** La forma de un JPEG entero: SOI y otra marca al principio, EOI al final, sin solaparse. */
    @Test
    fun unJpegEnteroEmpiezaPorSoiYAcabaEnEoi() {
        isWholeJpeg(JPEG).shouldBeTrue()
        isWholeJpeg(OTHER_JPEG).shouldBeTrue()
        isWholeJpeg(bytes(0xFF, 0xD8, 0xFF, 0, 0xFF, 0xD9)).shouldBeTrue()
        listOf(
            ByteArray(0),
            // SOI y EOI compartiendo el FF: cuatro bytes no son una imagen
            bytes(0xFF, 0xD8, 0xFF, 0xD9),
            JPEG.copyOf(JPEG.size - 1),
            byteArrayOf(0) + JPEG,
            JPEG.reversedArray(),
        ).forEach { isWholeJpeg(it).shouldBeFalse() }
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

        const val HOUR_MILLIS = 60 * 60 * 1_000L

        /** Un título, la cursiva de «noche» y una cita del párrafo entero, sobre [CONTENT]. */
        val STYLES = TextStyles(
            spans = listOf(StyleSpan(StyleKind.ITALIC, 20, 27), StyleSpan(StyleKind.QUOTE, 0, 61)),
            headings = listOf(StyledHeading("Capítulo 1", level = 1, bodyOffset = 0)),
        )

        /**
         * Unos bytes que hacen de miniatura: el repositorio no la descodifica; solo mira que empiece por SOI y
         * otra marca (`FF D8 FF`) y acabe en EOI (`FF D9`), y la guarda tal cual.
         */
        val JPEG = bytes(0xFF, 0xD8, 0xFF, 1, 2, 3, 0xFF, 0xD9)

        /** Otra, distinta de [JPEG]. */
        val OTHER_JPEG = bytes(0xFF, 0xD8, 0xFF, 9, 9, 0xFF, 0xD9)

        fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

        /** Un JPEG entero de [size] bytes: el principio de [JPEG], ceros y EOI al final. */
        fun jpegOfSize(size: Int): ByteArray = JPEG.copyOf(size).also {
            it[size - 2] = 0xFF.toByte()
            it[size - 1] = 0xD9.toByte()
        }
    }
}
