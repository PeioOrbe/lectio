package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.CleanResult
import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.DocumentComposer
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.RemovedSpan
import app.lectio.engine.ingest.TextCleaner
import app.lectio.engine.ingest.TextLine
import app.lectio.engine.ingest.testing.Docs
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll

/**
 * Páginas de libro sobre la página A5 de [Docs]: la banda del 8 % acaba en y = 47,6 arriba y
 * empieza en y = 547,4 abajo; el cuerpo va de y = 60 a y = 540.
 */
internal object Book {
    const val TOP = 35f
    const val BOTTOM = 570f
    private const val FOOTER_X = 205f
    private const val SMALL = 9f

    val body = listOf("El cerebro humano puede procesar información", "visual con enorme rapidez cuando atiende.")

    /** Una página con su encabezado arriba, su pie abajo y [lines] de cuerpo en medio. */
    fun page(
        index: Int,
        header: String? = null,
        footer: String? = null,
        lines: List<String> = body,
    ): Page {
        val all = buildList {
            header?.let { add(Docs.line(it, y = TOP, fontSize = SMALL)) }
            lines.forEachIndexed { i, t -> add(Docs.line(t, y = Docs.FIRST_BASELINE + i * Docs.LEADING)) }
            footer?.let { add(Docs.line(it, x = FOOTER_X, y = BOTTOM, fontSize = SMALL)) }
        }
        return Page(index, Docs.PAGE_WIDTH, Docs.PAGE_HEIGHT, all)
    }

    fun texts(page: Page): List<String> = page.lines.map { it.text }

    /** Un número en romanos, en minúsculas. */
    fun roman(n: Int): String {
        val values = listOf(1000 to "m", 900 to "cm", 500 to "d", 400 to "cd", 100 to "c", 90 to "xc", 50 to "l")
            .plus(listOf(40 to "xl", 10 to "x", 9 to "ix", 5 to "v", 4 to "iv", 1 to "i"))
        var rest = n
        return buildString {
            for ((v, s) in values) {
                while (rest >= v) {
                    append(s)
                    rest -= v
                }
            }
        }
    }

    fun inBand(
        page: Page,
        line: TextLine,
    ): Boolean = line.y < page.heightPt * 0.08f || line.y > page.heightPt * (1 - 0.08f)

    private val headers =
        listOf("LA MEMORIA DE TRABAJO", "María Olaizola", "Capítulo 3 — 47", "Revista de Psicología, 2024")

    /**
     * Documentos de 1 a 12 páginas con encabezados (alternos o no) y pies con números en secuencia,
     * romanos, cifras sueltas y adornos, y un cuerpo que repite a propósito los mismos textos y las
     * mismas cifras **fuera** de las bandas, con líneas pegadas a sus bordes: si un limpiador mirase
     * fuera de la banda, se los llevaría.
     */
    val bandDocs: Arb<DocumentModel> = arbitrary { rs ->
        val r = rs.random
        val first = r.nextInt(0, 30)
        val pages = (first until first + r.nextInt(1, 13)).map { index ->
            val lines = ArrayList<TextLine>()
            if (r.nextInt(5) > 0) {
                val header = if (r.nextBoolean()) headers[index % 2] else headers.random(r)
                lines += Docs.line(header, y = r.nextFloat() * 47.5f)
            }
            repeat(r.nextInt(2, 10)) {
                val text = when (r.nextInt(6)) {
                    0 -> headers.random(r)
                    1 -> "${index + 1}"
                    2 -> "— ${roman(index + 1)} —"
                    else -> List(r.nextInt(1, 10)) { SpanishText.words.random(r) }.joinToString(" ")
                }
                lines += Docs.line(text, y = 47.7f + r.nextFloat() * 499.6f)
            }
            if (r.nextInt(5) > 0) {
                val footer = when (r.nextInt(5)) {
                    0 -> "— ${index + 1} —"
                    1 -> roman(index + 1)
                    2 -> "1984"
                    3 -> "Borrador"
                    else -> "${index + 1}"
                }
                lines += Docs.line(footer, y = 547.5f + r.nextFloat() * 47f)
            }
            Page(index, Docs.PAGE_WIDTH, Docs.PAGE_HEIGHT, lines)
        }
        DocumentModel(pages)
    }

    /** Lo que un limpiador geométrico no puede hacer: tocar una línea de fuera de las bandas. */
    fun checkOnlyBandsTouched(
        cleaner: TextCleaner,
        doc: DocumentModel,
    ): CleanResult {
        val result = cleaner.clean(doc)
        result.doc.pages.map { it.index } shouldBe doc.pages.map { it.index }
        result.doc.pages.zip(doc.pages).forAll { (after, before) ->
            after.lines.filterNot { inBand(after, it) } shouldBe before.lines.filterNot { inBand(before, it) }
            before.lines.filter { inBand(before, it) }.containsAll(after.lines.filter { inBand(after, it) }) shouldBe
                true
        }
        val lost = doc.pages.sumOf { it.lines.size } - result.doc.pages.sumOf { it.lines.size }
        result.removed.size shouldBe lost
        result.affected shouldBe lost
        return result
    }
}

/** docs/05 §3.2, con las páginas pares y las impares contadas también por separado. */
class RepeatedHeaderFooterCleanerTest : StringSpec({
    val cleaner = RepeatedHeaderFooterCleaner()

    /** Un libro de 8 páginas (20 a 27) con el título en las pares y la autora en las impares. */
    fun alternatingBook(pages: IntRange = 20..27): DocumentModel = DocumentModel(
        pages.map { i ->
            val header = when {
                i == pages.first -> null // apertura de capítulo: sin encabezado
                i % 2 == 0 -> "LA MEMORIA DE TRABAJO"
                else -> "María Olaizola"
            }
            Book.page(i, header = header, footer = "${i + 1}")
        },
    )

    "normalizeForComparison iguala cifras, mayúsculas y espacios (docs/05 §3.2)" {
        listOf(
            "Capítulo 3 — 47" to "capítulo # — #",
            "Capítulo 3 — 48" to "capítulo # — #",
            "9 · La memoria" to "# · la memoria",
            "10 · La memoria" to "# · la memoria",
            "  LA   Memoria\u00A0de\ttrabajo  " to "la memoria de trabajo",
            "Revista de Psicología, 2024" to "revista de psicología, #",
        ).forAll { (text, key) -> RepeatedHeaderFooterCleaner.normalizeForComparison(text) shouldBe key }
    }

    "libro de 8 páginas: el encabezado alterno se va, el cuerpo y los números de página se quedan" {
        val book = alternatingBook()

        val result = cleaner.clean(book)

        result.removed shouldContainExactly listOf(
            RemovedSpan(CleanerIds.HEADERS_FOOTERS, 21, "María Olaizola"),
            RemovedSpan(CleanerIds.HEADERS_FOOTERS, 22, "LA MEMORIA DE TRABAJO"),
            RemovedSpan(CleanerIds.HEADERS_FOOTERS, 23, "María Olaizola"),
            RemovedSpan(CleanerIds.HEADERS_FOOTERS, 24, "LA MEMORIA DE TRABAJO"),
            RemovedSpan(CleanerIds.HEADERS_FOOTERS, 25, "María Olaizola"),
            RemovedSpan(CleanerIds.HEADERS_FOOTERS, 26, "LA MEMORIA DE TRABAJO"),
            RemovedSpan(CleanerIds.HEADERS_FOOTERS, 27, "María Olaizola"),
        )
        result.affected shouldBe 7
        result.doc.pages.forAll { page -> Book.texts(page) shouldBe Book.body + "${page.index + 1}" }
        cleaner.id shouldBe CleanerIds.HEADERS_FOOTERS
    }

    "la regla de docs/05 §3.2 sola no ve el encabezado alterno: cada uno está en la mitad de las páginas o menos" {
        val globalOnly = RepeatedHeaderFooterCleaner(HeaderFooterConfig(minPagesPerParity = Int.MAX_VALUE))
        globalOnly.clean(alternatingBook()).removed.shouldBeEmpty()
    }

    "con los números de página, el libro queda solo con su cuerpo" {
        val headersGone = cleaner.clean(alternatingBook()).doc
        val result = PageNumberCleaner().clean(headersGone)

        result.removed.size shouldBe 8
        result.doc.pages.forAll { page -> Book.texts(page) shouldBe Book.body }
        val body = DocumentComposer.compose(result.doc).body
        body shouldNotContain "Olaizola"
        body shouldNotContain "MEMORIA"
    }

    "con 3 páginas de cada paridad la regla de las paridades no actúa" {
        cleaner.clean(alternatingBook(20..25)).removed.shouldBeEmpty()
    }

    "los números no cuentan: «Capítulo 3 — 9» y «Capítulo 3 — 10» son el mismo encabezado" {
        val doc = DocumentModel(
            (6..10).map { i ->
                val lines = if (i == 8) Book.body + "Capítulo 3 — 12" else Book.body
                Book.page(i, header = "Capítulo 3 — ${i + 1}", lines = lines)
            },
        )

        val result = cleaner.clean(doc)

        result.removed.map { it.text } shouldContainExactly (7..11).map { "Capítulo 3 — $it" }
        Book.texts(result.doc.pages[2]) shouldBe Book.body + "Capítulo 3 — 12"
    }

    "un pie repetido abajo también se va" {
        val doc = DocumentModel((0..4).map { Book.page(it, footer = "Lectio · Documento de trabajo") })
        cleaner.clean(doc).removed.size shouldBe 5
    }

    "dos páginas: se va lo que está en las dos y se queda lo que está en una" {
        val doc = Docs.doc(
            Book.page(0, header = "Informe anual 2024", footer = "Borrador"),
            Book.page(1, header = "Informe anual 2024"),
        )

        val result = cleaner.clean(doc)

        result.removed shouldContainExactly listOf(
            RemovedSpan(CleanerIds.HEADERS_FOOTERS, 0, "Informe anual 2024"),
            RemovedSpan(CleanerIds.HEADERS_FOOTERS, 1, "Informe anual 2024"),
        )
        Book.texts(result.doc.pages[0]) shouldBe Book.body + "Borrador"
    }

    "una sola página no se repite: no pierde nada, aunque 1 ≥ 0,6 × 1" {
        val doc = Docs.doc(Book.page(0, header = "Informe anual 2024", footer = "Borrador"))
        cleaner.clean(doc).doc shouldBe doc
    }

    "dos aperturas de capítulo en lo alto de la página no son un encabezado; sin el mínimo por paridad, sí" {
        val doc = DocumentModel(
            (0..3).map { i -> Book.page(i, header = if (i % 2 == 0) "Capítulo ${i / 2 + 1}" else null) },
        )
        cleaner.clean(doc).removed.shouldBeEmpty()
        val noMinimum = RepeatedHeaderFooterCleaner(HeaderFooterConfig(minPagesPerParity = 2))
        noMinimum.clean(doc).removed.map { it.text } shouldContainExactly listOf("Capítulo 1", "Capítulo 2")
    }

    "sin geometría devuelve el documento tal cual" {
        val doc = Docs.plain(
            "Informe anual 2024" to LineBreak.PARAGRAPH,
            "Texto." to LineBreak.PARAGRAPH,
            "Informe anual 2024" to LineBreak.PARAGRAPH,
        )
        val result = cleaner.clean(doc)
        result.doc shouldBeSameInstanceAs doc
        result.affected shouldBe 0
        cleaner.clean(DocumentModel(emptyList())).removed.shouldBeEmpty()
    }

    "la configuración rechaza valores sin sentido" {
        shouldThrow<IllegalArgumentException> { HeaderFooterConfig(minRepetitionRatio = 0.0) }
        shouldThrow<IllegalArgumentException> { HeaderFooterConfig(minRepetitionRatio = 1.5) }
        shouldThrow<IllegalArgumentException> { HeaderFooterConfig(bandRatio = 0f) }
        shouldThrow<IllegalArgumentException> { HeaderFooterConfig(bandRatio = 0.5f) }
        shouldThrow<IllegalArgumentException> { HeaderFooterConfig(minPagesPerParity = 0) }
    }

    "no toca ninguna línea de fuera de las bandas (propiedad)" {
        checkAll(SpanishText.config, Book.bandDocs) { doc -> Book.checkOnlyBandsTouched(cleaner, doc) }
    }

    "un encabezado en todas las páginas se va siempre que haya al menos dos (propiedad)" {
        checkAll(SpanishText.config, Book.bandDocs) { doc ->
            val withHeader = doc.mapPages { page ->
                page.copy(lines = page.lines + Docs.line("Revista de Lectura, vol. ${page.index}", y = 20f))
            }
            val removed = cleaner.clean(withHeader).removed.count { it.text.startsWith("Revista de Lectura") }
            removed shouldBe if (doc.pages.size >= 2) doc.pages.size else 0
        }
    }
})
