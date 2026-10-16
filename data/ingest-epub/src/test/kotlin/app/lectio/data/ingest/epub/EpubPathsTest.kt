package app.lectio.data.ingest.epub

import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll

class EpubPathsTest : StringSpec({
    "una referencia relativa se resuelve desde la carpeta de quien la nombra, decodificada y sin fragmento" {
        listOf(
            Triple("OEBPS", "capitulo1.xhtml", "OEBPS/capitulo1.xhtml"),
            Triple("OEBPS", "Text/Tratado%20primero.xhtml#n1", "OEBPS/Text/Tratado primero.xhtml"),
            Triple("OEBPS/Text", "../Images/cubierta.png", "OEBPS/Images/cubierta.png"),
            Triple("OEBPS/Text", "./cap%C3%ADtulo.xhtml", "OEBPS/Text/capítulo.xhtml"),
            Triple("OEBPS", "/raiz.xhtml", "raiz.xhtml"),
            Triple("", "OEBPS/content.opf", "OEBPS/content.opf"),
            Triple("OEBPS", "a//b.xhtml?v=2", "OEBPS/a/b.xhtml"),
            // un + es un + en una ruta, no un espacio como en un formulario
            Triple("OEBPS", "uno+dos.xhtml", "OEBPS/uno+dos.xhtml"),
        ).forAll { (base, href, path) -> EpubPaths.resolve(base, href) shouldBe path }
    }

    "lo que no lleva a un fichero del libro no se resuelve" {
        listOf(
            "OEBPS" to "#nota3",
            "OEBPS" to "",
            "OEBPS" to "https://example.org/libro.xhtml",
            "OEBPS" to "mailto:alguien@example.org",
            "OEBPS" to "../../fuera.xhtml",
            "" to "../fuera.xhtml",
        ).forAll { (base, href) -> EpubPaths.resolve(base, href) shouldBe null }
    }

    "el fragmento se decodifica y uno vacío no es fragmento" {
        EpubPaths.fragmentOf("capitulo.xhtml#nota%201") shouldBe "nota 1"
        EpubPaths.fragmentOf("capitulo.xhtml#") shouldBe null
        EpubPaths.fragmentOf("capitulo.xhtml") shouldBe null
        EpubPaths.fragmentOf("#arriba") shouldBe "arriba"
    }

    "la carpeta de una ruta, vacía en la raíz" {
        EpubPaths.directoryOf("OEBPS/Text/a.xhtml") shouldBe "OEBPS/Text"
        EpubPaths.directoryOf("content.opf") shouldBe ""
    }

    "un % que no es un escape se queda tal cual" {
        EpubPaths.decode("100%") shouldBe "100%"
        EpubPaths.decode("50%zz%41") shouldBe "50%zzA"
    }

    "decodificar deshace cualquier escape UTF-8, también de caracteres de fuera del plano básico" {
        val pieces = listOf("a", "Z", "ñ", "é", " ", "%", "+", "/", "日", "😀", "#")
        val text = Arb.list(Arb.element(pieces), 0..20).map { it.joinToString("") }
        checkAll(PropTestConfig(seed = 20261016L, iterations = 300), text) { original ->
            EpubPaths.decode(percentEncoded(original)) shouldBe original
        }
    }
})

/** Todo lo que no es una letra o una cifra ASCII, escapado byte a byte en UTF-8. */
private fun percentEncoded(text: String): String = buildString {
    for (byte in text.toByteArray(Charsets.UTF_8)) {
        val c = byte.toInt() and 0xFF
        if (c < 0x80 && c.toChar().isLetterOrDigit()) {
            append(c.toChar())
        } else {
            append('%').append(HEX_DIGITS[c shr 4]).append(HEX_DIGITS[c and 0x0F])
        }
    }
}

private const val HEX_DIGITS = "0123456789ABCDEF"
