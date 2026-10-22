package app.lectio.feature.bookreader

import app.lectio.core.model.StyleKind
import app.lectio.core.model.TextStyles
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.engine.tokenizer.wordCount
import app.lectio.feature.bookreader.page.BookLayoutInput
import app.lectio.feature.bookreader.page.HeadingRole
import app.lectio.feature.bookreader.page.ParagraphKind
import app.lectio.feature.bookreader.page.RichBlock
import app.lectio.feature.bookreader.page.RichBlocks
import app.lectio.feature.bookreader.page.Sections
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import java.text.Normalizer

/**
 * Los libros de ejemplo del lector cómodo ([BookSamples]) tienen la forma que les daría la ingesta —si no, una
 * captura o un test que los use probaría un libro que no puede existir— y traen lo que dicen traer, mirado con
 * los mismos [Sections] y [RichBlocks] que pintan la página.
 */
class BookSamplesTest : StringSpec({

    "el cuerpo es el de un texto compuesto: párrafos sin blancos en los extremos, con un solo salto entre ellos" {
        forEachSample { book ->
            book.body.split('\n').forEach { paragraph ->
                withClue("«${paragraph.take(40)}»") {
                    paragraph.isNotBlank() shouldBe true
                    paragraph shouldBe paragraph.trim()
                    paragraph.contains("  ") shouldBe false
                    paragraph.contains('\t') shouldBe false
                }
            }
            // el tokenizador cuenta mal las sílabas con tildes combinantes (docs/05 §3.1)
            Normalizer.isNormalized(book.body, Normalizer.Form.NFC) shouldBe true
            book.language shouldBe "es"
        }
    }

    "cada tramo cae dentro del cuerpo con la forma de su tipo" {
        forEachSample { book ->
            val body = book.body
            book.styles.spans.forEach { span ->
                withClue("$span") {
                    (span.start in 0..span.end && span.end <= body.length) shouldBe true
                    when (span.kind) {
                        StyleKind.ITALIC, StyleKind.BOLD -> {
                            val text = body.substring(span.start, span.end)
                            text.isNotEmpty() shouldBe true
                            text shouldBe text.trim()
                            text.contains('\n') shouldBe false
                        }
                        // un hueco entre dos párrafos: al principio del de detrás, nunca al principio del cuerpo
                        StyleKind.SCENE_BREAK -> {
                            span.start shouldBeGreaterThan 0
                            isParagraphStart(body, span.start) shouldBe true
                        }
                        // párrafos enteros
                        StyleKind.QUOTE -> {
                            isParagraphStart(body, span.start) shouldBe true
                            isParagraphEnd(body, span.end) shouldBe true
                        }
                    }
                }
            }
        }
    }

    "los títulos van al principio de un párrafo y en el orden del cuerpo" {
        forEachSample { book ->
            val headings = book.styles.headings
            headings.zipWithNext().forEach { (a, b) -> b.bodyOffset shouldBeGreaterThanOrEqual a.bodyOffset }
            headings.forEach { withClue(it.text) { isParagraphStart(book.body, it.bodyOffset) shouldBe true } }
        }
    }

    "los capítulos cubren el cuerpo entero, seguidos y en orden, y su etiqueta es su primer título" {
        forEachSample { book ->
            val chapters = book.chapters
            chapters.first().bodyStart shouldBe 0
            chapters.last().bodyEnd shouldBe book.body.length
            chapters.zipWithNext().forEach { (a, b) -> b.bodyStart shouldBe a.bodyEnd }
            chapters.forEachIndexed { index, chapter ->
                withClue(chapter.label) {
                    chapter.index shouldBe index
                    isParagraphStart(book.body, chapter.bodyStart) shouldBe true
                    // como en SegmentPlanner: la etiqueta es el título de arriba, y sin títulos no hay segmento
                    val titles = book.styles.headings.filter { it.bodyOffset == chapter.bodyStart }
                    chapter.label shouldBe titles.firstOrNull()?.text.orEmpty()
                    (chapter.segmentId == null) shouldBe titles.isEmpty()
                }
            }
        }
    }

    "los trozos cubren cada capítulo sin cruzarlo, y sus palabras son las del tokenizador" {
        forEachSample { book ->
            val body = book.body
            val starts = book.chunks.map { it.bodyStart }
            starts.first() shouldBe 0
            starts.zipWithNext().forEach { (a, b) -> b shouldBeGreaterThan a }
            // seguidos y con un principio en cada capítulo: ninguno cruza de un capítulo a otro
            book.chapters.forEach { starts shouldContain it.bodyStart }
            book.chunks.forEachIndexed { index, chunk ->
                val end = starts.getOrNull(index + 1) ?: body.length
                withClue("trozo $index") {
                    isParagraphStart(body, chunk.bodyStart) shouldBe true
                    chunk.words shouldBeGreaterThan 0
                    // tokenizado aparte, como lo lee el RSVP, cuenta lo mismo que dentro del cuerpo entero
                    chunk.words shouldBe Tokenizer().tokenize(body.substring(chunk.bodyStart, end)).wordCount()
                }
            }
            book.chunks.sumOf { it.words } shouldBe Tokenizer().tokenize(body).wordCount()
        }
    }

    "el Quijote trae título y subtítulo, negrita, cursiva, una cita y un párrafo largo de palabras largas" {
        val book = BookSamples.quijote()
        val blocks = blocksOf(book)
        val headings = blocks.filterIsInstance<RichBlock.Heading>()
        headings.map { it.role } shouldBe
            listOf(HeadingRole.TITLE, HeadingRole.SUBTITLE, HeadingRole.TITLE, HeadingRole.SUBTITLE)
        headings.map { it.text }.filterIndexed { index, _ -> index % 2 == 0 } shouldBe
            listOf("Capítulo primero", "Capítulo II")
        // los tramos, letra a letra: ni un carácter de más ni de menos
        textsOf(book, StyleKind.BOLD) shouldBe listOf("En un lugar de la Mancha", "Hechas, pues, estas prevenciones")
        textsOf(book, StyleKind.ITALIC) shouldBe listOf("tantum pellis et ossa fuit", "Rocinante", "don Quijote")
        val paragraphs = blocks.filterIsInstance<RichBlock.Paragraph>()
        paragraphs.flatMap { it.spans }.map { it.kind }.toSet() shouldBe setOf(StyleKind.ITALIC, StyleKind.BOLD)
        // detrás de párrafos normales: una cita, no un epígrafe
        paragraphs.map { it.kind }.filter { it != ParagraphKind.NORMAL } shouldBe listOf(ParagraphKind.QUOTE)
        book.chapters.map { it.segmentId } shouldBe listOf("quijote-cap-1", "quijote-cap-2")
        book.chunks.size shouldBe 3
        // el segundo párrafo: más de doscientas palabras, y bastantes de once letras o más, que obligan a partir
        val long = paragraphs[1]
        val words = Tokenizer().tokenize(book.body.substring(long.bodyStart, long.bodyEnd)).filter { it.isWord }
        words.size shouldBeGreaterThan 200
        words.count { it.length >= 11 } shouldBeGreaterThanOrEqual 5
    }

    "Bécquer trae el epígrafe detrás del título, un título interior y un cambio de escena donde empieza un trozo" {
        val book = BookSamples.becquer()
        val blocks = blocksOf(book)
        (blocks.first() as RichBlock.Heading).role shouldBe HeadingRole.TITLE
        blocks.drop(1).take(4).map { (it as RichBlock.Paragraph).kind } shouldBe List(4) { ParagraphKind.EPIGRAPH }
        (blocks[5] as RichBlock.Paragraph).kind shouldBe ParagraphKind.NORMAL
        // los cuatro párrafos del epígrafe son una sola cita, del principio del primero al final del último
        textsOf(book, StyleKind.QUOTE).single().lines() shouldBe listOf(
            "Corrientes aguas, puras, cristalinas,",
            "árboles que os estáis mirando en ellas,",
            "verde prado de fresca sombra lleno…",
            "Garcilaso de la Vega, Égloga I",
        )
        blocks.filterIsInstance<RichBlock.Heading>().map { it.role } shouldBe
            listOf(HeadingRole.TITLE, HeadingRole.INNER)
        val scenes = blocks.filterIsInstance<RichBlock.SceneBreak>()
        scenes.size shouldBe 1
        book.chunks.map { it.bodyStart } shouldBe listOf(0, scenes.single().bodyOffset)
        book.chapters.map { it.segmentId } shouldBe listOf("becquer-cap-1")
    }

    "Marianela es un texto pegado: sin estilos y un solo capítulo sin segmento ni título" {
        val book = BookSamples.marianela()
        book.styles shouldBe TextStyles.EMPTY
        book.chapters.size shouldBe 1
        book.chapters.single().segmentId shouldBe null
        book.chapters.single().label shouldBe ""
        blocksOf(book).all { it is RichBlock.Paragraph && it.kind == ParagraphKind.NORMAL } shouldBe true
        book.chunks.size shouldBe 2
    }

    "cada llamada devuelve el mismo libro, y all() son las tres en orden" {
        BookSamples.quijote() shouldBe BookSamples.quijote()
        BookSamples.all() shouldBe listOf(BookSamples.quijote(), BookSamples.becquer(), BookSamples.marianela())
    }
})

/** [check] sobre cada muestra, con su nombre en el mensaje si falla. */
private inline fun forEachSample(check: (BookLayoutInput) -> Unit) {
    val samples = mapOf(
        "quijote" to BookSamples.quijote(),
        "becquer" to BookSamples.becquer(),
        "marianela" to BookSamples.marianela(),
    )
    samples.forEach { (name, book) -> withClue(name) { check(book) } }
}

/** Los bloques del libro entero, sección a sección, como los mide la página rica. */
private fun blocksOf(book: BookLayoutInput): List<RichBlock> =
    Sections.of(book.body, book.chapters, book.chunks).flatMap { range ->
        RichBlocks.of(book.body, range, book.styles, book.chapters[range.key.chapter])
    }

/** El texto del cuerpo bajo cada tramo de [kind], en el orden de los estilos. */
private fun textsOf(
    book: BookLayoutInput,
    kind: StyleKind,
): List<String> = book.styles.spans.filter { it.kind == kind }.map { book.body.substring(it.start, it.end) }

/** Si [at] es el primer carácter de un párrafo del cuerpo. */
private fun isParagraphStart(
    body: String,
    at: Int,
): Boolean = at in body.indices && (at == 0 || body[at - 1] == '\n')

/** Si [at] es justo detrás del último carácter de un párrafo. */
private fun isParagraphEnd(
    body: String,
    at: Int,
): Boolean = at == body.length || (at in 1 until body.length && body[at] == '\n')
