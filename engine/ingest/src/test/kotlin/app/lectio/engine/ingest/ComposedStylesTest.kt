package app.lectio.engine.ingest

import app.lectio.core.model.StyleKind
import app.lectio.core.model.StyleSpan
import app.lectio.core.model.StyledHeading
import app.lectio.core.model.TextStyles
import app.lectio.engine.ingest.testing.Docs
import app.lectio.engine.ingest.testing.Docs.line
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll
import kotlin.random.Random

/**
 * Los estilos que da la composición (fase 11, G599): offsets exactos sobre el cuerpo, sin cambiar el
 * cuerpo. Los casos de docs/05 §1.4 y del encargo de la capa B como filas, y los invariantes como
 * propiedades sobre documentos con cursiva en mayúsculas y negrita en cifras, para poder comprobar cada
 * carácter del cuerpo sin rehacer la composición en el test.
 */
class ComposedStylesTest : StringSpec({
    val soft = Char(0x00AD)

    fun run(
        text: String,
        italic: Boolean = false,
        bold: Boolean = false,
    ) = TextRun(text, isItalic = italic, isBold = bold)

    fun body(
        vararg runs: TextRun,
        breakAfter: LineBreak = LineBreak.PARAGRAPH,
        block: LineBlock = LineBlock.NONE,
        scene: Boolean = false,
    ) = TextLine(runs.toList(), breakAfter = breakAfter, block = block, sceneBreakBefore = scene)

    fun plain(vararg lines: TextLine) =
        DocumentModel(listOf(Page(0, 0f, 0f, lines.toList())), DocMeta(hasGeometry = false))

    fun ComposedText.under(kind: StyleKind): List<String> =
        styles.spans.filter { it.kind == kind }.map { body.substring(it.start, it.end) }

    "la cursiva de un trozo cae justo sobre su texto, sin los espacios que lo rodean" {
        val composed = DocumentComposer.compose(
            plain(body(run("Leyó  "), run(" Rayuela ", italic = true), run("de\tun  tirón."))),
        )
        composed.body shouldBe "Leyó Rayuela de un tirón."
        composed.styles.spans shouldContainExactly listOf(StyleSpan(StyleKind.ITALIC, 5, 12))
    }

    "una cursiva que salta de renglón es un solo tramo; un fin de párrafo la corta" {
        val composed = DocumentComposer.compose(
            plain(
                body(run("Dijo "), run("que no", italic = true), breakAfter = LineBreak.SPACE),
                body(run("volvería", italic = true), run(" nunca.")),
                body(run("Otra", italic = true), run(" cosa.")),
            ),
        )
        composed.body shouldBe "Dijo que no volvería nunca.\nOtra cosa."
        composed.under(StyleKind.ITALIC) shouldContainExactly listOf("que no volvería", "Otra")
    }

    "una palabra en cursiva que se unió tras un corte es un tramo; dos trozos con un espacio en medio, también" {
        val composed = DocumentComposer.compose(
            plain(
                body(run("La "), run("concen", italic = true), breakAfter = LineBreak.NONE),
                body(run("tración", italic = true), run(" "), run("sostenida", italic = true), run(" importa.")),
            ),
        )
        composed.body shouldBe "La concentración sostenida importa."
        composed.under(StyleKind.ITALIC) shouldContainExactly listOf("concentración sostenida")
    }

    "el guion blando dentro de un trozo se quita y el que acaba la línea es «-», también dentro del tramo" {
        val composed = DocumentComposer.compose(
            plain(
                body(run("La "), run("uni${soft}dad", italic = true), run(" y la "), run("pala$soft", italic = true)),
            ),
        )
        composed.body shouldBe "La unidad y la pala-"
        composed.under(StyleKind.ITALIC) shouldContainExactly listOf("unidad", "pala-")
    }

    "la negrita va aparte de la cursiva, y un trozo con las dos da los dos tramos" {
        val composed = DocumentComposer.compose(
            plain(body(run("Nota: ", bold = true), run("véase ", italic = true, bold = true), run("abajo."))),
        )
        composed.body shouldBe "Nota: véase abajo."
        composed.under(StyleKind.BOLD) shouldContainExactly listOf("Nota: véase")
        composed.under(StyleKind.ITALIC) shouldContainExactly listOf("véase")
    }

    "la cita cubre párrafos enteros, uno por tramo, y un párrafo a medias no es cita" {
        val quote = LineBlock.QUOTE
        val composed = DocumentComposer.compose(
            plain(
                body(run("Antes.")),
                body(run("Primera cita."), block = quote),
                body(run("Segunda"), block = quote, breakAfter = LineBreak.SPACE),
                body(run("línea."), block = quote),
                body(run("Mitad"), block = quote, breakAfter = LineBreak.SPACE),
                body(run("y mitad.")),
            ),
        )
        composed.body shouldBe "Antes.\nPrimera cita.\nSegunda línea.\nMitad y mitad."
        composed.under(StyleKind.QUOTE) shouldContainExactly listOf("Primera cita.", "Segunda línea.")
    }

    "el cambio de escena va, vacío, al principio de la primera línea de cuerpo que lo sigue, venga de donde venga" {
        val doc = plain(
            body(run("Primera escena.")),
            body(run("   "), scene = true), // una línea en blanco con la marca
            body(run("Segunda escena.")),
            TextLine(listOf(run("1 Una nota.")), role = LineRole.FOOTNOTE, sceneBreakBefore = true),
            body(run("Tercera."), scene = true), // dos marcas seguidas son un cambio
            TextLine(listOf(run("Capítulo 2")), role = LineRole.HEADING, headingLevel = 1, sceneBreakBefore = true),
            body(run("Cuarta.")),
            TextLine(listOf(run("Final")), role = LineRole.HEADING, headingLevel = 1, sceneBreakBefore = true),
        )
        val composed = DocumentComposer.compose(doc)
        composed.body shouldBe "Primera escena.\nSegunda escena.\nTercera.\nCuarta."
        composed.styles.spans shouldContainExactly listOf("Segunda", "Tercera", "Cuarta").map {
            val at = composed.body.indexOf(it)
            StyleSpan(StyleKind.SCENE_BREAK, at, at)
        }
        // la marca del último título no tiene cuerpo detrás: no da nada
        composed.headings.last().bodyOffset shouldBe composed.body.length
        composed.footnotes shouldContainExactly listOf("1 Una nota.")
    }

    "los títulos de todos los niveles van a los estilos, en el mismo punto que en el texto compuesto" {
        val doc = Docs.doc(
            Docs.page(0).copy(
                lines = listOf(
                    line("CAPÍTULO 1", role = LineRole.HEADING, headingLevel = 1),
                    line("Primer párrafo."),
                    line("1.1 Sección", role = LineRole.HEADING, headingLevel = 2),
                    line("Otro párrafo."),
                    line("Apéndice", role = LineRole.HEADING, headingLevel = 3),
                ),
            ),
        )
        val composed = DocumentComposer.compose(doc)
        composed.styles.headings shouldContainExactly listOf(
            StyledHeading("CAPÍTULO 1", 1, 0),
            StyledHeading("1.1 Sección", 2, composed.body.indexOf("Otro")),
            StyledHeading("Apéndice", 3, composed.body.length),
        )
        composed.styles.spans.shouldBeEmpty()
    }

    /**
     * B22 de la revisión de la capa B: la negrita de un PDF la deduce su extractor del nombre y del peso de la
     * fuente —`CMMIB10`, la de los vectores de LaTeX, también—, y no es un énfasis que pintar. Con geometría no
     * hay tramos de cursiva ni de negrita, y sí títulos; el mismo documento sin geometría sí los da, así que la
     * fila no pasa por nada.
     */
    "un PDF (con geometría) no da cursivas ni negritas, aunque sus trozos las traigan; sus títulos, sí" {
        val pdf = Docs.doc(
            Docs.page(0).copy(
                lines = listOf(
                    line("Teorema 1", role = LineRole.HEADING, headingLevel = 1, bold = true),
                    TextLine(
                        listOf(
                            TextRun("Sea "),
                            TextRun("v", fontName = "CMMIB10", isBold = true),
                            TextRun(" un vector y "),
                            TextRun("A", isItalic = true),
                            TextRun(" una matriz."),
                        ),
                        breakAfter = LineBreak.PARAGRAPH,
                    ),
                    line("Una línea entera en negrita.", bold = true),
                ),
            ),
        )

        val composed = DocumentComposer.compose(pdf)

        composed.body shouldBe "Sea v un vector y A una matriz.\nUna línea entera en negrita."
        composed.styles.spans.shouldBeEmpty()
        composed.styles.headings shouldContainExactly listOf(StyledHeading("Teorema 1", 1, 0))
        // sin geometría, los mismos trozos son estilos declarados y se pintan
        val declared = DocumentComposer.compose(pdf.copy(meta = pdf.meta.copy(hasGeometry = false)))
        declared.under(StyleKind.BOLD) shouldContainExactly listOf("v", "Una línea entera en negrita.")
        declared.under(StyleKind.ITALIC) shouldContainExactly listOf("A")
    }

    "un documento sin nada marcado ni títulos da los estilos vacíos" {
        DocumentComposer.compose(Docs.plain("Uno." to LineBreak.PARAGRAPH)).styles shouldBe TextStyles.EMPTY
        DocumentComposer.compose(DocumentModel(emptyList())).styles shouldBe TextStyles.EMPTY
    }

    "el texto arreglado con sus posiciones es el de tidy, y cada carácter que se queda va a su sitio (propiedad)" {
        checkAll(PropTestConfig(iterations = 500), rawLines) { raw ->
            val tidied = TidiedLine.of(raw)
            tidied.text shouldBe DocumentComposer.tidy(raw)
            tidied.at(0) shouldBe 0
            tidied.at(raw.length) shouldBe tidied.text.length
            for (i in raw.indices) {
                tidied.at(i) shouldBeLessThanOrEqual tidied.at(i + 1)
                val c = raw[i]
                val kept = !c.isWhitespace() && c != soft
                if (kept) {
                    tidied.at(i + 1) shouldBe tidied.at(i) + 1
                    tidied.text[tidied.at(i)] shouldBe c
                }
            }
        }
    }

    "el cuerpo, los títulos, las notas y la bibliografía no dependen de los estilos (propiedad)" {
        checkAll(PropTestConfig(iterations = 300), styledDocs) { doc ->
            val flagged = DocumentComposer.compose(doc)
            val plainDoc = DocumentComposer.compose(doc.withoutStyles())
            flagged.copy(styles = TextStyles.EMPTY) shouldBe plainDoc.copy(styles = TextStyles.EMPTY)
            plainDoc.styles.spans.shouldBeEmpty()
            // los títulos de los estilos son los del texto compuesto, en el mismo punto
            flagged.styles.headings.map { it.text to it.bodyOffset } shouldBe
                flagged.headings.map { it.text to it.bodyOffset }
        }
    }

    "todo tramo cae dentro del cuerpo con su forma: vacío el de escena, párrafos enteros la cita (propiedad)" {
        checkAll(PropTestConfig(iterations = 300), styledDocs) { doc ->
            val composed = DocumentComposer.compose(doc)
            val text = composed.body
            val scenes = composed.styles.spans.filter { it.kind == StyleKind.SCENE_BREAK }
            for (span in composed.styles.spans) {
                (span.end <= text.length) shouldBe true
                val inside = text.substring(span.start, span.end)
                when (span.kind) {
                    StyleKind.SCENE_BREAK -> span.start shouldBe span.end
                    StyleKind.QUOTE -> {
                        (span.start == 0 || text[span.start - 1] == '\n') shouldBe true
                        (span.end == text.length || text[span.end] == '\n') shouldBe true
                        inside.contains('\n') shouldBe false
                    }
                    StyleKind.ITALIC, StyleKind.BOLD -> {
                        (span.start < span.end) shouldBe true
                        inside.contains('\n') shouldBe false
                    }
                }
            }
            scenes.map { it.start }.distinct().size shouldBe scenes.size
            scenes.size shouldBeLessThanOrEqual doc.allLines().count { it.sceneBreakBefore }
        }
    }

    "la cursiva cubre justo las mayúsculas del cuerpo y la negrita justo las cifras, en tramos máximos (propiedad)" {
        checkAll(PropTestConfig(iterations = 300), styledDocs) { doc ->
            val composed = DocumentComposer.compose(doc)
            if (doc.meta.hasGeometry) {
                // con geometría (un PDF) la cursiva y la negrita no son estilos declarados: no se pintan (B22)
                composed.styles.spans.filter { it.kind == StyleKind.ITALIC || it.kind == StyleKind.BOLD }
                    .shouldBeEmpty()
            } else {
                checkCoverage(composed, StyleKind.ITALIC) { it.isUpperCase() }
                checkCoverage(composed, StyleKind.BOLD) { it.isDigit() }
            }
        }
    }
})

/**
 * Que los tramos de [kind] cubran exactamente los caracteres de su marca: todos los que la cumplen están
 * dentro, dentro no hay ninguno de otro trozo con letras o cifras, empiezan y acaban en uno de los suyos, y
 * dos tramos seguidos no se tocan (se habrían unido).
 */
private fun checkCoverage(
    composed: ComposedText,
    kind: StyleKind,
    mark: (Char) -> Boolean,
) {
    val text = composed.body
    val spans = composed.styles.spans.filter { it.kind == kind }
    val covered = BooleanArray(text.length)
    spans.forEach { span -> (span.start until span.end).forEach { covered[it] = true } }
    for (i in text.indices) {
        if (mark(text[i])) covered[i] shouldBe true
        if (covered[i]) (mark(text[i]) || !text[i].isLetterOrDigit()) shouldBe true
    }
    spans.forEach { span ->
        mark(text[span.start]) shouldBe true
        mark(text[span.end - 1]) shouldBe true
    }
    spans.zipWithNext().forEach { (a, b) ->
        val gap = text.substring(a.end, b.start)
        (gap.isNotEmpty() && gap != " ") shouldBe true
    }
}

/** El mismo documento sin cursiva, negrita, citas ni cambios de escena. */
private fun DocumentModel.withoutStyles(): DocumentModel = mapPages { page ->
    page.copy(
        lines = page.lines.map { line ->
            line.copy(
                runs = line.runs.map { it.copy(isItalic = false, isBold = false) },
                block = LineBlock.NONE,
                sceneBreakBefore = false,
            )
        },
    )
}

/** Cómo se ve un trozo en los documentos de las propiedades. */
private enum class Look { ROMAN, ITALIC, BOLD }

private val PUNCTUATION = listOf("¿", "¡", "«", "»", "—", ",", ".", ";")

/** Palabras sin guion: un guion en una cursiva no es una mayúscula y estorbaría a la comprobación. */
private val PLAIN_WORDS = SpanishText.words.filter { it.all(Char::isLetter) }

/**
 * Lo que dice cada trozo según cómo se ve: la redonda, en minúsculas y con signos; la cursiva, en
 * mayúsculas; la negrita, en cifras. Con espacios y tabuladores de sobra delante, detrás y en medio, y a
 * veces solo espacios.
 */
private fun runText(
    r: Random,
    look: Look,
): String {
    if (r.nextInt(10) == 0) return " ".repeat(r.nextInt(1, 3))
    val words = List(r.nextInt(1, 4)) {
        when (look) {
            Look.ROMAN -> if (r.nextInt(5) == 0) PUNCTUATION.random(r) else PLAIN_WORDS.random(r)
            Look.ITALIC -> PLAIN_WORDS.random(r).uppercase()
            Look.BOLD -> List(r.nextInt(1, 5)) { ('0' + r.nextInt(10)) }.joinToString("")
        }
    }
    fun gap() = listOf("", " ", "  ", "\t").random(r)
    return gap() + words.joinToString("") { it + listOf(" ", "  ", " \t").random(r) }.trimEnd() + gap()
}

private fun styledLine(r: Random): TextLine {
    val runs = List(r.nextInt(1, 5)) {
        val look = Look.entries[r.nextInt(Look.entries.size)]
        TextRun(runText(r, look), isItalic = look == Look.ITALIC, isBold = look == Look.BOLD)
    }
    val roll = r.nextInt(10)
    val role = when {
        roll < 7 -> LineRole.BODY
        roll == 7 -> LineRole.HEADING
        roll == 8 -> LineRole.FOOTNOTE
        else -> LineRole.BIBLIOGRAPHY
    }
    return TextLine(
        runs = runs,
        role = role,
        breakAfter = LineBreak.entries[r.nextInt(LineBreak.entries.size)],
        headingLevel = if (role == LineRole.HEADING) r.nextInt(1, 4) else 0,
        block = if (r.nextInt(10) < 3) LineBlock.QUOTE else LineBlock.NONE,
        sceneBreakBefore = r.nextInt(100) < 15,
    )
}

/** Documentos de una a tres páginas, con geometría o sin ella, con todo mezclado. */
private val styledDocs: Arb<DocumentModel> = arbitrary { rs ->
    val r = rs.random
    val pages = List(r.nextInt(1, 4)) { index -> Page(index, 0f, 0f, List(r.nextInt(0, 11)) { styledLine(r) }) }
    DocumentModel(pages, DocMeta(hasGeometry = r.nextBoolean()))
}

/** Renglones con lo que tidy trata aparte: espacios y tabuladores, guiones blandos y otros blancos. */
private val rawLines: Arb<String> = arbitrary { rs ->
    val r = rs.random
    val pieces = listOf("a", "ñ", "Á", "z", ".", " ", " ", "\t", Char(0x00AD).toString(), Char(0x00A0).toString())
        .plus(Char(0x2003).toString())
    List(r.nextInt(0, 25)) { pieces.random(r) }.joinToString("")
}
