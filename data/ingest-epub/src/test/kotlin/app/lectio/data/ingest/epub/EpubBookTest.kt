package app.lectio.data.ingest.epub

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.data.ingest.epub.fixtures.EpubZip
import app.lectio.domain.DocumentRef
import app.lectio.domain.ExtractResult
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.File
import java.text.Normalizer
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Cómo da el libro con sus documentos y con su índice cuando los nombres no casan del todo (B10, B11): otras
 * mayúsculas, la tilde aparte de un ZIP de macOS, un nav que no lleva a ningún documento y un libro sin
 * ninguno de sus documentos. Con Robolectric, por el XmlPullParser del OPF y del NCX.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class EpubBookTest {
    private lateinit var context: Context
    private lateinit var dir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dir = File(context.cacheDir, "ingest-epub-book-test").also {
            it.deleteRecursively()
            it.mkdirs()
        }
    }

    private suspend fun extract(files: Map<String, ByteArray>): ExtractResult {
        val file = File(dir, "libro.epub").apply { writeBytes(EpubZip.write(files)) }
        val ref = DocumentRef(Uri.fromFile(file).toString(), file.name, EpubDocumentExtractor.EPUB_MIME_TYPE)
        return EpubDocumentExtractor(context, EpubLimits(), UnconfinedTestDispatcher()).extract(ref)
    }

    private suspend fun text(files: Map<String, ByteArray>): String =
        TestEpubs.editable(extract(files).shouldBeInstanceOf<ExtractResult.Extracted>().doc.pages.single().lines)

    private fun item(
        id: String,
        href: String,
        extra: String = "",
    ): String = """<item id="$id" href="$href" media-type="application/xhtml+xml"$extra/>"""

    @Test
    fun unCapituloGuardadoConLaTildeAparteSeLeeIgual() = runTest {
        val nfc = Normalizer.normalize("Capítulo3.xhtml", Normalizer.Form.NFC)
        val nfd = Normalizer.normalize(nfc, Normalizer.Form.NFD)
        val opf = TestEpubs.opf(item("a", "a.xhtml") + item("c", nfc), """<itemref idref="a"/><itemref idref="c"/>""")
        val files = mapOf(
            "META-INF/container.xml" to TestEpubs.CONTAINER.toByteArray(),
            TestEpubs.OPF_PATH to opf.toByteArray(),
            "OEBPS/a.xhtml" to TestEpubs.xhtml("<p>Uno.</p>").toByteArray(),
            // el ZIP de macOS guarda el nombre con la tilde aparte; el OPF lo escribe junto
            "OEBPS/$nfd" to TestEpubs.xhtml("<p>Tres.</p>").toByteArray(),
        )
        text(files) shouldBe "Uno.\nTres."
    }

    @Test
    fun elLibroDiceQueSusTitulosVienenMarcados() = runTest {
        val opf = TestEpubs.opf(item("a", "a.xhtml"), """<itemref idref="a"/>""")
        val files = mapOf(
            "META-INF/container.xml" to TestEpubs.CONTAINER.toByteArray(),
            TestEpubs.OPF_PATH to opf.toByteArray(),
            "OEBPS/a.xhtml" to TestEpubs.xhtml("<p>Capítulo aparte merece su madre.</p>").toByteArray(),
        )
        extract(files).shouldBeInstanceOf<ExtractResult.Extracted>().doc.meta.structured shouldBe true
    }

    @Test
    fun unLibroSinNingunoDeSusDocumentosEsIlegible() = runTest {
        val opf = TestEpubs.opf(
            item("a", "a.xhtml") + item("b", "b.xhtml"),
            """<itemref idref="a"/><itemref idref="b"/>""",
        )
        val files = mapOf(
            "META-INF/container.xml" to TestEpubs.CONTAINER.toByteArray(),
            TestEpubs.OPF_PATH to opf.toByteArray(),
        )
        extract(files).shouldBeInstanceOf<ExtractResult.Unreadable>().reason shouldBe EpubBook.NO_DOCUMENTS
    }

    @Test
    fun unNavConOtrasMayusculasQueElSpineSigueMandando() = runTest {
        val opf = TestEpubs.opf(
            item("nav", "nav.xhtml", """ properties="nav"""") + item("a", "Text/Cap1.xhtml"),
            """<itemref idref="a"/>""",
        )
        val files = mapOf(
            "META-INF/container.xml" to TestEpubs.CONTAINER.toByteArray(),
            TestEpubs.OPF_PATH to opf.toByteArray(),
            "OEBPS/nav.xhtml" to TestEpubs.nav("""<li><a href="text/cap1.xhtml">Del nav</a></li>""").toByteArray(),
            "OEBPS/Text/Cap1.xhtml" to TestEpubs.xhtml("<p>Texto.</p>").toByteArray(),
        )
        text(files) shouldBe "# Del nav\nTexto."
    }

    @Test
    fun unNavQueNoLlevaANingunDocumentoDejaPasoAlNcx() = runTest {
        val ncx = """
            <?xml version="1.0" encoding="UTF-8"?>
            <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
              <navMap>
                <navPoint id="p1"><navLabel><text>Del NCX</text></navLabel><content src="a.xhtml"/></navPoint>
              </navMap>
            </ncx>
        """.trimIndent()
        val opf = TestEpubs.opf(
            """<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>""" +
                item("nav", "nav.xhtml", """ properties="nav"""") + item("a", "a.xhtml"),
            """<itemref idref="a"/>""",
            spineAttributes = """ toc="ncx"""",
        )
        val files = mapOf(
            "META-INF/container.xml" to TestEpubs.CONTAINER.toByteArray(),
            TestEpubs.OPF_PATH to opf.toByteArray(),
            "OEBPS/toc.ncx" to ncx.toByteArray(),
            "OEBPS/nav.xhtml" to TestEpubs.nav("""<li><a href="otro.xhtml">Del nav</a></li>""").toByteArray(),
            "OEBPS/a.xhtml" to TestEpubs.xhtml("<p>Texto.</p>").toByteArray(),
        )
        text(files) shouldBe "# Del NCX\nTexto."
    }
}
