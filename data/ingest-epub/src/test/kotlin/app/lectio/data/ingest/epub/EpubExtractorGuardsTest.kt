package app.lectio.data.ingest.epub

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.data.ingest.epub.fixtures.EpubFixtures
import app.lectio.data.ingest.epub.fixtures.EpubZip
import app.lectio.domain.CoverImage
import app.lectio.domain.DocumentRef
import app.lectio.domain.ExtractResult
import app.lectio.domain.OpenResult
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Lo que el extractor hace con lo que un libro corriente no trae o no hace: la DTD de un EPUB 2, un audio o
 * una portada que no caben, una copia que se cancela a medias y las copias que deja un proceso muerto.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class EpubExtractorGuardsTest {
    private lateinit var context: Context
    private lateinit var dir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dir = File(context.cacheDir, "ingest-epub-guards-test").also {
            it.deleteRecursively()
            it.mkdirs()
        }
    }

    private fun extractor() = EpubDocumentExtractor(context, EpubLimits(), UnconfinedTestDispatcher())

    private fun ref(bytes: ByteArray): DocumentRef {
        val file = File(dir, "libro.epub").apply { writeBytes(bytes) }
        return DocumentRef(Uri.fromFile(file).toString(), "libro.epub", EpubDocumentExtractor.EPUB_MIME_TYPE)
    }

    private suspend fun extracted(bytes: ByteArray): ExtractResult.Extracted =
        extractor().extract(ref(bytes)).shouldBeInstanceOf<ExtractResult.Extracted>()

    private fun editable(result: ExtractResult.Extracted): String = TestEpubs.editable(result.doc.pages.single().lines)

    private fun leftovers(): List<String> = context.cacheDir.listFiles().orEmpty().map { it.name }
        .filter { it.startsWith(EpubDocumentExtractor.TEMP_PREFIX) }

    @Test
    fun unaDtdSinEntidadesNoImpideLeerElContenedorNiElPaqueteNiElNcx() = runTest {
        // como los escriben Sigil y casi todos los EPUB 2: el `<!DOCTYPE>` con su DTD de fuera, que no se abre
        val container = TestEpubs.CONTAINER.replaceFirst("?>", "?>\n$CONTAINER_DOCTYPE")
        val opf = TestEpubs.opf(
            NCX_ITEM + ITEMS_A_B,
            """<itemref idref="a"/><itemref idref="b"/>""",
            spineAttributes = """ toc="ncx"""",
            version = "2.0",
        ).replaceFirst("?>", "?>\n$OEB_DOCTYPE")
        val files = mapOf(
            "META-INF/container.xml" to container,
            TestEpubs.OPF_PATH to opf,
            "OEBPS/toc.ncx" to NCX,
            "OEBPS/a.xhtml" to TestEpubs.xhtml("<p>Texto uno.</p>"),
            "OEBPS/b.xhtml" to TestEpubs.xhtml("<p>Texto dos.</p>"),
        )
        // los títulos solo los dice el NCX: si no se leyera, no los habría
        editable(extracted(TestEpubs.raw(files, withContainer = false))) shouldBe "# Uno\nTexto uno.\n# Dos\nTexto dos."
    }

    @Test
    fun unaDtdQueDeclaraEntidadesQueNadieUsaTampocoImpideLeerElPaquete() = runTest {
        val dtd = """<!DOCTYPE package [<!ENTITY nada "nada"><!ENTITY fuera SYSTEM "file:///etc/hosts">]>"""
        val opf = TestEpubs.opf(ITEMS_A_B, """<itemref idref="a"/>""").replaceFirst("?>", "?>$dtd")
        val bytes = TestEpubs.raw(mapOf(TestEpubs.OPF_PATH to opf, "OEBPS/a.xhtml" to TestEpubs.xhtml("<p>Texto.</p>")))
        extractor().open(ref(bytes)).shouldBeInstanceOf<OpenResult.Opened>().info.title shouldBe "Libro de prueba"
    }

    @Test
    fun unAudioOUnaPortadaQueNoCabenNoHacenIlegibleElLibro() = runTest {
        // dicen ocupar 40 y 35 MiB: más que una entrada de las que se leen. El audio no se abre nunca, y la
        // portada que no cabe es una portada que no se puede leer
        val huge = book(audioBytes = 41_943_040L, coverBytes = 36_700_160L)
        val read = extracted(huge)
        editable(read) shouldBe "Texto."
        read.cover shouldBe null
        // la misma, con una portada que cabe, la tiene
        extracted(book(audioBytes = 41_943_040L, coverBytes = null)).cover shouldBe CoverImage(COVER, "image/png")
    }

    @Test
    fun laCopiaALaCacheAtiendeALaCancelacionTrozoATrozoYNoDejaCopia() = runTest {
        val uri = Uri.parse("content://com.example.nube/document/libro.epub")
        val bytes = EpubFixtures.bytes("${EpubFixtures.CHAPTERS}.epub")
        val parent = Job()
        var reads = 0
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            object : InputStream() {
                private val source = ByteArrayInputStream(bytes)

                override fun read(): Int = source.read()

                override fun read(
                    b: ByteArray,
                    off: Int,
                    len: Int,
                ): Int {
                    reads++
                    parent.cancel() // el usuario sale de la pantalla mientras baja el primer trozo
                    return source.read(b, off, minOf(len, SLOW_READ_BYTES))
                }
            }
        }
        val ref = DocumentRef(uri.toString(), "libro.epub", EpubDocumentExtractor.EPUB_MIME_TYPE)
        shouldThrow<CancellationException> { withContext(parent) { extractor().extract(ref) } }
        reads shouldBe 1
        leftovers().shouldBeEmpty()
    }

    @Test
    fun lasCopiasDeMasDeUnaHoraSinTocarseSeBorranYLasDemasNo() {
        val now = 1_800_000_000_000L
        val hour = EpubDocumentExtractor.STALE_COPY_MILLIS
        fun copy(
            name: String,
            age: Long,
        ) = File(dir, name).apply {
            writeText("x")
            setLastModified(now - age)
        }
        val old = copy("lectio-epub123.tmp", age = hour + 1_000)
        val justAnHour = copy("lectio-epub456.tmp", age = hour)
        val fresh = copy("lectio-epub789.tmp", age = 60_000)
        val notOurs = copy("otra-cosa.tmp", age = hour * 2)
        val notATemp = copy("lectio-epub.epub", age = hour * 2)
        EpubDocumentExtractor.sweepStaleCopies(dir, now)
        listOf(old, justAnHour, fresh, notOurs, notATemp).map { it.exists() } shouldBe
            listOf(false, true, true, true, true)
    }

    @Test
    fun alLeerUnEpubSeBorranLasCopiasHuerfanasDeLaCache() = runTest {
        val stale = File(context.cacheDir, "lectio-epub-huerfana.tmp").apply {
            writeText("x")
            setLastModified(System.currentTimeMillis() - 2 * EpubDocumentExtractor.STALE_COPY_MILLIS)
        }
        extractor().open(ref(EpubFixtures.bytes("${EpubFixtures.NOTES}.epub"))).shouldBeInstanceOf<OpenResult.Opened>()
        stale.exists() shouldBe false
        leftovers().shouldBeEmpty()
    }

    /**
     * Un EPUB con un capítulo, un audio que dice ocupar [audioBytes] y una portada `cover-image`, que dice
     * ocupar [coverBytes] o lo que de verdad ocupa si es null. Los dos, comprimidos.
     */
    private fun book(
        audioBytes: Long,
        coverBytes: Long?,
    ): ByteArray {
        val opf = TestEpubs.opf(
            """<item id="a" href="a.xhtml" media-type="application/xhtml+xml"/>""" +
                """<item id="audio" href="audio/cap1.mp3" media-type="audio/mpeg"/>""" +
                """<item id="cover" href="img/cover.png" media-type="image/png" properties="cover-image"/>""",
            """<itemref idref="a"/>""",
        )
        return EpubZip.writeEntries(
            listOf(
                EpubZip.Entry("mimetype", EpubZip.MIMETYPE.toByteArray()),
                EpubZip.Entry("META-INF/container.xml", TestEpubs.CONTAINER.toByteArray()),
                EpubZip.Entry(TestEpubs.OPF_PATH, opf.toByteArray()),
                EpubZip.Entry("OEBPS/a.xhtml", TestEpubs.xhtml("<p>Texto.</p>").toByteArray()),
                EpubZip.Entry("OEBPS/audio/cap1.mp3", ByteArray(1_000), deflated = true, declaredSize = audioBytes),
                EpubZip.Entry("OEBPS/img/cover.png", COVER, deflated = true, declaredSize = coverBytes),
            ),
        )
    }

    private companion object {
        /** Lo que da cada lectura del proveedor lento: el fixture sale en unos cuantos trozos. */
        const val SLOW_READ_BYTES = 1_024

        val COVER = ByteArray(1_000) { (it % 7).toByte() }

        const val CONTAINER_DOCTYPE = """<!DOCTYPE container SYSTEM "http://example.invalid/container.dtd">"""
        const val OEB_DOCTYPE = """<!DOCTYPE package PUBLIC "+//ISBN 0-9673008-1-9//DTD OEB 1.2 Package//EN" """ +
            """"http://openebook.org/dtds/oeb-1.2/oebpkg12.dtd">"""
        const val NCX_ITEM = """<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>"""
        const val ITEMS_A_B = """<item id="a" href="a.xhtml" media-type="application/xhtml+xml"/>""" +
            """<item id="b" href="b.xhtml" media-type="application/xhtml+xml"/>"""

        /** Un `toc.ncx` con el `<!DOCTYPE>` de NISO, como el de casi todos los EPUB 2. */
        val NCX = listOf(
            """<?xml version="1.0" encoding="UTF-8"?>""",
            """<!DOCTYPE ncx PUBLIC "-//NISO//DTD ncx 2005-1//EN"""",
            """  "http://www.daisy.org/z3986/2005/ncx-2005-1.dtd">""",
            """<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><navMap>""",
            """<navPoint id="p1"><navLabel><text>Uno</text></navLabel><content src="a.xhtml"/></navPoint>""",
            """<navPoint id="p2"><navLabel><text>Dos</text></navLabel><content src="b.xhtml"/></navPoint>""",
            "</navMap></ncx>",
        ).joinToString("\n")
    }
}
