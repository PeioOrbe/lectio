package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.DocumentComposer
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.LineRole
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.TextLine
import app.lectio.engine.ingest.TextRun
import app.lectio.engine.ingest.testing.Docs
import app.lectio.engine.ingest.testing.Docs.line
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll

class FootnoteCleanerTest : StringSpec({
    val cleaner = FootnoteCleaner()
    val noteSize = 8f

    /** Prosa de cuerpo a 11 pt en la mitad superior de la página: da la fuente modal. */
    val prose = ProsePages.column(
        ProsePages.paragraphs(
            "La lectura rápida no consiste en mover los ojos más deprisa. El cerebro humano puede " +
                "procesar información visual con enorme rapidez cuando la atención está dirigida, y la " +
                "comprensión depende de la memoria de trabajo más que de la velocidad de los ojos.",
        ),
    )

    /** Una línea de cuerpo con una llamada volada de verdad: más pequeña y más alta. */
    fun withCall(
        before: String,
        call: String,
        after: String,
        callSize: Float = 7f,
        raise: Float = 4f,
    ): TextLine {
        val w = Docs.CHAR_WIDTH
        val y = 250f
        val x2 = Docs.LEFT + before.length * w
        val x3 = x2 + call.length * w * callSize / Docs.BODY_SIZE
        return TextLine(
            listOf(
                TextRun(before, Docs.LEFT, y, before.length * w, Docs.BODY_SIZE, Docs.BODY_SIZE, "Times-Roman"),
                TextRun(
                    call,
                    x2,
                    y - raise,
                    call.length * w * callSize / Docs.BODY_SIZE,
                    callSize,
                    callSize,
                    "Times-Roman",
                ),
                TextRun(after, x3, y, after.length * w, Docs.BODY_SIZE, Docs.BODY_SIZE, "Times-Roman"),
            ),
        )
    }

    "notas con continuación en el tercio inferior, y la llamada del cuerpo fuera" {
        val called = withCall("La memoria de trabajo", "12", " sostiene la lectura.")
        val notes = listOf(
            line("12 Véase García (1998), p. 23, para una", y = 480f, fontSize = noteSize),
            line("discusión más amplia del modelo.", y = 490f, fontSize = noteSize),
            line("13 Sobre la atención sostenida.", y = 500f, fontSize = noteSize),
        )
        val result = cleaner.clean(Docs.doc(ProsePages.page(0, prose + called + notes)))
        val lines = result.doc.pages.single().lines

        lines.takeLast(3).map { it.role } shouldBe List(3) { LineRole.FOOTNOTE }
        lines.takeLast(3).map { it.breakAfter } shouldContainExactly
            listOf(LineBreak.SPACE, LineBreak.PARAGRAPH, LineBreak.PARAGRAPH)
        lines[prose.size].text shouldBe "La memoria de trabajo sostiene la lectura."
        lines.take(prose.size) shouldContainExactly prose
        result.removed.map { it.text } shouldContainExactly listOf(
            "12 Véase García (1998), p. 23, para una discusión más amplia del modelo.",
            "13 Sobre la atención sostenida.",
            "12",
        )
        result.affected shouldBe 3

        val composed = DocumentComposer.compose(result.doc)
        composed.footnotes shouldContainExactly result.removed.take(2).map { it.text }
        composed.body.contains("12") shouldBe false
    }

    "lo que no es nota se queda en el cuerpo" {
        val lines = prose + listOf(
            // pequeña pero arriba
            line("1 Una nota fuera de sitio", y = 200f, fontSize = noteSize),
            // del tamaño del cuerpo, abajo y con cifra: prosa
            line("1998 fue el año del experimento.", y = 440f),
            // pequeña y abajo, sin marca y sin nota abierta: un pie de figura
            line("Figura 3. Fijaciones por renglón.", y = 470f, fontSize = 9f),
        )
        val result = cleaner.clean(Docs.doc(ProsePages.page(0, lines)))
        result.doc.pages.single().lines.map { it.role }.distinct() shouldContainExactly listOf(LineRole.BODY)
        result.removed.shouldBeEmpty()
    }

    "una nota sin punto final sigue en la página siguiente" {
        val p0 = ProsePages.page(0, prose + line("1 Una nota larga que sigue en la", y = 500f, fontSize = noteSize))
        val p1 = ProsePages.page(
            1,
            prose + listOf(
                line("página siguiente y acaba aquí.", y = 480f, fontSize = noteSize),
                line("† Otra nota con símbolo.", y = 490f, fontSize = noteSize),
            ),
        )
        val result = cleaner.clean(Docs.doc(p0, p1))

        result.doc.pages[0].lines.last().breakAfter shouldBe LineBreak.SPACE
        result.doc.pages[1].lines.takeLast(2).map { it.role } shouldBe List(2) { LineRole.FOOTNOTE }
        DocumentComposer.compose(result.doc).footnotes shouldContainExactly listOf(
            "1 Una nota larga que sigue en la página siguiente y acaba aquí.",
            "† Otra nota con símbolo.",
        )
        result.removed.map { it.pageIndex } shouldContainExactly listOf(0, 1)
    }

    "una nota que acaba en punto no se lleva las líneas pequeñas de la página siguiente" {
        val p0 = ProsePages.page(0, prose + line("1 Una nota corta.", y = 500f, fontSize = noteSize))
        val p1 = ProsePages.page(1, prose + line("Figura 2. Un pie de figura.", y = 480f, fontSize = noteSize))
        val result = cleaner.clean(Docs.doc(p0, p1))
        result.doc.pages[1].lines.last().role shouldBe LineRole.BODY
    }

    "llamadas voladas por geometría: se quitan las pegadas a una palabra" {
        listOf(
            withCall("palabra", "12", " de trabajo") to "palabra de trabajo",
            withCall("palabra", "3 ", "sigue") to "palabra sigue",
            withCall("la lectura.", "*", " Después") to "la lectura. Después",
            withCall("la memoria", "1,2", " sostiene") to "la memoria sostiene",
            // exponente de una cifra, del tamaño del cuerpo, sin elevar, o una unidad: se quedan
            withCall("10", "6", " neuronas") to "106 neuronas",
            withCall("palabra", "12", " de", callSize = Docs.BODY_SIZE) to "palabra12 de",
            withCall("palabra", "12", " de", raise = 0f) to "palabra12 de",
            withCall("5 km", "2", " de bosque") to "5 km2 de bosque",
        ).forAll { (l, expected) ->
            cleaner.clean(Docs.doc(ProsePages.page(0, prose + l))).doc.pages.single().lines.last().text shouldBe
                expected
        }
    }

    "volados de Unicode pegados a una palabra, también sin geometría" {
        listOf(
            "la memoria¹ de trabajo.²" to "la memoria de trabajo.",
            "según García,¹⁴ la atención" to "según García, la atención",
            "en él² se ve" to "en él se ve",
            "unos 10⁶ neuronas" to "unos 10⁶ neuronas",
            "5 m² de superficie" to "5 m² de superficie",
            "¹ al principio" to "¹ al principio",
        ).forAll { (before, after) ->
            val plain = Docs.plain(before to LineBreak.PARAGRAPH)
            cleaner.clean(plain).doc.pages.single().lines.single().text shouldBe after
            cleaner.clean(Docs.doc(ProsePages.page(0, prose + line(before, y = 250f))))
                .doc.pages.single().lines.last().text shouldBe after
        }
    }

    "sin geometría no hay notas, solo volados de Unicode" {
        val plain = Docs.plain(
            "La memoria¹ de trabajo." to LineBreak.PARAGRAPH,
            "1 Parece una nota." to LineBreak.PARAGRAPH,
        )
        val result = cleaner.clean(plain)
        result.doc.pages.single().lines.map { it.text } shouldContainExactly
            listOf("La memoria de trabajo.", "1 Parece una nota.")
        result.doc.pages.single().lines.map { it.role }.distinct() shouldContainExactly listOf(LineRole.BODY)
        result.removed.map { it.text } shouldContainExactly listOf("¹")
        cleaner.id shouldBe CleanerIds.FOOTNOTES
    }

    "la configuración rechaza valores sin sentido" {
        runCatching { FootnoteConfig(lowerFraction = 1.5f) }.isFailure shouldBe true
        runCatching { FootnoteConfig(maxSizeRatio = 0f) }.isFailure shouldBe true
    }

    "solo aparta notas y quita llamadas: ninguna línea se pierde ni se repite (propiedad)" {
        checkAll(SpanishText.config, pagesWithNotes()) { sample ->
            val result = cleaner.clean(Docs.doc(sample.page))
            val lines = result.doc.pages.single().lines
            lines.size shouldBe sample.page.lines.size
            lines.map { it.role } shouldContainExactly sample.roles
            lines.map { it.text } shouldContainExactly sample.texts
            result.removed.size shouldBe sample.notes.size + sample.calls
            DocumentComposer.compose(result.doc).footnotes shouldContainExactly sample.notes
        }
    }
})

/** Una página con prosa, llamadas voladas y notas, y lo que el limpiador tiene que dejar. */
private data class NoteSample(
    val page: Page,
    val roles: List<LineRole>,
    val texts: List<String>,
    val notes: List<String>,
    val calls: Int,
)

/** Una palabra que acaba en letra y va seguida de espacio, signo o final: donde va una llamada. */
private val WORD_END = Regex("\\p{L}(?=[\\s,.;:!?»)]|$)")

private fun pagesWithNotes(): Arb<NoteSample> = arbitrary { rs ->
    val random = rs.random
    val text = SpanishText.text(minWords = 80, maxWords = 300).sample(rs).value
    val body = ProsePages.column(ProsePages.paragraphs(text), maxLines = 24).toMutableList()
    var calls = 0
    repeat(random.nextInt(0, 6)) {
        val k = random.nextInt(body.size)
        val l = body[k]
        val ends = WORD_END.findAll(l.text).map { it.range.last + 1 }.toList()
        if (l.runs.size == 1 && ends.isNotEmpty()) {
            val at = ends[random.nextInt(ends.size)]
            // del 4 en adelante: un 2 o un 3 detrás de «de» o «la» se toma por unidad (m², km³)
            val call = random.nextInt(4, 40).toString()
            val run = l.runs.single()
            val x2 = run.x + at * Docs.CHAR_WIDTH
            body[k] = l.copy(
                runs = listOf(
                    run.copy(text = l.text.substring(0, at), width = at * Docs.CHAR_WIDTH),
                    TextRun(call, x2, run.y - 4f, 6f, 7f, 7f, "Times-Roman"),
                    run.copy(text = l.text.substring(at), x = x2 + 6f, width = (l.text.length - at) * Docs.CHAR_WIDTH),
                ),
            )
            calls++
        }
    }
    val expectedBody = body.map { l ->
        l.runs.filterIndexed { i, _ -> l.runs.size == 1 || i != 1 }.joinToString("") { it.text }
    }
    val noteLines = ArrayList<TextLine>()
    val notes = ArrayList<String>()
    var y = 470f
    repeat(random.nextInt(0, 4)) { n ->
        val first = "${n + 1} " + List(random.nextInt(2, 7)) { SpanishText.words.random(random) }.joinToString(" ")
        val parts = mutableListOf(first)
        if (random.nextBoolean()) {
            parts +=
                List(random.nextInt(1, 6)) { SpanishText.words.random(random) }.joinToString(" ")
        }
        parts[parts.lastIndex] = parts.last() + "."
        parts.forEach { t ->
            noteLines += line(t, y = y, fontSize = 8f)
            y += 10f
        }
        notes += parts.joinToString(" ")
    }
    NoteSample(
        page = ProsePages.page(0, body + noteLines),
        roles = List(body.size) { LineRole.BODY } + List(noteLines.size) { LineRole.FOOTNOTE },
        texts = expectedBody + noteLines.map { it.text },
        notes = notes,
        calls = calls,
    )
}
