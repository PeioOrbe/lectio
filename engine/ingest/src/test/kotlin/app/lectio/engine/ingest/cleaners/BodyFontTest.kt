package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.DocumentModel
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
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import io.kotest.property.checkAll

class BodyFontTest : StringSpec({
    fun rows(
        count: Int,
        size: Float,
        leading: Float,
        top: Float = Docs.FIRST_BASELINE,
        text: String = "la memoria de trabajo sostiene la lectura",
    ): List<TextLine> = (0 until count).map { r -> line(text, y = top + r * leading, fontSize = size) }

    fun page(
        index: Int,
        lines: List<TextLine>,
    ): Page = ProsePages.page(index, lines)

    "el tamaño modal pesa por caracteres, no por líneas" {
        // diez líneas cortas en 9 pt contra cuatro largas en 11 pt: ganan las de más letras
        val short = rows(10, 9f, 12f, text = "nota")
        val long = rows(4, 11f, 14f, top = 300f)
        BodyFont.of(Docs.doc(page(0, short + long))).size shouldBe 11f
    }

    "solo cuentan las líneas de cuerpo: las notas ya apartadas no desvían la moda" {
        val notes = rows(20, 8f, 10f).map { it.copy(role = LineRole.FOOTNOTE) }
        val body = rows(5, 11f, 14f, top = 300f)
        BodyFont.of(Docs.doc(page(0, notes + body))).size shouldBe 11f
    }

    "el ruido de redondeo del extractor cae en la misma cubeta" {
        val lines = listOf(10.98f, 11.02f, 11.1f, 10.9f).mapIndexed { r, s ->
            line("renglón $r", y = 60f + r * 14f, fontSize = s)
        }
        BodyFont.of(Docs.doc(page(0, lines))).size shouldBe 11f
    }

    "el interlineado modal por página, y el del documento donde no hay medida" {
        val doc = DocumentModel(
            listOf(
                page(0, rows(10, 11f, 14f)),
                page(1, rows(10, 11f, 13f)),
                // solo títulos: sin medida propia
                page(2, rows(3, 18f, 30f)),
            ),
        )
        val font = BodyFont.of(doc)
        font.leadingOn(0) shouldBe 14f
        font.leadingOn(1) shouldBe 13f
        font.leadingOn(2) shouldBe font.leading
        font.leading shouldBe 13f // empate de nueve contra nueve: el menor
    }

    "los saltos de columna y los renglones partidos no son interlineado" {
        val left = rows(12, 11f, 14f)
        val right = rows(12, 11f, 14f).map { l -> l.copy(runs = l.runs.map { it.copy(x = 220f) }) }
        val interleaved = (left + right).sortedWith(compareBy({ it.y }, { it.x }))
        BodyFont.of(Docs.doc(page(0, interleaved))).leadingOn(0) shouldBe 14f
        BodyFont.of(Docs.doc(page(0, left + right))).leadingOn(0) shouldBe 14f
    }

    "sin geometría, sin cuerpo o con una sola línea" {
        BodyFont.of(Docs.plain("texto" to LineBreak.PARAGRAPH)) shouldBe BodyFont.NONE
        BodyFont.of(DocumentModel(emptyList())) shouldBe BodyFont.NONE
        val single = BodyFont.of(Docs.doc(page(0, rows(1, 10f, 14f))))
        single.size shouldBe 10f
        single.leading shouldBe (12f plusOrMinus 0.001f)
        single.isBodySize(10.4f) shouldBe true
        single.isBodySize(10.6f) shouldBe false
    }

    "palabras de una línea" {
        listOf(
            "La memoria de trabajo" to 4,
            "  —dijo   García—. " to 2,
            "12,5 % de los casos" to 4,
            "— « »" to 0,
            "" to 0,
        ).forAll { (text, n) -> wordCount(text) shouldBe n }
    }

    "el hueco encima: nulo arriba de la página y al empezar otra columna" {
        val lines = listOf(
            line("uno", y = 60f),
            line("dos", y = 74f),
            line("mismo renglón", y = 74.5f),
            line("tres", y = 110f),
            line("arriba de la otra columna", y = 60f),
        )
        (0 until lines.size).map { gapAbove(lines, it) } shouldBe listOf(null, 14f, 0.5f, 35.5f, null)
    }

    "la prosa de la página de prueba da 11 pt y 14 de interlineado (propiedad)" {
        checkAll(SpanishText.config, ProsePages.singleColumn) { p ->
            val font = BodyFont.of(Docs.doc(p))
            font.size shouldBe Docs.BODY_SIZE
            font.leadingOn(p.index) shouldBe Docs.LEADING
        }
    }

    "una llamada volada no cambia la línea ni el tamaño" {
        val l = TextLine(
            listOf(
                TextRun("la memoria", 50f, 100f, 50f, 11f, 11f),
                TextRun("12", 100f, 96f, 6f, 7f, 7f),
                TextRun(" de trabajo", 106f, 100f, 55f, 11f, 11f),
            ),
        )
        BodyFont.of(Docs.doc(page(0, listOf(l)))).size shouldBe 11f
    }
})
