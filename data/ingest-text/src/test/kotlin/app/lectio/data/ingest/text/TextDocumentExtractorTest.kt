package app.lectio.data.ingest.text

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.TextSource
import app.lectio.domain.DocumentInfo
import app.lectio.domain.DocumentRef
import app.lectio.domain.ExtractResult
import app.lectio.domain.OpenResult
import app.lectio.engine.ingest.DocumentComposer
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.ByteArrayInputStream
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TextDocumentExtractorTest {
    private lateinit var context: Context
    private lateinit var dir: File
    private lateinit var extractor: TextDocumentExtractor

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dir = File(context.cacheDir, "ingest-text-test").also {
            it.deleteRecursively()
            it.mkdirs()
        }
        extractor = TextDocumentExtractor(context)
    }

    /** Copia un fixture a un fichero con [name] y devuelve su URI `file://`, sin nombre ni tipo. */
    private fun fileRef(
        fixture: String,
        name: String,
    ): DocumentRef {
        val file = File(dir, name).apply { writeBytes(Fixtures.bytes(fixture)) }
        return DocumentRef(uri = Uri.fromFile(file).toString(), displayName = null, mimeType = null)
    }

    /** Registra [bytes] tras una URI `content://`, como la que da el selector de documentos del sistema. */
    private fun contentRef(
        bytes: ByteArray,
        displayName: String?,
        mimeType: String?,
    ): DocumentRef {
        val uri = Uri.parse("content://com.android.providers.downloads.documents/document/${displayName.hashCode()}")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream(bytes) }
        return DocumentRef(uri.toString(), displayName, mimeType)
    }

    @Test
    fun unTxtEnLatin1SeAbreYSeExtraeConElNombreDelFicheroComoTitulo() = runTest {
        val ref = fileRef("latin1.txt", "La cigüeña.txt")
        extractor.canRead(ref) shouldBe true

        val opened = extractor.open(ref).shouldBeInstanceOf<OpenResult.Opened>()
        opened.info shouldBe DocumentInfo(TextSource.TXT, pageCount = 1, title = "La cigüeña", author = null)

        val progress = ArrayList<Pair<Int, Int>>()
        val extracted = extractor.extract(ref, onProgress = { done, total -> progress += done to total })
            .shouldBeInstanceOf<ExtractResult.Extracted>()
        extracted.doc.meta.title shouldBe "La cigüeña"
        extracted.doc.meta.hasGeometry shouldBe false
        Fixtures.editable(extracted.doc) shouldBe Fixtures.expected("latin1.txt")
        progress shouldContainExactly listOf(1 to 1)
    }

    @Test
    fun unMarkdownConTipoGenericoSeLeePorSuExtensionYTomaElTituloDelFrontmatter() = runTest {
        val ref = contentRef(Fixtures.bytes("ejemplo.md"), "ejemplo.md", "application/octet-stream")
        extractor.canRead(ref) shouldBe true

        val opened = extractor.open(ref).shouldBeInstanceOf<OpenResult.Opened>()
        opened.info shouldBe DocumentInfo(
            TextSource.MARKDOWN,
            pageCount = 1,
            title = "Cuaderno de lectura",
            author = "Equipo de pruebas",
        )

        val doc = extractor.extract(ref).shouldBeInstanceOf<ExtractResult.Extracted>().doc
        Fixtures.editable(doc) shouldBe Fixtures.expected("ejemplo.md")
        DocumentComposer.compose(doc).footnotes.size shouldBe 2
    }

    @Test
    fun elTipoMimeConcretoMandaSobreLaExtension() = runTest {
        val ref = contentRef("# Título\n\nTexto.".toByteArray(), "notas.txt", "text/markdown")
        val info = extractor.open(ref).shouldBeInstanceOf<OpenResult.Opened>().info
        info.source shouldBe TextSource.MARKDOWN
        val doc = extractor.extract(ref).shouldBeInstanceOf<ExtractResult.Extracted>().doc
        DocumentComposer.compose(doc).headings.single().text shouldBe "Título"
    }

    @Test
    fun sinNombreNiTipoElFormatoYElTituloSalenDelIdentificadorDelDocumento() = runTest {
        val uri = Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload%2Fnotas.md")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            ByteArrayInputStream("Texto.".toByteArray())
        }
        val ref = DocumentRef(uri.toString(), displayName = null, mimeType = null)
        extractor.canRead(ref) shouldBe true
        extractor.open(ref).shouldBeInstanceOf<OpenResult.Opened>().info.let {
            it.source shouldBe TextSource.MARKDOWN
            it.title shouldBe "notas"
        }
    }

    @Test
    fun laUnicaPaginaEsLaCero() = runTest {
        val ref = fileRef("cp1252.txt", "diario.txt")
        extractor.extract(ref, pages = setOf(0)).shouldBeInstanceOf<ExtractResult.Extracted>()
            .doc.pages.size shouldBe 1
        extractor.extract(ref, pages = setOf(3)).shouldBeInstanceOf<ExtractResult.Extracted>()
            .doc.pages.shouldBeEmpty()
    }

    @Test
    fun unFicheroQueNoExisteEsIlegible() = runTest {
        val ref = DocumentRef(Uri.fromFile(File(dir, "no-existe.txt")).toString(), "no-existe.txt", "text/plain")
        extractor.open(ref).shouldBeInstanceOf<OpenResult.Unreadable>()
        extractor.extract(ref).shouldBeInstanceOf<ExtractResult.Unreadable>()
    }

    @Test
    fun unBinarioRenombradoATxtEsIlegible() = runTest {
        val pdf = "%PDF-1.4\n".toByteArray() + ByteArray(16) + "stream".toByteArray()
        val ref = contentRef(pdf, "libro.txt", "text/plain")
        extractor.open(ref).shouldBeInstanceOf<OpenResult.Unreadable>()
        extractor.extract(ref).shouldBeInstanceOf<ExtractResult.Unreadable>()
    }

    @Test
    fun loQueNoEsTextoNiMarkdownNoSeLee() = runTest {
        val ref = contentRef(ByteArray(4), "libro.pdf", "application/pdf")
        extractor.canRead(ref) shouldBe false
        extractor.open(ref).shouldBeInstanceOf<OpenResult.Unreadable>()
        extractor.extract(ref).shouldBeInstanceOf<ExtractResult.Unreadable>()
        extractor.canRead(DocumentRef("content://x/1", "libro.epub", "application/epub+zip")) shouldBe false
    }
}
