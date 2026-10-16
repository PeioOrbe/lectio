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

/** Los topes de [EpubLimits] (G598), mirados al abrir el ZIP y al leer cada entrada. */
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

    "lee una entrada por su ruta, sin la barra del principio y, si no está, sin distinguir mayúsculas" {
        withArchive(zip("/OEBPS/Text/Capitulo1.xhtml" to "uno".toByteArray(), "OEBPS/b.xhtml" to "dos".toByteArray())) {
            it.bytesOrNull("OEBPS/Text/Capitulo1.xhtml")?.toString(Charsets.UTF_8) shouldBe "uno"
            it.bytesOrNull("oebps/text/capitulo1.XHTML")?.toString(Charsets.UTF_8) shouldBe "uno"
            it.bytesOrNull("OEBPS/b.xhtml")?.toString(Charsets.UTF_8) shouldBe "dos"
            it.bytesOrNull("OEBPS/c.xhtml") shouldBe null
        }
    }

    "un ZIP con más entradas de las que caben se rechaza al abrirlo, sin leer ninguna" {
        val entries = (1..5).map { "f$it.txt" to "x".toByteArray() }
        val failure = shouldThrow<EpubFailure> { withArchive(EpubZip.writeRaw(entries), EpubLimits(maxEntries = 4)) {} }
        failure.reason shouldContain "5 ficheros"
        withArchive(EpubZip.writeRaw(entries), EpubLimits(maxEntries = 5)) { it.bytesOrNull("f5.txt")?.size shouldBe 1 }
    }

    "una entrada que declara más de lo que cabe se rechaza al abrir el ZIP" {
        val big = ByteArray(3_000) { 'a'.code.toByte() }
        val failure = shouldThrow<EpubFailure> {
            withArchive(zip("OEBPS/grande.xhtml" to big), EpubLimits(maxEntryBytes = 2_999)) {}
        }
        failure.reason shouldContain "OEBPS/grande.xhtml"
        failure.reason shouldContain "2999 bytes"
        withArchive(zip("OEBPS/grande.xhtml" to big), EpubLimits(maxEntryBytes = 3_000)) {
            it.bytesOrNull("OEBPS/grande.xhtml")?.size shouldBe 3_000
        }
    }

    "las entradas que entre todas declaran más del total se rechazan al abrir el ZIP" {
        val entries = (1..4).map { "f$it.txt" to ByteArray(1_000) }
        val zip = EpubZip.writeRaw(entries)
        val failure = shouldThrow<EpubFailure> { withArchive(zip, EpubLimits(maxTotalBytes = 3_999)) {} }
        failure.reason shouldContain "3999 bytes"
    }

    "lo que no es un ZIP no se abre" {
        shouldThrow<IOException> { withArchive("no soy un zip".toByteArray()) {} }
    }

    "una copia se para en cuanto pasa del tope, aunque nadie haya declarado el tamaño" {
        val failure = shouldThrow<EpubFailure> {
            Streams.copyCapped(ByteArrayInputStream(ByteArray(100_000)), ByteArrayOutputStream(), 99_999) {
                "demasiado"
            }
        }
        failure.reason shouldBe "demasiado"
        Streams.readCapped(ByteArrayInputStream(ByteArray(100_000)), 100_000) { "demasiado" }.size shouldBe 100_000
    }

    "el tamaño de un tope se dice en MiB o, si no llega, en bytes" {
        sizeLabel(33_554_432L) shouldBe "32 MiB"
        sizeLabel(1_000L) shouldBe "1000 bytes"
    }
})
