package app.lectio.data.ingest.text

import app.lectio.data.ingest.text.Fixtures.propConfig
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import io.kotest.property.checkAll
import java.nio.charset.Charset

class TextDecodingTest : StringSpec({
    val cp1252 = TextEncoding.WINDOWS_1252.charset

    fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    /** [text] con los caracteres que [charset] no puede guardar cambiados por espacios. */
    fun encodable(
        text: String,
        charset: Charset,
    ): String {
        val encoder = charset.newEncoder()
        return text.map { if (encoder.canEncode(it)) it else ' ' }.joinToString("")
    }

    data class Case(
        val bytes: ByteArray,
        val text: String,
        val encoding: TextEncoding,
        val hadBom: Boolean,
    )

    "la codificación se deduce de los bytes: BOM, UTF-8 estricto y, si no, Windows-1252" {
        listOf(
            Case(bytes(0xEF, 0xBB, 0xBF) + "año".toByteArray(Charsets.UTF_8), "año", TextEncoding.UTF_8, true),
            Case(bytes(0xFF, 0xFE) + "año".toByteArray(Charsets.UTF_16LE), "año", TextEncoding.UTF_16LE, true),
            Case(bytes(0xFE, 0xFF) + "año".toByteArray(Charsets.UTF_16BE), "año", TextEncoding.UTF_16BE, true),
            Case("año".toByteArray(Charsets.UTF_8), "año", TextEncoding.UTF_8, false),
            Case("sin tildes".toByteArray(Charsets.US_ASCII), "sin tildes", TextEncoding.UTF_8, false),
            Case(ByteArray(0), "", TextEncoding.UTF_8, false),
            // «año» en latin-1: F1 va seguido de «o», no de un byte de continuación. Se lee como
            // Windows-1252, que en los bytes imprimibles de latin-1 dice lo mismo
            Case(bytes(0x61, 0xF1, 0x6F), "año", TextEncoding.WINDOWS_1252, false),
            // “año”: 0x93 y 0x94 son controles C1 en latin-1, que se perderían, y comillas en Windows-1252
            Case(bytes(0x93, 0x61, 0xF1, 0x6F, 0x94), "“año”", TextEncoding.WINDOWS_1252, false),
            Case(
                bytes(0x97, 0x53, 0xED, 0x85, 0x20, 0x31, 0x30, 0x20, 0x80),
                "—Sí… 10 €",
                TextEncoding.WINDOWS_1252,
                false,
            ),
        ).forAll { case ->
            val decoded = TextDecoding.decode(case.bytes)
            decoded.text shouldBe case.text
            decoded.encoding shouldBe case.encoding
            decoded.hadBom shouldBe case.hadBom
        }
    }

    "un UTF-8 con un byte suelto de otra codificación no sale entero como «Ã±»" {
        // «La cigüeña y el niño. Año nuevo.» en UTF-8 y, pegado, un «Cé.» en latin-1
        val mixed = "La cigüeña y el niño. Año nuevo. ".toByteArray(Charsets.UTF_8) + bytes(0x43, 0xE9, 0x2E)
        val decoded = TextDecoding.decode(mixed)
        decoded.encoding shouldBe TextEncoding.UTF_8
        decoded.text shouldNotContain "Ã"
        decoded.text shouldStartWith "La cigüeña y el niño. Año nuevo."
        // el byte que no encaja se queda en el carácter de reemplazo, y solo ese
        decoded.text.count { it == '�' } shouldBe 1
    }

    "un texto sin ninguna secuencia UTF-8 válida no se fuerza a UTF-8" {
        // «Año Ñú» en latin-1: todas las secuencias multibyte que empiezan sus bytes altos son inválidas
        val latin1 = "Año Ñú".toByteArray(Charsets.ISO_8859_1)
        TextDecoding.decode(latin1).let {
            it.encoding shouldBe TextEncoding.WINDOWS_1252
            it.text shouldBe "Año Ñú"
        }
    }

    "los fixtures de codificación se leen con la suya y sin «Ã±»" {
        listOf(
            "latin1.txt" to TextEncoding.WINDOWS_1252,
            "cp1252.txt" to TextEncoding.WINDOWS_1252,
            "utf8-bom.txt" to TextEncoding.UTF_8,
            "cortado-a-ancho-fijo.txt" to TextEncoding.UTF_8,
        ).forAll { (name, encoding) ->
            val decoded = TextDecoding.decode(Fixtures.bytes(name))
            decoded.encoding shouldBe encoding
            decoded.hadBom shouldBe (name == "utf8-bom.txt")
            decoded.text shouldNotContain "Ã"
            decoded.text shouldNotContain "\r"
            // la BOM no se queda como un carácter invisible delante de la primera palabra
            decoded.text.first().code shouldNotBe 0xFEFF
        }
        TextDecoding.decode(Fixtures.bytes("latin1.txt")).text shouldContain "cigüeña"
        // los signos tipográficos de un .txt de Windows viven en los bytes que latin-1 da por controles
        // C1: leerlo como Windows-1252 los conserva en lugar de perderlos (docs/05 §2.3)
        TextDecoding.decode(Fixtures.bytes("cp1252.txt")).text.let {
            it shouldContain "“tormenta de los tres días”"
            it shouldContain "—¿Tienes miedo? —preguntó el grumete."
            it shouldContain "1.200 €"
            it shouldContain "sirve para algo…"
        }
    }

    "todos los saltos de línea acaban en \\n; el separador de párrafo de Unicode, en una línea en blanco" {
        listOf(
            "a\r\nb" to "a\nb",
            "a\rb" to "a\nb",
            "a\r\n\r\nb" to "a\n\nb",
            "a\r\r\nb" to "a\n\nb",
            "a" + Char(0x85) + "b" to "a\nb",
            "a" + Char(0x2028) + "b" to "a\nb",
            "a" + Char(0x2029) + "b" to "a\n\nb",
            "sin saltos" to "sin saltos",
        ).forAll { (raw, normalized) -> TextDecoding.normalizeLineBreaks(raw) shouldBe normalized }
    }

    "un binario tiene nulos al principio; un UTF-16 con BOM no es binario" {
        TextDecoding.looksBinary("%PDF-1.4\n".toByteArray() + bytes(0x25, 0xE2, 0x00, 0x01)) shouldBe true
        TextDecoding.looksBinary("a".toByteArray(Charsets.UTF_16LE)) shouldBe true
        TextDecoding.looksBinary(bytes(0xFF, 0xFE) + "año".toByteArray(Charsets.UTF_16LE)) shouldBe false
        TextDecoding.looksBinary(bytes(0xFE, 0xFF) + "año".toByteArray(Charsets.UTF_16BE)) shouldBe false
        TextDecoding.looksBinary(Fixtures.bytes("latin1.txt")) shouldBe false
        TextDecoding.looksBinary(ByteArray(0)) shouldBe false
    }

    "cualquier texto en UTF-8, con BOM o sin ella, o en UTF-16 con BOM, vuelve igual (propiedad)" {
        checkAll(propConfig, SpanishText.text(minWords = 10, maxWords = 300)) { text ->
            TextDecoding.decode(text.toByteArray(Charsets.UTF_8)).text shouldBe text
            TextDecoding.decode(bytes(0xEF, 0xBB, 0xBF) + text.toByteArray(Charsets.UTF_8)).text shouldBe text
            TextDecoding.decode(bytes(0xFF, 0xFE) + text.toByteArray(Charsets.UTF_16LE)).text shouldBe text
            TextDecoding.decode(bytes(0xFE, 0xFF) + text.toByteArray(Charsets.UTF_16BE)).text shouldBe text
        }
    }

    "un texto español en latin-1 o en Windows-1252 vuelve igual, sin «Ã±» (propiedad)" {
        checkAll(propConfig, SpanishText.text(minWords = 10, maxWords = 300)) { text ->
            val latin1 = encodable(text, Charsets.ISO_8859_1)
            TextDecoding.decode(latin1.toByteArray(Charsets.ISO_8859_1)).text shouldBe latin1
            val windows = encodable(text, cp1252)
            TextDecoding.decode(windows.toByteArray(cp1252)).text shouldBe windows
        }
    }

    "los saltos de Windows y del Mac clásico se leen como los de Unix (propiedad)" {
        checkAll(propConfig, SpanishText.text(minWords = 10, maxWords = 300)) { text ->
            TextDecoding.decode(text.replace("\n", "\r\n").toByteArray(Charsets.UTF_8)).text shouldBe text
            TextDecoding.decode(text.replace('\n', '\r').toByteArray(Charsets.UTF_8)).text shouldBe text
        }
    }
})
