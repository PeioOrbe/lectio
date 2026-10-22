package app.lectio.data.strength

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.Lfz1Header
import app.lectio.domain.strength.LfzScan
import app.lectio.domain.strength.lfz.Lfz1
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.io.File
import java.io.FileNotFoundException
import java.math.BigInteger
import java.security.MessageDigest
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Las grabaciones de la tableta (contrato de la capa B, §4.1; G782): dónde están, cómo se escanea una que se cortó a
 * mitad —un corte de luz deja un registro a medias, y eso no es un error—, cómo se leen sus trozos para subirlas y su
 * SHA-256, que un nombre que no es de una grabación no lleva a ningún otro fichero, y que borrar solo borra una
 * grabación (capa E, G826).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FileRecordingFilesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var dir: File
    private lateinit var files: FileRecordingFiles

    @Before
    fun prepare() {
        dir = File(context.cacheDir, "fuerza").also { it.deleteRecursively() }
        files = FileRecordingFiles(dir)
    }

    @Test
    fun lasGrabacionesVanAStrengthDentroDeNoBackupConElIdDeLaSesion() {
        FileRecordingFiles.inNoBackupFiles(context).directory shouldBe File(context.noBackupFilesDir, "strength")
        files.fileNameFor("3f1c-sesion") shouldBe "3f1c-sesion.lfz"
        files.fileOf("3f1c-sesion.lfz") shouldBe File(dir, "3f1c-sesion.lfz")
    }

    @Test
    fun unaGrabacionCortadaAMitadSeEscaneaHastaSuUltimoRegistroBueno() = runTest {
        val whole = recording(frames = 3)
        val cut = Lfz1.encodeRecord(Lfz1.KIND_FRAME, 0, 100_000, ByteArray(40) { 7 })
        write("cortada.lfz", whole + cut.copyOf(cut.size - 9))

        files.scan("cortada.lfz") shouldBe LfzScan(
            header = HEADER_FIELDS,
            frames = 3,
            lastPtsMicros = 66_667,
            tailBytesIgnored = (cut.size - 9).toLong(),
        )
        withClue("una entera no deja cola") {
            write("entera.lfz", whole)
            files.scan("entera.lfz") shouldBe LfzScan(HEADER_FIELDS, 3, 66_667, 0)
        }
        withClue("una sin cabecera válida no lanza: no tiene fotogramas, y todo es cola") {
            write("rota.lfz", byteArrayOf(0x4C, 0x46, 0x5A, 0x32, 0, 0, 0, 1, 0x7B))
            files.scan("rota.lfz") shouldBe
                LfzScan(header = null, frames = 0, lastPtsMicros = null, tailBytesIgnored = 9)
        }
        withClue("una que no está, null") { files.scan("no-esta.lfz").shouldBeNull() }
    }

    @Test
    fun losTrozosSeLeenDesdeSuOffsetYElUltimoPuedeSerMasCorto() = runTest {
        val bytes = recording(frames = 2)
        write("s1.lfz", bytes)

        files.sizeOf("s1.lfz") shouldBe bytes.size.toLong()
        files.read("s1.lfz", offset = 0, length = 10) shouldBe bytes.copyOfRange(0, 10)
        files.read("s1.lfz", offset = 10, length = 25) shouldBe bytes.copyOfRange(10, 35)
        withClue("el último trozo, con lo que quede") {
            files.read("s1.lfz", offset = bytes.size - 4L, length = 64) shouldBe
                bytes.copyOfRange(bytes.size - 4, bytes.size)
        }
        withClue("más allá del final, nada") {
            files.read("s1.lfz", offset = bytes.size + 1L, length = 8).size shouldBe 0
        }
        withClue("una que no está no se lee") {
            shouldThrow<FileNotFoundException> { files.read("no-esta.lfz", offset = 0, length = 8) }
        }
        shouldThrow<IllegalArgumentException> { files.read("s1.lfz", offset = -1, length = 8) }
    }

    @Test
    fun elShaEsElDelFicheroEntero() = runTest {
        val bytes = recording(frames = 5)
        write("s1.lfz", bytes)

        files.sha256("s1.lfz") shouldBe sha256Hex(bytes)
        files.sha256("no-esta.lfz").shouldBeNull()
        files.sizeOf("no-esta.lfz").shouldBeNull()
    }

    /**
     * Un `videoFileName` que llegara torcido de una copia de seguridad no puede hacer leer ni subir otro fichero de la
     * app: un nombre con una barra, vacío, `.` o `..` es «no está», aunque haya un fichero en esa ruta.
     */
    @Test
    fun unNombreQueNoEsDeUnaGrabacionNoLlevaANingunOtroFichero() = runTest {
        dir.mkdirs()
        File(dir.parentFile, "secreto.lfz").writeBytes(byteArrayOf(1, 2, 3))
        File(dir, "sub").mkdirs()
        File(dir, "sub/dentro.lfz").writeBytes(byteArrayOf(4, 5, 6))

        listOf("../secreto.lfz", "sub/dentro.lfz", "sub\\dentro.lfz", "", ".", "..").forEach { name ->
            withClue("«$name»") {
                files.fileOf(name).shouldBeNull()
                files.sizeOf(name).shouldBeNull()
                files.scan(name).shouldBeNull()
                files.sha256(name).shouldBeNull()
                shouldThrow<FileNotFoundException> { files.read(name, offset = 0, length = 3) }
            }
        }
    }

    /**
     * Borrar una grabación (capa E, G826): la que está se borra, y una que ya no está cuenta como borrada. Ningún otro
     * fichero —el emparejamiento, `pc.bin`, vive en la misma carpeta—, ni una carpeta, ni nada de fuera se toca.
     */
    @Test
    fun soloSeBorraUnaGrabacionYUnaQueYaNoEstaCuentaComoBorrada() = runTest {
        write("s1.lfz", recording(frames = 1))
        write("pc.bin", byteArrayOf(9, 9))
        File(dir, "carpeta.lfz").mkdirs()
        File(dir.parentFile, "fuera.lfz").writeBytes(byteArrayOf(1))

        files.delete("s1.lfz") shouldBe true
        File(dir, "s1.lfz").exists() shouldBe false
        withClue("otra vez, o una que nunca estuvo: ya no está") {
            files.delete("s1.lfz") shouldBe true
            files.delete("nunca-estuvo.lfz") shouldBe true
        }
        listOf("pc.bin", ".lfz", "carpeta.lfz", "../fuera.lfz", "sub/x.lfz", "s1.lfz.part", "").forEach { name ->
            withClue("«$name»") { files.delete(name) shouldBe false }
        }
        File(dir, "pc.bin").isFile shouldBe true
        File(dir, "carpeta.lfz").isDirectory shouldBe true
        File(dir.parentFile, "fuera.lfz").isFile shouldBe true
    }

    private fun write(
        name: String,
        bytes: ByteArray,
    ) {
        dir.mkdirs()
        File(dir, name).writeBytes(bytes)
    }
}

private val HEADER_FIELDS = Lfz1Header(
    sessionId = "s1",
    codec = Lfz1Header.CODEC_H264,
    widthPx = 1920,
    heightPx = 1080,
    rotationDegrees = 270,
    mirrored = false,
    fps = 30,
    bitrateBps = 8_000_000,
    lens = "FRONT",
    startedAt = "2026-10-16T18:00:00Z",
)

/** La cabecera, la configuración y [frames] fotogramas cada 33 333 o 33 334 µs, como a 30 fps. */
private fun recording(frames: Int): ByteArray {
    val config = Lfz1.encodeRecord(Lfz1.KIND_CONFIG, 0, 0, byteArrayOf(0, 0, 0, 1, 0x67, 0x42))
    val body = (0 until frames).map { index ->
        val flags = if (index == 0) Lfz1.FLAG_KEY_FRAME else 0
        Lfz1.encodeRecord(Lfz1.KIND_FRAME, flags, (index * 100_000L + 1) / 3, ByteArray(20) { index.toByte() })
    }
    return body.fold(Lfz1.encodeHeader(HEADER_FIELDS) + config) { all, record -> all + record }
}

private fun sha256Hex(bytes: ByteArray): String =
    BigInteger(1, MessageDigest.getInstance("SHA-256").digest(bytes)).toString(16).padStart(64, '0')
