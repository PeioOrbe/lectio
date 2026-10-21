package app.lectio.feature.bookreader.page

import app.lectio.core.model.StyleKind
import app.lectio.core.model.StyleSpan
import app.lectio.core.model.StyledHeading
import app.lectio.core.model.TextStyles
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeSortedBy
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

/**
 * Los bloques de la página rica (§4 «Bloques»): párrafos que son la subcadena exacta del cuerpo, títulos de
 * los estilos o de la etiqueta del capítulo, cambios de escena, citas y epígrafes, sangrías y la cursiva y la
 * negrita de cada párrafo. Y que partir un capítulo en secciones no cambia ni un bloque (ajuste 13).
 */
class RichBlocksTest : StringSpec({

    "un párrafo es la racha entre saltos sin sus blancos, y una racha en blanco no es párrafo" {
        val body = "  Uno, dos.  \n\n \t \n¿Tres «cuatro»?\n"
        val blocks = blocksOf(body, chapter = chapterOf(body, segmentId = null))
        blocks.map { textOf(body, it as RichBlock.Paragraph) } shouldBe listOf("Uno, dos.", "¿Tres «cuatro»?")
    }

    "los títulos del arranque son el título y los subtítulos; los de dentro, interiores" {
        val body = "Era de noche en el puerto.\nLlovía sin parar.\nOtra parte empieza aquí.\nY acaba."
        val inner = body.indexOf("Otra")
        val styles = TextStyles(
            spans = emptyList(),
            headings = listOf(
                StyledHeading("Capítulo 1", 1, 0),
                StyledHeading("El puerto", 2, 0),
                StyledHeading("II", 2, inner),
            ),
        )
        blocksOf(body, styles) shouldBe listOf(
            RichBlock.Heading("Capítulo 1", HeadingRole.TITLE, 1, 0),
            RichBlock.Heading("El puerto", HeadingRole.SUBTITLE, 2, 0),
            paragraph(body, "Era de noche en el puerto.", indent = false),
            paragraph(body, "Llovía sin parar.", indent = true),
            RichBlock.Heading("II", HeadingRole.INNER, 2, inner),
            paragraph(body, "Otra parte empieza aquí.", indent = false),
            paragraph(body, "Y acaba.", indent = true),
        )
    }

    "sin títulos en los estilos, el del capítulo es su etiqueta entera, y sin capítulo no hay título" {
        val body = "Primera frase.\nSegunda frase."
        val labelled = ChapterRange(4, "seg-9", "Capítulo 3 · La memoria", 0, body.length)
        blocksOf(body, chapter = labelled).filterIsInstance<RichBlock.Heading>() shouldBe listOf(
            RichBlock.Heading("Capítulo 3 · La memoria", HeadingRole.TITLE, 1, 0),
        )
        blocksOf(body, chapter = chapterOf(body, segmentId = null)).filterIsInstance<RichBlock.Heading>() shouldBe
            emptyList()
        blocksOf(body, chapter = labelled.copy(label = " ")).filterIsInstance<RichBlock.Heading>() shouldBe emptyList()
    }

    "un adorno sin palabras delante del título no lo repite: el título abre el capítulo y el adorno va detrás" {
        // un TXT o un PDF dejan el «* * *» en el cuerpo, y SegmentPlanner lo pone al principio del primer capítulo
        // porque no tiene palabras; el título sigue en el principio del párrafo al que nombra
        val body = "* * *\nEn un lugar de la Mancha.\nNo ha mucho tiempo."
        val start = body.indexOf("En un")
        val styles = TextStyles(emptyList(), listOf(StyledHeading("Capítulo primero", 1, start)))
        val chapter = ChapterRange(0, "c1", "Capítulo primero", 0, body.length)
        blocksOf(body, styles, chapter) shouldBe listOf(
            RichBlock.Heading("Capítulo primero", HeadingRole.TITLE, 1, start),
            paragraph(body, "* * *", indent = false),
            // el primer párrafo con palabras es el primero del capítulo: sin sangría
            paragraph(body, "En un lugar de la Mancha.", indent = false),
            paragraph(body, "No ha mucho tiempo.", indent = true),
        )
    }

    "el título de un capítulo es suyo: el que abre el siguiente no se cuela al final del anterior" {
        val body = "Fin del primero.\nEmpieza el segundo.\nSigue."
        val second = body.indexOf("Empieza")
        val styles = TextStyles(emptyList(), listOf(StyledHeading("Uno", 1, 0), StyledHeading("Dos", 1, second)))
        val first = ChapterRange(0, "c1", "Uno", 0, second)
        val next = ChapterRange(1, "c2", "Dos", second, body.length)
        blocksOf(body, styles, first).filterIsInstance<RichBlock.Heading>().map { it.text } shouldBe listOf("Uno")
        blocksOf(body, styles, next).first() shouldBe RichBlock.Heading("Dos", HeadingRole.TITLE, 1, second)
    }

    "un capítulo en blanco no se queda el título del siguiente, y uno al final del cuerpo va detrás de todo" {
        val body = "Uno.\n \nDos."
        val second = body.indexOf("Dos")
        val headings = listOf(StyledHeading("Dos", 1, second), StyledHeading("Fin", 2, body.length))
        val styles = TextStyles(emptyList(), headings)
        val blank = ChapterRange(1, null, "", body.indexOf(' '), second)
        blocksOf(body, styles, blank) shouldBe emptyList()
        val last = ChapterRange(2, null, "", second, body.length)
        blocksOf(body, styles, last) shouldBe listOf(
            RichBlock.Heading("Dos", HeadingRole.TITLE, 1, second),
            RichBlock.Paragraph(second, body.length, ParagraphKind.NORMAL, false, emptyList()),
            RichBlock.Heading("Fin", HeadingRole.INNER, 2, body.length),
        )
    }

    "las citas que se solapan cuentan como una sola" {
        val body = "Uno.\nDos.\nTres.\nCuatro."
        val outer = StyleSpan(StyleKind.QUOTE, 0, body.indexOf("\nCuatro"))
        val inner = StyleSpan(StyleKind.QUOTE, body.indexOf("Dos"), body.indexOf("\nTres"))
        val blocks = blocksOf(body, TextStyles(listOf(outer, inner), emptyList()), chapterOf(body, segmentId = null))
        blocks.map { (it as RichBlock.Paragraph).kind } shouldBe
            listOf(ParagraphKind.QUOTE, ParagraphKind.QUOTE, ParagraphKind.QUOTE, ParagraphKind.NORMAL)
    }

    "un cambio de escena va delante de su párrafo, salvo en el arranque o donde hay un título" {
        val body = "Uno.\nDos.\nTres.\nCuatro."
        val three = body.indexOf("Tres")
        val four = body.indexOf("Cuatro")
        val styles = TextStyles(
            spans = listOf(
                StyleSpan(StyleKind.SCENE_BREAK, 0, 0),
                StyleSpan(StyleKind.SCENE_BREAK, three, three),
                StyleSpan(StyleKind.SCENE_BREAK, three, three),
                StyleSpan(StyleKind.SCENE_BREAK, four, four),
            ),
            headings = listOf(StyledHeading("Parte", 2, four)),
        )
        blocksOf(body, styles, chapterOf(body, segmentId = null)) shouldBe listOf(
            paragraph(body, "Uno.", indent = false),
            paragraph(body, "Dos.", indent = true),
            RichBlock.SceneBreak(three),
            paragraph(body, "Tres.", indent = false),
            RichBlock.Heading("Parte", HeadingRole.INNER, 2, four),
            paragraph(body, "Cuatro.", indent = false),
        )
    }

    "las citas justo detrás del título son el epígrafe; las de más adelante, citas" {
        val body = "Cita del epígrafe.\nSu autor.\nEmpieza la historia.\nUna cita en medio.\nSigue.\nY sigue."
        val styles = TextStyles(
            spans = listOf(
                StyleSpan(StyleKind.QUOTE, 0, body.indexOf("\nEmpieza")),
                StyleSpan(StyleKind.QUOTE, body.indexOf("Una cita"), body.indexOf("\nSigue")),
            ),
            headings = listOf(StyledHeading("I", 1, 0)),
        )
        val paragraphs = blocksOf(body, styles).filterIsInstance<RichBlock.Paragraph>()
        paragraphs.map { it.kind } shouldBe listOf(
            ParagraphKind.EPIGRAPH,
            ParagraphKind.EPIGRAPH,
            ParagraphKind.NORMAL,
            ParagraphKind.QUOTE,
            ParagraphKind.NORMAL,
            ParagraphKind.NORMAL,
        )
        // detrás de una cita no se sangra; detrás de un párrafo normal, sí
        paragraphs.map { it.indentFirstLine } shouldBe listOf(false, false, false, false, false, true)
    }

    "sin título no hay epígrafe, y un cambio de escena corta el epígrafe" {
        val body = "Cita uno.\nCita dos.\nTexto."
        val two = body.indexOf("Cita dos")
        val quote = StyleSpan(StyleKind.QUOTE, 0, body.indexOf("\nTexto"))
        val untitled = blocksOf(body, TextStyles(listOf(quote), emptyList()), chapterOf(body, segmentId = null))
        untitled.map { (it as RichBlock.Paragraph).kind } shouldBe
            listOf(ParagraphKind.QUOTE, ParagraphKind.QUOTE, ParagraphKind.NORMAL)
        val broken = blocksOf(body, TextStyles(listOf(quote, StyleSpan(StyleKind.SCENE_BREAK, two, two)), emptyList()))
        broken.drop(1).map { if (it is RichBlock.Paragraph) it.kind else it } shouldBe listOf(
            ParagraphKind.EPIGRAPH,
            RichBlock.SceneBreak(two),
            ParagraphKind.QUOTE,
            ParagraphKind.NORMAL,
        )
    }

    "la cursiva y la negrita se recortan a cada párrafo, en offsets suyos" {
        val body = "Uno dos tres.\nCuatro cinco."
        val second = body.indexOf("Cuatro")
        val styles = TextStyles(
            spans = listOf(
                StyleSpan(StyleKind.ITALIC, body.indexOf("dos"), body.indexOf("cinco")),
                StyleSpan(StyleKind.BOLD, second, second + "Cuatro".length),
                StyleSpan(StyleKind.QUOTE, body.length, body.length),
            ),
            headings = emptyList(),
        )
        val paragraphs = blocksOf(body, styles).filterIsInstance<RichBlock.Paragraph>()
        paragraphs[0].spans shouldBe listOf(LocalSpan(StyleKind.ITALIC, 4, "Uno dos tres.".length))
        paragraphs[1].spans shouldBe listOf(
            LocalSpan(StyleKind.ITALIC, 0, "Cuatro ".length),
            LocalSpan(StyleKind.BOLD, 0, "Cuatro".length),
        )
    }

    "el primer párrafo de una sección se sangra según lo que tiene detrás en el cuerpo" {
        val body = "Uno.\nUna cita.\nTres.\nCuatro."
        val styles = TextStyles(listOf(StyleSpan(StyleKind.QUOTE, 5, body.indexOf("\nTres"))), emptyList())
        val chapter = chapterOf(body, segmentId = null)
        fun firstOf(start: Int): RichBlock.Paragraph {
            val section = SectionRange(SectionKey(0, 1), start, body.length)
            return RichBlocks.of(body, section, styles, chapter).first() as RichBlock.Paragraph
        }
        firstOf(body.indexOf("Tres")).indentFirstLine shouldBe false
        firstOf(body.indexOf("Cuatro")).indentFirstLine shouldBe true
    }

    "los párrafos son subcadenas exactas y, entre todos, llevan cada carácter que no es blanco una vez" {
        checkAll(PropTestConfig(seed = SEED, iterations = 150), SpanishText.text(40, 300), Arb.long()) { body, seed ->
            val random = Random(seed)
            val chapter = chapterOf(body, segmentId = null)
            val blocks = blocksOf(body, randomStyles(body, random), chapter)
            val covered = BooleanArray(body.length)
            for (p in blocks.filterIsInstance<RichBlock.Paragraph>()) {
                val text = textOf(body, p)
                withClue("«$text»") {
                    text.contains('\n') shouldBe false
                    text.first().isWhitespace() shouldBe false
                    text.last().isWhitespace() shouldBe false
                }
                for (i in p.bodyStart until p.bodyEnd) covered[i] = true
            }
            body.indices.filter { !body[it].isWhitespace() && !covered[it] } shouldBe emptyList()
            blocks.shouldBeSortedBy { it.bodyOffset }
        }
    }

    "un capítulo partido en secciones da los mismos bloques que entero" {
        checkAll(PropTestConfig(seed = SEED, iterations = 200), SpanishText.text(40, 400), Arb.long()) { body, seed ->
            val random = Random(seed)
            val styles = randomStyles(body, random)
            val chapter = chapterOf(body, segmentId = if (random.nextBoolean()) "c1" else null)
            val starts = paragraphStarts(body).drop(1).filter { random.nextInt(4) == 0 }
            val bounds = listOf(0) + starts + body.length
            val sections = bounds.zipWithNext().mapIndexed { i, (start, end) ->
                SectionRange(SectionKey(0, i), start, end)
            }
            withClue("cortes en $starts") {
                sections.flatMap { RichBlocks.of(body, it, styles, chapter) } shouldBe blocksOf(body, styles, chapter)
            }
        }
    }
}) {
    private companion object {
        /** Los módulos Android no fijan la semilla de kotest como los motores: va aquí. */
        const val SEED = 20261016L

        fun chapterOf(
            body: String,
            segmentId: String? = "c1",
        ): ChapterRange = ChapterRange(0, segmentId, "Capítulo 1", 0, body.length)

        /** El capítulo entero como una sola sección. */
        fun blocksOf(
            body: String,
            styles: TextStyles = TextStyles.EMPTY,
            chapter: ChapterRange = chapterOf(body),
        ): List<RichBlock> = RichBlocks.of(
            body,
            SectionRange(SectionKey(chapter.index, 0), chapter.bodyStart, chapter.bodyEnd),
            styles,
            chapter,
        )

        fun textOf(
            body: String,
            paragraph: RichBlock.Paragraph,
        ): String = body.substring(paragraph.bodyStart, paragraph.bodyEnd)

        /** Un párrafo normal sin cursiva ni negrita, el de [text] en [body]. */
        fun paragraph(
            body: String,
            text: String,
            indent: Boolean,
        ): RichBlock.Paragraph {
            val start = body.indexOf(text)
            return RichBlock.Paragraph(start, start + text.length, ParagraphKind.NORMAL, indent, emptyList())
        }

        /** Dónde empieza cada párrafo que no está en blanco. */
        fun paragraphStarts(body: String): List<Int> {
            val afterBreaks = body.indices.filter { body[it] == '\n' }.map { it + 1 }
            return (listOf(0) + afterBreaks).filter { it < body.length && !body[it].isWhitespace() }
        }

        /**
         * Estilos sorteados sobre [body]: título y subtítulo en el arranque, títulos interiores, escenas y citas
         * en principios de párrafo, cursivas y negritas en cualquier sitio y, para forzar, alguna marca a mitad
         * de párrafo o al final del cuerpo, que el contrato no admite pero no debe romper nada.
         */
        fun randomStyles(
            body: String,
            random: Random,
        ): TextStyles {
            val starts = paragraphStarts(body)
            val spans = ArrayList<StyleSpan>()
            val headings = ArrayList<StyledHeading>()
            if (random.nextBoolean()) headings += StyledHeading("Capítulo", 1, 0)
            if (random.nextInt(3) == 0) headings += StyledHeading("Subtítulo", 2, 0)
            starts.forEachIndexed { i, start ->
                when (random.nextInt(10)) {
                    0 -> headings += StyledHeading("Parte $i", 2, start)
                    1 -> spans += StyleSpan(StyleKind.SCENE_BREAK, start, start)
                    2, 3 -> spans += StyleSpan(StyleKind.QUOTE, start, quoteEnd(body, starts, i, random))
                }
            }
            repeat(random.nextInt(0, 3)) {
                val anywhere = random.nextInt(0, body.length + 1)
                if (random.nextBoolean()) {
                    spans += StyleSpan(StyleKind.SCENE_BREAK, anywhere, anywhere)
                } else {
                    headings += StyledHeading("Suelto", 3, anywhere)
                }
            }
            repeat(random.nextInt(0, 12)) {
                val a = random.nextInt(0, body.length)
                val b = (a + random.nextInt(1, 60)).coerceAtMost(body.length)
                spans += StyleSpan(if (random.nextBoolean()) StyleKind.ITALIC else StyleKind.BOLD, a, b)
            }
            return TextStyles(spans, headings.sortedBy { it.bodyOffset })
        }

        /** El final de una cita que empieza en el párrafo [i] y abarca de uno a tres. */
        fun quoteEnd(
            body: String,
            starts: List<Int>,
            i: Int,
            random: Random,
        ): Int {
            val last = (i + random.nextInt(0, 3)).coerceAtMost(starts.lastIndex)
            val newline = body.indexOf('\n', starts[last])
            return if (newline < 0) body.length else newline
        }
    }
}
