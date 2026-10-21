package app.lectio.data.ingest.epub

import app.lectio.data.ingest.epub.TestEpubs.document
import app.lectio.data.ingest.epub.TestEpubs.editable
import app.lectio.data.ingest.epub.TestEpubs.navEntries
import app.lectio.engine.ingest.LineBlock
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.LineRole
import app.lectio.engine.ingest.TextRun
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import java.text.Normalizer
import kotlin.time.Duration.Companion.seconds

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

    // B1: el título de capítulo escrito en un <p> (InDesign, Calibre) se reclama: nunca la etiqueta y el párrafo
    "un párrafo que hace de título y al que lleva el índice es el título, sin la etiqueta delante" {
        val body = "<p class=\"titulo\" id=\"_idParaDest-1\">Capítulo 1</p><p>Era de noche.</p>"
        val docs = listOf(document("OEBPS/cap1.xhtml", body))
        listOf(
            """<li><a href="cap1.xhtml#_idParaDest-1">Capítulo 1</a></li>""",
            """<li><a href="cap1.xhtml">Capítulo 1</a></li>""",
            """<li><a href="cap1.xhtml">1. La partida</a></li>""",
        ).forAll { item -> editable(BookLines.of(docs, navEntries(item))) shouldBe "# Capítulo 1\nEra de noche." }
        // el que dice lo mismo que la etiqueta se reclama aunque acabe en punto
        val dotted = listOf(document("OEBPS/cap1.xhtml", "<p>El comienzo.</p><p>Era de noche.</p>"))
        editable(BookLines.of(dotted, navEntries("""<li><a href="cap1.xhtml">El comienzo</a></li>"""))) shouldBe
            "# El comienzo.\nEra de noche."
    }

    // B4 a y b: una entrada sin fragmento solo reclama lo que abre su documento
    "una entrada sin fragmento no reclama un título de en medio, y lo que va delante de su título es título" {
        val docs = listOf(
            document("OEBPS/a.xhtml", "<h1>Prólogo</h1><p>Uno.</p>"),
            document("OEBPS/cap1.xhtml", "<h1></h1><p>Texto A.</p><h3>Una carta</h3><p>Texto B.</p>"),
        )
        val toc = navEntries("""<li><a href="a.xhtml">Prólogo</a></li><li><a href="cap1.xhtml">Capítulo 1</a></li>""")
        editable(BookLines.of(docs, toc)) shouldBe "# Prólogo\nUno.\n# Capítulo 1\nTexto A.\n### Una carta\nTexto B."
        val numbered = listOf(document("OEBPS/cap2.xhtml", "<p class=\"num\">2</p><h1>La partida</h1><p>Texto.</p>"))
        editable(BookLines.of(numbered, navEntries("""<li><a href="cap2.xhtml">La partida</a></li>"""))) shouldBe
            "# 2\n# La partida\nTexto."
    }

    // B4 c
    "dos entradas sin fragmento al mismo documento reclaman cada una el título que nombran" {
        val docs = listOf(document("OEBPS/a.xhtml", "<h1>Parte primera</h1><h2>Capítulo 1</h2>$p"))
        val toc = navEntries(
            """<li><a href="a.xhtml">Parte primera</a><ol><li><a href="a.xhtml">Capítulo 1</a></li></ol></li>""",
        )
        editable(BookLines.of(docs, toc)) shouldBe "# Parte primera\n## Capítulo 1\nTexto del capítulo."
    }

    // B4 d
    "una entrada cuyo id es de algo que no se lee, o un <a name>, cae donde estaba, no al principio" {
        val body = "<h2 id=\"c1\">Uno</h2><p>A.</p><h2 id=\"c2\">Dos</h2><p>B.</p>" +
            "<h2 hidden=\"\" id=\"c3\">Tres</h2><p>C.</p><figure id=\"c4\"><img src=\"g.png\"/></figure><p>D.</p>" +
            "<a name=\"c5\"></a><p>E.</p>"
        val docs = listOf(document("OEBPS/a.xhtml", body))
        val toc = navEntries((1..5).joinToString("") { """<li><a href="a.xhtml#c$it">Parte $it</a></li>""" })
        editable(BookLines.of(docs, toc)) shouldBe "# Uno\nA.\n# Dos\nB.\n# Parte 3\nC.\n# Parte 4\nD.\n# Parte 5\nE."
    }

    // B5
    "el subtítulo de un hgroup va al nivel de su título y no es cuerpo" {
        val docs = listOf(
            document("OEBPS/c1.xhtml", "<hgroup><h2>I</h2><p>The Beginning</p></hgroup><p>It was a cold day.</p>"),
            document("OEBPS/c2.xhtml", "<hgroup><h2>II</h2><p>The Road</p></hgroup><p>They left at dawn.</p>"),
        )
        val toc = navEntries(
            """<li><a href="c1.xhtml">I: The Beginning</a></li><li><a href="c2.xhtml">II: The Road</a></li>""",
        )
        val lines = BookLines.of(docs, toc)
        editable(lines) shouldBe "# I\n# The Beginning\nIt was a cold day.\n# II\n# The Road\nThey left at dawn."
        lines.filter { it.role == LineRole.BODY }.map { it.text } shouldContainExactly
            listOf("It was a cold day.", "They left at dawn.")
    }

    // B6
    "un índice que solo trae la portada o el inicio no baja los capítulos del libro" {
        val cover = document("OEBPS/cover.xhtml", "<div><svg><image href=\"cover.jpg\"/></svg></div>")
        val h1 = (1..3).map { document("OEBPS/c$it.xhtml", "<h1>Capítulo $it</h1>$p") }
        editable(BookLines.of(listOf(cover) + h1, navEntries("""<li><a href="cover.xhtml">Cover</a></li>"""))) shouldBe
            (1..3).joinToString("\n") { "# Capítulo $it\nTexto del capítulo." }
        val h2 = (1..3).map { document("OEBPS/c$it.xhtml", "<h2>Capítulo $it</h2>$p") }
        editable(BookLines.of(h2, navEntries("""<li><a href="c1.xhtml">Inicio</a></li>"""))) shouldBe
            (1..3).joinToString("\n") { "## Capítulo $it\nTexto del capítulo." }
    }

    // B7
    "una portadilla del índice sin cuerpo no se une al primer capítulo; una parte con capítulos dentro sí manda" {
        val chapters = (1..2).map { document("OEBPS/c$it.xhtml", "<h1>Capítulo $it</h1>$p") }
        val titlePage = document("OEBPS/titulo.xhtml", "<h1>Don Quijote</h1><h2>Miguel de Cervantes</h2>")
        val toc = navEntries(
            """<li><a href="titulo.xhtml">Título</a></li><li><a href="c1.xhtml">Capítulo 1</a></li>""" +
                """<li><a href="c2.xhtml">Capítulo 2</a></li>""",
        )
        editable(BookLines.of(listOf(titlePage) + chapters, toc)) shouldBe
            "## Don Quijote\n### Miguel de Cervantes\n# Capítulo 1\nTexto del capítulo.\n" +
            "# Capítulo 2\nTexto del capítulo."
        val part = document("OEBPS/parte.xhtml", "<h1>Primera parte</h1>")
        val nested = navEntries(
            """<li><a href="parte.xhtml">Primera parte</a><ol><li><a href="c1.xhtml">Capítulo 1</a></li>""" +
                """<li><a href="c2.xhtml">Capítulo 2</a></li></ol></li>""",
        )
        editable(BookLines.of(listOf(part) + chapters, nested)) shouldBe
            "# Primera parte\n## Capítulo 1\nTexto del capítulo.\n## Capítulo 2\nTexto del capítulo."
    }

    // B10, B11
    "el índice da con su documento aunque lo escriba con otras mayúsculas o con la tilde aparte" {
        val nfc = Normalizer.normalize("Capítulo3.xhtml", Normalizer.Form.NFC)
        val nfd = Normalizer.normalize(nfc, Normalizer.Form.NFD)
        val docs = listOf(
            document("OEBPS/Text/Cap1.xhtml", "<p>Uno.</p>"),
            document("OEBPS/Text/$nfc", "<p>Tres.</p>"),
        )
        val toc = navEntries(
            """<li><a href="text/cap1.xhtml">Primero</a></li><li><a href="Text/$nfd">Tercero</a></li>""",
        )
        editable(BookLines.of(docs, toc)) shouldBe "# Primero\nUno.\n# Tercero\nTres."
    }

    // B23
    "un separador justo después de un título no es un cambio de escena" {
        listOf("<hr class=\"adorno\"/>", "<p>* * *</p>").forAll { separator ->
            val lines = BookLines.of(
                listOf(document("OEBPS/a.xhtml", "<p>Antes.</p><h1>Capítulo 2</h1>$separator<p>Texto.</p>")),
                toc = emptyList(),
            )
            lines.map { it.sceneBreakBefore } shouldContainExactly listOf(false, false, false)
        }
    }

    // B2, B30: las notas de un EPUB 2 sin epub:type, en su fichero o en el capítulo
    "las notas a las que llevan las llamadas no se leen, ni el fichero de notas con su título" {
        val call = "<a id=\"rf1\" href=\"../Text/notas.xhtml#nt1\"><sup>[1]</sup></a>"
        val docs = listOf(
            document("OEBPS/Text/cap1.xhtml", "<h1>Capítulo 1</h1><p>El hidalgo$call salió.</p>"),
            document(
                "OEBPS/Text/notas.xhtml",
                "<h1>Notas</h1><p id=\"nt1\"><a href=\"../Text/cap1.xhtml#rf1\">[1]</a> Hidalgo vale por noble.</p>",
            ),
        )
        val toc = navEntries(
            """<li><a href="Text/cap1.xhtml">Capítulo 1</a></li><li><a href="Text/notas.xhtml">Notas</a></li>""",
        )
        editable(BookLines.of(docs, toc)) shouldBe "# Capítulo 1\nEl hidalgo salió."
    }

    "una nota en mitad del capítulo no se lee, y nunca se aparta un párrafo con llamadas ni lo que tiene títulos" {
        fun text(body: String) = editable(BookLines.of(listOf(document("OEBPS/a.xhtml", body)), toc = emptyList()))
        val gutenberg = "<p>Texto<a name=\"FNanchor_1\" href=\"#Footnote_1\" class=\"fnanchor\">[1]</a> sigue.</p>" +
            "<div class=\"footnote\"><p><a name=\"Footnote_1\" id=\"Footnote_1\"></a>" +
            "<a href=\"#FNanchor_1\"><span class=\"label\">[1]</span></a> La nota.</p></div><p>Más texto.</p>"
        text(gutenberg) shouldBe "Texto sigue.\nMás texto."
        // la vuelta pegada al texto de la nota no aparta el párrafo de su llamada, y la nota se queda
        val glued = "<p>Cuerpo<a id=\"r1\" href=\"#n1\">1</a> sigue.</p><p id=\"n1\">Nota uno<a href=\"#r1\">1</a></p>"
        text(glued) shouldBe "Cuerpo sigue.\nNota uno"
        // una llamada a una sección con títulos no es una nota
        text("<p>Véase<a href=\"#dos\">[2]</a>.</p><section id=\"dos\"><h2>Dos</h2><p>Texto.</p></section>") shouldBe
            "Véase.\n## Dos\nTexto."
    }

    // B16: cada entrada del índice mira el principio de su documento, no el documento entero; recorrerlo entero
    // por cada entrada serían más de 10^10 pasos
    "un índice enorme sobre un documento enorme se resuelve en lo que miden".config(timeout = 10.seconds) {
        val size = 150_000
        val paragraph = XhtmlBlock.Paragraph(listOf(StyledText("Texto del capítulo.", false, false)), quote = false)
        val docs = listOf(SpineDocument("OEBPS/a.xhtml", XhtmlContent(List(size) { paragraph }, emptyMap())))
        val toc = List(size) { TocEntry("Entrada $it", "OEBPS/a.xhtml", fragment = null, depth = 1) }
        val lines = BookLines.of(docs, toc)
        lines.size shouldBe size + 1
        lines.first().text shouldBe "Entrada ${size - 1}"
    }
})
