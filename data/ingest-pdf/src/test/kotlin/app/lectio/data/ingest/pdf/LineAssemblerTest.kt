package app.lectio.data.ingest.pdf

import app.lectio.engine.ingest.TextRun
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll

/**
 * [LineAssembler] sobre renglones sintéticos: glifos de ancho fijo, con espacios que son glifos (un
 * procesador de textos) o separadores deducidos por PdfBox (pdfTeX).
 */
class LineAssemblerTest : StringSpec({
    val assembler = LineAssembler()

    "un renglón de prosa justificada es una sola línea de un solo trozo con el texto tal cual" {
        checkAll(CONFIG, Arb.list(SpanishText.word, 1..14), SIZES, Arb.boolean(), STRETCH) {
                words,
                size,
                glyphs,
                stretch,
            ->
            val row = Row(baseline = 100f)
            words.forEachIndexed { i, word ->
                if (i > 0) row.space(ROMAN.copy(size = size), asGlyph = glyphs, extra = stretch * size)
                row.text(word, ROMAN.copy(size = size))
            }
            val lines = assembler.assemble(row.items)
            lines shouldHaveSize 1
            lines[0].text shouldBe words.joinToString(" ")
            lines[0].runs shouldHaveSize 1
            lines[0].x shouldBe 0f
            lines[0].right shouldBe row.x.plusOrMinus(EPSILON)
            lines[0].y shouldBe 100f
        }
    }

    "dos columnas en el mismo renglón dan dos líneas, la izquierda primero" {
        checkAll(CONFIG, Arb.list(SpanishText.word, 1..8), Arb.list(SpanishText.word, 1..8), SIZES, GUTTER) {
                left,
                right,
                size,
                gutter,
            ->
            val style = ROMAN.copy(size = size)
            val row = Row(baseline = 300f)
            left.forEachIndexed { i, w ->
                if (i > 0) row.space(style, asGlyph = false)
                row.text(w, style)
            }
            val start = row.x + gutter * size
            row.x = start
            right.forEachIndexed { i, w ->
                if (i > 0) row.space(style, asGlyph = true)
                row.text(w, style)
            }
            // El separador que PdfBox deduce en el corredor no se queda pegado a la línea de la izquierda.
            row.items.add(row.items.indexOfLast { it is RawItem.Char && it.glyph.x < start } + 1, RawItem.WordSeparator)
            val lines = assembler.assemble(row.items)
            lines.map { it.text } shouldContainExactly listOf(left.joinToString(" "), right.joinToString(" "))
            lines[1].x shouldBe start
        }
    }

    "un trozo por cada tramo de estilo: los trozos son máximos y reconstruyen la línea" {
        checkAll(CONFIG, Arb.list(SpanishText.word, 1..12), Arb.list(Arb.element(STYLES), 12..12)) { words, styles ->
            val row = Row(baseline = 200f)
            words.forEachIndexed { i, w ->
                if (i > 0) row.space(styles[i - 1], asGlyph = true)
                row.text(w, styles[i])
            }
            val line = assembler.assemble(row.items).single()
            line.text shouldBe words.joinToString(" ")
            line.runs.joinToString("") { it.text } shouldBe line.text
            val changes = (1 until words.size).count { styles[it] != styles[it - 1] }
            line.runs shouldHaveSize changes + 1
            line.runs.forEach { it.text.first().isWhitespace() shouldBe false }
            line.runs.zipWithNext().forEach { (a, b) -> styleOf(a) shouldNotBe styleOf(b) }
        }
    }

    "una llamada volada queda en su propio trozo, con su tamaño y su línea base" {
        val row = Row(baseline = 400f)
        row.text("tradición", ROMAN)
        row.text("1", CALL)
        row.text(".", ROMAN)
        row.space(ROMAN, asGlyph = true)
        row.text("Sigue", ROMAN)
        val line = assembler.assemble(row.items).single()
        line.runs.map { it.text } shouldContainExactly listOf("tradición", "1", ". Sigue")
        line.runs[1].fontSize shouldBe 7f
        line.runs[1].y shouldBe 396f
        line.y shouldBe 400f
        line.fontSize shouldBe 11f
    }

    "la línea se parte a partir de 1,5 cuerpos de hueco, del mayor de los dos glifos" {
        listOf(
            Gap(ROMAN, ROMAN, 16.4f, lines = 1),
            Gap(ROMAN, ROMAN, 16.5f, lines = 2),
            Gap(CALL, ROMAN, 12f, lines = 1), // 1,5 × 7 = 10,5, pero el vecino es de 11: 16,5
            Gap(CALL, CALL, 10.5f, lines = 2),
        ).forAll { case ->
            val row = Row(baseline = 50f)
            row.text("uno", case.left)
            row.x += case.gap
            row.text("dos", case.right)
            assembler.assemble(row.items) shouldHaveSize case.lines
        }
    }

    "el trozo cambia con la fuente, la negrita, el tamaño o la línea base, no con menos" {
        listOf(
            ROMAN.copy(size = 11.05f) to 1,
            ROMAN.copy(size = 11.2f) to 2,
            ROMAN.copy(rise = 1f) to 1,
            ROMAN.copy(rise = 3f) to 2,
            BOLD to 2,
            ROMAN.copy(font = "Times-Italic") to 2,
        ).forAll { (second, runs) ->
            val row = Row(baseline = 80f)
            row.text("palabra", ROMAN)
            row.text("siguiente", second)
            assembler.assemble(row.items).single().runs shouldHaveSize runs
        }
    }

    "la línea no empieza ni termina en blanco, los deducidos no se suman y los del PDF se copian" {
        val row = Row(baseline = 90f)
        row.text("  hola", ROMAN)
        row.space(ROMAN, asGlyph = true)
        row.items += RawItem.WordSeparator
        row.text("mundo", ROMAN)
        row.space(ROMAN, asGlyph = true)
        row.space(ROMAN, asGlyph = true)
        row.text("adiós", ROMAN)
        // El hueco del kerning antes de un glifo de espacio: [(adiós) -300 ( ya)] TJ.
        row.space(ROMAN, asGlyph = false)
        row.space(ROMAN, asGlyph = true)
        row.text("ya", ROMAN)
        row.space(ROMAN, asGlyph = true)
        row.items += RawItem.WordSeparator
        val line = assembler.assemble(row.items).single()
        line.text shouldBe "hola mundo  adiós ya"
        line.x shouldBe 2 * ROMAN.size * CHAR
        line.right shouldBe (row.x - ROMAN.size * SPACE).plusOrMinus(EPSILON)
    }

    "entre dos palabras quedan los espacios del PDF, o uno si solo los dedujo PdfBox" {
        checkAll(CONFIG, Arb.list(SpanishText.word, 2..10), Arb.list(Arb.list(Arb.boolean(), 1..3), 9..9)) {
                words,
                gaps,
            ->
            // En cada hueco, de uno a tres blancos: true es un glifo de espacio y false uno deducido.
            val row = Row(baseline = 120f)
            val expected = StringBuilder()
            words.forEachIndexed { i, word ->
                if (i > 0) {
                    val gap = gaps[i - 1]
                    gap.forEach { glyph -> row.space(ROMAN, asGlyph = glyph) }
                    expected.append(" ".repeat(maxOf(1, gap.count { it })))
                }
                row.text(word, ROMAN)
                expected.append(word)
            }
            val line = assembler.assemble(row.items).single()
            line.text shouldBe expected.toString()
            line.runs shouldHaveSize 1
        }
    }

    "sin glifos visibles no hay líneas" {
        assembler.assemble(emptyList()).shouldBeEmpty()
        val blanks = Row(baseline = 10f).apply {
            text("   ", ROMAN)
            items += RawItem.WordSeparator
        }
        assembler.assemble(blanks.items).shouldBeEmpty()
    }

    "la negrita de la línea es la de todos sus trozos con letras" {
        val row = Row(baseline = 60f)
        row.text("1.", BOLD)
        row.space(BOLD, asGlyph = true)
        row.text("Introducción", BOLD)
        assembler.assemble(row.items).single().isBold shouldBe true
        val mixed = Row(baseline = 60f)
        mixed.text("una", ROMAN)
        mixed.space(ROMAN, asGlyph = true)
        mixed.text("palabra", BOLD)
        assembler.assemble(mixed.items).single().isBold shouldBe false
    }
}) {
    /** Un estilo de glifo: fuente, negrita, tamaño y cuánto sube sobre la línea base. */
    private data class Style(
        val font: String = "Times-Roman",
        val bold: Boolean = false,
        val size: Float = 11f,
        val rise: Float = 0f,
    )

    /** Dos palabras separadas por [gap] puntos, y cuántas líneas deben dar. */
    private data class Gap(
        val left: Style,
        val right: Style,
        val gap: Float,
        val lines: Int,
    )

    /** Un renglón que se escribe de izquierda a derecha con glifos de ancho fijo. */
    private class Row(
        val baseline: Float,
    ) {
        val items = ArrayList<RawItem>()
        var x = 0f

        fun text(
            text: String,
            style: Style,
        ) {
            for (c in text) {
                val width = style.size * CHAR
                items += RawItem.Char(
                    Glyph(
                        "$c",
                        x,
                        baseline - style.rise,
                        width,
                        style.size * HEIGHT,
                        style.size,
                        style.font,
                        style.bold,
                    ),
                )
                x += width
            }
        }

        /** Un espacio entre palabras: como glifo o como separador deducido, más el estirado del justificado. */
        fun space(
            style: Style,
            asGlyph: Boolean,
            extra: Float = 0f,
        ) {
            val width = style.size * SPACE
            if (asGlyph) {
                items +=
                    RawItem.Char(
                        Glyph(" ", x, baseline, width, style.size * HEIGHT, style.size, style.font, style.bold),
                    )
            } else {
                items += RawItem.WordSeparator
            }
            x += width + extra
        }
    }

    private companion object {
        const val CHAR = 0.5f
        const val SPACE = 0.25f
        const val HEIGHT = 0.66f
        const val EPSILON = 0.001f
        val ROMAN = Style()
        val BOLD = Style(font = "Times-Bold", bold = true)
        val CALL = Style(size = 7f, rise = 4f)
        val STYLES = listOf(ROMAN, BOLD, CALL, Style(font = "Times-Italic"), Style(size = 12f))
        val SIZES = Arb.element(9f, 10f, 10.5f, 11f, 12f)

        /** El estirado del justificado, en cuerpos: hasta 0,6. Sin `Arb.float`, que da NaN entre sus casos límite. */
        val STRETCH = Arb.int(0..60).map { it / 100f }

        /** El corredor entre columnas, en cuerpos: de 1,51 a 4. */
        val GUTTER = Arb.int(151..400).map { it / 100f }

        /** Cada propiedad en menos de un segundo; la semilla la fija el build. */
        val CONFIG = PropTestConfig(iterations = 300)

        fun styleOf(run: TextRun): List<Any?> = listOf(run.fontName, run.isBold, run.fontSize, run.y)
    }
}
