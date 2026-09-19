package app.lectio.engine.ingest

import app.lectio.engine.ingest.testing.Docs
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

/** Una página de cuerpo con el texto de un libro: muy por encima de 50 caracteres. */
private fun bodyPage(index: Int) = Docs.page(
    index,
    "El cerebro humano puede procesar información visual",
    "con enorme rapidez cuando la atención está dirigida.",
)

/** Lo que deja la capa de texto de un escaneado: nada, o una marca de agua. */
private fun scannedPage(
    index: Int,
    text: String = "Escaneado con CamScanner",
) = if (text.isEmpty()) Docs.page(index) else Docs.page(index, text)

class ScannedDetectorTest : StringSpec({
    "las páginas que se miran: las del 25, 50 y 75 %, o todas si no hay más que las que se miran" {
        listOf(
            0 to emptyList(),
            1 to listOf(0),
            2 to listOf(0, 1),
            3 to listOf(0, 1, 2),
            4 to listOf(1, 2, 3),
            7 to listOf(1, 3, 5),
            100 to listOf(25, 50, 75),
            301 to listOf(75, 150, 225),
        ).forAll { (count, positions) -> ScannedDetector.samplePositions(count, 3) shouldBe positions }
    }

    "las posiciones son distintas, crecientes y, con más páginas que muestras, nunca la primera (propiedad)" {
        checkAll(Arb.int(0..5_000), Arb.int(1..6)) { count, samples ->
            val positions = ScannedDetector.samplePositions(count, samples)
            positions.size shouldBe minOf(count, samples)
            positions.zipWithNext().filter { (a, b) -> b <= a }.shouldBeEmpty()
            positions.filter { it !in 0 until count }.shouldBeEmpty()
            if (count > samples) (positions.first() > 0) shouldBe true
        }
    }

    "un libro normal con cubierta y portadilla sin texto no parece escaneado" {
        // cubierta, portadilla con el título, página en blanco, dedicatoria y después el cuerpo
        val front = listOf(scannedPage(0, ""), Docs.page(1, "MEMORIA"), scannedPage(2, ""), Docs.page(3, "A mi madre."))
        val doc = DocumentModel(front + (4 until 12).map(::bodyPage))
        val verdict = ScannedDetector.looksScanned(doc)
        verdict.scanned shouldBe false
        verdict.samples.map { it.pageIndex } shouldContainExactly listOf(3, 6, 9)
    }

    "si las tres páginas miradas se quedan por debajo de 50 caracteres, parece escaneado" {
        val doc = DocumentModel((0 until 10).map { scannedPage(it) })
        val verdict = ScannedDetector.looksScanned(doc)
        verdict.scanned shouldBe true
        verdict.samples shouldContainExactly listOf(PageSample(2, 22), PageSample(5, 22), PageSample(7, 22))
    }

    "basta una página mirada con texto para no darlo por escaneado" {
        val pages = (0 until 10).map { if (it == 5) bodyPage(it) else scannedPage(it, "") }
        ScannedDetector.looksScanned(DocumentModel(pages)).scanned shouldBe false
    }

    "el umbral: 49 caracteres visibles es escaneado, 50 ya no" {
        listOf(49 to true, 50 to false).forAll { (chars, scanned) ->
            val doc = DocumentModel(listOf(Docs.page(0, "x".repeat(chars))))
            ScannedDetector.looksScanned(doc).scanned shouldBe scanned
        }
    }

    "cuentan los caracteres visibles de todas las líneas, sean o no de cuerpo" {
        val page = Docs.page(0).copy(
            lines = listOf(
                Docs.line("  uno  dos\t"),
                Docs.line("Nota 1", role = LineRole.FOOTNOTE),
                Docs.line("Título", role = LineRole.HEADING, headingLevel = 1),
            ),
        )
        ScannedDetector.visibleChars(page) shouldBe "unodosNota1Título".length
    }

    "con un rango de páginas se reparte sobre las extraídas y se da su número en el original" {
        val doc = DocumentModel((40 until 48).map { scannedPage(it) })
        ScannedDetector.looksScanned(doc).samples.map { it.pageIndex } shouldContainExactly listOf(42, 44, 46)
    }

    "sin páginas no se afirma nada" {
        val verdict = ScannedDetector.looksScanned(DocumentModel(emptyList()))
        verdict.scanned shouldBe false
        verdict.samples.shouldBeEmpty()
    }

    "la configuración cambia el umbral y las páginas miradas" {
        val doc = DocumentModel((0 until 10).map { Docs.page(it, SpanishText.words.take(30).joinToString(" ")) })
        ScannedDetector.looksScanned(doc).scanned shouldBe false
        val strict = ScannedDetector.looksScanned(doc, ScanConfig(minCharsPerPage = 500, samplePages = 4))
        strict.scanned shouldBe true
        strict.samples.map { it.pageIndex } shouldContainExactly listOf(2, 4, 6, 8)
        shouldThrow<IllegalArgumentException> { ScanConfig(minCharsPerPage = 0) }
        shouldThrow<IllegalArgumentException> { ScanConfig(samplePages = 0) }
    }
})
