package app.lectio.engine.ingest

import app.lectio.engine.ingest.cleaners.CharacterNormalizer
import app.lectio.engine.ingest.cleaners.HyphenLexicon
import app.lectio.engine.ingest.cleaners.HyphenationCleaner
import app.lectio.engine.ingest.cleaners.SyllablePlausibility
import app.lectio.engine.ingest.testing.Docs
import app.lectio.engine.ingest.testing.Docs.line
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll
import kotlin.random.Random

private val alignTokenizer = Tokenizer()

private const val ANCHOR = PageAlignConfig.DEFAULT_ANCHOR_CHARS
private const val MIN_ANCHOR = PageAlignConfig.DEFAULT_MIN_ANCHOR_CHARS

class PageAlignerTest : StringSpec({
    val config = PropTestConfig(iterations = 200)

    "sin edición, cada página con bastante cuerpo empieza en su primera línea y las demás no entran (propiedad)" {
        checkAll(config, alignSamples()) { s ->
            // el oráculo del generador es el de verdad
            DocumentComposer.compose(s.doc).body shouldBe s.body
            val starts = PageAligner.align(s.doc, s.body)
            val expected = s.starts.filter { it.letters >= MIN_ANCHOR }
            starts.pages.toList() shouldContainExactly expected.map { it.page }
            starts.offsets.toList() shouldContainExactly expected.map { it.offset }
            // y en palabras, con el tokenizador del lector: la primera palabra de cada página es suya
            val words = wordStartsOf(s.body)
            val map = PageMap.of(starts, words)
            expected.forAll { e -> map.pageAt(words.indexOfFirst { it >= e.offset }) shouldBe e.page }
        }
    }

    "con vocabulario repetido y cualquier cuerpo, páginas y offsets crecen y cada offset abre un token (propiedad)" {
        checkAll(config, messyCases()) { c ->
            val starts = PageAligner.align(c.doc, c.body, c.config)
            val indices = c.doc.pages.map { it.index }.toSet()
            val words = alignTokenizer.tokenize(c.body).filter { it.isWord }
            starts.pages.size shouldBe starts.offsets.size
            for (i in 0 until starts.size) {
                if (i > 0) {
                    starts.pages[i] shouldBeGreaterThan starts.pages[i - 1]
                    starts.offsets[i] shouldBeGreaterThan starts.offsets[i - 1]
                }
                val offset = starts.offsets[i]
                (starts.pages[i] in indices) shouldBe true
                (offset in 0 until c.body.length) shouldBe true
                (offset == 0 || separates(c.body[offset - 1])) shouldBe true
                // ninguna palabra, tal como la corta el tokenizador, queda partida por el offset
                words.none { it.start < offset && offset < it.end } shouldBe true
            }
        }
    }

    "borrar un párrafo quita solo las páginas cuyo ancla toca lo borrado, y las demás se desplazan (propiedad)" {
        checkAll(config, paragraphEdits()) { e ->
            val letters = letterPrefix(e.sample.body)
            val deletedFrom = letters[e.from]
            val deletedTo = letters[e.to]
            val survivors = e.sample.starts.filter { it.letters >= MIN_ANCHOR }.filter { s ->
                val anchorFrom = letters[s.offset]
                val anchorTo = anchorFrom + minOf(s.letters, ANCHOR)
                anchorTo <= deletedFrom || anchorFrom >= deletedTo
            }
            val starts = PageAligner.align(e.sample.doc, e.body)
            starts.pages.toList() shouldContainExactly survivors.map { it.page }
            starts.offsets.toList() shouldContainExactly survivors.map {
                if (it.offset >= e.to) it.offset - (e.to - e.from) else it.offset
            }
        }
    }

    "una palabra unida por guion entre las páginas 3 y 4 lleva la 4 al principio de la palabra unida" {
        // las páginas 3 y 4 del PDF son los índices 2 y 3
        val extracted = Docs.doc(
            Docs.page(0, "Una primera página cualquiera, con su propio texto."),
            Docs.page(1, "La segunda tampoco tiene nada de particular aquí."),
            Docs.page(2, "La tercera termina con una palabra que exige concen-"),
            Docs.page(3, "tración sostenida para seguir el hilo del libro."),
        )
        val hyphenation = HyphenationCleaner(HyphenLexicon { it == "concentración" }, SyllablePlausibility { false })
        val cleaned = hyphenation.clean(extracted).doc
        val body = DocumentComposer.compose(cleaned).body
        body shouldContain "exige concentración sostenida"

        val starts = PageAligner.align(cleaned, body)
        starts.pages.toList() shouldContainExactly listOf(0, 1, 2, 3)
        starts.offsets.last() shouldBe body.indexOf("concentración")

        val words = wordStartsOf(body)
        val joined = words.indexOfFirst { it == body.indexOf("concentración") }
        val map = PageMap.of(starts, words)
        map.pageAt(joined) shouldBe 3
        map.pageAt(joined - 1) shouldBe 2
    }

    "sin cuerpo no hay páginas, y una página en blanco o casi vacía no entra" {
        PageAligner.align(DocumentModel(emptyList()), "").size shouldBe 0

        val onlyTitles = Docs.doc(
            Page(
                0,
                Docs.PAGE_WIDTH,
                Docs.PAGE_HEIGHT,
                listOf(
                    line("CAPÍTULO 1", role = LineRole.HEADING, headingLevel = 1),
                    line("1 Una nota al pie que no es cuerpo.", role = LineRole.FOOTNOTE),
                ),
            ),
        )
        DocumentComposer.compose(onlyTitles).body shouldBe ""
        PageAligner.align(onlyTitles, "").size shouldBe 0
        // ni aunque el cuerpo traiga ese mismo texto: sin líneas de cuerpo no hay ancla
        PageAligner.align(onlyTitles, "Capítulo 1. Una nota al pie que no es cuerpo.").size shouldBe 0

        val doc = Docs.doc(
            Docs.page(0, "Primera página con cuerpo de sobra para su ancla."),
            Page(1, Docs.PAGE_WIDTH, Docs.PAGE_HEIGHT, emptyList()),
            Docs.page(2, "   "),
            Docs.page(3, "Fin."),
            Docs.page(4, "Última página, también con cuerpo de sobra."),
        )
        val body = DocumentComposer.compose(doc).body
        val starts = PageAligner.align(doc, body)
        starts.pages.toList() shouldContainExactly listOf(0, 4)
        starts.offsets.toList() shouldContainExactly listOf(0, body.indexOf("Última"))
        // «Fin.» se queda en la página anterior que sí entró
        val words = wordStartsOf(body)
        PageMap.of(starts, words).pageAt(words.indexOfFirst { it == body.indexOf("Fin") }) shouldBe 0
    }

    "un rango de páginas conserva los índices del original" {
        val doc = Docs.doc(
            Docs.page(12, "El capítulo segundo empieza en la página trece del libro."),
            Docs.page(13, "La página catorce sigue con la misma idea y la desarrolla."),
            Docs.page(14, "Y la quince la cierra con un ejemplo que se entiende bien."),
        )
        val body = DocumentComposer.compose(doc).body
        val starts = PageAligner.align(doc, body)
        starts.pages.toList() shouldContainExactly listOf(12, 13, 14)
        starts.offsets.toList() shouldContainExactly listOf(0, body.indexOf("La página"), body.indexOf("Y la"))
    }

    "una página cuyo ancla cayó en lo editado no entra, y sus palabras quedan en la anterior" {
        val doc = Docs.doc(
            Docs.page(0, "La primera página habla de la memoria de trabajo y de sus límites."),
            Docs.page(1, "La segunda página explica cómo se mide esa memoria en el laboratorio."),
            Docs.page(2, "La tercera página resume lo anterior con un ejemplo sencillo."),
        )
        // el principio de la segunda página, reescrito a mano en la revisión
        val body = DocumentComposer.compose(doc).body.replace("La segunda página explica cómo", "Aquí se cuenta cómo")
        val starts = PageAligner.align(doc, body)
        starts.pages.toList() shouldContainExactly listOf(0, 2)
        val words = wordStartsOf(body)
        val map = PageMap.of(starts, words)
        map.pageAt(words.indexOfFirst { it == body.indexOf("Aquí") }) shouldBe 0
        map.pageAt(words.indexOfFirst { it == body.indexOf("La tercera") }) shouldBe 2
    }

    "dos páginas que empiezan igual: la segunda se busca detrás del ancla de la primera" {
        val doc = Docs.doc(
            Docs.page(0, "Una frase que se repite al principio de dos páginas seguidas y aquí termina la primera."),
            Docs.page(1, "Una frase que se repite al principio de dos páginas seguidas pero aquí sigue la segunda."),
        )
        val body = DocumentComposer.compose(doc).body
        PageAligner.align(doc, body).offsets.toList() shouldContainExactly listOf(0, body.indexOf("Una frase", 1))
    }

    "un ancla que solo aparece más allá de la ventana no se toma" {
        val first = "La primera página empieza con esta frase bastante larga."
        val second = "La segunda página tiene otra frase, también larga."
        val doc = Docs.doc(Docs.page(0, first), Docs.page(1, second))
        // 1.400 letras que el documento no tiene, entre las dos páginas: el ancla de la segunda queda
        // a más de 4 × (47 + 41) letras del cursor
        val filler = List(200) { "relleno" }.joinToString(" ")
        val body = "$first\n$filler\n$second"
        PageAligner.align(doc, body).pages.toList() shouldContainExactly listOf(0)
        PageAligner.align(doc, body, PageAlignConfig(searchWindowFactor = 50)).pages.toList() shouldContainExactly
            listOf(0, 1)
    }

    "un espacio fino no separa: la página que empieza en «UU.» empieza en «EE. UU.»" {
        val doc = Docs.doc(
            Docs.page(0, "Un informe largo con los datos de EE."),
            Docs.page(1, "UU. y de otros países del mundo entero."),
        )
        // la sigla con su espacio fino, que el tokenizador lee como un solo token
        val body = "Un informe largo con los datos de EE." + CharacterNormalizer.THIN_SPACE +
            "UU. y de otros países del mundo entero."
        val starts = PageAligner.align(doc, body)
        starts.offsets.toList() shouldContainExactly listOf(0, body.indexOf("EE."))
        val words = wordStartsOf(body)
        PageMap.of(starts, words).pageAt(words.indexOfFirst { it == body.indexOf("EE.") }) shouldBe 1
    }

    "dos páginas que empiezan en el mismo token: entra la primera, y la siguiente no se pierde" {
        val doc = DocumentModel(
            listOf(
                Page(0, 0f, 0f, listOf(TextLine(listOf(TextRun("Anticonstitucional")), breakAfter = LineBreak.NONE))),
                Page(1, 0f, 0f, listOf(TextLine(listOf(TextRun("mentepalabraslarguísimas"))))),
                Page(2, 0f, 0f, listOf(TextLine(listOf(TextRun("Y otra página normal con sus palabras."))))),
            ),
        )
        val body = DocumentComposer.compose(doc).body
        body shouldBe "Anticonstitucionalmentepalabraslarguísimas\nY otra página normal con sus palabras."
        val starts = PageAligner.align(doc, body)
        starts.pages.toList() shouldContainExactly listOf(0, 2)
        starts.offsets.toList() shouldContainExactly listOf(0, body.indexOf("Y otra"))
    }

    "una página cuyo índice no crece no entra" {
        val doc = Docs.doc(
            Docs.page(5, "La página cinco va primero en este documento raro."),
            Docs.page(3, "La página tres llega después por un error del extractor."),
            Docs.page(7, "La página siete vuelve al orden de siempre."),
        )
        val body = DocumentComposer.compose(doc).body
        PageAligner.align(doc, body).pages.toList() shouldContainExactly listOf(5, 7)
    }

    "la configuración por defecto es 40, 12 y 4, y rechaza un mínimo fuera del ancla o una ventana menor que 1" {
        PageAlignConfig() shouldBe PageAlignConfig(anchorChars = 40, minAnchorChars = 12, searchWindowFactor = 4)
        shouldThrow<IllegalArgumentException> { PageAlignConfig(anchorChars = 10, minAnchorChars = 11) }
        shouldThrow<IllegalArgumentException> { PageAlignConfig(minAnchorChars = 0) }
        shouldThrow<IllegalArgumentException> { PageAlignConfig(searchWindowFactor = 0) }
    }

    "PageStarts exige dos listas del mismo tamaño, estrictamente crecientes y sin negativos" {
        shouldThrow<IllegalArgumentException> { PageStarts(intArrayOf(1), IntArray(0)) }
        shouldThrow<IllegalArgumentException> { PageStarts(intArrayOf(1, 1), intArrayOf(0, 5)) }
        shouldThrow<IllegalArgumentException> { PageStarts(intArrayOf(1, 2), intArrayOf(5, 3)) }
        shouldThrow<IllegalArgumentException> { PageStarts(intArrayOf(-1), intArrayOf(0)) }
        PageStarts(intArrayOf(12, 14), intArrayOf(0, 90)).size shouldBe 2
    }
})

/** Los separadores del tokenizador (`TextScanner`): blancos y saltos, menos los dos espacios que unen `EE. UU.`. */
private fun separates(c: Char): Boolean = (c.isWhitespace() || c == Char(0x85)) &&
    c != CharacterNormalizer.THIN_SPACE &&
    c != CharacterNormalizer.NARROW_NO_BREAK_SPACE

private fun wordStartsOf(body: String): IntArray =
    alignTokenizer.tokenize(body).filter { it.isWord }.map { it.start }.toIntArray()

/** `prefix[i]` son las letras y cifras de `body[0, i)`: la posición de cada carácter en el cuerpo reducido. */
private fun letterPrefix(body: String): IntArray {
    val prefix = IntArray(body.length + 1)
    body.forEachIndexed { i, c -> prefix[i + 1] = prefix[i] + if (c.isLetterOrDigit()) 1 else 0 }
    return prefix
}

/** Lo que el generador sabe de una página con cuerpo: dónde empieza su primera línea y cuántas letras tiene. */
private data class ExpectedStart(
    val page: Int,
    val offset: Int,
    val letters: Int,
)

/** Un documento generado con el cuerpo que tiene que dar DocumentComposer y el principio de cada página. */
private class AlignSample(
    val doc: DocumentModel,
    val body: String,
    val starts: List<ExpectedStart>,
) {
    override fun toString(): String = "AlignSample(pages=${doc.pages.map { it.index }}, starts=$starts, body=«$body»)"
}

/**
 * Palabras que no se repiten: una del vocabulario de SpanishText con un contador de cuatro cifras
 * detrás («memoria1017»). En el cuerpo reducido a letras y cifras, cada contador es una racha de
 * cuatro cifras entre letras y ninguno es prefijo de otro, así que el ancla de una página solo aparece
 * donde empieza la página.
 */
private class CountedWords {
    private var counter = FIRST_COUNTER

    fun phrase(
        random: Random,
        min: Int,
        max: Int,
    ): String = List(random.nextInt(min, max + 1)) { next(random) }.joinToString(" ")

    private fun next(random: Random): String {
        val word = SpanishText.words.random(random) + counter++
        return when (random.nextInt(12)) {
            0 -> "¿" + word.replaceFirstChar { it.uppercaseChar() } + "?"
            1 -> "«$word»"
            2 -> "$word,"
            3 -> word.replaceFirstChar { it.uppercaseChar() }
            else -> word
        }
    }

    private companion object {
        const val FIRST_COUNTER = 1000
    }
}

/**
 * Lo que DocumentComposer hace con estas líneas, escrito aparte y con solo las reglas que usan: cada
 * línea de cuerpo se une a la anterior con el salto de esta (espacio o fin de párrafo), un título
 * fuerza un fin de párrafo y las notas al pie no tocan el cuerpo.
 */
private class BodyOracle {
    private val body = StringBuilder()
    private var pending = LineBreak.PARAGRAPH

    /** Añade [line] y devuelve dónde empieza en el cuerpo, o -1 si no va al cuerpo. */
    fun add(line: TextLine): Int {
        var at = -1
        when (line.role) {
            LineRole.BODY -> {
                if (body.isNotEmpty()) body.append(if (pending == LineBreak.SPACE) ' ' else '\n')
                at = body.length
                body.append(line.text)
                pending = line.breakAfter
            }
            LineRole.HEADING -> pending = LineBreak.PARAGRAPH
            else -> Unit
        }
        return at
    }

    fun text(): String = body.toString()
}

private fun alignSamples(): Arb<AlignSample> = arbitrary { rs -> alignSample(rs.random) }

/**
 * De 1 a 40 páginas con índices que crecen, a veces con huecos como los de un rango: en blanco, solo
 * con título y nota, casi vacías o de prosa con saltos de espacio o de párrafo, a veces con título
 * delante y notas en medio.
 */
private fun alignSample(random: Random): AlignSample {
    val words = CountedWords()
    val oracle = BodyOracle()
    val pages = ArrayList<Page>()
    val starts = ArrayList<ExpectedStart>()
    var index = random.nextInt(0, 30)
    repeat(random.nextInt(1, 41)) {
        val lines = pageLines(random, words)
        pages += Page(index, Docs.PAGE_WIDTH, Docs.PAGE_HEIGHT, lines)
        val first = lines.map { oracle.add(it) }.firstOrNull { it >= 0 }
        val letters = lines.filter { it.role == LineRole.BODY }.sumOf { l -> l.text.count { it.isLetterOrDigit() } }
        if (first != null) starts += ExpectedStart(index, first, letters)
        index += random.nextInt(1, 3)
    }
    return AlignSample(DocumentModel(pages), oracle.text(), starts)
}

private fun pageLines(
    random: Random,
    words: CountedWords,
): List<TextLine> = when (random.nextInt(10)) {
    0 -> emptyList()
    1 -> listOf(
        line(words.phrase(random, 1, 4), role = LineRole.HEADING, headingLevel = 1),
        line(words.phrase(random, 2, 6), role = LineRole.FOOTNOTE),
    )
    2 -> listOf(line(words.phrase(random, 1, 2), breakAfter = randomBreak(random)))
    else -> prose(random, words)
}

private fun prose(
    random: Random,
    words: CountedWords,
): List<TextLine> {
    val lines = ArrayList<TextLine>()
    if (random.nextInt(5) == 0) {
        lines += line(words.phrase(random, 1, 4), role = LineRole.HEADING, headingLevel = 1 + random.nextInt(2))
    }
    repeat(random.nextInt(1, 6)) { lines += line(words.phrase(random, 1, 7), breakAfter = randomBreak(random)) }
    if (random.nextInt(4) == 0) {
        lines.add(random.nextInt(lines.size + 1), line(words.phrase(random, 2, 6), role = LineRole.FOOTNOTE))
    }
    return lines
}

private fun randomBreak(random: Random): LineBreak = if (random.nextBoolean()) LineBreak.SPACE else LineBreak.PARAGRAPH

/** Un párrafo borrado del cuerpo de [sample]: los caracteres `[from, to)`, con uno de sus saltos. */
private class ParagraphEdit(
    val sample: AlignSample,
    val from: Int,
    val to: Int,
) {
    val body: String get() = sample.body.removeRange(from, to)

    override fun toString(): String = "ParagraphEdit(from=$from, to=$to, sample=$sample)"
}

/**
 * Borra un párrafo al azar. Se descartan los párrafos seguidos de otro que empieza por la misma letra:
 * ahí el trozo de un ancla que cae en lo borrado puede seguir apareciendo por casualidad, y con él una
 * página de más o una de menos, el ±1 que D15 acepta. La propiedad es sobre lo que no depende del azar.
 */
private fun paragraphEdits(): Arb<ParagraphEdit> = arbitrary { rs ->
    val sample = alignSample(rs.random)
    val bounds = paragraphBounds(sample.body)
    val candidates = bounds.indices.filter { k ->
        k == bounds.lastIndex || firstLetter(sample.body, bounds[k]) != firstLetter(sample.body, bounds[k + 1])
    }
    if (candidates.isEmpty()) {
        ParagraphEdit(sample, 0, 0)
    } else {
        val k = candidates[rs.random.nextInt(candidates.size)]
        val (start, end) = bounds[k]
        when {
            k < bounds.lastIndex -> ParagraphEdit(sample, start, end + 1) // con el salto de detrás
            k > 0 -> ParagraphEdit(sample, start - 1, end) // el último, con el salto de delante
            else -> ParagraphEdit(sample, start, end) // el único
        }
    }
}

/** Los párrafos de [body] como pares `[inicio, fin)`. */
private fun paragraphBounds(body: String): List<Pair<Int, Int>> {
    if (body.isEmpty()) return emptyList()
    val bounds = ArrayList<Pair<Int, Int>>()
    var start = 0
    body.forEachIndexed { i, c ->
        if (c == '\n') {
            bounds += start to i
            start = i + 1
        }
    }
    bounds += start to body.length
    return bounds
}

private fun firstLetter(
    body: String,
    bounds: Pair<Int, Int>,
): Char? = (bounds.first until bounds.second).firstOrNull { body[it].isLetterOrDigit() }
    ?.let { body[it].lowercaseChar() }

/**
 * Un documento de prosa con vocabulario repetido, un cuerpo que puede no tener nada que ver con él y
 * una configuración cualquiera.
 */
private class MessyAlignCase(
    val doc: DocumentModel,
    val body: String,
    val config: PageAlignConfig,
) {
    override fun toString(): String =
        "MessyAlignCase(config=$config, pages=${doc.pages.map { it.index }}, body=«$body»)"
}

private fun messyCases(): Arb<MessyAlignCase> = arbitrary { rs ->
    val random = rs.random
    val words = SpanishText.text(minWords = 20, maxWords = 400).sample(rs).value
        .split(' ', '\n')
        .filter { it.isNotEmpty() }
    val doc = DocumentModel(messyPages(words, random))
    val composed = DocumentComposer.compose(doc).body
    val body = when (random.nextInt(5)) {
        0 -> composed
        1 -> SpanishText.text(minWords = 10, maxWords = 300).sample(rs).value
        2 -> mangled(composed, random)
        3 -> composed + "\n" + composed
        else -> ""
    }
    val anchor = random.nextInt(1, 61)
    val alignConfig = if (random.nextBoolean()) {
        PageAlignConfig()
    } else {
        PageAlignConfig(anchor, random.nextInt(1, anchor + 1), random.nextInt(1, 7))
    }
    MessyAlignCase(doc, body, alignConfig)
}

/** Renglones de 2 a 10 palabras en páginas de 0 a 8, con papeles y saltos cualesquiera y algún índice que no crece. */
private fun messyPages(
    words: List<String>,
    random: Random,
): List<Page> {
    val lines = ArrayDeque(words.chunked(random.nextInt(2, 11)) { it.joinToString(" ") })
    val pages = ArrayList<Page>()
    var index = random.nextInt(0, 10)
    while (lines.isNotEmpty()) {
        val count = minOf(lines.size, random.nextInt(0, 9))
        pages += Page(index, Docs.PAGE_WIDTH, Docs.PAGE_HEIGHT, List(count) { messyLine(lines.removeFirst(), random) })
        index = if (random.nextInt(8) == 0) {
            (index - random.nextInt(0, 3)).coerceAtLeast(0)
        } else {
            index + random.nextInt(1, 3)
        }
    }
    return pages
}

private fun messyLine(
    text: String,
    random: Random,
): TextLine {
    val role = when (random.nextInt(10)) {
        0 -> LineRole.HEADING
        1 -> LineRole.FOOTNOTE
        else -> LineRole.BODY
    }
    return TextLine(
        runs = listOf(TextRun(text)),
        role = role,
        breakAfter = LineBreak.entries.random(random),
        headingLevel = if (role == LineRole.HEADING) 1 else 0,
    )
}

/** De 1 a 5 cortes o inserciones en sitios cualesquiera, también a mitad de palabra. */
private fun mangled(
    text: String,
    random: Random,
): String {
    val sb = StringBuilder(text)
    repeat(random.nextInt(1, 6)) {
        val at = random.nextInt(sb.length + 1)
        if (random.nextBoolean()) {
            sb.delete(at, minOf(sb.length, at + random.nextInt(0, 200)))
        } else {
            sb.insert(at, List(random.nextInt(1, 30)) { SpanishText.words.random(random) }.joinToString(" "))
        }
    }
    return sb.toString()
}
