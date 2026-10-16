package app.lectio.data.ingest.epub

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.data.ingest.epub.TestEpubs.book
import app.lectio.data.ingest.epub.fixtures.EpubFixtures
import app.lectio.domain.DocumentRef
import app.lectio.domain.ExtractResult
import app.lectio.domain.OpenResult
import app.lectio.domain.UnreadableReasons
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.File
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El DRM que no se declara en `encryption.xml` ([EpubDrm]): el de Kobo deja un `rights.xml` con su `<kdrm>` y
 * los capítulos cifrados, y Jsoup los leería como párrafos de basura. Lo que lo delata es que los primeros
 * documentos del spine no son texto ([TextSniffer]); y sin nada que diga DRM, el motivo no lo culpa.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class EpubDrmTest {
    private lateinit var context: Context
    private lateinit var dir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dir = File(context.cacheDir, "ingest-epub-drm-test").also {
            it.deleteRecursively()
            it.mkdirs()
        }
    }

    private val extractor get() = EpubDocumentExtractor(context, EpubLimits(), UnconfinedTestDispatcher())

    private fun ref(bytes: ByteArray): DocumentRef {
        val file = File(dir, "libro.epub").apply { writeBytes(bytes) }
        return DocumentRef(Uri.fromFile(file).toString(), "libro.epub", EpubDocumentExtractor.EPUB_MIME_TYPE)
    }

    /** El motivo, que tiene que ser el mismo al abrir y al extraer. */
    private suspend fun unreadable(bytes: ByteArray): String {
        val opened = extractor.open(ref(bytes)).shouldBeInstanceOf<OpenResult.Unreadable>()
        extractor.extract(ref(bytes)).shouldBeInstanceOf<ExtractResult.Unreadable>().reason shouldBe opened.reason
        return opened.reason
    }

    private suspend fun text(bytes: ByteArray): String = TestEpubs.editable(
        extractor.extract(ref(bytes)).shouldBeInstanceOf<ExtractResult.Extracted>().doc.pages.single().lines,
    )

    /** Tres capítulos en claro; los de [encrypted] (índices desde 0), cambiados por bytes cifrados. */
    private fun threeChapters(
        encrypted: Set<Int>,
        extra: Map<String, ByteArray> = emptyMap(),
    ): ByteArray {
        val chapters = (0..2).map { "c$it.xhtml" to "<p>Capítulo $it en claro.</p>" }
        val cipher = encrypted.associate { "OEBPS/c$it.xhtml" to EpubFixtures.cipherText("c$it") }
        return book(chapters, extra = cipher + extra)
    }

    @Test
    fun unKepubDeKoboConSuKdrmYLosCapitulosCifradosEsDrm() = runTest {
        unreadable(threeChapters(encrypted = setOf(0, 1, 2), extra = mapOf(RIGHTS to KOBO_RIGHTS))) shouldBe
            UnreadableReasons.DRM
    }

    @Test
    fun cualquierFicheroQueSoloTraeUnLibroConDrmLoDelataSiElTextoNoLoEs() = runTest {
        for (marker in EpubDrm.DRM_FILES) {
            unreadable(threeChapters(setOf(0, 1, 2), extra = mapOf(marker to "<x/>".toByteArray()))) shouldBe
                UnreadableReasons.DRM
        }
    }

    @Test
    fun sinNadaQueDigaDrmUnosCapitulosQueNoSonTextoNoSeCulpanAlDrm() = runTest {
        val reason = unreadable(threeChapters(encrypted = setOf(0, 1, 2)))
        reason shouldBe EpubDrm.NOT_TEXT
    }

    @Test
    fun unRightsXmlConElTextoEnClaroEsUnaLicenciaYElLibroSeLee() = runTest {
        text(threeChapters(encrypted = emptySet(), extra = mapOf(RIGHTS to ADOBE_RIGHTS))) shouldBe
            "Capítulo 0 en claro.\nCapítulo 1 en claro.\nCapítulo 2 en claro."
    }

    @Test
    fun manaLaMayoriaDeLosPrimerosDocumentosQueTienenAlgo() = runTest {
        // uno raro entre tres no hace ilegible el libro; dos, sí
        extractor.open(ref(threeChapters(encrypted = setOf(1)))).shouldBeInstanceOf<OpenResult.Opened>()
        unreadable(threeChapters(encrypted = setOf(0, 2))) shouldBe EpubDrm.NOT_TEXT
        // un documento vacío no cuenta, ni a favor ni en contra: se mira el siguiente
        val withEmpty = book(
            listOf("vacio.xhtml" to "", "a.xhtml" to "", "b.xhtml" to "<p>En claro.</p>", "c.xhtml" to ""),
            extra = mapOf(
                "OEBPS/vacio.xhtml" to ByteArray(0),
                "OEBPS/a.xhtml" to EpubFixtures.cipherText("a"),
                "OEBPS/c.xhtml" to EpubFixtures.cipherText("c"),
            ),
        )
        unreadable(withEmpty) shouldBe EpubDrm.NOT_TEXT
    }

    @Test
    fun unCapituloEnUtf16ConSuMarcaNoPareceCifrado() = runTest {
        val bom = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
        val utf16 = bom + TestEpubs.xhtml("<p>Texto.</p>").toByteArray(Charsets.UTF_16LE)
        val bytes = book(listOf("a.xhtml" to ""), extra = mapOf("OEBPS/a.xhtml" to utf16))
        extractor.open(ref(bytes)).shouldBeInstanceOf<OpenResult.Opened>()
    }

    private companion object {
        const val RIGHTS = "META-INF/rights.xml"

        /** Lo que deja Kobo en un kepub con DRM: la lista de lo cifrado está en su base, fuera del libro. */
        val KOBO_RIGHTS = listOf(
            """<?xml version="1.0" encoding="UTF-8"?>""",
            "<kdrm><kdrm-version>1</kdrm-version><keys/></kdrm>",
        ).joinToString("\n").toByteArray()

        /** Una licencia de Adobe sin `encryption.xml`. */
        val ADOBE_RIGHTS = listOf(
            """<?xml version="1.0" encoding="UTF-8"?>""",
            """<adept:rights xmlns:adept="http://ns.adobe.com/adept"><adept:licenseToken/></adept:rights>""",
        ).joinToString("\n").toByteArray()
    }
}
