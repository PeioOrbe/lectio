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

    "un bloque con texto suelto y bloques dentro da un párrafo por cada tramo, y cada <br> acaba uno" {
        texts("<div>Antes<p>Dentro</p>Después<br/>y más</div>") shouldContainExactly
            listOf("Antes", "Dentro", "Después", "y más")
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
    }

    "un capítulo con miles de elementos anidados no desborda la pila" {
        val depth = 20_000
        val body = "<p>" + "<span>".repeat(depth) + "fondo" + "</span>".repeat(depth) + "</p>"
        texts(body).joinToString(" ") shouldContain "fondo"
    }

    // B8: el verso de Standard Ebooks y de Gutenberg conserva sus versos, también en una cita
    "cada verso partido con <br> es un párrafo, y una estrofa citada los cita todos" {
        val stanza = "<p><span>Volverán las oscuras golondrinas</span><br/>" +
            "<span class=\"i1\">en tu balcón sus nidos a colgar,</span><br/>" +
            "y otra vez con el ala a sus cristales<br/>jugando llamarán.</p>"
        texts(stanza) shouldContainExactly listOf(
            "Volverán las oscuras golondrinas",
            "en tu balcón sus nidos a colgar,",
            "y otra vez con el ala a sus cristales",
            "jugando llamarán.",
        )
        val gutenberg = "<div class=\"stanza\"><span class=\"i0\">Del salón en el ángulo oscuro,<br/></span>" +
            "<span class=\"i0\">de su dueño tal vez olvidada,<br/></span></div>"
        texts(gutenberg) shouldContainExactly listOf("Del salón en el ángulo oscuro,", "de su dueño tal vez olvidada,")
        blocks("<blockquote><p>Uno<br/>dos</p></blockquote>").map { (it as Paragraph).quote } shouldContainExactly
            listOf(true, true)
        // un <br> suelto al final o varios seguidos no dejan párrafos vacíos
        texts("<p>Uno<br/><br/>dos<br/></p>") shouldContainExactly listOf("Uno", "dos")
    }

    // B9: la capital en imagen da su letra y el título que es una imagen da su texto alternativo
    "una capital en imagen da su letra, un título que es una imagen da su texto, y otra imagen no da nada" {
        texts("<p><img class=\"drop\" src=\"t.jpg\" alt=\"T\"/>he house stood.</p>") shouldContainExactly
            listOf("The house stood.")
        val smallCaps = "<p><span><img src=\"e.jpg\" alt=\"E\"/></span><span class=\"smcap\">RA</span> de noche.</p>"
        texts(smallCaps) shouldContainExactly listOf("ERA de noche.")
        blocks("<h2><img src=\"cap1.png\" alt=\"Capítulo 1\"/></h2>") shouldContainExactly
            listOf(Title("Capítulo 1", 2))
        // con texto propio, el título no toma el de un adorno
        blocks("<h2><img src=\"flor.png\" alt=\"adorno\"/>El comienzo</h2>") shouldContainExactly
            listOf(Title("El comienzo", 2))
        listOf(
            "<p>Texto<img src=\"x.png\" alt=\"X\"/> sigue.</p>" to listOf("Texto sigue."),
            "<p><img src=\"x.png\" alt=\"Un grabado\"/>Texto.</p>" to listOf("Texto."),
            "<p><img src=\"t.jpg\" alt=\"T\"/> he house.</p>" to listOf("he house."),
            // la capital flotante de Gutenberg, en su propio bloque, no es del párrafo
            "<div class=\"figleft\"><img src=\"t.jpg\" alt=\"T\"/></div><p>he house.</p>" to listOf("he house."),
        ).forAll { (body, expected) -> texts(body) shouldContainExactly expected }
    }

    // B17: la DTD interna de un EPUB hecho a mano no deja «]>» en el capítulo
    "el subconjunto interno de la DTD no llega al texto" {
        val doctype = "<!DOCTYPE html PUBLIC \"-//W3C//DTD XHTML 1.1//EN\" " +
            "\"http://www.w3.org/TR/xhtml11/DTD/xhtml11.dtd\" [\n<!ENTITY nbsp \"&#160;\">\n" +
            "<!ENTITY ndash \"&#8211;\">\n]>"
        val xhtml = TestEpubs.xhtml("<p>Texto&nbsp;final.</p>").replace("<!DOCTYPE html>", doctype)
        XhtmlReader.read(xhtml.toByteArray()).blocks.map { it.text } shouldContainExactly
            listOf("Texto${Char(0xA0)}final.")
    }

    // B2, B20: las llamadas de nota sin la semántica de EPUB 3 no se leen
    "las llamadas de nota sin epub:type no se leen, con el enlace por fuera o por dentro del volado" {
        listOf(
            "como dice Covarrubias<a href=\"notas.xhtml#n1\"><sup>1</sup></a>, el hidalgo" to
                "como dice Covarrubias, el hidalgo",
            "hidalgo<a id=\"rf1\" href=\"../Text/notas.xhtml#nt1\"><sup>[1]</sup></a>." to "hidalgo.",
            "palabra<a class=\"fnanchor\" href=\"#Footnote_1\">[1]</a> sigue" to "palabra sigue",
            "palabra<span class=\"_idFootnoteAnchor\"><a href=\"#footnote-000\">1</a></span> sigue" to "palabra sigue",
            "palabra<a href=\"#n2\">12</a> sigue" to "palabra sigue",
            "en 1914<a href=\"#n3\">3</a> sigue" to "en 1914 sigue",
            "palabra <a href=\"#n4\">(4)</a> sigue" to "palabra sigue",
            "palabra<a href=\"#n5\">*</a> sigue" to "palabra sigue",
            "palabra<sup><a href=\"#n6\">6</a></sup> sigue" to "palabra sigue",
            // sin enlace, como el limpiador de notas de un PDF: pegada a una palabra o a su cierre, es llamada
            "siglo XIX<sup>12</sup> y" to "siglo XIX y",
            "así.<sup>3</sup> Luego" to "así. Luego",
            "«dijo»<sup>[4]</sup> y" to "«dijo» y",
        ).forAll { (body, expected) -> texts("<p>$body</p>") shouldContainExactly listOf(expected) }
    }

    "un volado que no es llamada se queda: el exponente en volados, el ordinal y la abreviatura tal cual" {
        listOf(
            "10<sup>6</sup> habitantes" to "10${Char(0x2076)} habitantes",
            "una sala de 30 m<sup>2</sup> y" to "una sala de 30 m${Char(0xB2)} y",
            "son 3 km<sup>3</sup> de agua" to "son 3 km${Char(0xB3)} de agua",
            "10<sup>-3</sup> segundos" to "10${Char(0x207B)}${Char(0xB3)} segundos",
            "el 1.<sup>er</sup> piso" to "el 1.er piso",
            "el n.<sup>o</sup> 5" to "el n.o 5",
            // un número tras un espacio o tras un paréntesis de apertura es texto: una referencia, no una llamada
            "véase el capítulo <a href=\"#c3\">3</a> y" to "véase el capítulo 3 y",
            "los capítulos (<a href=\"#c3\">3</a>) y" to "los capítulos (3) y",
            // un enlace fuera del libro tampoco es una llamada
            "palabra<a href=\"http://example.org/#a\">1</a>" to "palabra1",
        ).forAll { (body, expected) -> texts("<p>$body</p>") shouldContainExactly listOf(expected) }
    }

    "cada párrafo apunta a dónde llevan sus llamadas, salvo la que lo abre, que es la vuelta desde una nota" {
        val content = read(
            "<p>Uno<a href=\"notas.xhtml#n1\">[1]</a> dos<a href=\"#n2\"><sup>2</sup></a>.</p>" +
                "<p id=\"n2\"><a href=\"#r2\">[2]</a> La nota.</p><h2>Tres<a href=\"#n9\">*</a></h2>",
        )
        content.blocks shouldContainExactly listOf(
            Paragraph(listOf(plain("Uno dos.")), quote = false, noteTargets = listOf("notas.xhtml#n1", "#n2")),
            Paragraph(listOf(plain("La nota.")), quote = false),
            Title("Tres", 2),
        )
    }

    // B5: el subtítulo de un <hgroup> o de una cabecera es parte del título, no cuerpo
    "en un hgroup o en una cabecera con un solo título, lo demás es subtítulo de ese título" {
        blocks("<hgroup><h2>I</h2><p>The Beginning</p></hgroup><p>It was a cold day.</p>") shouldContainExactly
            listOf(
                Title("I", 2),
                Title("The Beginning", 2, subtitleOf = 0),
                Paragraph(listOf(plain("It was a cold day.")), quote = false),
            )
        val header = "<header><p>Libro primero</p><h1>Capítulo 1</h1><p class=\"subtitulo\">La partida</p></header>"
        blocks("$header<p>Texto.</p>") shouldContainExactly listOf(
            Title("Libro primero", 1, subtitleOf = 1),
            Title("Capítulo 1", 1),
            Title("La partida", 1, subtitleOf = 1),
            Paragraph(listOf(plain("Texto.")), quote = false),
        )
        // con dos títulos, con un párrafo largo o envolviendo el capítulo, una cabecera no es un grupo de título
        val long = "Que trata de la condición y ejercicio del famoso hidalgo don Quijote de la Mancha"
        texts("<header><h1>A</h1><h2>B</h2><p>Corto</p></header>") shouldContainExactly listOf("# A", "# B", "Corto")
        texts("<header><h1>A</h1><p>$long</p></header>") shouldContainExactly listOf("# A", long)
        texts("<header><h1>A</h1><p>Uno</p><p>Dos</p><p>Tres</p><p>Cuatro</p></header>") shouldContainExactly
            listOf("# A", "Uno", "Dos", "Tres", "Cuatro")
    }

    // B4: el índice tiene que poder dar con lo que no se lee y con un <a name> de HTML 4
    "lo que no se lee deja su ancla vacía donde estaba, y el name de un <a> es un ancla" {
        val content = read(
            """
            <p>Uno.</p>
            <h2 hidden="" id="oculto">Dos</h2>
            <figure id="figura"><img src="g.png" alt="g"/></figure>
            <p>Tres.</p>
            <p><a name="gutenberg"></a>Cuatro.</p>
            """,
        )
        content.blocks.map { it.text } shouldContainExactly listOf("Uno.", "Tres.", "Cuatro.")
        content.anchors["oculto"] shouldBe XhtmlAnchor(1, 1, inHeading = false, skipped = true)
        content.anchors["figura"] shouldBe XhtmlAnchor(1, 1, inHeading = false, skipped = true)
        content.anchors["gutenberg"] shouldBe XhtmlAnchor(2, 2, inHeading = false)
    }
})

private fun XhtmlBlock.shouldBeParagraph() = (this is Paragraph) shouldBe true
