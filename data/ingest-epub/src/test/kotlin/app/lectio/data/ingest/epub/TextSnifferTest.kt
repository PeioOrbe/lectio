package app.lectio.data.ingest.epub

import app.lectio.data.ingest.epub.fixtures.EpubFixtures
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.byte
import io.kotest.property.arbitrary.byteArray
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import java.nio.charset.Charset

/**
 * [TextSniffer]: un documento de marcas en cualquier codificación de un EPUB parece texto, y unos bytes
 * cifrados no. Es lo que separa un kepub con DRM de uno legible ([EpubDrm]).
 */
class TextSnifferTest : StringSpec({
    val config = PropTestConfig(seed = 20261016L, iterations = 300)

    /** Prosa española metida en un XHTML, como la de un capítulo. */
    val chapters = Arb.list(
        Arb.element("En", "un", "lugar", "de", "la", "Mancha,", "¿qué?", "¡ea!", "«dijo»", "—Sí", "año", "1,5"),
        1..60,
    ).map { words -> TestEpubs.xhtml("<p>${words.joinToString(" ")}</p>") }

    "un capítulo en UTF-8, en UTF-16 con su marca o en ISO-8859-1 parece texto" {
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        checkAll(config, chapters) { chapter ->
            TextSniffer.looksLikeMarkup(chapter.toByteArray(Charsets.UTF_8)) shouldBe true
            TextSniffer.looksLikeMarkup(utf8Bom + chapter.toByteArray(Charsets.UTF_8)) shouldBe true
            TextSniffer.looksLikeMarkup(chapter.toByteArray(Charsets.UTF_16)) shouldBe true // con marca, big endian
            TextSniffer.looksLikeMarkup(chapter.toByteArray(Charsets.ISO_8859_1)) shouldBe true
            TextSniffer.looksLikeMarkup(chapter.toByteArray(Charset.forName("windows-1252"))) shouldBe true
        }
    }

    "unos bytes al azar no parecen texto" {
        checkAll(config, Arb.byteArray(Arb.int(64..4_096), Arb.byte())) { bytes ->
            TextSniffer.looksLikeMarkup(bytes) shouldBe false
        }
    }

    "los casos de frontera" {
        val chapter = TestEpubs.xhtml("<p>Texto.</p>")
        val bom16le = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
        listOf(
            "vacío" to (ByteArray(0) to true),
            "en blanco" to (" \n\t ".toByteArray() to true),
            "con blancos delante" to ("\n\n  $chapter".toByteArray() to true),
            "UTF-16LE con marca" to (bom16le + chapter.toByteArray(Charsets.UTF_16LE) to true),
            "UTF-16LE sin marca" to (chapter.toByteArray(Charsets.UTF_16LE) to true),
            "UTF-16BE sin marca" to (chapter.toByteArray(Charsets.UTF_16BE) to true),
            "un control entre mil caracteres" to (controls(chapter.padEnd(1_000, 'x'), 1) to true),
            "texto sin marcas" to ("Érase una vez un hidalgo.".toByteArray() to false),
            "marcas llenas de ceros" to (controls("<p>Texto.</p>", 100) to false),
            "el capítulo cifrado de un fixture" to (EpubFixtures.cipherText("OEBPS/capitulo1.xhtml") to false),
        ).forEach { (name, case) ->
            withClue(name) { TextSniffer.looksLikeMarkup(case.first) shouldBe case.second }
        }
    }
})

/** [text] en UTF-8 seguido de [count] bytes a cero. */
private fun controls(
    text: String,
    count: Int,
): ByteArray = text.toByteArray() + ByteArray(count)
