package app.lectio.data.ingest.epub

import app.lectio.data.ingest.epub.TestEpubs.document
import app.lectio.data.ingest.epub.TestEpubs.editable
import app.lectio.data.ingest.epub.TestEpubs.navEntries
import app.lectio.engine.ingest.LineBlock
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.LineRole
import app.lectio.engine.ingest.TextRun
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain

/**
 * El índice fija el nivel del título al que apunta y no se escribe dos veces (G598): cada caso en su
 * forma más pequeña, con `nav.xhtml`. El de `toc.ncx` lo cubren los fixtures y el test del extractor, que
 * necesitan el XmlPullParser de Robolectric.
 */
class BookLinesTest : StringSpec({
    val p = "<p>Texto del capítulo.</p>"

    "sin índice, cada título conserva el nivel de su etiqueta" {
        val docs = listOf(document("OEBPS/a.xhtml", "<h2>Uno</h2>$p<h3>Uno y medio</h3>$p"))
        editable(BookLines.of(docs, toc = emptyList())) shouldBe
            "## Uno\nTexto del capítulo.\n### Uno y medio\nTexto del capítulo."
    }

    "el índice da su profundidad al título al que apunta y el título se queda con su texto, no con la etiqueta" {
        val docs = listOf(
            document("OEBPS/a.xhtml", "<h3>Capítulo primero</h3>$p"),
            document("OEBPS/b.xhtml", "<h1>Capítulo segundo</h1>$p"),
        )
        val toc = navEntries(
            """<li><a href="a.xhtml">I. El hidalgo</a></li><li><a href="b.xhtml">II. El camino</a></li>""",
        )
        val text = editable(BookLines.of(docs, toc))
        text shouldBe "# Capítulo primero\nTexto del capítulo.\n# Capítulo segundo\nTexto del capítulo."
        text shouldNotContain "hidalgo"
        text shouldNotContain "camino"
    }

    "una entrada a un documento sin títulos pone su etiqueta como título, a su nivel" {
        val docs = listOf(document("OEBPS/a.xhtml", p), document("OEBPS/b.xhtml", p))
        val toc = navEntries(
            """<li><a href="a.xhtml">Primero</a><ol><li><a href="b.xhtml">Segundo</a></li></ol></li>""",
        )
        editable(BookLines.of(docs, toc)) shouldBe
            "# Primero\nTexto del capítulo.\n## Segundo\nTexto del capítulo."
    }

    "un fragmento da el título que es, el que contiene, el que tiene justo detrás o el que lo contiene a él" {
        val body = """
            <p>Antes.</p>
            <h4 id="propio">Uno</h4>$p
            <section id="seccion"><h4>Dos</h4>$p</section>
            <p><a id="ancla"></a></p><h4>Tres</h4>$p
            <h4><a id="dentro"/>Cuatro</h4>$p
        """
        val docs = listOf(document("OEBPS/a.xhtml", body))
        val toc = navEntries(
            """<li><a href="a.xhtml#propio">x</a></li><li><a href="a.xhtml#seccion">y</a></li>""" +
                """<li><a href="a.xhtml#ancla">z</a></li><li><a href="a.xhtml#dentro">w</a></li>""",
        )
        editable(BookLines.of(docs, toc)) shouldBe
            "Antes.\n# Uno\nTexto del capítulo.\n# Dos\nTexto del capítulo.\n# Tres\nTexto del capítulo.\n" +
            "# Cuatro\nTexto del capítulo."
    }

    "un fragmento que señala un párrafo pone la etiqueta justo delante de él; uno que no está, al principio" {
        val docs = listOf(document("OEBPS/a.xhtml", "<p>Uno.</p><p id=\"dos\">Dos.</p>"))
        editable(BookLines.of(docs, navEntries("""<li><a href="a.xhtml#dos">Parte</a></li>"""))) shouldBe
            "Uno.\n# Parte\nDos."
        editable(BookLines.of(docs, navEntries("""<li><a href="a.xhtml#no-esta">Parte</a></li>"""))) shouldBe
            "# Parte\nUno.\nDos."
    }

    "dos entradas al mismo título: se lo queda la que lo nombra igual, y la otra va delante como título propio" {
        val docs = listOf(document("OEBPS/a.xhtml", "<h1>Capítulo 1</h1>$p"))
        val toc = navEntries(
            """<li><a href="a.xhtml">Parte primera</a><ol><li><a href="a.xhtml">  capítulo   1 </a></li></ol></li>""",
        )
        editable(BookLines.of(docs, toc)) shouldBe "# Parte primera\n## Capítulo 1\nTexto del capítulo."
    }

    "dos entradas iguales al mismo título dan un solo título: nunca «X · X»" {
        val docs = listOf(document("OEBPS/a.xhtml", "<h1>Prólogo</h1>$p"))
        val toc = navEntries("""<li><a href="a.xhtml">Prólogo</a></li><li><a href="a.xhtml#nada">Prólogo</a></li>""")
        editable(BookLines.of(docs, toc)) shouldBe "# Prólogo\nTexto del capítulo."
    }

    "una etiqueta sin texto detrás antes de un título de su nivel no se pone: la portada, las notas" {
        val docs = listOf(
            document("OEBPS/portada.xhtml", "<div><img src=\"portada.png\"/></div>"),
            document("OEBPS/a.xhtml", "<h1>Capítulo 1</h1>$p"),
            document("OEBPS/notas.xhtml", "<section epub:type=\"endnotes\"><h1>Notas</h1><p>1. Una.</p></section>"),
        )
        val toc = navEntries(
            """<li><a href="portada.xhtml">Portada</a></li><li><a href="a.xhtml">Capítulo 1</a></li>""" +
                """<li><a href="notas.xhtml">Notas</a></li>""",
        )
        editable(BookLines.of(docs, toc)) shouldBe "# Capítulo 1\nTexto del capítulo."
    }

    "una etiqueta seguida de un título más hondo sí se pone: es la parte de sus capítulos" {
        val docs = listOf(document("OEBPS/parte.xhtml", ""), document("OEBPS/a.xhtml", "<h2>Capítulo 1</h2>$p"))
        val toc = navEntries(
            """<li><a href="parte.xhtml">Primera parte</a><ol><li><a href="a.xhtml">Capítulo 1</a></li></ol></li>""",
        )
        editable(BookLines.of(docs, toc)) shouldBe "# Primera parte\n## Capítulo 1\nTexto del capítulo."
    }

    "un título que el índice no nombra queda por debajo de todos los del índice" {
        val docs = listOf(
            document("OEBPS/titulo.xhtml", "<h1>Tres capítulos</h1><p>Edición de prueba.</p>"),
            document("OEBPS/a.xhtml", "<h1>Capítulo 1</h1>$p<h3>Un apartado</h3>$p"),
        )
        val toc = navEntries("""<li><a href="a.xhtml">Capítulo 1</a></li>""")
        editable(BookLines.of(docs, toc)) shouldBe
            "## Tres capítulos\nEdición de prueba.\n# Capítulo 1\nTexto del capítulo.\n" +
            "### Un apartado\nTexto del capítulo."
    }

    "una entrada a un documento que no está en el spine no cuenta" {
        val docs = listOf(document("OEBPS/a.xhtml", "<h2>Uno</h2>$p"))
        val toc = navEntries("""<li><a href="aviso.xhtml">Aviso</a></li>""")
        editable(BookLines.of(docs, toc)) shouldBe "## Uno\nTexto del capítulo."
    }

    "un cambio de escena marca la línea de cuerpo siguiente, también en el documento siguiente" {
        val lines = BookLines.of(
            listOf(
                document("OEBPS/a.xhtml", "<p>Uno.</p><hr/><hr/>"),
                document("OEBPS/b.xhtml", "<p>* * *</p><p>Dos.</p><p>Tres.</p>"),
            ),
            toc = emptyList(),
        )
        lines.map { it.text } shouldContainExactly listOf("Uno.", "Dos.", "Tres.")
        lines.map { it.sceneBreakBefore } shouldContainExactly listOf(false, true, false)
    }

    "un cambio de escena antes de un título o antes de todo no marca nada" {
        val lines = BookLines.of(
            listOf(
                document("OEBPS/a.xhtml", "<hr/><p>Uno.</p><hr/>"),
                document("OEBPS/b.xhtml", "<h1>Dos</h1><p>Tres.</p>"),
            ),
            toc = emptyList(),
        )
        lines.map { it.sceneBreakBefore } shouldContainExactly listOf(false, false, false)
    }

    "un párrafo es una línea de cuerpo con un trozo por estilo, la cita como bloque y un fin de párrafo" {
        val lines = BookLines.of(
            listOf(document("OEBPS/a.xhtml", "<blockquote><p>Dijo <em>algo</em>.</p></blockquote><h2>T</h2>")),
            toc = emptyList(),
        )
        lines.first().runs shouldContainExactly
            listOf(TextRun("Dijo "), TextRun("algo", isItalic = true), TextRun("."))
        lines.first().block shouldBe LineBlock.QUOTE
        lines.first().role shouldBe LineRole.BODY
        lines.map { it.breakAfter } shouldContainExactly listOf(LineBreak.PARAGRAPH, LineBreak.PARAGRAPH)
        lines.last().role shouldBe LineRole.HEADING
        lines.last().headingLevel shouldBe 2
        lines.last().block shouldBe LineBlock.NONE
    }
})
