package app.lectio.domain

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.StyleKind
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.TextStyles
import app.lectio.core.model.UserPreferences
import app.lectio.domain.IngestFixtures.PROSE
import app.lectio.domain.IngestFixtures.plainDoc
import app.lectio.domain.IngestFixtures.plainLine
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.TextLine
import app.lectio.engine.ingest.TextRun
import app.lectio.engine.tokenizer.SpanishProfile
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/**
 * Lo que importar un documento guarda **fuera de la base** desde la fase 11 (G591–G593): los estilos de la
 * revisión, la portada que trajo el extractor y la serie de sus metadatos. Lo de antes —la fila, el cuerpo,
 * los segmentos— lo prueba [ImportDocumentTest]; aquí, que lo nuevo llega donde tiene que llegar, después de
 * la fila, y que una portada rota no tumba nada.
 */
class ImportDocumentAssetsTest : StringSpec({
    val epub = DocumentRef("content://docs/la-noche.epub", "la-noche.epub", "application/epub+zip")
    val txt = DocumentRef("content://docs/notas.txt", "notas.txt", "text/plain")
    val cover = CoverImage(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 9, 9, 9), "image/png")
    val details = ImportDetails("La noche", "Autora", TextGenre.LITERATURA, AssignedBy.USER)

    /** Un párrafo con una palabra en cursiva, como lo da el extractor del EPUB: un trozo por estilo. */
    fun italicLine(
        before: String,
        italic: String,
        after: String,
    ) = TextLine(
        listOf(TextRun(before), TextRun(italic, isItalic = true), TextRun(after)),
        breakAfter = LineBreak.PARAGRAPH,
    )

    /** Una novela corta sin geometría, con dos cursivas: «noche» y «llovía». */
    val novel = plainDoc(
        italicLine("Era una ", "noche", " oscura y nadie en la casa quería hablar de lo ocurrido."),
        plainLine(PROSE),
        italicLine("Al día siguiente ", "llovía", " sobre el puerto y los barcos no salieron."),
    )

    fun epubInfo(
        series: String? = null,
        seriesIndex: Double? = null,
    ) = DocumentInfo(TextSource.EPUB, 1, "La noche", "Autora", series = series, seriesIndex = seriesIndex)

    fun importer(
        extractor: DocumentExtractor,
        texts: TextRepository,
        assets: TextAssetRepository,
    ) = ImportDocument(
        extractors = setOf(extractor),
        texts = texts,
        assets = assets,
        settings = FakeSettingsRepository(UserPreferences()),
        profile = SpanishProfile(),
        clock = fixedClock(7_000),
        ids = CountingIds("d"),
    )

    fun epubExtractor(
        info: DocumentInfo = epubInfo(),
        image: CoverImage? = cover,
    ) = FakeExtractor(novel, info, accepts = { it.mimeType == "application/epub+zip" }, cover = image)

    suspend fun ImportDocument.reviewOf(ref: DocumentRef): DocumentReview =
        extract(ref).shouldBeInstanceOf<ExtractOutcome.Ready>().review

    "un texto nuevo deja sus estilos y su portada, después de su fila" {
        val texts = FakeTextRepository()
        // con la fila delante, como el repositorio de verdad: escribir antes de guardarla fallaría
        val assets = FakeTextAssets(rows = texts)
        val import = importer(epubExtractor(), texts, assets)
        val review = import.reviewOf(epub)
        review.cover shouldBe cover
        val snapshot = review.evaluate()

        val saved = import.save(review, snapshot, details).text

        val styles = assets.styles[saved.id].shouldNotBeNull()
        styles shouldBe snapshot.composed.styles
        // son los del cuerpo que se guardó: cada cursiva cae sobre su palabra (G599)
        val body = texts.content(saved.id)
        val italics = styles.spans.filter { it.kind == StyleKind.ITALIC }.map { body.substring(it.start, it.end) }
        italics shouldContainExactly listOf("noche", "llovía")
        assets.covers[saved.contentHash] shouldBe cover.bytes.toList()
        assets.coverImages shouldContainExactly listOf(cover.bytes.toList())
        assets.rawCoverSaves shouldBe 0
        assets.writes shouldContainExactly listOf("styles:${saved.id}", "cover:${saved.contentHash}")
    }

    "un TXT sin formato también deja su fichero de estilos, y sin portada no escribe ninguna" {
        val texts = FakeTextRepository()
        val assets = FakeTextAssets(rows = texts)
        val plain = FakeExtractor(
            plainDoc(plainLine("Una primera línea con palabras suficientes para medirla."), plainLine(PROSE)),
            DocumentInfo(TextSource.TXT, 1, null, null),
            accepts = { true },
        )
        val import = importer(plain, texts, assets)
        val review = import.reviewOf(txt)
        review.cover.shouldBeNull()

        val saved = import.save(review, review.evaluate(), details).text

        // EMPTY también se escribe: «se buscaron y no había» no es «no hay fichero» (TextAssetRepository)
        assets.styles[saved.id] shouldBe TextStyles.EMPTY
        assets.covers.shouldBeEmpty()
        assets.coverImages.shouldBeEmpty()
        assets.writes shouldContainExactly listOf("styles:${saved.id}")
    }

    "una portada que no se deja reducir no tumba la importación: el libro se queda sin ella" {
        val texts = FakeTextRepository()
        val assets = FakeTextAssets(rows = texts, readable = { false })
        val import = importer(epubExtractor(), texts, assets)
        val review = import.reviewOf(epub)

        val outcome = import.save(review, review.evaluate(), details)

        outcome.alreadyExisted.shouldBeFalse()
        texts.get(outcome.text.id).shouldNotBeNull()
        assets.styles[outcome.text.id].shouldNotBeNull()
        assets.covers.shouldBeEmpty()
        assets.coverPath(outcome.text.contentHash).shouldBeNull()
        // se intentó con la imagen del libro, y no se probó a guardarla tal cual
        assets.coverImages shouldContainExactly listOf(cover.bytes.toList())
        assets.rawCoverSaves shouldBe 0
        // una imagen que no se deja leer no es un fallo de escritura: no se avisa de nada
        outcome.assetsFailed.shouldBeFalse()
    }

    /**
     * B26 de la revisión de la capa B: con la fila ya escrita, el texto está en la biblioteca. Si los estilos o
     * la portada fallan al escribirse —un disco lleno—, guardar no falla como si no se hubiera guardado nada (la
     * pantalla diría «No se pudo guardar el texto»): el resultado lo dice, y cada uno se intenta aunque el otro
     * falle.
     */
    "si los estilos o la portada fallan al escribirse, el texto queda guardado y el resultado lo dice" {
        listOf(FakeTextAssets.STYLES, FakeTextAssets.COVER).forEach { broken ->
            val texts = FakeTextRepository()
            val assets = FakeTextAssets(rows = texts).apply { failing = setOf(broken) }
            val import = importer(epubExtractor(), texts, assets)
            val review = import.reviewOf(epub)
            val snapshot = review.evaluate()

            val outcome = import.save(review, snapshot, details)

            outcome.assetsFailed.shouldBeTrue()
            outcome.alreadyExisted.shouldBeFalse()
            texts.get(outcome.text.id).shouldNotBeNull()
            texts.content(outcome.text.id) shouldBe snapshot.composed.body
            // la otra sí se escribió
            val other = when (broken) {
                FakeTextAssets.STYLES -> "cover:${outcome.text.contentHash}"
                else -> "styles:${outcome.text.id}"
            }
            assets.writes shouldContainExactly listOf(other)
        }
    }

    "con los estilos y la portada escritos, el resultado no avisa de nada" {
        val texts = FakeTextRepository()
        val import = importer(epubExtractor(), texts, FakeTextAssets(rows = texts))
        val review = import.reviewOf(epub)
        import.save(review, review.evaluate(), details).assetsFailed.shouldBeFalse()
    }

    /**
     * B24: el «Atrás» de la revisión mientras dice «Guardando…» cancela a quien guarda. Desde que se decide
     * guardar, la fila y lo que la acompaña van enteros: el libro no se queda en la biblioteca sin sus estilos
     * ni su portada.
     */
    "cancelar a quien guarda justo después de la fila no deja el libro sin estilos ni portada" {
        val texts = FakeTextRepository()
        val job = Job()
        val leaving = object : TextRepository by texts {
            override suspend fun save(
                record: TextRecord,
                content: String,
                segments: List<TextSegmentRecord>,
                notes: List<String>,
                bibliography: List<String>,
            ) {
                texts.save(record, content, segments, notes, bibliography)
                job.cancel()
                yield() // el primer punto en que la cancelación se nota
            }
        }
        val assets = FakeTextAssets(rows = texts)
        val import = importer(epubExtractor(), leaving, assets)
        val review = import.reviewOf(epub)
        val snapshot = review.evaluate()

        runCatching { withContext(job) { import.save(review, snapshot, details) } }

        val saved = texts.findByHash(ContentHash.sha256(snapshot.composed.body)).shouldNotBeNull()
        assets.styles[saved.id] shouldBe snapshot.composed.styles
        assets.covers[saved.contentHash] shouldBe cover.bytes.toList()
    }

    "reimportar el mismo libro repone los estilos y la portada que faltan, sin duplicarlo" {
        val texts = FakeTextRepository()
        val assets = FakeTextAssets(rows = texts)
        val import = importer(epubExtractor(), texts, assets)
        val review = import.reviewOf(epub)
        val snapshot = review.evaluate()
        val first = import.save(review, snapshot, details).text
        // lo que deja una restauración desde la nube sobre un texto de antes de la v12: ni estilos ni portada
        assets.deleteAssets(first.id, first.contentHash)

        val again = import.save(review, snapshot, details)

        again.alreadyExisted.shouldBeTrue()
        again.text.id shouldBe first.id
        assets.styles[first.id] shouldBe snapshot.composed.styles
        assets.covers[first.contentHash] shouldBe cover.bytes.toList()
    }

    "reimportar no sobrescribe los estilos ni la portada que ya están" {
        val texts = FakeTextRepository()
        val assets = FakeTextAssets(rows = texts)
        val import = importer(epubExtractor(), texts, assets)
        val review = import.reviewOf(epub)
        val first = import.save(review, review.evaluate(), details).text
        val writes = assets.writes.toList()

        import.save(review, review.evaluate(), details).alreadyExisted.shouldBeTrue()

        assets.writes shouldContainExactly writes
        // la portada que ya había no se vuelve a intentar: coverPath dice que está
        assets.coverImages shouldContainExactly listOf(cover.bytes.toList())
        assets.covers[first.contentHash] shouldBe cover.bytes.toList()
    }

    "la serie del original va a la fila, recortada; el número, solo si hay serie (G592)" {
        data class Row(
            val series: String?,
            val index: Double?,
            val expectedSeries: String?,
            val expectedIndex: Double?,
        )
        listOf(
            Row("Crónicas del puerto", 2.0, "Crónicas del puerto", 2.0),
            Row("  Crónicas  ", 2.5, "Crónicas", 2.5),
            Row("Crónicas", null, "Crónicas", null),
            // un número no finito no llega aquí: DocumentInfo lo rechaza al construirse (DocumentPortsTest), y el
            // lector del EPUB lo convierte en null antes
            // un número sin serie no dice de qué es
            Row(null, 3.0, null, null),
            Row("   ", 3.0, null, null),
        ).forEach { row ->
            val texts = FakeTextRepository()
            val import = importer(epubExtractor(epubInfo(row.series, row.index)), texts, FakeTextAssets(rows = texts))
            val review = import.reviewOf(epub)
            val saved = import.save(review, review.evaluate(), details).text
            saved.series shouldBe row.expectedSeries
            saved.seriesIndex shouldBe row.expectedIndex
            texts.get(saved.id).shouldNotBeNull().series shouldBe row.expectedSeries
        }
    }

    "un PDF o un TXT, que no declaran serie, la dejan en null" {
        val texts = FakeTextRepository()
        val plain = FakeExtractor(
            plainDoc(plainLine("Una primera línea con palabras suficientes para medirla.")),
            DocumentInfo(TextSource.TXT, 1, null, null),
            accepts = { true },
        )
        val import = importer(plain, texts, FakeTextAssets(rows = texts))
        val review = import.reviewOf(txt)
        with(import.save(review, review.evaluate(), details).text) {
            series.shouldBeNull()
            seriesIndex.shouldBeNull()
        }
    }

    "los estilos que se guardan son los de la instantánea aceptada, también editada" {
        val texts = FakeTextRepository()
        val assets = FakeTextAssets(rows = texts)
        val import = importer(epubExtractor(), texts, assets)
        val review = import.reviewOf(epub)
        val original = review.evaluate()
        // se edita el párrafo de «noche»: su cursiva se pierde y la de «llovía» se desplaza
        val edited = original.editable.replace("Era una noche oscura", "Era una noche muy oscura")
        val snapshot = review.evaluate(ReviewChoices(editedText = edited))

        val saved = import.save(review, snapshot, details).text

        assets.styles[saved.id] shouldBe snapshot.composed.styles
        val body = texts.content(saved.id)
        assets.styles.getValue(saved.id).spans.map { body.substring(it.start, it.end) } shouldContainExactly
            listOf("llovía")
    }
})
