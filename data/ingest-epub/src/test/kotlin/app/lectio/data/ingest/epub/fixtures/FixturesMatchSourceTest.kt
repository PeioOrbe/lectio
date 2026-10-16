package app.lectio.data.ingest.epub.fixtures

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.io.ByteArrayInputStream
import java.io.File
import java.time.LocalDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

/**
 * Los `.epub` del repositorio son los que escribe [FixtureGenerator] desde su árbol en `source/`: las mismas
 * entradas, en el mismo orden y con los mismos bytes descomprimidos, más lo que el formato pide a la entrada
 * `mimetype`. Si alguien cambia un fichero de `source/` y no regenera, o regenera con otro generador, esto lo
 * dice; el test de los `.expected` no lo vería, porque mira el `.epub` y no su fuente.
 */
class FixturesMatchSourceTest : StringSpec({
    val property = FixtureGenerator.DIR_PROPERTY
    val dir = File(checkNotNull(System.getProperty(property)) { "falta $property" })

    "cada .epub tiene las entradas de su fuente, en orden y con los mismos bytes" {
        EpubFixtures.ALL.forAll { name ->
            val expected = FixtureGenerator.entriesOf(File(dir, "source/$name"), name)
            val actual = entriesOf(EpubFixtures.bytes("$name.epub"))
            actual.map { it.name } shouldContainExactly listOf("mimetype") + expected.keys
            for (entry in actual.drop(1)) {
                withClue("$name: ${entry.name}") { entry.bytes shouldBe expected[entry.name] }
            }
        }
    }

    "mimetype va la primera, sin comprimir, sin campo extra y con su tipo; todas, con la fecha fija" {
        EpubFixtures.ALL.forAll { name ->
            val entries = entriesOf(EpubFixtures.bytes("$name.epub"))
            val mimetype = entries.first()
            mimetype.method shouldBe ZipEntry.STORED
            mimetype.extra.isEmpty() shouldBe true
            mimetype.bytes.toString(Charsets.US_ASCII) shouldBe EpubZip.MIMETYPE
            entries.map { it.time }.distinct() shouldContainExactly listOf(EpubZip.TIME)
        }
    }

    "el generador escribe el mismo EPUB dos veces seguidas" {
        EpubFixtures.ALL.forAll { name ->
            val entries = FixtureGenerator.entriesOf(File(dir, "source/$name"), name)
            EpubZip.write(entries) shouldBe EpubZip.write(entries)
        }
    }
})

private class Entry(
    val name: String,
    val method: Int,
    val extra: ByteArray,
    val time: LocalDateTime,
    val bytes: ByteArray,
)

private fun entriesOf(epub: ByteArray): List<Entry> {
    val out = ArrayList<Entry>()
    ZipInputStream(ByteArrayInputStream(epub)).use { zip ->
        var entry = zip.nextEntry
        while (entry != null) {
            out += Entry(entry.name, entry.method, entry.extra ?: ByteArray(0), entry.timeLocal, zip.readBytes())
            entry = zip.nextEntry
        }
    }
    return out
}
