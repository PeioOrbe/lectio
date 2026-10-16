package app.lectio.data.ingest.epub

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import kotlin.time.Duration.Companion.seconds

class HtmlTextTest : StringSpec({
    val config = PropTestConfig(seed = 20261016L, iterations = 300)

    /** Trozos de prosa española con los espacios de un XHTML real: saltos, sangrías y tabuladores. */
    val pieces = Arb.list(
        Arb.bind(
            Arb.list(
                Arb.element("En", "un", "lugar", "¿qué?", "«dijo»", "—Sí", "año", "1,5", " ", "\n      ", "\t"),
                0..8,
            ).map { it.joinToString("") },
            Arb.boolean(),
            Arb.boolean(),
        ) { text, italic, bold -> StyledText(text, italic, bold) },
        0..6,
    )

    "los espacios de HTML quedan en uno, sin extremos, y el texto no cambia en lo demás" {
        checkAll(config, pieces) { input ->
            val runs = HtmlText.runs(input)
            val text = runs.joinToString("") { it.text }
            text shouldNotContain "  "
            text shouldBe text.trim(' ')
            text.any { it == '\n' || it == '\t' }.shouldBeFalse()
            text.filterNot { it == ' ' } shouldBe input.joinToString("") { it.text }.filterNot { it.isWhitespace() }
            // ningún trozo vacío ni dos seguidos del mismo estilo
            runs.none { it.text.isEmpty() } shouldBe true
            runs.zipWithNext().none { (a, b) -> a.italic == b.italic && a.bold == b.bold } shouldBe true
        }
    }

    "volver a juntar los espacios no cambia nada" {
        checkAll(config, pieces) { input ->
            val once = HtmlText.runs(input)
            HtmlText.runs(once) shouldBe once
        }
    }

    "el espacio entre dos trozos se queda en el primero que lo trae" {
        HtmlText.runs(
            listOf(StyledText("a ", italic = true, bold = false), StyledText(" b", italic = false, bold = false)),
        ) shouldContainExactly listOf(StyledText("a ", italic = true, bold = false), StyledText("b", false, false))
    }

    // B16: juntar trozos no vuelve a copiar lo juntado; con 300.000 trozos, en cuadrático serían minutos
    "un párrafo de cientos de miles de trozos se junta en lo que mide".config(timeout = 10.seconds) {
        val pieces = List(300_000) { StyledText("ab", italic = false, bold = false) }
        val runs = HtmlText.runs(pieces)
        runs.size shouldBe 1
        runs.single().text.length shouldBe 600_000
    }

    // B17: el subconjunto interno de una DTD se quita de la cabecera, y solo de ella
    "la DTD interna se cambia por la de HTML y lo demás no se toca" {
        val subset = "<?xml version=\"1.0\"?>\n<!DOCTYPE html [\n<!ENTITY nbsp \"&#160;\">\n]>\n" +
            "<html><body>x</body></html>"
        Html.withoutInternalSubset(subset.toByteArray()).toString(Charsets.UTF_8) shouldBe
            "<?xml version=\"1.0\"?>\n<!DOCTYPE html>\n<html><body>x</body></html>"
        val plain = "<!DOCTYPE html>\n<html><body><p>Un [corchete]> en el texto</p></body></html>".toByteArray()
        Html.withoutInternalSubset(plain) shouldBe plain
        // lo que parece una DTD después de <html> es texto del capítulo
        val late = "<html><body><p>&lt;!DOCTYPE x [ y ]&gt;</p><!DOCTYPE x [ y ]></body></html>".toByteArray()
        Html.withoutInternalSubset(late) shouldBe late
    }

    "las palabras de un atributo de lista y una etiqueta limpia" {
        HtmlText.tokens("  footnote\tnoteref \n") shouldContainExactly listOf("footnote", "noteref")
        HtmlText.tokens("") shouldBe emptyList()
        HtmlText.clean("  I.\n  El   hidalgo ") shouldBe "I. El hidalgo"
    }
})
