package app.lectio.domain

import app.lectio.core.model.TextSource
import app.lectio.engine.ingest.DocumentModel
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldNotContain

/** Lo que la fase 11 añade al puerto de la ingesta (G592, G593 y el EPUB con DRM). */
class DocumentPortsTest : StringSpec({
    "lo que ya se construía sin serie ni portada sigue igual" {
        val info = DocumentInfo(TextSource.PDF, pageCount = 3, title = "Título", author = null)
        info.series.shouldBeNull()
        info.seriesIndex.shouldBeNull()
        ExtractResult.Extracted(DocumentModel(emptyList())).cover.shouldBeNull()
    }

    "el número de serie es finito o no está" {
        DocumentInfo(TextSource.EPUB, 1, "Libro", "Autora", series = "Saga", seriesIndex = 2.5).seriesIndex shouldBe 2.5
        listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY).forAll { index ->
            shouldThrow<IllegalArgumentException> {
                DocumentInfo(TextSource.EPUB, 1, "Libro", "Autora", series = "Saga", seriesIndex = index)
            }
        }
    }

    "dos portadas son iguales si tienen los mismos bytes y el mismo tipo, y no se vuelcan al escribirlas" {
        val bytes = ByteArray(5_000) { (it % 251).toByte() }
        val cover = CoverImage(bytes, "image/jpeg")
        cover shouldBe CoverImage(bytes.copyOf(), "image/jpeg")
        cover.hashCode() shouldBe CoverImage(bytes.copyOf(), "image/jpeg").hashCode()
        cover shouldNotBe CoverImage(bytes, "image/png")
        cover shouldNotBe CoverImage(bytes.copyOf(4_999), "image/jpeg")
        CoverImage(bytes, null) shouldBe CoverImage(bytes.copyOf(), null)
        ExtractResult.Extracted(DocumentModel(emptyList()), cover) shouldBe
            ExtractResult.Extracted(DocumentModel(emptyList()), CoverImage(bytes.copyOf(), "image/jpeg"))
        cover.toString() shouldBe "CoverImage(5000 bytes, mimeType=image/jpeg)"
        cover.toString() shouldNotContain bytes.contentToString()
    }

    "el motivo del DRM se reconoce por igualdad y se entiende sin traducir" {
        OpenResult.Unreadable(UnreadableReasons.DRM) shouldBe OpenResult.Unreadable(UnreadableReasons.DRM)
        UnreadableReasons.DRM shouldBe "el libro está protegido con DRM"
    }
})
