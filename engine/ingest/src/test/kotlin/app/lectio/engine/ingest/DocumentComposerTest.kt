package app.lectio.engine.ingest

import app.lectio.engine.ingest.testing.Docs
import app.lectio.engine.ingest.testing.Docs.line
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

class DocumentComposerTest : StringSpec({
    "las uniones de cada línea deciden el separador; sin decidir es fin de párrafo" {
        val doc = Docs.plain(
            "El cerebro humano puede" to LineBreak.SPACE,
            "procesar la concen-" to LineBreak.NONE,
            "tración visual." to LineBreak.PARAGRAPH,
            "Segundo párrafo" to LineBreak.UNDECIDED,
            "tercero." to LineBreak.UNDECIDED,
        )
        DocumentComposer.compose(doc).body shouldBe
            "El cerebro humano puede procesar la concen-tración visual.\nSegundo párrafo\ntercero."
    }

    "espacios de sobra fuera, líneas vacías como fin de párrafo" {
        val doc = Docs.plain(
            "  uno   dos\t tres  " to LineBreak.SPACE,
            "   " to LineBreak.SPACE,
            "cuatro" to LineBreak.PARAGRAPH,
        )
        DocumentComposer.compose(doc).body shouldBe "uno dos tres\ncuatro"
    }

    "un guion blando al final de una línea se escribe «-», y uno a mitad de línea se quita (docs/05 §1.4)" {
        // Con el limpiador de uniones apagado nadie más trata el guion blando que la normalización
        // deja a final de renglón: sin la composición, llegaba al cuerpo invisible y partía la palabra.
        val soft = Char(0x00AD)
        val doc = Docs.plain(
            "La pala$soft  " to LineBreak.SPACE,
            "bra es la uni${soft}dad del texto." to LineBreak.PARAGRAPH,
        )
        val body = DocumentComposer.compose(doc).body
        body shouldBe "La pala- bra es la unidad del texto."
        body.contains(soft) shouldBe false
    }

    "los títulos salen del cuerpo y marcan dónde empieza su sección" {
        val doc = Docs.doc(
            Docs.page(0).copy(
                lines = listOf(
                    line("CAPÍTULO 1", role = LineRole.HEADING, headingLevel = 1),
                    line("La memoria", role = LineRole.HEADING, headingLevel = 1),
                    line("Primer párrafo que sigue", breakAfter = LineBreak.SPACE),
                    line("en otra línea.", breakAfter = LineBreak.SPACE),
                    line("1.1 Sección", role = LineRole.HEADING, headingLevel = 2),
                    line("Otro párrafo."),
                ),
            ),
        )
        val composed = DocumentComposer.compose(doc)
        composed.body shouldBe "Primer párrafo que sigue en otra línea.\nOtro párrafo."
        composed.headings shouldContainExactly listOf(
            Heading("CAPÍTULO 1 La memoria", 1, 0),
            Heading("1.1 Sección", 2, composed.body.indexOf("Otro")),
        )
    }

    "sin geometría, dos títulos seguidos del mismo nivel son dos: «## A» y «## B» de un Markdown" {
        fun heading(text: String) = TextLine(listOf(TextRun(text)), role = LineRole.HEADING, headingLevel = 2)
        val markdown = DocumentModel(
            pages = listOf(
                Page(
                    0,
                    0f,
                    0f,
                    listOf(
                        heading("A"),
                        heading("B"),
                        TextLine(listOf(TextRun("Texto de B.")), breakAfter = LineBreak.PARAGRAPH),
                        heading("C"),
                    ),
                ),
            ),
            meta = DocMeta(hasGeometry = false),
        )
        val composed = DocumentComposer.compose(markdown)
        composed.body shouldBe "Texto de B."
        composed.headings shouldContainExactly listOf(
            Heading("A", 2, 0),
            Heading("B", 2, 0),
            Heading("C", 2, composed.body.length),
        )
        // los dos títulos caen en el mismo punto del cuerpo y el editor los conserva como dos líneas
        EditableText.from(composed).lines() shouldContainExactly listOf("## A", "## B", "Texto de B.", "## C")

        // las mismas líneas en un PDF son un título de dos líneas
        DocumentComposer.compose(markdown.copy(meta = DocMeta(hasGeometry = true))).headings shouldContainExactly
            listOf(Heading("A B", 2, 0), Heading("C", 2, "Texto de B.".length))
    }

    "un título al final apunta al final del cuerpo" {
        val doc = Docs.doc(
            Docs.page(
                0,
            ).copy(lines = listOf(line("Texto."), line("Apéndice", role = LineRole.HEADING, headingLevel = 1))),
        )
        val composed = DocumentComposer.compose(doc)
        composed.headings.single().bodyOffset shouldBe composed.body.length
    }

    "las notas y la bibliografía se apartan sin cortar el flujo entre páginas" {
        val doc = Docs.doc(
            Docs.page(0).copy(
                lines = listOf(
                    line("Una frase que sigue", breakAfter = LineBreak.SPACE),
                    line("1 Nota al pie que se", role = LineRole.FOOTNOTE, breakAfter = LineBreak.SPACE),
                    line("alarga.", role = LineRole.FOOTNOTE, breakAfter = LineBreak.PARAGRAPH),
                    line("2 Otra nota.", role = LineRole.FOOTNOTE),
                ),
            ),
            Docs.page(1).copy(
                lines = listOf(
                    line("en la página siguiente."),
                    line("García, J. (1998). Título.", role = LineRole.BIBLIOGRAPHY, breakAfter = LineBreak.PARAGRAPH),
                    line("Pérez, A. (2004). Otro.", role = LineRole.BIBLIOGRAPHY),
                ),
            ),
        )
        val composed = DocumentComposer.compose(doc)
        composed.body shouldBe "Una frase que sigue en la página siguiente."
        composed.footnotes shouldContainExactly listOf("1 Nota al pie que se alarga.", "2 Otra nota.")
        composed.bibliography shouldContainExactly listOf("García, J. (1998). Título.", "Pérez, A. (2004). Otro.")
    }

    "un documento vacío da un texto vacío" {
        val composed = DocumentComposer.compose(DocumentModel(emptyList()))
        composed.body shouldBe ""
        composed.headings.shouldBeEmpty()
        composed.footnotes.shouldBeEmpty()
    }

    "la línea toma sus medidas del trozo con más letras, no de una llamada volada" {
        val l = TextLine(
            listOf(
                TextRun("la memoria", x = 50f, y = 100f, width = 50f, height = 11f, fontSize = 11f),
                TextRun("12", x = 100f, y = 96f, width = 6f, height = 7f, fontSize = 7f),
                TextRun(" de trabajo", x = 106f, y = 100f, width = 55f, height = 11f, fontSize = 11f, isBold = true),
            ),
        )
        l.text shouldBe "la memoria12 de trabajo"
        l.y shouldBe 100f
        l.fontSize shouldBe 11f
        l.right shouldBe 161f
        l.isBold shouldBe false
        l.withText("otra").runs.single().width shouldBe 111f
    }

    "editar el texto y volver no cambia el cuerpo ni los títulos (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(minWords = 10, maxWords = 120), Arb.int(0..4)) {
                text,
                headingCount,
            ->
            val paragraphs = text.lines().map(DocumentComposer::tidy).filter { it.isNotEmpty() && !it.startsWith("#") }
            val body = paragraphs.joinToString("\n")
            val starts = paragraphs.runningFold(0) { acc, p -> acc + p.length + 1 }.dropLast(1)
            val headings = (0 until headingCount).map { k ->
                val at = if (starts.isEmpty()) 0 else starts[(k * 7) % starts.size]
                Heading("Título $k", level = 1 + k % 3, bodyOffset = at)
            }.sortedBy { it.bodyOffset }
            val composed = ComposedText(body, headings)
            val back = EditableText.parse(EditableText.from(composed))
            back.body shouldBe composed.body
            back.headings shouldBe composed.headings
        }
    }

    "el editor lee los títulos por sus almohadillas y descarta las líneas vacías" {
        val parsed = EditableText.parse("# Uno\n\nPrimer párrafo.\n## Dos\nSegundo.\n\n# Tres")
        parsed.body shouldBe "Primer párrafo.\nSegundo."
        parsed.headings shouldContainExactly listOf(
            Heading("Uno", 1, 0),
            Heading("Dos", 2, "Primer párrafo.\n".length),
            Heading("Tres", 1, parsed.body.length),
        )
    }
})

class CleaningPipelineTest : StringSpec({
    val upper = object : TextCleaner {
        override val id = "upper"

        override fun clean(doc: DocumentModel) = CleanResult(
            doc.mapPages { p -> p.copy(lines = p.lines.map { it.withText(it.text.uppercase()) }) },
            changed = listOf(ChangedSpan(id, "k", 0, "a", "A", confidence = 0.5, applied = false)),
        )
    }
    val drop = object : TextCleaner {
        override val id = "drop"

        override fun clean(doc: DocumentModel) = CleanResult(
            doc.mapPages { p -> p.copy(lines = p.lines.drop(1)) },
            removed = doc.pages.map { RemovedSpan(id, it.index, it.lines.first().text) },
        )
    }

    "cada ejecución parte del extraído y se salta los apagados" {
        val pipeline = CleaningPipeline(listOf(upper, drop))
        val extracted = Docs.doc(Docs.page(3, "cabecera", "cuerpo"))

        val all = pipeline.run(extracted)
        all.cleaned.allLines().map { it.text }.toList() shouldContainExactly listOf("CUERPO")
        all.step("drop")!!.result!!.removed.single().text shouldBe "CABECERA"
        all.step("drop")!!.result!!.affected shouldBe 1
        all.pendingChanges.single().key shouldBe "k"

        val withoutUpper = pipeline.run(extracted, disabled = setOf("upper"))
        withoutUpper.cleaned.allLines().map { it.text }.toList() shouldContainExactly listOf("cuerpo")
        withoutUpper.step("upper")!!.enabled shouldBe false
        withoutUpper.pendingChanges.shouldBeEmpty()
    }

    "el orden de aplicación reordena las columnas antes de unir nada" {
        CleanerIds.ORDER.indexOf(CleanerIds.COLUMNS) shouldBe CleanerIds.ORDER.indexOf(CleanerIds.PAGE_NUMBERS) + 1
        (CleanerIds.ORDER.indexOf(CleanerIds.FOOTNOTES) < CleanerIds.ORDER.indexOf(CleanerIds.HYPHENATION)) shouldBe
            true
        (CleanerIds.ORDER.indexOf(CleanerIds.HEADINGS) < CleanerIds.ORDER.indexOf(CleanerIds.BIBLIOGRAPHY)) shouldBe
            true
        CleanerIds.ORDER.last() shouldBe CleanerIds.PARAGRAPHS
        CleanerIds.ORDER.toSet().size shouldBe CleanerIds.ORDER.size
    }
})
