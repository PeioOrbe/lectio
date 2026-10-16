package app.lectio.data.ingest.epub

import app.lectio.data.ingest.epub.XhtmlBlock.Paragraph
import app.lectio.data.ingest.epub.XhtmlBlock.SceneBreak
import app.lectio.data.ingest.epub.XhtmlBlock.Title
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

class XhtmlReaderTest : StringSpec({
    fun read(body: String): XhtmlContent = XhtmlReader.read(TestEpubs.xhtml(body).toByteArray())

    fun blocks(body: String): List<XhtmlBlock> = read(body).blocks

    fun plain(text: String) = StyledText(text, italic = false, bold = false)

    fun texts(body: String): List<String> = blocks(body).map {
        when (it) {
            is Paragraph -> it.runs.joinToString("") { run -> run.text }
            is Title -> "# ${it.text}"
            SceneBreak -> "~"
        }
    }

    "un párrafo es un bloque, con los espacios de HTML juntados en uno y sin los de los extremos" {
        blocks("<p>\n      En un lugar\n\t de la   Mancha,\n </p>") shouldContainExactly
            listOf(Paragraph(listOf(plain("En un lugar de la Mancha,")), quote = false))
    }

    "la cursiva y la negrita son trozos aparte, por su etiqueta o por su estilo en línea" {
        val body = "<p>Era <em>muy</em> <strong>alto</strong> y <span style=\"font-style: italic\">lento</span>, " +
            "<i>casi <b>inmóvil</b></i>, <cite>Amadís</cite> y <span style=\"font-weight:700\">firme</span>.</p>"
        blocks(body) shouldContainExactly listOf(
            Paragraph(
                listOf(
                    plain("Era "),
                    StyledText("muy", italic = true, bold = false),
                    plain(" "),
                    StyledText("alto", italic = false, bold = true),
                    plain(" y "),
                    StyledText("lento", italic = true, bold = false),
                    plain(", "),
                    StyledText("casi ", italic = true, bold = false),
                    StyledText("inmóvil", italic = true, bold = true),
                    plain(", "),
                    StyledText("Amadís", italic = true, bold = false),
                    plain(" y "),
                    StyledText("firme", italic = false, bold = true),
                    plain("."),
                ),
                quote = false,
            ),
        )
    }

    "los trozos seguidos del mismo estilo se unen y un espacio entre dos estilos no se duplica" {
        blocks("<p><i>uno</i><i> dos</i> <b> tres</b></p>") shouldContainExactly listOf(
            Paragraph(
                listOf(StyledText("uno dos", italic = true, bold = false), plain(" "), StyledText("tres", false, true)),
                quote = false,
            ),
        )
    }

    "los títulos h1–h6 llevan su nivel y todo su texto en una línea, con <br> como espacio y sin estilos" {
        blocks("<h1>Capítulo<br/>primero</h1><h2>El <em>Quijote</em></h2><h6>  Nota  </h6>") shouldContainExactly
            listOf(Title("Capítulo primero", 1), Title("El Quijote", 2), Title("Nota", 6))
    }

    "un título vacío no es nada" {
        blocks("<h1> </h1><p>Texto.</p>") shouldContainExactly listOf(Paragraph(listOf(plain("Texto.")), false))
    }

    "una cita marca todos los párrafos de dentro: blockquote, epub:type, role o la clase de un epígrafe" {
        listOf(
            "<blockquote><p>Cita.</p><p>Otra.</p></blockquote>",
            "<div epub:type=\"epigraph\"><p>Cita.</p><p>Otra.</p></div>",
            "<div role=\"doc-epigraph\"><p>Cita.</p><p>Otra.</p></div>",
            "<div class=\"centrado epigrafe\"><p>Cita.</p><p>Otra.</p></div>",
            "<div class=\"Epigraph\"><p>Cita.</p><p>Otra.</p></div>",
        ).forAll { quoted ->
            blocks("$quoted<p>Después.</p>").map { (it as Paragraph).quote } shouldContainExactly
                listOf(true, true, false)
        }
        // el texto suelto de la cita también
        blocks("<blockquote>Suelto</blockquote>") shouldContainExactly listOf(Paragraph(listOf(plain("Suelto")), true))
    }

    "un <hr> y un párrafo que solo es un adorno son cambios de escena, sin texto" {
        listOf("* * *", "***", "⁂", "~", "#", "❦", "• • •", "✻ ✻ ✻", " *  * ").forAll { ornament ->
            blocks("<p>Antes.</p><p class=\"centrado\">$ornament</p><p>Después.</p>") shouldContainExactly
                listOf(
                    Paragraph(listOf(plain("Antes.")), false),
                    SceneBreak,
                    Paragraph(listOf(plain("Después.")), false),
                )
        }
        blocks("<p>Antes.</p><hr class=\"escena\"/><p>Después.</p>")[1] shouldBe SceneBreak
    }

    "un párrafo con letras, cifras, rayas o puntos no es un adorno" {
        listOf("—…", "...", "1", "* Nota *", "—", "#1", "§ 3").forAll { text ->
            blocks("<p>$text</p>").single().shouldBeParagraph()
        }
    }

    "lo que no se lee: navegación, apartes, figuras, imágenes, código, lo oculto, las notas y sus llamadas" {
        val body = """
            <nav epub:type="toc"><ol><li><a href="a.xhtml">Índice</a></li></ol></nav>
            <p>Uno<a epub:type="noteref" href="#n1">1</a>, dos<sup><a href="notas.xhtml#n2">[2]</a></sup>,
            tres<span role="doc-noteref"><a href="#n3">3</a></span> y 1.<sup>o</sup> con
            <a href="otro.xhtml">enlace</a><img src="i.png" alt="imagen"/>.</p>
            <aside epub:type="footnote" id="n1"><p>Nota uno.</p></aside>
            <figure><img src="g.png"/><figcaption>Pie de figura.</figcaption></figure>
            <script>var x = "código";</script><style>p { color: red; }</style>
            <p hidden="">Oculto.</p><p style="display: none">Tampoco.</p>
            <section epub:type="endnotes"><h1>Notas</h1><ol><li id="n2"><p>Nota dos.</p></li></ol></section>
            <div role="doc-endnotes"><p>Nota tres.</p></div>
            <ol><li epub:type="footnote"><p>Nota cuatro.</p></li></ol>
        """
        texts(body) shouldContainExactly listOf("Uno, dos, tres y 1.o con enlace.")
    }

    "un bloque con texto suelto y bloques dentro da un párrafo por cada tramo" {
        texts("<div>Antes<p>Dentro</p>Después<br/>y más</div>") shouldContainExactly
            listOf("Antes", "Dentro", "Después y más")
        val lists = "<ul><li>Uno</li><li>Dos <b>tres</b></li></ul><table><tr><td>Celda</td></tr></table>"
        texts(lists) shouldContainExactly listOf("Uno", "Dos tres", "Celda")
    }

    "las entidades se decodifican, el guion blando se quita y el espacio sin ruptura se queda" {
        val nbsp = Char(0xA0)
        texts("<p>Caf&eacute; &#191;s&#237;? &#8212;dijo&#8212;. pa&shy;la&shy;bra&nbsp;final</p>") shouldContainExactly
            listOf("Café ¿sí? —dijo—. palabra${nbsp}final")
    }

    "un párrafo vacío o solo de espacios no es nada" {
        blocks("<p> </p><p>&nbsp;</p><p>\n</p><div></div>") shouldBe emptyList()
    }

    "cada id dice qué bloques salieron de su elemento y si es un título o está dentro de uno" {
        val content = read(
            """
            <p id="p0">Cero.</p>
            <h2 id="t1">Uno</h2>
            <section id="s"><h1>Dos<a id="dentro"/></h1><p>Tres.</p></section>
            <p><a id="vacia"></a></p>
            <h2>Cuatro</h2>
            """,
        )
        content.blocks.map { (it as? Title)?.text ?: (it as Paragraph).runs.single().text } shouldContainExactly
            listOf("Cero.", "Uno", "Dos", "Tres.", "Cuatro")
        content.anchors["p0"] shouldBe XhtmlAnchor(0, 1, inHeading = false)
        content.anchors["t1"] shouldBe XhtmlAnchor(1, 2, inHeading = true)
        content.anchors["s"] shouldBe XhtmlAnchor(2, 4, inHeading = false)
        content.anchors["dentro"]?.inHeading shouldBe true
        content.anchors["dentro"]?.start shouldBe 2
        content.anchors["vacia"] shouldBe XhtmlAnchor(4, 4, inHeading = false)
        content.firstTitle(2, 4) shouldBe 2
        content.firstTitle(3, 4) shouldBe null
    }

    "un capítulo con miles de elementos anidados no desborda la pila" {
        val depth = 20_000
        val body = "<p>" + "<span>".repeat(depth) + "fondo" + "</span>".repeat(depth) + "</p>"
        texts(body).joinToString(" ") shouldContain "fondo"
    }
})

private fun XhtmlBlock.shouldBeParagraph() = (this is Paragraph) shouldBe true
