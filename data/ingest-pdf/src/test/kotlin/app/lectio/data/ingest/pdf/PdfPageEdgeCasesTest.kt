package app.lectio.data.ingest.pdf

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.data.ingest.pdf.SyntheticPdf.Companion.HEIGHT
import app.lectio.data.ingest.pdf.SyntheticPdf.Companion.LEADING
import app.lectio.data.ingest.pdf.SyntheticPdf.Companion.LEFT
import app.lectio.data.ingest.pdf.SyntheticPdf.Companion.TOP
import app.lectio.data.ingest.pdf.SyntheticPdf.Companion.WIDTH
import app.lectio.domain.DocumentRef
import app.lectio.domain.ExtractResult
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.Page
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Lo que los fixtures de docs/05 §7 no cubren, sobre PDF construidos aquí ([SyntheticPdf]): páginas
 * giradas un cuarto de vuelta, páginas sin contenido dentro de la pasada única, páginas que PdfBox
 * no puede procesar, y la cancelación y los errores de quien llama.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PdfPageEdgeCasesTest {
    private lateinit var context: Context
    private lateinit var dir: File
    private lateinit var extractor: PdfDocumentExtractor

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dir = File(context.cacheDir, "pdf-sinteticos").also {
            it.deleteRecursively()
            it.mkdirs()
        }
        PdfDocumentExtractor.ensureResourceLoader(context)
        extractor = PdfDocumentExtractor(context, PdfExtractorConfig(), UnconfinedTestDispatcher())
    }

    @Test
    fun elAnchoYElAltoSonLosDelMarcoEnQueSeMidenLasLineas() = runTest {
        val ref = pdf("giradas.pdf") {
            // 0: apaisada de verdad, /Rotate 90 y el texto girado para leerse derecho en el visor.
            sideways("Tabla apaisada de resultados", "Segunda fila de la tabla", rotation = 90)
            // 1: /Rotate 90 sobre texto derecho, como una página que alguien giró en un visor.
            upright("Una página girada por error", "que sigue escrita en vertical", rotation = 90)
            // 2: sin /Rotate, con el texto tumbado.
            sideways("Una tabla tumbada", "en una página vertical")
            // 3 y 4: giradas y sin texto, una con dibujo y otra en blanco: mandan las medidas del visor.
            drawingOnly(rotation = 90)
            blank(rotation = 90)
            // 5: una página normal.
            upright("La última página, derecha")
        }
        val doc = extract(ref)
        doc.pages.map { it.index } shouldContainExactly (0..5).toList()
        doc.pages.map { it.widthPt to it.heightPt } shouldContainExactly listOf(
            HEIGHT to WIDTH,
            WIDTH to HEIGHT,
            HEIGHT to WIDTH,
            HEIGHT to WIDTH,
            HEIGHT to WIDTH,
            WIDTH to HEIGHT,
        )
        // Las líneas caen dentro de su página y en el sitio en que se escribieron, en el marco del texto.
        for (page in doc.pages) {
            page.lines.forEach { line ->
                line.x shouldBe LEFT.plusOrMinus(TOLERANCE)
                (line.right <= page.widthPt) shouldBe true
                (line.y <= page.heightPt) shouldBe true
            }
        }
        doc.pages[0].lines.map { it.text } shouldContainExactly
            listOf("Tabla apaisada de resultados", "Segunda fila de la tabla")
        for (i in 0..1) {
            doc.pages[i].lines.map { it.y } shouldHaveSize 2
            doc.pages[i].lines[0].y shouldBe TOP.plusOrMinus(TOLERANCE)
            doc.pages[i].lines[1].y shouldBe (TOP + LEADING).plusOrMinus(TOLERANCE)
        }
        doc.pages[2].lines.map { it.text } shouldContainExactly listOf("Una tabla tumbada", "en una página vertical")
        doc.pages[3].lines.shouldBeEmpty()
        doc.pages[4].lines.shouldBeEmpty()
    }

    @Test
    fun lasPaginasSinContenidoSalenEnSuSitioAunqueSeanLasUltimasPedidas() = runTest {
        val ref = pdf("blancas.pdf") {
            blank()
            upright("Primera con texto")
            blank()
            blank()
            upright("Segunda con texto")
            blank()
        }
        extract(ref).pages.map { it.index to it.lines.size } shouldContainExactly
            listOf(0 to 0, 1 to 1, 2 to 0, 3 to 0, 4 to 1, 5 to 0)
        extract(ref, setOf(5)).pages shouldContainExactly listOf(Page(5, WIDTH, HEIGHT, emptyList()))
        extract(ref, setOf(2, 3, 4)).pages.map { it.index to it.lines.size } shouldContainExactly
            listOf(2 to 0, 3 to 0, 4 to 1)
    }

    @Test
    fun unaPaginaQuePdfBoxNoPuedeProcesarSaleVaciaYElRestoSeExtrae() = runTest {
        val ref = pdf("una-rota.pdf") {
            upright("Antes de la página rota")
            broken()
            upright("Después de la página rota")
        }
        val progress = ArrayList<Pair<Int, Int>>()
        val doc = extract(ref) { done, total -> progress += done to total }
        doc.pages.map { it.index } shouldContainExactly listOf(0, 1, 2)
        doc.pages[0].lines.single().text shouldBe "Antes de la página rota"
        doc.pages[1] shouldBe Page(1, WIDTH, HEIGHT, emptyList())
        doc.pages[2].lines.single().text shouldBe "Después de la página rota"
        progress shouldContainExactly listOf(1 to 3, 2 to 3, 3 to 3)
    }

    @Test
    fun siNoSePuedeLeerNingunaDeLasPedidasEsIlegibleYDiceCuales() = runTest {
        val mixed = pdf("mezcla.pdf") {
            upright("Una buena")
            broken()
        }
        // Solo se pidió la rota: no se pudo leer nada de lo pedido.
        val only = extractor.extract(mixed, pages = setOf(1)).shouldBeInstanceOf<ExtractResult.Unreadable>()
        only.reason shouldContain "página 2"
        only.reason shouldContain "IOException"
        only.reason shouldNotContain "página 1"

        val allBroken = pdf("todas-rotas.pdf") { repeat(5) { broken() } }
        val reason = extractor.extract(allBroken).shouldBeInstanceOf<ExtractResult.Unreadable>().reason
        reason shouldContain "página 1"
        reason shouldContain "página 3"
        reason shouldNotContain "página 4"
        reason shouldContain "y 2 más"
    }

    @Test
    fun loQueLanzaElProgresoLeLlegaAQuienLlamaTalCual() = runTest {
        val ref = pdf("progreso.pdf") {
            upright("Uno")
            upright("Dos")
        }
        val error = shouldThrow<IllegalStateException> {
            extractor.extract(ref, onProgress = { done, _ -> check(done < 2) { "falla quien llama" } })
        }
        error.message shouldBe "falla quien llama"
    }

    @Test
    fun laCancelacionCortaLaExtraccionEntreDosPaginas() = runTest {
        val ref = pdf("cancelada.pdf") { repeat(4) { upright("Página ${it + 1}") } }
        val seen = ArrayList<Int>()
        lateinit var job: Job
        job = launch {
            extractor.extract(ref, onProgress = { done, _ ->
                seen += done
                if (done == 2) job.cancel()
            })
        }
        job.join()
        job.isCancelled shouldBe true
        seen shouldContainExactly listOf(1, 2)
        // La cancelación no se disfraza de documento ilegible: sale como cancelación.
        shouldThrow<CancellationException> {
            extractor.extract(ref, onProgress = { _, _ -> throw CancellationException("parar") })
        }
    }

    private fun pdf(
        name: String,
        build: SyntheticPdf.() -> Unit,
    ): DocumentRef {
        val file = SyntheticPdf().apply(build).save(File(dir, name))
        return DocumentRef(Uri.fromFile(file).toString(), file.name, "application/pdf")
    }

    private suspend fun extract(
        ref: DocumentRef,
        pages: Set<Int>? = null,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): DocumentModel = extractor.extract(ref, pages = pages, onProgress = onProgress)
        .shouldBeInstanceOf<ExtractResult.Extracted>().doc

    private companion object {
        const val TOLERANCE = 0.01f
    }
}
