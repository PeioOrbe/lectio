package app.lectio.data.ingest.pdf

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.TextSource
import app.lectio.data.ingest.pdf.fixtures.Fixtures
import app.lectio.domain.DocumentInfo
import app.lectio.domain.DocumentRef
import app.lectio.domain.ExtractResult
import app.lectio.domain.OpenResult
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.TextLine
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.floats.shouldBeGreaterThan
import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.matchers.types.shouldNotBeSameInstanceAs
import java.io.File
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El extractor sobre los fixtures de docs/05 §7. Aquí no se limpia nada: se comprueba que el
 * [DocumentModel] trae lo que los limpiadores necesitan (geometría, fuentes, trozos) y que el puerto
 * responde como dice docs/05 §2.1 a contraseñas, rangos de páginas y ficheros rotos.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PdfDocumentExtractorTest {
    private lateinit var context: Context
    private lateinit var dir: File
    private lateinit var extractor: PdfDocumentExtractor

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dir = File(context.cacheDir, "pdf-fixtures").also {
            it.deleteRecursively()
            it.mkdirs()
        }
        extractor = PdfDocumentExtractor(context, PdfExtractorConfig(), UnconfinedTestDispatcher())
    }

    @Test
    fun abreElLibroConSusPaginasTituloYAutor() = runTest {
        // El constructor que usa Hilt, con Dispatchers.IO.
        PdfDocumentExtractor(context).open(ref(Fixtures.BOOK)) shouldBe OpenResult.Opened(
            DocumentInfo(
                source = TextSource.PDF,
                pageCount = 8,
                title = "Las horas lentas",
                author = "Irene Salvatierra",
            ),
        )
        val columns = extractor.open(ref(Fixtures.TWO_COLUMNS)).shouldBeInstanceOf<OpenResult.Opened>()
        columns.info.title shouldBe "Velocidad de lectura y comprensión en adultos"
        columns.info.author shouldBe null
    }

    @Test
    fun cadaFixtureTraeSusPaginasConSuIndiceYSusMedidas() = runTest {
        for ((name, pages) in Fixtures.PAGES - Fixtures.PROTECTED) {
            val doc = extract(name)
            doc.pages.map { it.index } shouldContainExactly (0 until pages).toList()
            doc.meta.hasGeometry shouldBe true
            val size = if (name == Fixtures.TWO_COLUMNS) 595f to 842f else 420f to 595f
            doc.pages.forEach { (it.widthPt to it.heightPt) shouldBe size }
        }
    }

    @Test
    fun encabezadosYNumerosDePaginaCaenEnLasBandasDel8PorCiento() = runTest {
        val doc = extract(Fixtures.BOOK)
        for (page in doc.pages) {
            val top = page.lines.filter { it.y < BAND * page.heightPt }
            val bottom = page.lines.filter { it.y > (1 - BAND) * page.heightPt }
            val folio = 9 + page.index
            // La página que abre capítulo no lleva encabezado; el resto, título en las impares y autor en las pares.
            val head = when {
                page.index == 0 -> emptyList()
                folio % 2 == 1 -> listOf("Las horas lentas")
                else -> listOf("Irene Salvatierra")
            }
            top.map { it.text } shouldContainExactly head
            bottom.map { it.text } shouldContainExactly listOf("$folio")
            top.forEach { it.fontSize shouldBe 9f.plusOrMinus(TOLERANCE) }
            bottom.forEach { it.fontSize shouldBe 10f.plusOrMinus(TOLERANCE) }
        }
    }

    @Test
    fun elTituloDeCapituloEsMayorYEnNegrita() = runTest {
        val first = extract(Fixtures.BOOK).pages.first()
        val title = first.lines.single { it.fontSize > 12f }
        title.text shouldBe "Capítulo 1. La biblioteca de los martes"
        title.fontSize shouldBe 16f.plusOrMinus(TOLERANCE)
        title.isBold shouldBe true
        title.fontName shouldBe "Times-Bold"
        body(first).filter { it !== title }.forEach {
            it.fontSize shouldBe 11f.plusOrMinus(TOLERANCE)
            it.isBold shouldBe false
            it.fontName shouldBe "Times-Roman"
        }
    }

    @Test
    fun lasLlamadasVoladasSonTrozosAparteConLetraMenorYLineaBaseElevada() = runTest {
        val doc = extract(Fixtures.FOOTNOTES)
        val calls = doc.pages.flatMap { page ->
            page.lines.flatMap { line -> line.runs.filter { it.fontSize < line.fontSize - 1f }.map { line to it } }
        }
        calls.map { it.second.text } shouldContainExactly (1..7).map { "$it" }
        for ((line, call) in calls) {
            call.fontSize shouldBe 7f.plusOrMinus(TOLERANCE)
            line.fontSize shouldBe 11f.plusOrMinus(TOLERANCE)
            call.y shouldBe (line.y - 4f).plusOrMinus(TOLERANCE)
            // Pegada a su palabra, nunca al principio de la línea, y sin arrastrar la medida de la línea.
            line.runs.indexOfFirst { it === call } shouldBeGreaterThan 0
            line.dominant shouldNotBeSameInstanceAs call
        }
        // Tras la llamada sigue la puntuación en letra de cuerpo, como manda la RAE: «tradición¹.».
        calls.map { (line, call) ->
            line.runs[line.runs.indexOfFirst { it === call } + 1].text.first()
        } shouldContainExactly
            listOf(',', '.', '.', '.', '.', ',', ',')
    }

    @Test
    fun lasNotasVanEnLetraMenorEnElTercioInferior() = runTest {
        val doc = extract(Fixtures.FOOTNOTES)
        val notes = doc.pages.associate { page -> page.index to page.lines.filter { it.fontSize < 10f && it.y < 547f } }
        notes.values.flatten().forEach {
            it.fontSize shouldBe 8.5f.plusOrMinus(TOLERANCE)
            it.y shouldBeGreaterThan 595f * 2 / 3
        }
        // Cada nota empieza por su número; las que no caben en una línea siguen en la de abajo.
        notes.mapValues { (_, lines) ->
            lines.map { it.text.substringBefore(' ') }.filter { n -> n.all(Char::isDigit) }
        } shouldBe
            mapOf(0 to listOf("1", "2", "3", "4"), 1 to listOf("5", "6", "7"), 2 to emptyList())
        notes.getValue(0).size shouldBe 7
    }

    @Test
    fun enDosColumnasLosIniciosDeLineaFormanDosGrupos() = runTest {
        val doc = extract(Fixtures.TWO_COLUMNS)
        for (page in doc.pages) {
            val lines = body(page).filter { it.fontSize < 12f }
            val (left, right) = lines.partition { it.x < page.widthPt / 2 }
            left.shouldNotBeEmpty()
            if (page.index < 2) right.shouldNotBeEmpty()
            // Sangría de 12 pt como mucho dentro de cada columna, y ninguna línea cruza el corredor.
            left.forEach { it.x shouldBe (62f + 6f).plusOrMinus(6f + TOLERANCE) }
            right.forEach { it.x shouldBe (308f + 6f).plusOrMinus(6f + TOLERANCE) }
            left.forEach { it.right shouldBeLessThan 287f + TOLERANCE }
            lines.forEach { it.fontSize shouldBe 10.5f.plusOrMinus(TOLERANCE) }
        }
        val title = doc.pages.first().lines.single { it.fontSize > 12f }
        title.text shouldBe "Velocidad de lectura y comprensión en adultos"
        title.isBold shouldBe true
        doc.pages.flatMap {
            readingOrder(body(it), it)
        }.filter { it.isBold && it.fontSize < 12f }.map { it.text } shouldContainExactly
            listOf("1. Introducción", "2. Método", "3. Resultados", "4. Discusión", "5. Conclusiones")
    }

    @Test
    fun losCortesDeLineaDeLaEspecificacionEstanEnLaMismaPagina() = runTest {
        val doc = extract(Fixtures.HYPHENATED)
        val first = body(doc.pages[0]).map { it.text.trimEnd() }
        // docs/05 §7: concen-/tración, teórico-/práctico y Castilla-/La Mancha, todos en la página 1.
        for ((end, next) in listOf("concen-" to "tración:", "teórico-" to "práctico", "Castilla-" to "La Mancha")) {
            val i = first.indexOfFirst { it.endsWith(end) }
            first[i] shouldEndWith end
            first[i + 1] shouldStartWith next
        }
        // Y una palabra partida entre las dos páginas.
        first.last() shouldEndWith "ado-"
        body(doc.pages[1]).first().text shouldStartWith "lescencia"
    }

    @Test
    fun elEscaneadoNoTieneNiUnCaracter() = runTest {
        val doc = extract(Fixtures.SCANNED)
        doc.pages shouldHaveSize 4
        doc.pages.forEach { it.lines.sumOf { line -> line.text.length } shouldBe 0 }
    }

    @Test
    fun sinContrasenaLaPide() = runTest {
        extractor.open(ref(Fixtures.PROTECTED)) shouldBe OpenResult.PasswordRequired
        extractor.extract(ref(Fixtures.PROTECTED)) shouldBe ExtractResult.PasswordRequired
        extractor.open(ref(Fixtures.PROTECTED), password = "") shouldBe OpenResult.PasswordRequired
    }

    @Test
    fun conUnaContrasenaEquivocadaLoDice() = runTest {
        extractor.open(ref(Fixtures.PROTECTED), password = "lectura") shouldBe OpenResult.WrongPassword
        extractor.extract(ref(Fixtures.PROTECTED), password = "Lectio") shouldBe ExtractResult.WrongPassword
    }

    @Test
    fun conLaContrasenaBuenaSeExtrae() = runTest {
        extractor.open(ref(Fixtures.PROTECTED), Fixtures.PASSWORD) shouldBe OpenResult.Opened(
            DocumentInfo(source = TextSource.PDF, pageCount = 1, title = null, author = null),
        )
        val result = extractor.extract(ref(Fixtures.PROTECTED), Fixtures.PASSWORD)
        val doc = result.shouldBeInstanceOf<ExtractResult.Extracted>().doc
        doc.pages shouldHaveSize 1
        doc.pages[0].lines.first().text shouldStartWith "Las cartas que mi abuela"
    }

    @Test
    fun unSubconjuntoDePaginasConservaLosIndicesOriginales() = runTest {
        val all = extract(Fixtures.BOOK)
        val some = extract(Fixtures.BOOK, pages = setOf(5, 2, 40))
        some.pages.map { it.index } shouldContainExactly listOf(2, 5)
        some.pages shouldBe listOf(all.pages[2], all.pages[5])
        extract(Fixtures.BOOK, pages = emptySet()).pages.shouldBeEmpty()
    }

    @Test
    fun elProgresoLlegaUnaVezPorPagina() = runTest {
        val all = ArrayList<Pair<Int, Int>>()
        extract(Fixtures.BOOK) { done, total -> all += done to total }
        all shouldContainExactly (1..8).map { it to 8 }
        val some = ArrayList<Pair<Int, Int>>()
        extract(Fixtures.BOOK, pages = setOf(0, 7)) { done, total -> some += done to total }
        some shouldContainExactly listOf(1 to 2, 2 to 2)
    }

    @Test
    fun unFicheroQueNoEsUnPdfEsIlegible() = runTest {
        val file = File(dir, "no-es-un.pdf").also { it.writeText("Esto es texto plano, no un PDF.") }
        val notPdf = DocumentRef(Uri.fromFile(file).toString(), file.name, "application/pdf")
        extractor.open(notPdf).shouldBeInstanceOf<OpenResult.Unreadable>().reason shouldContain "IOException"
        extractor.extract(notPdf).shouldBeInstanceOf<ExtractResult.Unreadable>()
        val missing = DocumentRef(Uri.fromFile(File(dir, "no-existe.pdf")).toString(), "no-existe.pdf", null)
        extractor.open(missing).shouldBeInstanceOf<OpenResult.Unreadable>()
        extractor.extract(missing).shouldBeInstanceOf<ExtractResult.Unreadable>()
    }

    @Test
    fun leeLosPdfPorTipoOPorNombre() {
        fun canRead(
            name: String?,
            mime: String?,
        ) = extractor.canRead(DocumentRef("content://x/1", name, mime))
        canRead("libro.pdf", null) shouldBe true
        canRead("LIBRO.PDF", "application/octet-stream") shouldBe true
        canRead(null, "application/pdf") shouldBe true
        canRead("notas.txt", "APPLICATION/PDF") shouldBe true
        canRead("notas.txt", "text/plain") shouldBe false
        canRead("libro.epub", "application/epub+zip") shouldBe false
        canRead(null, null) shouldBe false
    }

    private fun ref(file: String): DocumentRef {
        val copy = Fixtures.copy("$file.pdf", dir)
        return DocumentRef(Uri.fromFile(copy).toString(), copy.name, "application/pdf")
    }

    private suspend fun extract(
        name: String,
        pages: Set<Int>? = null,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): DocumentModel = extractor.extract(ref(name), pages = pages, onProgress = onProgress)
        .shouldBeInstanceOf<ExtractResult.Extracted>().doc

    private companion object {
        /** docs/05 §3.2: 8 % superior e inferior de la página. */
        const val BAND = 0.08f
        const val TOLERANCE = 0.01f

        fun body(page: Page): List<TextLine> = page.lines.filter {
            it.y in
                BAND * page.heightPt..(1 - BAND) * page.heightPt
        }

        /** Columna izquierda de arriba abajo y después la derecha: el orden de lectura de docs/05 §3.6. */
        fun readingOrder(
            lines: List<TextLine>,
            page: Page,
        ): List<TextLine> = lines.sortedWith(compareBy({ it.x >= page.widthPt / 2 }, { it.y }))
    }
}
