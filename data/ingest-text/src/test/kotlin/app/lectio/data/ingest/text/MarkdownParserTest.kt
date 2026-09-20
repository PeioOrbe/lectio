package app.lectio.data.ingest.text

import app.lectio.data.ingest.text.Fixtures.editable
import app.lectio.data.ingest.text.Fixtures.propConfig
import app.lectio.data.ingest.text.Fixtures.wrap
import app.lectio.engine.ingest.DocumentComposer
import app.lectio.engine.ingest.Heading
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.LineRole
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

class MarkdownParserTest : StringSpec({
    fun composed(markdown: String) = DocumentComposer.compose(MarkdownParser.parse(markdown))

    "ejemplo.md da su .expected.txt, sus notas y los datos del frontmatter (docs/05 §7)" {
        val doc = MarkdownParser.parse(TextDecoding.decode(Fixtures.bytes("ejemplo.md")).text)
        editable(doc) shouldBe Fixtures.expected("ejemplo.md")
        DocumentComposer.compose(doc).footnotes shouldContainExactly listOf(
            "1 La comprensión se mide con preguntas, no con la impresión del lector.",
            "2 Ibídem.",
        )
        doc.meta.title shouldBe "Cuaderno de lectura"
        doc.meta.author shouldBe "Equipo de pruebas"
        doc.meta.language shouldBe "es"
        doc.meta.hasGeometry shouldBe false
        doc.pages.single().let {
            it.index shouldBe 0
            it.widthPt shouldBe 0f
        }
    }

    "los títulos son líneas HEADING con su nivel, también los subrayados" {
        val md = "# Uno\n\n## Dos\n\n### Tres\n\n#### Cuatro\n\n##### Cinco\n\n###### Seis\n\n" +
            "Subrayado\n=========\n\nOtro\n----\n\nTexto."
        val headings = MarkdownParser.parse(md).allLines().filter { it.role == LineRole.HEADING }.toList()
        headings.map { it.text to it.headingLevel } shouldContainExactly listOf(
            "Uno" to 1,
            "Dos" to 2,
            "Tres" to 3,
            "Cuatro" to 4,
            "Cinco" to 5,
            "Seis" to 6,
            "Subrayado" to 1,
            "Otro" to 2,
        )
    }

    "un título no cuenta como cuerpo: da nombre a lo que le sigue (docs/10 §65b)" {
        val c = composed("# El capítulo\n\nPrimer párrafo.\n\n## La sección\n\nSegundo párrafo.")
        c.body shouldBe "Primer párrafo.\nSegundo párrafo."
        c.headings shouldContainExactly listOf(Heading("El capítulo", 1, 0), Heading("La sección", 2, 16))
    }

    "del texto en línea queda lo que se lee (filas)" {
        listOf(
            "Leer *deprisa* y **bien**, o ***las dos***." to "Leer deprisa y bien, o las dos.",
            "Un [enlace](https://example.org \"título\") y <https://example.org>." to
                "Un enlace y https://example.org.",
            "El código `val x = 1` se queda." to "El código val x = 1 se queda.",
            "Una imagen ![alt](img.png) fuera." to "Una imagen fuera.",
            "HTML <span class=\"x\">en línea</span> sin etiquetas." to "HTML en línea sin etiquetas.",
            "Salto<br>en HTML y<br/>otro." to "Salto en HTML y otro.",
            "Escapes: \\*no es énfasis\\* y &amp; entidades." to "Escapes: *no es énfasis* y & entidades.",
            "Salto duro  \ny blando\ncon barra\\\nfinal." to "Salto duro y blando con barra final.",
        ).forAll { (md, text) -> composed(md).body shouldBe text }
    }

    "fuera: código, tablas, HTML en bloque, separadores y frontmatter" {
        val md = listOf(
            "---",
            "title: Algo",
            "---",
            "",
            "Antes.",
            "",
            "```",
            "código con valla",
            "```",
            "",
            "~~~kotlin",
            "más código",
            "~~~",
            "",
            "    código sangrado",
            "",
            "| a | b |",
            "|---|---|",
            "| 1 | 2 |",
            "",
            "<div>",
            "bloque HTML",
            "</div>",
            "",
            "***",
            "",
            "Después.",
        ).joinToString("\n")
        composed(md).body shouldBe "Antes.\nDespués."
    }

    "citas y listas son prosa: cada párrafo, una línea de cuerpo" {
        val md = "> Una cita\n> en dos líneas.\n>\n> > Anidada.\n\n- Uno\n- Dos\n  - Tres\n\n1. Cuatro\n2. Cinco\n\n" +
            "- Un punto largo\n\n  con dos párrafos."
        composed(md).body shouldBe
            "Una cita en dos líneas.\nAnidada.\nUno\nDos\nTres\nCuatro\nCinco\nUn punto largo\ncon dos párrafos."
    }

    "un párrafo se parte en sus líneas del fichero, unidas por espacio: el guion final queda a la vista de §3.4" {
        val lines = MarkdownParser.parse("La concen-\ntración de\nlectura.\n\nOtro.").allLines().toList()
        lines.map { it.text to it.breakAfter } shouldContainExactly listOf(
            "La concen-" to LineBreak.SPACE,
            "tración de" to LineBreak.SPACE,
            "lectura." to LineBreak.PARAGRAPH,
            "Otro." to LineBreak.PARAGRAPH,
        )
    }

    "las llamadas de nota se quitan y las definiciones van aparte (docs/10 §63b)" {
        val md = "Texto[^1] con dos[^nota] llamadas.\n\n[^1]: Primera nota,\n    que sigue.\n[^nota]: Ibídem."
        val c = composed(md)
        c.body shouldBe "Texto con dos llamadas."
        c.footnotes shouldContainExactly listOf("1 Primera nota, que sigue.", "nota Ibídem.")
    }

    "una definición de una palabra no convierte sus llamadas en enlaces" {
        // sin escapar, commonmark leería `[^2]: Ibídem.` como la definición de un enlace
        val c = composed("Una cita[^2].\n\n[^2]: Ibídem.")
        c.body shouldBe "Una cita."
        c.footnotes shouldContainExactly listOf("2 Ibídem.")
    }

    "una nota tras un párrafo sin línea en blanco, o dentro de una cita, también se aparta" {
        composed("Texto[^1].\n[^1]: La nota.").let {
            it.body shouldBe "Texto."
            it.footnotes shouldContainExactly listOf("1 La nota.")
        }
        composed("> Cita[^a].\n>\n> [^a]: Nota de la cita.").let {
            it.body shouldBe "Cita."
            it.footnotes shouldContainExactly listOf("a Nota de la cita.")
        }
    }

    "una llamada de nota no deja un espacio ni un signo suelto detrás (filas)" {
        listOf(
            "Una frase con nota al final [^1]. Y otra después." to "Una frase con nota al final. Y otra después.",
            // el compositor deja un solo espacio donde había un tabulador
            "Con tabulador\tantes[^1] de la llamada." to "Con tabulador antes de la llamada.",
            "Dos espacios  [^1], y sigue." to "Dos espacios, y sigue.",
            "Pegada[^1]: sin espacio." to "Pegada: sin espacio.",
        ).forAll { (md, text) -> composed("$md\n\n[^1]: La nota.").body shouldBe text }
    }

    "el código en línea conserva lo que parece una llamada de nota" {
        composed("La clase `[^a-z]` y la nota[^1].\n\n[^1]: Sí.").body shouldBe "La clase [^a-z] y la nota."
    }

    "frontmatter: comillas fuera, varios autores, claves en mayúsculas; sin frontmatter, nada" {
        val meta = MarkdownParser.parse(
            "---\nTitle: 'Con comillas'\nauthors:\n  - Ana\n  - Luis\nlanguage: es\n---\n\nTexto.",
        ).meta
        meta.title shouldBe "Con comillas"
        meta.author shouldBe "Ana, Luis"
        meta.language shouldBe "es"
        MarkdownParser.parse("Solo texto.").meta.let {
            it.title.shouldBeNull()
            it.author.shouldBeNull()
            it.language.shouldBeNull()
        }
    }

    "un documento vacío, o sin prosa, no da líneas" {
        listOf("", "```\ncódigo\n```", "---\ntitle: x\n---\n", "![sola](img.png)").forAll {
            MarkdownParser.parse(it).allLines().toList().shouldBeEmpty()
        }
    }

    "la prosa sin marcas pasa igual, cortada o no (propiedad)" {
        checkAll(propConfig, Fixtures.paragraphs(minWords = 20), Arb.int(40..200)) { paragraphs, width ->
            val md = paragraphs.joinToString("\n\n") { wrap(it, width).joinToString("\n") }
            val doc = MarkdownParser.parse(md)
            DocumentComposer.compose(doc).body shouldBe paragraphs.joinToString("\n")
            doc.allLines().forAll { it.role shouldBe LineRole.BODY }
        }
    }

    "las llamadas de nota desaparecen sin dejar rastro y cada definición queda aparte (propiedad)" {
        checkAll(propConfig, Fixtures.paragraphs(minWords = 20), Arb.int(1..9)) { paragraphs, every ->
            var n = 0
            val withCalls = paragraphs.map { p ->
                p.split(' ').mapIndexed { i, w -> if (i % every == every - 1) "$w[^${++n}]" else w }.joinToString(" ")
            }
            val definitions = (1..n).joinToString("\n") { "[^$it]: Nota número $it." }
            val c = composed(withCalls.joinToString("\n\n") + "\n\n" + definitions)
            c.body shouldBe paragraphs.joinToString("\n")
            c.footnotes shouldContainExactly (1..n).map { "$it Nota número $it." }
        }
    }
})
