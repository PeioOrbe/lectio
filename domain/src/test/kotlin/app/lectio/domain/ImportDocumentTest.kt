package app.lectio.domain

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.domain.IngestFixtures.PROSE
import app.lectio.domain.IngestFixtures.Para
import app.lectio.domain.IngestFixtures.Title
import app.lectio.domain.IngestFixtures.blankPage
import app.lectio.domain.IngestFixtures.bookPage
import app.lectio.domain.IngestFixtures.para
import app.lectio.domain.IngestFixtures.plainDoc
import app.lectio.domain.IngestFixtures.plainLine
import app.lectio.engine.ingest.ChunkConfig
import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineRole
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.PageMap
import app.lectio.engine.ingest.PageRangeResult
import app.lectio.engine.ingest.PageRanges
import app.lectio.engine.ingest.ScannedDetector
import app.lectio.engine.ingest.testing.Docs
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.engine.tokenizer.Tokenizer
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldBeEmpty
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Instant
import kotlinx.coroutines.flow.first

/**
 * Un extractor en memoria: lee lo que [accepts] dice, con contraseña si [password] no es null, y entrega
 * [cover] con cada extracción, como un EPUB que trae su portada.
 */
class FakeExtractor(
    private val doc: DocumentModel,
    private val info: DocumentInfo = DocumentInfo(TextSource.PDF, doc.pages.size, "Manual", "Autora"),
    private val password: String? = null,
    private val accepts: (DocumentRef) -> Boolean = { it.mimeType == "application/pdf" },
    private val broken: String? = null,
    private val cover: CoverImage? = null,
) : DocumentExtractor {
    /** Las páginas pedidas en cada extracción, en orden. */
    val extractions = mutableListOf<Set<Int>?>()

    override fun canRead(ref: DocumentRef): Boolean = accepts(ref)

    override suspend fun open(
        ref: DocumentRef,
        password: String?,
    ): OpenResult = when {
        broken != null -> OpenResult.Unreadable(broken)
        this.password != null && password == null -> OpenResult.PasswordRequired
        this.password != null && password != this.password -> OpenResult.WrongPassword
        else -> OpenResult.Opened(info)
    }

    override suspend fun extract(
        ref: DocumentRef,
        password: String?,
        pages: Set<Int>?,
        onProgress: (done: Int, total: Int) -> Unit,
    ): ExtractResult {
        extractions += pages
        return when {
            broken != null -> ExtractResult.Unreadable(broken)
            this.password != null && password == null -> ExtractResult.PasswordRequired
            this.password != null && password != this.password -> ExtractResult.WrongPassword
            else -> {
                val selected = doc.pages.filter { pages == null || it.index in pages }
                selected.indices.forEach { onProgress(it + 1, selected.size) }
                ExtractResult.Extracted(doc.copy(pages = selected), cover = cover)
            }
        }
    }
}

class ImportDocumentTest : StringSpec({
    val pdf = DocumentRef("content://docs/manual.pdf", "manual.pdf", "application/pdf")
    val txt = DocumentRef("content://docs/notas.txt", "notas.txt", "text/plain")

    /** Un libro de ocho páginas con dos capítulos, cabecera y números. */
    val book = DocumentModel(
        (0 until 8).map { p ->
            val title = when (p) {
                0 -> listOf(Title("CAPÍTULO 1"))
                4 -> listOf(Title("CAPÍTULO 2"))
                else -> emptyList()
            }
            bookPage(p, title + List(if (title.isEmpty()) 5 else 4) { para(PROSE) })
        },
    )

    fun importer(
        vararg extractors: DocumentExtractor,
        texts: TextRepository = FakeTextRepository(),
        prefs: UserPreferences = UserPreferences(),
    ) = ImportDocument(
        extractors = extractors.toSet(),
        texts = texts,
        assets = FakeTextAssets(rows = texts),
        settings = FakeSettingsRepository(prefs),
        profile = SpanishProfile(),
        clock = fixedClock(7_000),
        ids = CountingIds("d"),
    )

    val details = ImportDetails("Manual del buen lector", "Autora", TextGenre.DIVULGACION, AssignedBy.HEURISTIC)

    /** Una entrada de bibliografía, que el extractor ya marca como tal. */
    val reference = "García, J. (1998). La memoria de trabajo y la lectura. Madrid: Cátedra."

    "abrir usa el extractor que sabe leer el fichero; sin ninguno, ilegible" {
        val import = importer(FakeExtractor(book))
        import.canRead(pdf).shouldBeTrue()
        import.canRead(txt).shouldBeFalse()
        import.open(pdf).shouldBeInstanceOf<OpenResult.Opened>().info.pageCount shouldBe 8
        import.open(txt).shouldBeInstanceOf<OpenResult.Unreadable>()
    }

    "sin extractor para el formato, no se admite" {
        importer(FakeExtractor(book)).extract(txt) shouldBe ExtractOutcome.Unsupported
    }

    "con contraseña: se pide, se rechaza la mala y se abre con la buena (docs/05 §2.1)" {
        val import = importer(FakeExtractor(book, password = "clave"))
        import.open(pdf) shouldBe OpenResult.PasswordRequired
        import.extract(pdf) shouldBe ExtractOutcome.PasswordRequired
        import.extract(pdf, password = "otra") shouldBe ExtractOutcome.WrongPassword
        import.extract(pdf, password = "clave").shouldBeInstanceOf<ExtractOutcome.Ready>()
    }

    "un fichero roto se dice ilegible con su motivo" {
        importer(FakeExtractor(book, broken = "cabecera dañada")).extract(pdf) shouldBe
            ExtractOutcome.Unreadable("cabecera dañada")
    }

    "un PDF sin capa de texto parece escaneado y no se revisa (docs/10 §60)" {
        val scanned = DocumentModel((0 until 8).map { blankPage(it) })
        val extractor = FakeExtractor(scanned)
        val outcome = importer(extractor).extract(pdf)
        val verdict = outcome.shouldBeInstanceOf<ExtractOutcome.LooksScanned>().verdict
        verdict.scanned.shouldBeTrue()
        verdict.samples.map { it.pageIndex } shouldContainExactly ScannedDetector.pagesToSample(8)
        // y se juzga antes de la pasada grande: solo se extrajeron las tres muestras
        extractor.extractions shouldContainExactly listOf(ScannedDetector.pagesToSample(8).toSet())
    }

    "un escaneado de 300 páginas se descarta extrayendo tres, no las 300 (ScannedDetector, docs/05 §5)" {
        val scanned = DocumentModel((0 until 300).map { blankPage(it) })
        val extractor = FakeExtractor(scanned)
        importer(extractor).extract(pdf).shouldBeInstanceOf<ExtractOutcome.LooksScanned>()
        extractor.extractions shouldContainExactly listOf(ScannedDetector.pagesToSample(300).toSet())
        extractor.extractions.single().shouldNotBeNull().size shouldBe 3
    }

    "la pantalla puede preguntarlo antes del selector de rangos, con tres páginas (docs/05 §5)" {
        val scanned = FakeExtractor(DocumentModel((0 until 300).map { blankPage(it) }))
        importer(scanned).looksScanned(pdf).shouldNotBeNull().scanned.shouldBeTrue()
        scanned.extractions shouldContainExactly listOf(ScannedDetector.pagesToSample(300).toSet())

        val digital = FakeExtractor(book)
        importer(digital).looksScanned(pdf).shouldNotBeNull().scanned.shouldBeFalse()

        // sin geometría no se afirma nada, y tampoco sin extractor para el formato
        val plain = FakeExtractor(
            plainDoc(plainLine("Hola.")),
            DocumentInfo(TextSource.TXT, 1, null, null),
            accepts = { true },
        )
        importer(plain).looksScanned(txt).shouldBeNull()
        importer(digital).looksScanned(txt).shouldBeNull()
    }

    "se juzga por las muestras del documento entero: un «1-2» de un libro normal no parece escaneado" {
        // cubierta en blanco y portadilla con solo el título: las dos por debajo de 50 caracteres
        val cover = blankPage(0)
        val halfTitle = Page(1, Docs.PAGE_WIDTH, Docs.PAGE_HEIGHT, listOf(Docs.line("Manual del buen lector")))
        val withCover = DocumentModel(listOf(cover, halfTitle) + book.pages.drop(2))
        val extractor = FakeExtractor(withCover)
        val outcome = importer(extractor).extract(pdf, pages = setOf(0, 1))
        val review = outcome.shouldBeInstanceOf<ExtractOutcome.Ready>().review
        review.pages shouldBe setOf(0, 1)
        // las muestras (25, 50 y 75 %) primero y el rango elegido después: el orden dice cuándo se juzga
        extractor.extractions shouldContainExactly listOf(ScannedDetector.pagesToSample(8).toSet(), setOf(0, 1))
    }

    // --- un rango elegido se juzga también por su contenido (E6a, docs/05 §5.1) ---

    "un PDF mixto se importa eligiendo sus páginas con texto; entero sigue pareciendo escaneado" {
        // texto digital en las páginas 1-8 y un anexo escaneado en 9-48: las tres muestras (12, 24 y
        // 36) caen en el anexo, así que el documento entero parece escaneado
        val mixed = DocumentModel(book.pages + (8 until 48).map { blankPage(it) })
        val sample = ScannedDetector.pagesToSample(48).toSet()

        val chosen = FakeExtractor(mixed)
        val review = importer(chosen).extract(pdf, pages = (0..7).toSet())
            .shouldBeInstanceOf<ExtractOutcome.Ready>().review
        review.pages shouldBe (0..7).toSet()
        review.extracted.pages.map { it.index } shouldContainExactly (0..7).toList()
        chosen.extractions shouldContainExactly listOf(sample, (0..7).toSet())

        // sin rango, el corte temprano sigue: se rechaza con las tres muestras y nada más
        val whole = FakeExtractor(mixed)
        importer(whole).extract(pdf).shouldBeInstanceOf<ExtractOutcome.LooksScanned>().verdict.scanned.shouldBeTrue()
        whole.extractions shouldContainExactly listOf(sample)
    }

    "un escaneado entero con un rango sigue pareciendo escaneado, no vacío" {
        val scanned = FakeExtractor(DocumentModel((0 until 300).map { blankPage(it) }))
        importer(scanned).extract(pdf, pages = setOf(0, 1, 2))
            .shouldBeInstanceOf<ExtractOutcome.LooksScanned>().verdict.scanned.shouldBeTrue()
        // se extrae el rango antes de decirlo: es el precio de no cortar con un rango elegido
        scanned.extractions shouldContainExactly listOf(ScannedDetector.pagesToSample(300).toSet(), setOf(0, 1, 2))
    }

    "un «1-3» de un libro digital (cubierta, portadilla, blanca) no parece escaneado" {
        // la guarda del falso positivo de docs/05 §5.1, que el rango juzgado por su contenido no reabre
        val cover = blankPage(0)
        val halfTitle = Page(1, Docs.PAGE_WIDTH, Docs.PAGE_HEIGHT, listOf(Docs.line("Manual del buen lector")))
        val withFront = DocumentModel(listOf(cover, halfTitle, blankPage(2)) + book.pages.drop(3))
        val outcome = importer(FakeExtractor(withFront)).extract(pdf, pages = setOf(0, 1, 2))
        (outcome is ExtractOutcome.LooksScanned).shouldBeFalse()

        // y tres páginas en blanco de un libro digital son un rango vacío, no un escaneado
        val blankFront = DocumentModel(listOf(cover, blankPage(1), blankPage(2)) + book.pages.drop(3))
        importer(FakeExtractor(blankFront)).extract(pdf, pages = setOf(0, 1, 2)) shouldBe ExtractOutcome.Empty
    }

    "con un documento de menos páginas que muestras, se extrae una sola vez" {
        val small = DocumentModel(book.pages.take(2)) // con geometría, como un PDF
        val extractor = FakeExtractor(small, DocumentInfo(TextSource.PDF, 2, "Folleto", null))
        var progress = 0
        importer(extractor).extract(pdf, onProgress = { done, _ -> progress = done })
            .shouldBeInstanceOf<ExtractOutcome.Ready>()
        extractor.extractions shouldContainExactly listOf(null) // las muestras son todas: ya están extraídas
        progress shouldBe 2 // el progreso llega a quien lo pidió
    }

    "un texto sin geometría no se juzga escaneado aunque sea corto" {
        val short = plainDoc(plainLine("Hola."))
        val extractor = FakeExtractor(short, DocumentInfo(TextSource.TXT, 1, null, null), accepts = { true })
        importer(extractor).extract(txt).shouldBeInstanceOf<ExtractOutcome.Ready>()
        extractor.extractions shouldContainExactly listOf(null) // una página: nada que muestrear aparte
    }

    "sin ninguna línea de cuerpo con letras, está vacío" {
        val empty = plainDoc(
            plainLine("* * *"),
            plainLine("12 345"),
            plainLine("Una nota sin cuerpo.", role = LineRole.FOOTNOTE),
        )
        val extractor = FakeExtractor(empty, DocumentInfo(TextSource.TXT, 1, null, null), accepts = { true })
        importer(extractor).extract(txt) shouldBe ExtractOutcome.Empty
    }

    "la revisión trocea con el tamaño de los ajustes, pasado por coherent() (docs/10 §68d)" {
        val paragraph = List(10) { "Uno dos tres cuatro cinco." }.joinToString(" ") // 50 palabras
        val long = plainDoc(*Array(12) { plainLine(paragraph) })
        val extractor = FakeExtractor(long, DocumentInfo(TextSource.TXT, 1, null, null), accepts = { true })
        suspend fun chunksWith(prefs: UserPreferences) = importer(extractor, prefs = prefs).extract(txt)
            .shouldBeInstanceOf<ExtractOutcome.Ready>().review.evaluate().plan.chunks.map { it.wordCount }
        chunksWith(UserPreferences()) shouldContainExactly listOf(600) // 400–600: un trozo
        // 100–120 no es coherente: el máximo sube a 200
        val sized = chunksWith(UserPreferences(chunkMinWords = 100, chunkMaxWords = 120))
        (sized.size > 1).shouldBeTrue()
        sized.forAll { (it in 100..200).shouldBeTrue() }
    }

    "guardar crea el texto con su fuente, sus métricas, sus segmentos, sus notas y su bibliografía" {
        val texts = FakeTextRepository()
        val footnoted = DocumentModel(
            book.pages.mapIndexed { i, page ->
                when (i) {
                    2 -> page.copy(lines = page.lines + Docs.line("1 Una nota.", y = 540f, role = LineRole.FOOTNOTE))
                    // la bibliografía se aparta como las notas y se guarda: era lo único que se perdía
                    7 -> page.copy(lines = page.lines + Docs.line(reference, y = 520f, role = LineRole.BIBLIOGRAPHY))
                    else -> page
                }
            },
        )
        val import = importer(FakeExtractor(footnoted), texts = texts)
        val review = import.extract(pdf).shouldBeInstanceOf<ExtractOutcome.Ready>().review
        val snapshot = review.evaluate()
        snapshot.composed.bibliography shouldContainExactly listOf(reference)
        val outcome = import.save(review, snapshot, details)

        outcome.alreadyExisted.shouldBeFalse()
        with(outcome.text) {
            id shouldBe "d1"
            title shouldBe "Manual del buen lector"
            author shouldBe "Autora"
            source shouldBe TextSource.PDF
            originalUri shouldBe pdf.uri // solo la referencia: el PDF no se guarda (docs/10 §28a)
            contentPath shouldBe "texts/d1.txt"
            genre shouldBe TextGenre.DIVULGACION
            genreAssignedBy shouldBe AssignedBy.HEURISTIC
            ocrUsed.shouldBeFalse()
            extractionQuality shouldBe snapshot.quality.score
            wordCount shouldBe snapshot.metrics.wordCount
            charCount shouldBe snapshot.metrics.charCount
            difficultyScore shouldBe snapshot.difficultyScore
            lexiconId shouldBe "NONE"
            importedAt shouldBe Instant.ofEpochMilli(7_000)
            isCurated.shouldBeFalse()
        }
        texts.content("d1") shouldBe snapshot.composed.body
        texts.notes("d1") shouldContainExactly listOf("1 Una nota.") // apartadas y accesibles (docs/10 §63b)
        texts.bibliography("d1") shouldContainExactly listOf(reference) // igual (docs/10 §64b)
        texts.segments("d1", SegmentKind.CHAPTER).map { it.label } shouldContainExactly
            listOf("CAPÍTULO 1", "CAPÍTULO 2")
        val chunks = texts.segments("d1", SegmentKind.CHUNK)
        chunks.map { it.charStart to it.charEnd } shouldContainExactly
            snapshot.plan.chunks.map { it.charStart to it.charEnd }
        outcome.firstChunk shouldBe chunks.first()
        outcome.firstChunk.shouldNotBeNull().orderIndex shouldBe 0
    }

    "sin título, el del documento; y si no, las primeras palabras" {
        val import = importer(FakeExtractor(book))
        val review = import.extract(pdf).shouldBeInstanceOf<ExtractOutcome.Ready>().review
        import.save(review, review.evaluate(), details.copy(title = "  ")).text.title shouldBe "Manual"

        val plain = FakeExtractor(
            plainDoc(plainLine("Primera línea del texto."), plainLine("Y otra más.")),
            DocumentInfo(TextSource.TXT, 1, null, null),
            accepts = { true },
        )
        val importPlain = importer(plain)
        val r2 = importPlain.extract(txt).shouldBeInstanceOf<ExtractOutcome.Ready>().review
        importPlain.save(r2, r2.evaluate(), details.copy(title = "")).text.title shouldBe "Primera línea del texto."
    }

    "el mismo contenido otra vez no se duplica; si estaba quitado, vuelve a la biblioteca" {
        val texts = FakeTextRepository()
        val import = importer(FakeExtractor(book), texts = texts)
        val review = import.extract(pdf).shouldBeInstanceOf<ExtractOutcome.Ready>().review
        val first = import.save(review, review.evaluate(), details)

        val again = import.save(review, review.evaluate(), details.copy(title = "Otro"))
        again.alreadyExisted.shouldBeTrue()
        again.restored.shouldBeFalse()
        again.text.id shouldBe first.text.id
        again.firstChunk shouldBe first.firstChunk

        texts.markRemoved(first.text.id, Instant.ofEpochMilli(8_000))
        val back = import.save(review, review.evaluate(), details)
        back.alreadyExisted.shouldBeTrue()
        back.restored.shouldBeTrue()
        back.text.removedAt shouldBe null
        texts.observeAll().first().map { it.id } shouldContainExactly listOf(first.text.id)
    }

    "un texto revisado sin palabras no se puede guardar, y la revisión lo dice antes" {
        val import = importer(FakeExtractor(book))
        val review = import.extract(pdf).shouldBeInstanceOf<ExtractOutcome.Ready>().review
        review.evaluate().canSave.shouldBeTrue()
        val emptied = review.evaluate(ReviewChoices(editedText = "* * *"))
        emptied.canSave.shouldBeFalse() // la pantalla deshabilita «Empezar» con esto
        shouldThrow<IllegalArgumentException> { import.save(review, emptied, details) }
    }

    "un documento cuyo cuerpo entero acaba siendo título llega a la revisión, y no se puede guardar" {
        // se admite (sus líneas de cuerpo traían letras) y la cadena lo deja sin cuerpo: docs/10 §65b
        val onlyTitles = plainDoc(plainLine("CAPÍTULO 1"), plainLine("CAPÍTULO 2"))
        val extractor = FakeExtractor(onlyTitles, DocumentInfo(TextSource.TXT, 1, null, null), accepts = { true })
        val import = importer(extractor)
        val review = import.extract(txt).shouldBeInstanceOf<ExtractOutcome.Ready>().review
        val snapshot = review.evaluate()
        snapshot.composed.body.shouldBeEmpty()
        snapshot.canSave.shouldBeFalse()
        shouldThrow<IllegalArgumentException> { import.save(review, snapshot, details) }
    }

    // --- la procedencia de lo importado (docs/03 §2.1): irrecuperable después (docs/10 §28a) ---

    "guardar deja escrito con qué se produjo el texto: revisión, páginas y fórmulas" {
        val texts = FakeTextRepository()
        // dos renglones cortados por guion, uno en cada página: dos uniones que decidir
        val cut = { word: String, rest: String ->
            Para(listOf("Cuando el lector se cansa, la $word-", "$rest baja y los ojos vuelven atrás sin querer."))
        }
        val doc = DocumentModel(
            listOf(
                bookPage(0, listOf(Title("CAPÍTULO 1"), para(PROSE), cut("concen", "tración"))),
                bookPage(1, listOf(cut("compren", "sión"), para(PROSE))),
                bookPage(2, listOf(para(PROSE))),
            ),
        )
        val import = importer(FakeExtractor(doc), texts = texts)
        val review = import.extract(pdf, pages = setOf(0, 1, 2))
            .shouldBeInstanceOf<ExtractOutcome.Ready>().review
        val off = ReviewChoices(disabledCleaners = setOf(CleanerIds.PAGE_NUMBERS))
        val pending = review.evaluate(off).pendingJoins
        pending.size shouldBe 2
        // una unión se confirma y la otra se rechaza (docs/10 §62b)
        val choices = off.copy(hyphenDecisions = mapOf(pending[0].key to true, pending[1].key to false))
        val snapshot = review.evaluate(choices)

        with(import.save(review, snapshot, details).text) {
            cleanersDisabled shouldBe CleanerIds.PAGE_NUMBERS
            hyphenJoinsApplied shouldBe 1 // la que se confirmó; aquí no hay ninguna automática
            hyphenJoinsConfirmed shouldBe 1
            hyphenJoinsRejected shouldBe 1
            manuallyEdited.shouldBeFalse()
            pipelineVersion shouldBe ImportProvenance.PIPELINE_VERSION
            // la expresión canónica de las páginas elegidas, que vuelve a leerse (PageRanges)
            PageRanges.parse(sourcePages.shouldNotBeNull(), 3) shouldBe PageRangeResult.Valid(setOf(0, 1, 2))
            sourcePageCount shouldBe 3
            qualityFormulaId shouldBe ImportProvenance.QUALITY_FORMULA
            difficultyFormulaId shouldBe ImportProvenance.DIFFICULTY_FORMULA
            // lo que propuso la heurística, al lado de lo que quedó: sin esto no se puede evaluar
            genreSuggested shouldBe snapshot.suggestedGenre
            genre shouldBe details.genre
        }
    }

    "las uniones que la cadena aplica sola se cuentan, y no solo las que el usuario confirma" {
        // El guion blando (U+00AD) es un corte seguro: se une con confianza 1 sin preguntar al léxico
        // y sin pasar por la hoja de revisión. En un libro son cientos, y `hyphenJoinsConfirmed` no
        // las ve: solo cuenta las dudosas que el usuario decidió (docs/10 §62b). Sin este número, la
        // fila diría que la cadena unió una palabra cuando unió dos, y el original ya no está
        // (docs/10 §28a).
        val soft = Char(0x00AD) // como en HyphenationCleaner: el escape en el fuente sería invisible
        val doc = DocumentModel(
            listOf(
                bookPage(
                    0,
                    listOf(
                        Para(listOf("Cuando el lector se cansa, la aten$soft", "ción baja y los ojos vuelven atrás.")),
                        Para(listOf("Y entonces la compren-", "sión se resiente sin que él se dé cuenta.")),
                        para(PROSE),
                    ),
                ),
            ),
        )
        val import = importer(FakeExtractor(doc))
        val review = import.extract(pdf).shouldBeInstanceOf<ExtractOutcome.Ready>().review
        val pending = review.evaluate().pendingJoins
        pending.size shouldBe 1 // la dudosa; la del guion blando ya está aplicada

        val confirmada = review.evaluate(ReviewChoices(hyphenDecisions = mapOf(pending[0].key to true)))
        with(import.save(review, confirmada, details).text) {
            hyphenJoinsApplied shouldBe 2 // la automática y la confirmada
            hyphenJoinsConfirmed shouldBe 1
            hyphenJoinsRejected shouldBe 0
        }

        // y sin tocar nada queda la automática, que es lo que el número tiene que poder decir
        with(import.save(review, review.evaluate(), details.copy(title = "Otro")).text) {
            hyphenJoinsApplied shouldBe 1
            hyphenJoinsConfirmed shouldBe 0
        }

        // con el limpiador apagado no se unió nada, y eso es 0 y no el centinela de «no se contaron»:
        // lo que no se sabe de una fila de la v2 sí se sabe aquí, y `cleanersDisabled` lo dice
        val apagado = review.evaluate(ReviewChoices(disabledCleaners = setOf(CleanerIds.HYPHENATION)))
        with(import.save(review, apagado, details.copy(title = "Sin unir")).text) {
            cleanersDisabled shouldBe CleanerIds.HYPHENATION
            hyphenJoinsApplied shouldBe 0
            hyphenJoinsConfirmed shouldBe 0
        }
    }

    "del texto entero y pasado por el editor: sin páginas, sin limpiadores apagados y editado a mano" {
        val texts = FakeTextRepository()
        val plain = FakeExtractor(
            plainDoc(plainLine("Una primera línea con palabras suficientes para medirla.")),
            DocumentInfo(TextSource.TXT, 1, null, null),
            accepts = { true },
        )
        val import = importer(plain, texts = texts)
        val review = import.extract(txt).shouldBeInstanceOf<ExtractOutcome.Ready>().review
        val edited = review.evaluate(ReviewChoices(editedText = "Un texto escrito a mano en el editor."))

        with(import.save(review, edited, details).text) {
            manuallyEdited.shouldBeTrue()
            cleanersDisabled shouldBe "" // vacío = ninguno apagado; "UNKNOWN" sería no saberlo
            hyphenJoinsConfirmed shouldBe 0
            hyphenJoinsRejected shouldBe 0
            sourcePages.shouldBeNull() // no se eligieron páginas: el documento entero
            sourcePageCount shouldBe 1
        }
    }

    // --- el mapa de páginas (fase 9, D14 y D15 del área 1): solo se calcula al importar un PDF ---

    /** La primera frase de cada página del libro de tres: cada una distinta, para encontrarla en el cuerpo. */
    val openings = listOf(
        "Empieza aquí el primer capítulo del manual con una idea sencilla.",
        "Sigue la segunda página con otra idea distinta de la primera.",
        "Termina la tercera página con una conclusión breve y clara.",
    )

    /** Las tres páginas, con índices del original desde [first]; la primera abre el capítulo. */
    fun threePages(first: Int = 0): List<Page> = openings.mapIndexed { i, opening ->
        val title = if (i == 0) listOf(Title("CAPÍTULO 1")) else emptyList()
        bookPage(first + i, title + para("$opening $PROSE"))
    }

    /** El índice de palabra global (el de `Token.isWord` sobre el cuerpo entero) donde empieza [phrase]. */
    fun wordAt(
        body: String,
        phrase: String,
    ): Int {
        val offset = body.indexOf(phrase)
        check(offset >= 0) { "«$phrase» no está en el cuerpo" }
        val word = Tokenizer(SpanishProfile()).tokenize(body).filter { it.isWord }.indexOfFirst { it.start == offset }
        check(word >= 0) { "«$phrase» no empieza una palabra" }
        return word
    }

    "un PDF guarda su mapa de páginas: la primera palabra de cada página cae en su página" {
        val texts = FakeTextRepository()
        val import = importer(FakeExtractor(DocumentModel(threePages())), texts = texts)
        val review = import.extract(pdf).shouldBeInstanceOf<ExtractOutcome.Ready>().review
        val snapshot = review.evaluate()
        val saved = import.save(review, snapshot, details).text

        val map = PageMap.decode(saved.pageMap).shouldNotBeNull()
        saved.sourcePageCount shouldBe 3 // el «de M» de la página
        map.pages.toList() shouldContainExactly listOf(0, 1, 2)
        map.pageAt(0) shouldBe 0 // la primera página con cuerpo: el título no es del cuerpo
        val body = snapshot.composed.body
        openings.forEachIndexed { page, opening ->
            val first = wordAt(body, opening)
            map.pageAt(first) shouldBe page
            // y la palabra de antes sigue en la página anterior
            if (page > 0) map.pageAt(first - 1) shouldBe page - 1
        }
        // es lo que se guarda con el texto
        texts.get(saved.id).shouldNotBeNull().pageMap shouldBe saved.pageMap
    }

    "la página es la del PDF original: con una portada sin cuerpo, el texto empieza en la segunda" {
        val cover = bookPage(0, listOf(Title("PRIMERA PARTE")))
        val import = importer(FakeExtractor(DocumentModel(listOf(cover) + threePages(first = 1))))
        val review = import.extract(pdf).shouldBeInstanceOf<ExtractOutcome.Ready>().review
        val snapshot = review.evaluate()
        val saved = import.save(review, snapshot, details).text

        val map = PageMap.decode(saved.pageMap).shouldNotBeNull()
        saved.sourcePageCount shouldBe 4
        map.pageAt(0) shouldBe 1 // la primera con cuerpo, que es la segunda del PDF
        openings.forEachIndexed { i, opening -> map.pageAt(wordAt(snapshot.composed.body, opening)) shouldBe i + 1 }
    }

    "con un rango de páginas, siguen siendo las del original y no se renumeran" {
        val import = importer(FakeExtractor(DocumentModel(threePages())))
        val review = import.extract(pdf, pages = setOf(1, 2)).shouldBeInstanceOf<ExtractOutcome.Ready>().review
        val snapshot = review.evaluate()
        val saved = import.save(review, snapshot, details).text

        val map = PageMap.decode(saved.pageMap).shouldNotBeNull()
        saved.sourcePageCount shouldBe 3
        map.pages.toList() shouldContainExactly listOf(1, 2)
        map.pageAt(0) shouldBe 1
        map.pageAt(wordAt(snapshot.composed.body, openings[2])) shouldBe 2
    }

    "lo que no es un PDF con geometría no tiene páginas: TXT, Markdown y texto que llega como texto" {
        val plain = plainDoc(plainLine("Una primera línea con palabras suficientes para medirla."), plainLine(PROSE))

        suspend fun savedFrom(info: DocumentInfo): String? {
            val import = importer(FakeExtractor(plain, info, accepts = { true }))
            val review = import.extract(txt).shouldBeInstanceOf<ExtractOutcome.Ready>().review
            return import.save(review, review.evaluate(), details).text.pageMap
        }
        savedFrom(DocumentInfo(TextSource.TXT, 1, null, null)).shouldBeNull()
        savedFrom(DocumentInfo(TextSource.MARKDOWN, 1, null, null)).shouldBeNull()
        // un PDF sin geometría tampoco: sin ella no hay páginas que alinear
        savedFrom(DocumentInfo(TextSource.PDF, 1, null, null)).shouldBeNull()

        // sin DocumentInfo no hay fichero, aunque el documento traiga geometría
        val asText = DocumentReview(
            DocumentModel(threePages()),
            info = null,
            ref = null,
            pages = null,
            profile = SpanishProfile(),
            chunkConfig = ChunkConfig(),
        )
        with(importer().save(asText, asText.evaluate(), details).text) {
            source shouldBe TextSource.PASTED
            pageMap.shouldBeNull()
        }
    }

    "si el editor borra el comienzo de una página, esa no entra y las demás siguen en su sitio" {
        val import = importer(FakeExtractor(DocumentModel(threePages())))
        val review = import.extract(pdf).shouldBeInstanceOf<ExtractOutcome.Ready>().review
        // se borra en el editor el párrafo entero de la página 2
        val edited = review.evaluate().editable.lines().filterNot { it.startsWith(openings[1]) }.joinToString("\n")
        val snapshot = review.evaluate(ReviewChoices(editedText = edited))
        snapshot.composed.body.contains(openings[1]).shouldBeFalse()

        val map = PageMap.decode(import.save(review, snapshot, details).text.pageMap).shouldNotBeNull()
        // el mapa solo existe creciente (PageMap lo exige al decodificar), y la 2 no está
        map.pages.toList() shouldContainExactly listOf(0, 2)
        map.pageAt(0) shouldBe 0
        val third = wordAt(snapshot.composed.body, openings[2])
        map.pageAt(third) shouldBe 2
        // lo que quedaba antes de la tercera es de la primera: el error es de una página, y solo ahí
        map.pageAt(third - 1) shouldBe 0
    }
})
