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

    "las palabras de un atributo de lista y una etiqueta limpia" {
        HtmlText.tokens("  footnote\tnoteref \n") shouldContainExactly listOf("footnote", "noteref")
        HtmlText.tokens("") shouldBe emptyList()
        HtmlText.clean("  I.\n  El   hidalgo ") shouldBe "I. El hidalgo"
    }
})
