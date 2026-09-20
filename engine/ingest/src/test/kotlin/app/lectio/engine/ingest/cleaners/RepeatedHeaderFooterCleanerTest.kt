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
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.int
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

/** docs/05 §3.2, con las páginas pares y las impares contadas también por separado y las rachas. */
class RepeatedHeaderFooterCleanerTest : StringSpec({
    val cleaner = RepeatedHeaderFooterCleaner()

    /** El título en las páginas pares y la autora en las impares; la primera, sin encabezado. */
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

    /** La fracción de las páginas de [doc] que llevan [text]: las de [parity] (0 pares, 1 impares) o todas. */
    fun share(
        doc: DocumentModel,
        text: String,
        parity: Int? = null,
    ): Double {
        val pages = doc.pages.filter { parity == null || it.index % 2 == parity }
        return pages.count { text in Book.texts(it) }.toDouble() / pages.size
    }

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

    "la clave de comparación deja las cifras de lo que tiene forma de número de página" {
        listOf(
            "12" to "12",
            " — 12  — " to "— 12 —",
            "XIV" to "xiv",
            "2024" to "2024",
            "1/12" to "#/#",
            "19/9/26, 16:35" to "#/#/#, #:#",
            "© 2024" to "© #",
            "Capítulo 3 — 47" to "capítulo # — #",
        ).forAll { (text, key) -> RepeatedHeaderFooterCleaner.comparisonKey(text) shouldBe key }
    }

    "libro de 8 páginas: el encabezado alterno se va, el cuerpo y los números de página se quedan" {
        val book = alternatingBook()
        // cada encabezado está en menos del 60 % de las páginas: la regla de docs/05 §3.2 sola no lo ve
        share(book, "LA MEMORIA DE TRABAJO") shouldBeLessThan 0.6
        share(book, "María Olaizola") shouldBeLessThan 0.6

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

    "con los números de página, el libro queda solo con su cuerpo" {
        val headersGone = cleaner.clean(alternatingBook()).doc
        val result = PageNumberCleaner().clean(headersGone)

        result.removed.size shouldBe 8
        result.doc.pages.forAll { page -> Book.texts(page) shouldBe Book.body }
        val body = DocumentComposer.compose(result.doc).body
        body shouldNotContain "Olaizola"
        body shouldNotContain "MEMORIA"
    }

    "un artículo de 4 a 7 páginas también pierde su encabezado alterno; lo que está en una sola página se queda" {
        // de la página 0 en adelante: la primera sin encabezado, el título en las pares y la autora en las impares
        listOf(
            Triple(4, listOf(1, 3), 1), // el título solo está en la 2: no se repite
            Triple(5, listOf(1, 2, 3, 4), 0),
            Triple(6, listOf(1, 2, 3, 4, 5), 0),
            Triple(7, listOf(1, 2, 3, 4, 5, 6), 0),
        ).forAll { (pages, removedFrom, titlesLeft) ->
            val result = cleaner.clean(alternatingBook(0 until pages))
            result.removed.map { it.pageIndex } shouldContainExactly removedFrom
            result.doc.pages.filter { it.index in removedFrom }.forAll { page ->
                Book.texts(page) shouldBe Book.body + "${page.index + 1}"
            }
            result.doc.allLines().count { it.text == "LA MEMORIA DE TRABAJO" } shouldBe titlesLeft
        }
    }

    "7 páginas (0 a 6): lo que está en 3 de las 4 pares se va; en 2 de las 4, no" {
        fun withHeaderOn(vararg on: Int) =
            DocumentModel((0..6).map { i -> Book.page(i, header = if (i in on) "Informe de lectura" else null) })

        // 0, 2 y 6 no son una racha: se va por la paridad (3 de 4), con el 43 % de todas las páginas
        cleaner.clean(withHeaderOn(0, 2, 6)).removed.map { it.pageIndex } shouldContainExactly listOf(0, 2, 6)
        cleaner.clean(withHeaderOn(2, 6)).removed.shouldBeEmpty()
        cleaner.clean(withHeaderOn(0, 4)).removed.shouldBeEmpty()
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

    "una web guardada como PDF: la fecha y hora de arriba y el «n/12» de abajo se van, sin letras" {
        val doc = DocumentModel(
            (0 until 12).map { i ->
                val page = Book.page(i)
                page.copy(
                    lines = listOf(
                        Docs.line("19/9/26, 16:35", x = 20f, y = 20f, fontSize = 8f),
                        Docs.line("La memoria de trabajo | Blog de lectura", x = 150f, y = 20f, fontSize = 8f),
                    ) + page.lines + listOf(
                        Docs.line("https://ejemplo.org/memoria", x = 20f, y = 580f, fontSize = 8f),
                        Docs.line("${i + 1}/12", x = 380f, y = 580f, fontSize = 8f),
                    ),
                )
            },
        )
        // ninguna de las dos tiene forma de número de página: solo este limpiador puede quitarlas
        PageNumberCleaner.pageNumberValue("19/9/26, 16:35") shouldBe null
        PageNumberCleaner.pageNumberValue("1/12") shouldBe null

        val result = cleaner.clean(doc)

        result.removed.size shouldBe 48
        result.removed.filter { it.pageIndex == 11 }.map { it.text } shouldContainExactly listOf(
            "19/9/26, 16:35",
            "La memoria de trabajo | Blog de lectura",
            "https://ejemplo.org/memoria",
            "12/12",
        )
        result.doc.pages.forAll { page -> Book.texts(page) shouldBe Book.body }
    }

    "un «© 2024» o un «2024» fijo en todas las páginas se va; los números de página se quedan" {
        listOf("© 2024", "2024").forAll { fixed ->
            val doc = DocumentModel((0..4).map { i -> Book.page(i, header = "${i + 1}", footer = fixed) })

            val result = cleaner.clean(doc)

            result.removed shouldBe (0..4).map { RemovedSpan(CleanerIds.HEADERS_FOOTERS, it, fixed) }
            result.doc.pages.forAll { page -> Book.texts(page) shouldBe listOf("${page.index + 1}") + Book.body }
        }
    }

    "libro de 40 páginas: la autora y el título de cada capítulo se van, aunque la paridad se desplace" {
        val titles =
            listOf("La memoria de trabajo", "Atención y velocidad", "El movimiento de los ojos", "Leer deprisa")
        // el capítulo 3 empieza en una página impar: el PDF omitió la página en blanco
        val starts = listOf(0, 10, 19, 29)
        val book = DocumentModel(
            (0 until 40).map { i ->
                val chapter = starts.indexOfLast { it <= i }
                val header = when (val k = i - starts[chapter]) {
                    0 -> "Capítulo ${chapter + 1}" // la apertura, en lo alto de la página
                    else -> if (k % 2 == 1) "María Olaizola" else titles[chapter]
                }
                Book.page(i, header = header, footer = "${i + 1}")
            },
        )
        // ninguno llega al 60 % de las páginas, ni de las pares, ni de las impares: solo los ve la racha
        (titles + "María Olaizola").forAll { header ->
            listOf(null, 0, 1).forAll { parity -> share(book, header, parity) shouldBeLessThan 0.6 }
        }

        val result = cleaner.clean(book)

        result.removed.map { it.pageIndex } shouldContainExactly (0 until 40).filterNot { it in starts }
        result.doc.pages.forAll { page ->
            val chapter = starts.indexOf(page.index)
            val opening = if (chapter >= 0) listOf("Capítulo ${chapter + 1}") else emptyList()
            Book.texts(page) shouldBe opening + Book.body + "${page.index + 1}"
        }
    }

    "libro de 12 páginas y tres capítulos: el título del capítulo en las impares se va aunque falte en una" {
        // las páginas 40 a 51 de un libro: el final del capítulo 4, el 5 entero y el principio del 6;
        // el título del libro en las pares y el del capítulo en las impares, salvo en las aperturas
        // (42 y 50) y en la 45, una página de figura sin encabezado
        val book = DocumentModel(
            (40..51).map { i ->
                val header = when {
                    i == 42 || i == 50 || i == 45 -> null
                    i % 2 == 0 -> "LECTURA Y CEREBRO"
                    i < 42 -> "La memoria de trabajo"
                    i < 50 -> "Atención y velocidad"
                    else -> "Leer deprisa"
                }
                Book.page(i, header = header, footer = "${i + 1}")
            },
        )
        // el del capítulo 5 no llega al 60 % de las páginas, ni de las pares, ni de las impares, y
        // entre la 43 y la 47 hay cuatro páginas: no hay racha. Solo lo ve su tramo, 3 de las 4
        // impares entre la 43 y la 49
        listOf(null, 0, 1).forAll { parity -> share(book, "Atención y velocidad", parity) shouldBeLessThan 0.6 }

        val result = cleaner.clean(book)

        result.removed.map { it.pageIndex to it.text } shouldContainExactly listOf(
            40 to "LECTURA Y CEREBRO",
            43 to "Atención y velocidad",
            44 to "LECTURA Y CEREBRO",
            46 to "LECTURA Y CEREBRO",
            47 to "Atención y velocidad",
            48 to "LECTURA Y CEREBRO",
            49 to "Atención y velocidad",
        )
        // los títulos de los capítulos 4 y 6 están en una sola página del fragmento: nada los
        // distingue de una línea del texto
        result.doc.pages.filter { it.index == 41 || it.index == 51 }.map { Book.texts(it).first() } shouldContainExactly
            listOf("La memoria de trabajo", "Leer deprisa")
        // sin la regla del tramo, el del capítulo 5 se quedaba
        RepeatedHeaderFooterCleaner(HeaderFooterConfig(minSpanPages = 100)).clean(book).removed
            .map { it.text }.distinct() shouldContainExactly listOf("LECTURA Y CEREBRO")
    }

    "una frase del cuerpo en la banda de dos páginas de la misma paridad se queda, o de tres muy separadas" {
        fun withPhraseOn(
            pages: IntRange,
            vararg on: Int,
        ) = DocumentModel(
            pages.map { i ->
                val page = Book.page(i)
                if (i in
                    on
                ) {
                    page.copy(lines = listOf(Docs.line("Y así fue como empezó todo.", y = 40f)) + page.lines)
                } else {
                    page
                }
            },
        )
        // en la 3 y la 5: dos páginas no hacen tramo, ni racha, ni el 60 % de las impares
        cleaner.clean(withPhraseOn(0..9, 3, 5)).removed.shouldBeEmpty()
        // en la 1, la 9 y la 17 de veinte: 3 de las 9 impares de su tramo
        cleaner.clean(withPhraseOn(0..19, 1, 9, 17)).removed.shouldBeEmpty()
        // el límite: en la 1, la 5 y la 7 ya son 3 de las 4 impares de su tramo, y se va como un
        // encabezado; es lo que se paga, y la revisión enseña lo quitado (docs/05 §4)
        cleaner.clean(withPhraseOn(0..19, 1, 5, 7)).removed.map { it.pageIndex } shouldContainExactly listOf(1, 5, 7)
    }

    "dos aperturas de capítulo a dos páginas no son una racha, en un documento largo" {
        val openings = listOf(0, 2, 10) // el capítulo 1 tiene dos páginas
        val doc = DocumentModel(
            (0 until 20).map { i ->
                val header = openings.indexOf(i).takeIf { it >= 0 }?.let { "Capítulo ${it + 1}" }
                Book.page(i, header = header)
            },
        )
        cleaner.clean(doc).removed.shouldBeEmpty()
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

    "una línea en blanco en la banda no es un encabezado" {
        val doc = DocumentModel((0..4).map { i -> Book.page(i, header = "   ") })
        cleaner.clean(doc).removed.shouldBeEmpty()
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
        shouldThrow<IllegalArgumentException> { HeaderFooterConfig(minRunPages = 1) }
        shouldThrow<IllegalArgumentException> { HeaderFooterConfig(minSpanPages = 1) }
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

    "una línea de la banda en tres páginas seguidas, a una o dos de distancia, se va siempre (propiedad)" {
        val header = "Capítulo 3. La memoria de trabajo"
        checkAll(SpanishText.config, Book.bandDocs, Arb.int(0..1_000), Arb.int(0..3)) { doc, seed, pattern ->
            val n = doc.pages.size
            if (n >= 3) {
                // saltos de 1 o de 2 páginas, los dos de 1 si no caben
                val wanted = listOf(1 + (pattern and 1), 1 + (pattern shr 1 and 1))
                val gaps = if (wanted.sum() < n) wanted else listOf(1, 1)
                val start = seed % (n - gaps.sum())
                val run = listOf(start, start + gaps[0], start + gaps.sum())
                val withRun = DocumentModel(
                    doc.pages.mapIndexed { position, page ->
                        if (position in run) page.copy(lines = page.lines + Docs.line(header, y = 12f)) else page
                    },
                )
                cleaner.clean(withRun).removed.count { it.text == header } shouldBe 3
            }
        }
    }
})
