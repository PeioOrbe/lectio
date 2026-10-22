package app.lectio.engine.ingest.cleaners

import app.lectio.core.model.StyleKind
import app.lectio.core.model.StyleSpan
import app.lectio.engine.ingest.CleaningPipeline
import app.lectio.engine.ingest.DocMeta
import app.lectio.engine.ingest.DocumentComposer
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineBlock
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.LineRole
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.TextCleaner
import app.lectio.engine.ingest.TextLine
import app.lectio.engine.ingest.TextRun
import app.lectio.engine.ingest.testing.Docs
import app.lectio.engine.ingest.testing.Docs.line
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

/**
 * La cursiva, el bloque y el cambio de escena de la fase 11 (G598) atraviesan la cadena de limpiadores:
 * ningún limpiador los pierde al reescribir un trozo o al cambiar el papel de una línea, el que quita una
 * línea pasa su cambio de escena a la siguiente, y la unión de palabras y la reconstrucción de párrafos no
 * unen a través de un cambio de escena o de bloque.
 */
class StyleFlagsTest : StringSpec({
    val lexicon = HyphenLexicon { it in setOf("concentración", "la", "visual") }
    val plausibility = SyllablePlausibility { false }

    fun chain(): List<TextCleaner> = listOf(
        NormalizeCleaner(),
        RepeatedHeaderFooterCleaner(),
        PageNumberCleaner(),
        ColumnCleaner(),
        FootnoteCleaner(),
        HeadingCleaner(),
        BibliographyCleaner(),
        HyphenationCleaner(lexicon, plausibility),
        ParagraphCleaner(),
    )

    fun run(
        text: String,
        italic: Boolean = false,
    ) = TextRun(text, isItalic = italic)

    fun plain(vararg lines: TextLine) =
        DocumentModel(listOf(Page(0, 0f, 0f, lines.toList())), DocMeta(hasGeometry = false))

    "cada limpiador y la cadena entera conservan la cursiva, la negrita, el bloque y la escena (propiedad)" {
        val pages = Arb.bind(ProsePages.singleColumn, ProsePages.twoColumns, Arb.int(0..10_000)) { one, two, seed ->
            Triple(one, two.first, seed)
        }
        checkAll(PropTestConfig(iterations = 40), pages) { (one, two, seed) ->
            val flags = Flags(seed)
            val doc = DocumentModel(listOf(one, two.copy(index = 1))).let(flags::applyTo)
            (chain().map { it.clean(doc).doc } + CleaningPipeline(chain()).run(doc).cleaned).forAll { cleaned ->
                cleaned.allLines().toList().forAll(flags::check)
            }
        }
    }

    "la normalización conserva la cursiva de cada trozo aunque una tilde pase al anterior" {
        val tilde = Char(0x0303)
        val ligature = Char(0xFB01)
        val doc = plain(
            TextLine(
                listOf(run("El nin"), run("${tilde}o ", italic = true), run("${ligature}rme", italic = true)),
                block = LineBlock.QUOTE,
                sceneBreakBefore = true,
            ),
        )
        val normalized = NormalizeCleaner().clean(doc).doc.allLines().single()
        normalized.text shouldBe "El niño firme"
        normalized.runs.map { it.text to it.isItalic } shouldContainExactly
            listOf("El niñ" to false, "o " to true, "firme" to true)
        normalized.block shouldBe LineBlock.QUOTE
        normalized.sceneBreakBefore shouldBe true
    }

    "quitar una llamada conserva la cursiva de sus trozos; las notas apartadas conservan su escena y su bloque" {
        val unicode = plain(
            TextLine(listOf(run("La memoria¹ ", italic = true), run("sigue.")), sceneBreakBefore = true),
        )
        val stripped = FootnoteCleaner().clean(unicode).doc.allLines().single()
        stripped.text shouldBe "La memoria sigue."
        stripped.runs.map { it.isItalic } shouldContainExactly listOf(true, false)
        stripped.sceneBreakBefore shouldBe true

        val prose = ProsePages.column(
            ProsePages.paragraphs(
                "La lectura rápida no consiste en mover los ojos más deprisa. El cerebro humano puede procesar " +
                    "información visual con enorme rapidez cuando la atención está dirigida.",
            ),
        )
        val notes = listOf(
            line("12 Véase García (1998), p. 23.", y = 480f, fontSize = 8f).copy(sceneBreakBefore = true),
            line("13 Sobre la atención.", y = 490f, fontSize = 8f).copy(block = LineBlock.QUOTE),
        )
        val marked = FootnoteCleaner().clean(Docs.doc(ProsePages.page(0, prose + notes))).doc.pages.single().lines
        marked.takeLast(2).map { Triple(it.role, it.sceneBreakBefore, it.block) } shouldContainExactly listOf(
            Triple(LineRole.FOOTNOTE, true, LineBlock.NONE),
            Triple(LineRole.FOOTNOTE, false, LineBlock.QUOTE),
        )
    }

    "una palabra cortada en cursiva se une en cursiva y da un solo tramo" {
        val doc = plain(
            TextLine(listOf(run("Mide la "), run("concen-", italic = true)), breakAfter = LineBreak.UNDECIDED),
            TextLine(listOf(run("tración", italic = true), run(" visual.")), breakAfter = LineBreak.PARAGRAPH),
        )
        val joined = HyphenationCleaner(lexicon, plausibility).clean(doc).doc
        joined.allLines().first().runs.map { it.text to it.isItalic } shouldContainExactly
            listOf("Mide la " to false, "concen" to true)
        val composed = DocumentComposer.compose(joined)
        composed.body shouldBe "Mide la concentración visual."
        composed.styles.spans shouldContainExactly listOf(StyleSpan(StyleKind.ITALIC, 8, 21))
    }

    "no se une una palabra a través de un cambio de escena ni del paso a una cita" {
        listOf(
            TextLine(listOf(run("tración visual.")), sceneBreakBefore = true),
            TextLine(listOf(run("tración visual.")), block = LineBlock.QUOTE),
        ).forAll { next ->
            val doc = plain(TextLine(listOf(run("Mide la concen-"))), next)
            val result = HyphenationCleaner(lexicon, plausibility).clean(doc)
            result.changed.shouldBeEmpty()
            result.doc shouldBeSameInstanceAs doc
        }
        // sin la marca, el mismo par se une: lo que lo impide es el cambio
        val control = plain(TextLine(listOf(run("Mide la concen-"))), TextLine(listOf(run("tración visual."))))
        DocumentComposer.compose(HyphenationCleaner(lexicon, plausibility).clean(control).doc).body shouldBe
            "Mide la concentración visual."
    }

    "un cambio de escena o de bloque es fin de párrafo aunque la frase siga" {
        val texts = listOf(
            "El cerebro humano puede procesar la información visual con",
            "enorme rapidez. La atención sostenida retiene lo leído.",
            "Después la lectura sigue su curso sin detenerse, etc.",
            "y sin cansarse.",
            "«¿Y ahora qué?»",
            "Otro párrafo",
            "Último.",
        )

        fun breaks(
            scene: Int = -1,
            quoted: Set<Int> = emptySet(),
        ): List<LineBreak> {
            val lines = texts.mapIndexed { i, t ->
                TextLine(
                    listOf(run(t)),
                    breakAfter = if (i == 5) LineBreak.PARAGRAPH else LineBreak.UNDECIDED,
                    block = if (i in quoted) LineBlock.QUOTE else LineBlock.NONE,
                    sceneBreakBefore = i == scene,
                )
            }
            return ParagraphCleaner().clean(plain(*lines.toTypedArray())).doc.allLines().map { it.breakAfter }.toList()
        }
        val space = LineBreak.SPACE
        val paragraph = LineBreak.PARAGRAPH
        // el de ParagraphCleanerTest, sin marcas
        breaks() shouldContainExactly listOf(space, space, space, paragraph, paragraph, paragraph, paragraph)
        breaks(scene = 1) shouldContainExactly
            listOf(paragraph, space, space, paragraph, paragraph, paragraph, paragraph)
        breaks(quoted = setOf(2, 3)) shouldContainExactly
            listOf(space, paragraph, space, paragraph, paragraph, paragraph, paragraph)
    }

    "el flujo dice dónde corta un cambio de escena, también el de una línea apartada, y un cambio de bloque" {
        val doc = plain(
            TextLine(listOf(run("uno"))),
            TextLine(listOf(run("1 Nota")), role = LineRole.FOOTNOTE, sceneBreakBefore = true),
            TextLine(listOf(run("dos"))),
            TextLine(listOf(run("tres")), sceneBreakBefore = true),
            TextLine(listOf(run("cuatro")), block = LineBlock.QUOTE),
            TextLine(listOf(run("cinco")), block = LineBlock.QUOTE),
            TextLine(listOf(run("seis"))),
        )
        val flow = BodyFlow.of(doc)
        (0 until flow.size).map { flow.boundaryAfter(it) } shouldContainExactly
            listOf(true, true, true, false, true, false)
        (0 until flow.size).map { flow.headingAfter(it) } shouldContainExactly List(6) { false }
        // en el flujo de las notas no corta nada
        BodyFlow.of(doc, LineRole.FOOTNOTE).boundaryAfter(0) shouldBe false
    }

    "un título o una entrada de bibliografía marcados conservan su escena, que la composición pasa al cuerpo" {
        val doc = plain(
            TextLine(listOf(run("Primer párrafo.")), breakAfter = LineBreak.PARAGRAPH),
            TextLine(listOf(run("CAPÍTULO 3")), breakAfter = LineBreak.PARAGRAPH, sceneBreakBefore = true),
            TextLine(listOf(run("Segundo párrafo.")), breakAfter = LineBreak.PARAGRAPH),
        )
        val titled = HeadingCleaner().clean(doc).doc
        titled.allLines().toList()[1].let {
            it.role shouldBe LineRole.HEADING
            it.sceneBreakBefore shouldBe true
        }
        val composed = DocumentComposer.compose(titled)
        val at = composed.body.indexOf("Segundo")
        composed.styles.spans shouldContainExactly listOf(StyleSpan(StyleKind.SCENE_BREAK, at, at))
        composed.headings.single().bodyOffset shouldBe at

        val references = plain(
            TextLine(listOf(run("Referencias")), role = LineRole.HEADING, headingLevel = 1),
            TextLine(
                listOf(run("García, J. (1998). ", italic = true), run("La memoria de trabajo")),
                breakAfter = LineBreak.SPACE,
            ),
            TextLine(
                listOf(run("y la lectura. Madrid: Cátedra.")),
                breakAfter = LineBreak.PARAGRAPH,
                block = LineBlock.QUOTE,
            ),
            TextLine(
                listOf(run("Pérez, A. (2004). Leer deprisa: mitos y datos. Barcelona: Ariel.")),
                breakAfter = LineBreak.PARAGRAPH,
                sceneBreakBefore = true,
            ),
            TextLine(listOf(run("Núñez, M. (2011). La atención. Bilbao: Desclée."))),
            TextLine(listOf(run("Olaizola, K. (2020). Leer en euskera. Donostia: Elkar."))),
        )
        val lines = BibliographyCleaner().clean(references).doc.allLines().toList()
        lines.map { it.role }.distinct() shouldContainExactly listOf(LineRole.BIBLIOGRAPHY)
        lines[1].runs.map { it.isItalic } shouldContainExactly listOf(true, false)
        lines.drop(1).map { it.block to it.sceneBreakBefore } shouldContainExactly listOf(
            LineBlock.NONE to false,
            LineBlock.QUOTE to false,
            LineBlock.NONE to true,
            LineBlock.NONE to false,
            LineBlock.NONE to false,
        )
    }

    "un encabezado quitado pasa su cambio de escena a la siguiente línea que se queda, aunque esté en otra página" {
        val header = "LA MEMORIA DE TRABAJO"
        val footer = "Revista de Psicología, 2024"
        val pages = (0..3).map { Book.page(it, header = header, footer = footer) }
        // el pie de la 1 lleva la marca: la página 2 empieza por su encabezado, que también se va
        val marked = pages.mapIndexed { i, page -> if (i == 1) page.flagging(footer) else page }
        val cleaned = RepeatedHeaderFooterCleaner().clean(DocumentModel(marked)).doc
        cleaned.pages.map { page -> page.lines.map { it.text } } shouldBe List(4) { Book.body }
        cleaned.pages.map { page -> page.lines.map { it.sceneBreakBefore } } shouldContainExactly
            listOf(listOf(false, false), listOf(false, false), listOf(true, false), listOf(false, false))
    }

    "un número de página quitado pasa su cambio de escena a la siguiente línea que se queda" {
        val pages = (20..23).map { Book.page(it, footer = "${it + 1}") }
        val marked = pages.mapIndexed { i, page -> if (i == 1) page.flagging("22") else page }
        val cleaned = PageNumberCleaner().clean(DocumentModel(marked)).doc
        cleaned.pages.map { page -> page.lines.map { it.sceneBreakBefore } } shouldContainExactly
            listOf(listOf(false, false), listOf(false, false), listOf(true, false), listOf(false, false))
    }

    "quitar líneas: sin nada que quitar es el mismo documento, y una marca en lo último se pierde" {
        val doc = Docs.doc(Docs.page(0, "uno", "dos"), Docs.page(1, "tres"))
        withoutLines(doc) { _, _ -> false } shouldBeSameInstanceAs doc

        val flagged = doc.mapPages { page -> page.copy(lines = page.lines.map { it.copy(sceneBreakBefore = true) }) }
        val lastOut = withoutLines(flagged) { p, i -> p == 1 && i == 0 }
        lastOut.pages.map { page -> page.lines.map { it.text } } shouldContainExactly
            listOf(listOf("uno", "dos"), emptyList())
        lastOut.pages[0] shouldBeSameInstanceAs flagged.pages[0]

        // una línea que ya lleva la marca no la duplica ni la pierde
        val first = withoutLines(flagged) { p, i -> p == 0 && i == 0 }
        first.pages[0].lines.map { it.text to it.sceneBreakBefore } shouldContainExactly listOf("dos" to true)
    }
})

/** La página con la marca de cambio de escena en sus líneas que dicen [text]. */
private fun Page.flagging(text: String): Page =
    copy(lines = lines.map { if (it.text == text) it.copy(sceneBreakBefore = true) else it })

/**
 * Cursiva, negrita, bloque y escena repartidos por la posición de cada línea: como los limpiadores no mueven
 * ni el margen ni la línea base de una línea que se queda, lo que lleva una línea a la salida se puede
 * comprobar sin emparejarla con la de la entrada.
 */
private class Flags(private val seed: Int) {
    private fun hash(line: TextLine): Int = (line.x.toInt() * 31 + line.y.toInt() * 17 + seed) and Int.MAX_VALUE

    private fun italic(line: TextLine) = hash(line) % 3 == 0

    private fun bold(line: TextLine) = hash(line) % 4 == 1

    private fun block(line: TextLine) = if (hash(line) % 5 == 2) LineBlock.QUOTE else LineBlock.NONE

    private fun scene(line: TextLine) = hash(line) % 7 == 3

    fun applyTo(doc: DocumentModel): DocumentModel = doc.mapPages { page ->
        page.copy(
            lines = page.lines.map { line ->
                line.copy(
                    runs = line.runs.map { it.copy(isItalic = italic(line), isBold = bold(line)) },
                    block = block(line),
                    sceneBreakBefore = scene(line),
                )
            },
        )
    }

    fun check(line: TextLine) {
        line.runs.forAll {
            it.isItalic shouldBe italic(line)
            it.isBold shouldBe bold(line)
        }
        line.block shouldBe block(line)
        line.sceneBreakBefore shouldBe scene(line)
    }
}
