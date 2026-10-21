package app.lectio.data.ingest.epub

import app.lectio.data.ingest.epub.fixtures.EpubZip
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive

/**
 * Los topes de [EpubLimits] (G598): el número de entradas, mirado al abrir el ZIP, y los de lo descomprimido,
 * mirados en las entradas que se leen, por lo que **sale** al descomprimir. Los ZIP que mienten —una entrada
 * comprimida que dice dar cien bytes y da megas— se escriben aquí con [EpubZip.writeEntries]: una bomba de
 * verdad, pequeña, de ceros comprimidos.
 */
class EpubArchiveTest : StringSpec({
    fun withArchive(
        bytes: ByteArray,
        limits: EpubLimits = EpubLimits(),
        block: (EpubArchive) -> Unit,
    ) {
        val file = File.createTempFile("epub-archive-test", ".epub")
        try {
            file.writeBytes(bytes)
            EpubArchive.open(file, limits).use(block)
        } finally {
            file.delete()
        }
    }

    fun zip(vararg entries: Pair<String, ByteArray>): ByteArray = EpubZip.writeRaw(entries.toList())

    /** [size] ceros comprimidos que dicen dar [declared] bytes: unos KB en el ZIP. */
    fun bomb(
        name: String,
        size: Int,
        declared: Long = 100,
    ) = EpubZip.Entry(name, ByteArray(size), deflated = true, declaredSize = declared)

    /** Sin el tope de la razón de compresión, para mirar los otros por separado. */
    val noRatio = EpubLimits(maxCompressionRatio = Long.MAX_VALUE / 2)

    "lee una entrada por su ruta, sin la barra del principio y, si no está, sin distinguir mayúsculas" {
        withArchive(zip("/OEBPS/Text/Capitulo1.xhtml" to "uno".toByteArray(), "OEBPS/b.xhtml" to "dos".toByteArray())) {
            it.bytesOrNull("OEBPS/Text/Capitulo1.xhtml")?.toString(Charsets.UTF_8) shouldBe "uno"
            it.bytesOrNull("oebps/text/capitulo1.XHTML")?.toString(Charsets.UTF_8) shouldBe "uno"
            it.bytesOrNull("OEBPS/b.xhtml")?.toString(Charsets.UTF_8) shouldBe "dos"
            it.bytesOrNull("OEBPS/c.xhtml") shouldBe null
            it.contains("oebps/B.XHTML") shouldBe true
            it.contains("OEBPS/c.xhtml") shouldBe false
        }
    }

    "un ZIP con más entradas de las que caben se rechaza al abrirlo, sin leer ninguna" {
        val entries = (1..5).map { "f$it.txt" to "x".toByteArray() }
        val failure = shouldThrow<EpubFailure> { withArchive(EpubZip.writeRaw(entries), EpubLimits(maxEntries = 4)) {} }
        failure.reason shouldContain "5 ficheros"
        withArchive(EpubZip.writeRaw(entries), EpubLimits(maxEntries = 5)) { it.bytesOrNull("f5.txt")?.size shouldBe 1 }
    }

    "una entrada que declara más de lo que cabe no hace ilegible el ZIP: falla al leerla, y solo ella" {
        val big = ByteArray(3_000) { 'a'.code.toByte() }
        val book = zip("OEBPS/audio.mp3" to big, "OEBPS/a.xhtml" to "texto".toByteArray())
        withArchive(book, EpubLimits(maxEntryBytes = 2_999)) {
            it.bytesOrNull("OEBPS/a.xhtml")?.toString(Charsets.UTF_8) shouldBe "texto"
            val failure = shouldThrow<EpubFailure> { it.bytesOrNull("OEBPS/audio.mp3") }
            failure.reason shouldContain "OEBPS/audio.mp3"
            failure.reason shouldContain "2999 bytes"
        }
        withArchive(zip("OEBPS/grande.xhtml" to big), EpubLimits(maxEntryBytes = 3_000)) {
            it.bytesOrNull("OEBPS/grande.xhtml")?.size shouldBe 3_000
        }
    }

    "lo que declaran todas juntas tampoco se mira al abrir: solo cuenta lo que se lee" {
        val entries = (1..4).map { "f$it.txt" to ByteArray(1_000) }
        withArchive(EpubZip.writeRaw(entries), EpubLimits(maxReadBytes = 2_500)) {
            it.bytesOrNull("f1.txt")?.size shouldBe 1_000
            it.bytesOrNull("f2.txt")?.size shouldBe 1_000
            shouldThrow<EpubFailure> { it.bytesOrNull("f3.txt") }.reason shouldContain "2500 bytes"
        }
    }

    "una entrada que miente sobre su tamaño se corta al descomprimir en cuanto pasa de su tope" {
        val limits = noRatio.copy(maxEntryBytes = 1_048_576L)
        withArchive(EpubZip.writeEntries(listOf(bomb("OEBPS/a.xhtml", size = 3_145_728)))) {} // abre: no la lee
        withArchive(EpubZip.writeEntries(listOf(bomb("OEBPS/a.xhtml", size = 3_145_728))), limits) {
            val failure = shouldThrow<EpubFailure> { it.bytesOrNull("OEBPS/a.xhtml") }
            failure.reason shouldBe "OEBPS/a.xhtml pasa de 1 MiB descomprimido"
        }
        // la misma, sin pasar del tope, sale entera: lo que se mira es lo que sale, no lo que dice
        withArchive(EpubZip.writeEntries(listOf(bomb("OEBPS/a.xhtml", size = 1_048_576))), limits) {
            it.bytesOrNull("OEBPS/a.xhtml")?.size shouldBe 1_048_576
        }
    }

    "el total cuenta lo que sale de cada entrada que se lee, aunque todas digan dar poco" {
        val entries = (1..3).map { bomb("OEBPS/c$it.xhtml", size = 400_000) }
        withArchive(EpubZip.writeEntries(entries), noRatio.copy(maxReadBytes = 1_000_000L)) {
            it.bytesOrNull("OEBPS/c1.xhtml")?.size shouldBe 400_000
            it.bytesOrNull("OEBPS/c2.xhtml")?.size shouldBe 400_000
            val failure = shouldThrow<EpubFailure> { it.bytesOrNull("OEBPS/c3.xhtml") }
            failure.reason shouldBe "lo que hay que leer del EPUB pasa de 1000000 bytes descomprimido"
        }
    }

    "una entrada que crece más de cien veces al descomprimirse, pasado el primer MiB, es una bomba" {
        withArchive(EpubZip.writeEntries(listOf(bomb("OEBPS/a.xhtml", size = 2_097_152, declared = 2_097_152)))) {
            val failure = shouldThrow<EpubFailure> { it.bytesOrNull("OEBPS/a.xhtml") }
            failure.reason shouldBe "OEBPS/a.xhtml crece más de 100 veces al descomprimirse, y un libro no lo hace"
        }
        // un MiB de ceros cabe: por debajo de ese tamaño la razón no se mira
        withArchive(EpubZip.writeEntries(listOf(bomb("OEBPS/a.xhtml", size = 1_048_576)))) {
            it.bytesOrNull("OEBPS/a.xhtml")?.size shouldBe 1_048_576
        }
        // y dos MiB de letras al azar, que se comprimen poco, también
        val random = Random(20_261_016)
        val letters = ByteArray(2_097_152) { ('a' + random.nextInt(26)).code.toByte() }
        withArchive(EpubZip.writeEntries(listOf(EpubZip.Entry("OEBPS/a.xhtml", letters, deflated = true)))) {
            it.bytesOrNull("OEBPS/a.xhtml")?.contentEquals(letters) shouldBe true
        }
    }

    "la razón de compresión se mide contra lo que ocupa la entrada en el ZIP" {
        val limits = EpubLimits(ratioFreeBytes = 0)
        limits.isBomb(decompressedBytes = 100_001, compressedBytes = 1_000) shouldBe true
        limits.isBomb(decompressedBytes = 100_000, compressedBytes = 1_000) shouldBe false
        limits.isBomb(decompressedBytes = 101, compressedBytes = 0) shouldBe true
        limits.isBomb(decompressedBytes = 100_001, compressedBytes = -1) shouldBe false
        EpubLimits().isBomb(decompressedBytes = 1_048_576, compressedBytes = 1) shouldBe false
    }

    "lo que no es un ZIP no se abre" {
        shouldThrow<IOException> { withArchive("no soy un zip".toByteArray()) {} }
    }

    "una copia se para en cuanto la comprobación lanza, antes de escribir el trozo, y la mira antes de leer nada" {
        val seen = ArrayList<Long>()
        val out = ByteArrayOutputStream()
        val failure = shouldThrow<EpubFailure> {
            Streams.copy(ByteArrayInputStream(ByteArray(100_000)), out) { total ->
                seen += total
                if (total > 99_999) throw EpubFailure("demasiado")
            }
        }
        failure.reason shouldBe "demasiado"
        seen.first() shouldBe 0L
        out.size() shouldBe 65_536
        Streams.read(ByteArrayInputStream(ByteArray(100_000)), expectedSize = -1) {}.size shouldBe 100_000
        Streams.read(ByteArrayInputStream(ByteArray(10)), expectedSize = 10) {}.size shouldBe 10
        Streams.read(ByteArrayInputStream(ByteArray(10)), expectedSize = 4) {}.size shouldBe 10
    }

    "una copia atiende a la cancelación trozo a trozo, no al acabar" {
        val job = Job()
        var reads = 0
        val slow = object : InputStream() {
            override fun read(): Int = throw UnsupportedOperationException()

            override fun read(
                b: ByteArray,
                off: Int,
                len: Int,
            ): Int {
                reads++
                job.cancel() // el usuario sale de la pantalla mientras se copia el primer trozo
                return if (reads > 50) -1 else minOf(len, 1_024)
            }
        }
        shouldThrow<CancellationException> { Streams.copy(slow, ByteArrayOutputStream()) { job.ensureActive() } }
        reads shouldBe 1
    }

    "el tamaño de un tope se dice en MiB o, si no llega, en bytes" {
        sizeLabel(33_554_432L) shouldBe "32 MiB"
        sizeLabel(1_000L) shouldBe "1000 bytes"
    }
})
