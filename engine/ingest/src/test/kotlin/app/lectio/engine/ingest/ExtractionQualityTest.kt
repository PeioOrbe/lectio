package app.lectio.engine.ingest

import app.lectio.engine.ingest.testing.Docs
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

private val tokenizer = Tokenizer()

/** Las palabras más frecuentes del español que SpanishText usa además de su vocabulario, y sus verbos de diálogo. */
private val frequent = setOf(
    "de", "la", "que", "el", "en", "y", "a", "los", "se", "del", "las", "un", "por", "con", "no", "una", "su",
    "para", "es", "al", "lo", "como", "más", "o", "pero", "sus", "le", "ha", "me", "si", "sin", "sobre", "este",
    "ya", "entre", "cuando", "todo", "esta", "ser", "son", "dos", "también", "fue", "había", "era", "muy", "hasta",
    "desde", "está", "mi", "porque", "qué", "yo", "hay", "vez", "puede", "todos", "así", "nos", "ni", "tiene", "él",
    "donde", "bien", "dijo", "preguntó",
)

/**
 * El léxico de prueba, en lugar de las 50.000 formas: el vocabulario de SpanishText sin sus diez
 * palabras más largas, que hacen de las formas que la lista no recoge. Deja fuera unas pocas palabras
 * de cada cien, como le pasa a la lista con prosa real.
 */
private val lexicon: Set<String> = frequent + SpanishText.words.sortedByDescending { it.length }.drop(10)

/**
 * [text] como lo deja un extractor: líneas de 6 a 12 palabras. [paragraphs] decide si se reconstruyeron
 * los párrafos (espacio dentro, fin de párrafo al final) o si cada línea quedó como párrafo.
 */
private fun lines(
    text: String,
    random: Random,
    paragraphs: Boolean = true,
): DocumentModel {
    val lines = ArrayList<Pair<String, LineBreak>>()
    for (paragraph in text.split('\n').filter { it.isNotBlank() }) {
        val words = paragraph.split(' ')
        var i = 0
        while (i < words.size) {
            val end = minOf(words.size, i + random.nextInt(6, 13))
            val last = end == words.size
            lines += words.subList(i, end).joinToString(" ") to
                if (last || !paragraphs) LineBreak.PARAGRAPH else LineBreak.SPACE
            i = end
        }
    }
    return Docs.plain(*lines.toTypedArray())
}

private fun measure(
    doc: DocumentModel,
    known: Set<String> = lexicon,
    config: QualityConfig = QualityConfig(),
): ExtractionQualityReport {
    val composed = DocumentComposer.compose(doc)
    return ExtractionQuality.measure(doc, composed, tokenizer.tokenize(composed.body), { it in known }, config)
}

private val fourLetters = Regex("\\p{L}{4,}")

/** Parte al azar una de cada tantas palabras de cuatro letras o más, como un texto mal extraído. */
private fun splitWords(
    text: String,
    random: Random,
    rate: Double,
): String = fourLetters.replace(text) { m ->
    val w = m.value
    if (random.nextDouble() < rate) {
        val at = random.nextInt(1, w.length)
        w.substring(0, at) + " " + w.substring(at)
    } else {
        w
    }
}

/** Mete consonantes sueltas entre las palabras, como el ruido de un OCR. */
private fun strayLetters(
    text: String,
    random: Random,
    rate: Double,
): String = text.split(' ').joinToString(" ") { w ->
    if (random.nextDouble() < rate) "$w ${"bcdfghjlmnprstvz".random(random)}" else w
}

/** Un diálogo de párrafos de una o dos palabras, todos cerrados. */
private val dialogue = listOf("—Sí.", "—No.", "—Ya.", "—Bien, bien.")

class ExtractionQualityTest : StringSpec({
    "un síntoma resta en línea recta entre la tolerancia y la saturación, también hacia abajo" {
        val rising = Penalty(tolerance = 0.1, saturation = 0.3, weight = 0.5)
        val falling = Penalty(tolerance = 8.0, saturation = 3.0, weight = 0.15)
        listOf(
            rising.of(0.05) to 0.0,
            rising.of(0.2) to 0.25,
            rising.of(0.3) to 0.5,
            rising.of(0.9) to 0.5,
            falling.of(10.0) to 0.0,
            falling.of(5.5) to 0.075,
            falling.of(1.0) to 0.15,
        ).forAll { (actual, expected) -> actual shouldBe (expected plusOrMinus 1e-12) }
        shouldThrow<IllegalArgumentException> { Penalty(1.0, 1.0, 0.1) }
        shouldThrow<IllegalArgumentException> { Penalty(0.0, 1.0, -0.1) }
    }

    "cada indicador y la puntuación de un texto pequeño, término a término" {
        val doc = Docs.plain(
            "El gato come pescado." to LineBreak.PARAGRAPH,
            "Luego duerme en" to LineBreak.SPACE,
            "la casa x" to LineBreak.PARAGRAPH,
            "Ayer vio a Pedro y a Ana" to LineBreak.PARAGRAPH,
        )
        val known = setOf("el", "gato", "come", "pescado", "luego", "duerme", "en", "la", "casa", "vio", "a", "y")
        val report = measure(doc, known)
        // 15 palabras miradas (Pedro y Ana, nombres a mitad de frase, no); fuera: «ayer» y «x»
        report.nonLexiconRatio shouldBe (2.0 / 15 plusOrMinus 1e-12)
        // «la casa x» y «Ayer vio a Pedro y a Ana» no cierran
        report.unterminatedLineRatio shouldBe (2.0 / 3 plusOrMinus 1e-12)
        // de 17 tokens, la «x»: «a» e «y» son palabras
        report.singleCharTokenRatio shouldBe (1.0 / 17 plusOrMinus 1e-12)
        report.meanParagraphWords shouldBe (17.0 / 3 plusOrMinus 1e-12)
        val penalties = 0.4 * (2.0 / 15 - 0.06) / 0.24 + 0.4 * (2.0 / 3 - 0.2) / 0.5 +
            0.4 * (1.0 / 17 - 0.02) / 0.08 + 0.15 * (8 - 17.0 / 3) / 5
        report.score shouldBe (1 - penalties plusOrMinus 1e-12)
        report.isLow shouldBe true
    }

    "una palabra con guion está en el léxico si lo están sus partes" {
        val doc = Docs.plain("Un curso teórico-práctico y un concen-tración." to LineBreak.PARAGRAPH)
        val known = setOf("un", "curso", "teórico", "práctico", "y")
        measure(doc, known).nonLexiconRatio shouldBe (1.0 / 6 plusOrMinus 1e-12)
    }

    "el diálogo hace párrafos cortos, pero eso solo no marca el texto" {
        val random = Random(3)
        val doc = Docs.plain(*Array(20) { dialogue.random(random) to LineBreak.PARAGRAPH })
        val known = setOf("sí", "no", "ya", "bien")
        val report = measure(doc, known)
        report.score shouldBe (1 - 0.15 plusOrMinus 1e-12)
        report.isLow shouldBe false
        measure(doc, known, QualityConfig(lowThreshold = 0.9)).isLow shouldBe true
    }

    "sin palabras la puntuación es 0: un escaneado que se colara saldría aquí" {
        measure(DocumentModel(emptyList())) shouldBe
            ExtractionQualityReport(0.0, 0.0, 0.0, 0.0, score = 0.0, isLow = true)
        measure(Docs.plain("* * *" to LineBreak.PARAGRAPH)).score shouldBe 0.0
    }

    "qué cuenta como puntuación de cierre al final de un párrafo" {
        listOf(
            "Fin." to true,
            "¿Qué?" to true,
            "¡Ya!" to true,
            "Y entonces…" to true,
            "«Así.»" to true,
            "(ver la nota.)" to true,
            "Dijo:" to true,
            "uno; dos;" to true,
            "sin punto" to false,
            "Madrid, 1998" to false,
            "Pero yo—" to false,
            "»" to false,
            "" to false,
        ).forAll { (paragraph, terminated) -> ExtractionQuality.isTerminated(paragraph) shouldBe terminated }
    }

    "los finales de párrafo, con las uniones de la composición" {
        val doc = Docs.doc(
            Docs.page(0).copy(
                lines = listOf(
                    Docs.line("Primera línea que", breakAfter = LineBreak.SPACE),
                    Docs.line("1 Una nota al pie.", role = LineRole.FOOTNOTE),
                    Docs.line("sigue aquí.", breakAfter = LineBreak.PARAGRAPH),
                    Docs.line("Línea sin cerrar", breakAfter = LineBreak.SPACE),
                    Docs.line("Título", role = LineRole.HEADING, headingLevel = 1),
                    Docs.line("Después del título"),
                    Docs.line("   "),
                ),
            ),
            Docs.page(1).copy(
                lines = listOf(
                    Docs.line("Otra", breakAfter = LineBreak.NONE),
                    Docs.line(" ", role = LineRole.HEADING, headingLevel = 2),
                    Docs.line("cosa.", breakAfter = LineBreak.SPACE),
                ),
            ),
        )
        ExtractionQuality.paragraphEndings(doc) shouldContainExactly
            listOf("sigue aquí.", "Línea sin cerrar", "Después del título", "cosa.")
        DocumentComposer.compose(doc).body shouldBe
            "Primera línea que sigue aquí.\nLínea sin cerrar\nDespués del título\nOtracosa."
    }

    "los finales de párrafo son los de los párrafos del texto compuesto (propiedad)" {
        checkAll(Arb.long(), Arb.int(0..40)) { seed, count ->
            val random = Random(seed)
            val lines = List(count) {
                val role = if (random.nextInt(3) == 0) LineRole.entries.random(random) else LineRole.BODY
                val text = if (random.nextInt(6) == 0) "  " else SpanishText.words.random(random) + ",. ".random(random)
                Docs.line(text, role = role, breakAfter = LineBreak.entries.random(random), headingLevel = 1)
            }
            val doc = DocumentModel(lines.chunked(7).mapIndexed { i, page -> Docs.page(i).copy(lines = page) })
            val body = DocumentComposer.compose(doc).body
            val paragraphs = if (body.isEmpty()) emptyList() else body.split('\n')
            val endings = ExtractionQuality.paragraphEndings(doc)
            endings.size shouldBe paragraphs.size
            paragraphs.zip(endings).filterNot { (p, e) -> p.endsWith(e) }.shouldBeEmpty()
        }
    }

    "prosa limpia, con unas pocas palabras de cada cien fuera del léxico: 0,9 o más (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.long()) { text, seed ->
            val report = measure(lines(text, Random(seed)))
            report.score shouldBeGreaterThanOrEqual 0.9
            report.isLow shouldBe false
        }
    }

    "unas pocas palabras partidas, dos de cada cien, no bastan para marcar el texto (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.long()) { text, seed ->
            val random = Random(seed)
            measure(lines(splitWords(text, random, rate = 0.02), random)).isLow shouldBe false
        }
    }

    "palabras partidas al azar, dos de cada cinco: por debajo de 0,8 (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.long()) { text, seed ->
            val random = Random(seed)
            measure(lines(splitWords(text, random, rate = 0.4), random)).score shouldBeLessThan 0.8
        }
    }

    "letras sueltas tras una de cada ocho palabras: por debajo de 0,8 (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.long()) { text, seed ->
            val random = Random(seed)
            measure(lines(strayLetters(text, random, rate = 0.125), random)).score shouldBeLessThan 0.8
        }
    }

    "cada línea como párrafo, casi siempre sin punto: por debajo de 0,8 (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.long()) { text, seed ->
            measure(lines(text, Random(seed), paragraphs = false)).score shouldBeLessThan 0.8
        }
    }
})
