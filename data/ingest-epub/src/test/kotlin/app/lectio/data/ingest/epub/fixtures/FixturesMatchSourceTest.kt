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
 * Los `.epub` del repositorio son **byte a byte** lo que escribe [FixtureGenerator] desde su árbol en
 * `source/`. Si alguien cambia un fichero de `source/` y no regenera, o regenera con otro generador, esto lo
 * dice; el test de los `.expected` no lo vería, porque mira el `.epub` y no su fuente. Antes de comparar los
 * bytes del ZIP se comparan sus entradas, que dicen mejor qué cambió.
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

    "cada .epub es, byte a byte, el que escribe el generador" {
        EpubFixtures.ALL.forAll { name ->
            val generated = EpubZip.write(FixtureGenerator.entriesOf(File(dir, "source/$name"), name))
            withClue("$name.epub no es el que escribe FixtureGenerator: regenéralo") {
                EpubFixtures.bytes("$name.epub").contentEquals(generated) shouldBe true
            }
        }
    }

    "mimetype va la primera y todas sin comprimir, sin campo extra y con la fecha fija" {
        EpubFixtures.ALL.forAll { name ->
            val entries = entriesOf(EpubFixtures.bytes("$name.epub"))
            entries.first().bytes.toString(Charsets.US_ASCII) shouldBe EpubZip.MIMETYPE
            entries.map { it.method }.distinct() shouldContainExactly listOf(ZipEntry.STORED)
            entries.all { it.extra.isEmpty() } shouldBe true
            entries.map { it.time }.distinct() shouldContainExactly listOf(EpubZip.TIME)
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
