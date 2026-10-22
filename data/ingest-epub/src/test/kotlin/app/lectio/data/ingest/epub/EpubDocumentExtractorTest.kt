package app.lectio.data.ingest.epub

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.TextSource
import app.lectio.data.ingest.epub.TestEpubs.book
import app.lectio.data.ingest.epub.fixtures.EpubFixtures
import app.lectio.domain.CoverImage
import app.lectio.domain.DocumentInfo
import app.lectio.domain.DocumentRef
import app.lectio.domain.ExtractResult
import app.lectio.domain.OpenResult
import app.lectio.domain.UnreadableReasons
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.File
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El extractor de EPUB (G598) sobre los fixtures y sobre EPUB pequeños escritos aquí: metadatos, serie,
 * portada, DRM, ficheros rotos, topes, entidades, progreso y cancelación. El XmlPullParser es el de Android,
 * y por eso va con Robolectric; lo que solo usa Jsoup está en `XhtmlReaderTest` y `BookLinesTest`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class EpubDocumentExtractorTest {
    private lateinit var context: Context
    private lateinit var dir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dir = File(context.cacheDir, "ingest-epub-test").also {
            it.deleteRecursively()
            it.mkdirs()
        }
    }

    private fun extractor(limits: EpubLimits = EpubLimits()) =
        EpubDocumentExtractor(context, limits, UnconfinedTestDispatcher())

    private fun ref(
        bytes: ByteArray,
        name: String? = "libro.epub",
        mime: String? = EpubDocumentExtractor.EPUB_MIME_TYPE,
    ): DocumentRef {
        val file = File(dir, name ?: "sin-nombre.epub").apply { writeBytes(bytes) }
        return DocumentRef(Uri.fromFile(file).toString(), name, mime)
    }

    private fun fixture(name: String): DocumentRef = ref(EpubFixtures.bytes("$name.epub"), "$name.epub")

    private suspend fun extracted(
        ref: DocumentRef,
        limits: EpubLimits = EpubLimits(),
    ): ExtractResult.Extracted = extractor(limits).extract(ref).shouldBeInstanceOf<ExtractResult.Extracted>()

    private suspend fun text(bytes: ByteArray): String =
        TestEpubs.editable(extracted(ref(bytes)).doc.pages.single().lines)

    private suspend fun unreadable(
        bytes: ByteArray,
        limits: EpubLimits = EpubLimits(),
    ): String {
        val opened = extractor(limits).open(ref(bytes)).shouldBeInstanceOf<OpenResult.Unreadable>()
        val extracted = extractor(limits).extract(ref(bytes)).shouldBeInstanceOf<ExtractResult.Unreadable>()
        extracted.reason shouldBe opened.reason
        return opened.reason
    }

    /** Las copias que el extractor deja en la caché: ninguna, pase lo que pase. */
    private fun leftovers(): List<String> =
        context.cacheDir.listFiles().orEmpty().map { it.name }.filter { it.startsWith("lectio-epub") }

    @Test
    fun leeLoQueDiceSerUnEpubPorSuTipoOPorSuExtension() {
        val extractor = extractor()
        data class Case(
            val mime: String?,
            val name: String?,
            val uri: String,
            val reads: Boolean,
        )
        listOf(
            Case("application/epub+zip", null, "content://docs/document/42", reads = true),
            Case("application/epub+zip; charset=binary", "x", "content://docs/document/42", reads = true),
            Case("APPLICATION/EPUB+ZIP", "x", "content://docs/document/42", reads = true),
            Case(null, "libro.epub", "content://docs/document/42", reads = true),
            Case("application/octet-stream", "LIBRO.EPUB", "content://docs/document/42", reads = true),
            Case(null, null, "content://docs/document/primary%3ADownload%2Flibro.epub", reads = true),
            Case("text/plain", "libro.txt", "content://docs/document/42", reads = false),
            Case("application/pdf", "libro.pdf", "content://docs/document/42", reads = false),
            Case(null, null, "content://docs/document/42", reads = false),
        ).forEach { case ->
            withClue(case) { extractor.canRead(DocumentRef(case.uri, case.name, case.mime)) shouldBe case.reads }
        }
    }

    @Test
    fun abreElEpub3ConSusMetadatosSuSerieYVariosAutores() = runTest {
        extractor().open(fixture(EpubFixtures.CHAPTERS)).shouldBeInstanceOf<OpenResult.Opened>().info shouldBe
            DocumentInfo(
                source = TextSource.EPUB,
                pageCount = 1,
                title = "Tres capítulos de dominio público",
                author = "Miguel de Cervantes, Benito Pérez Galdós y Gustavo Adolfo Bécquer",
                series = "Clásicos de prueba",
                seriesIndex = 2.0,
            )
    }

    @Test
    fun abreElEpub2SinSerieYSinElEditorEntreLosAutores() = runTest {
        extractor().open(fixture(EpubFixtures.NCX)).shouldBeInstanceOf<OpenResult.Opened>().info shouldBe
            DocumentInfo(TextSource.EPUB, 1, "Dos tratados", "Anónimo y Miguel de Cervantes", null, null)
    }

    @Test
    fun extraeUnaSolaPaginaSinGeometriaConSusMetadatosSuPortadaYUnProgresoPorDocumento() = runTest {
        val progress = ArrayList<Pair<Int, Int>>()
        val result = extractor()
            .extract(fixture(EpubFixtures.CHAPTERS), onProgress = { done, total -> progress += done to total })
            .shouldBeInstanceOf<ExtractResult.Extracted>()
        result.doc.pages.map { it.index } shouldContainExactly listOf(0)
        result.doc.meta.title shouldBe "Tres capítulos de dominio público"
        result.doc.meta.author shouldBe "Miguel de Cervantes, Benito Pérez Galdós y Gustavo Adolfo Bécquer"
        result.doc.meta.language shouldBe "es"
        result.doc.meta.hasGeometry shouldBe false
        result.cover shouldBe CoverImage(EpubFixtures.coverOf(EpubFixtures.CHAPTERS), "image/png")
        // portada, nav y los tres capítulos; el aviso es linear="no" y no se lee
        progress shouldContainExactly (1..5).map { it to 5 }
        TestEpubs.editable(result.doc.pages.single().lines) shouldNotContain "aviso"
        leftovers().shouldBeEmpty()
    }

    @Test
    fun laPortadaDeEpub2SaleDeSuMetaCoverYSinPortadaNoHayNinguna() = runTest {
        val ncx = extracted(fixture(EpubFixtures.NCX))
        ncx.cover shouldBe CoverImage(EpubFixtures.coverOf(EpubFixtures.NCX), "image/png")
        ncx.doc.meta.language shouldBe "es-ES"
        extracted(fixture(EpubFixtures.NOTES)).cover shouldBe null
    }

    @Test
    fun sinCoverImageNiMetaCoverLaPortadaEsLaImagenQueSeLlamaCover() = runTest {
        val png = byteArrayOf(1, 2, 3)
        val byName = book(
            listOf("a.xhtml" to "<p>Texto.</p>"),
            manifestExtra = """<item id="img1" href="img/otra.png" media-type="image/png"/>""" +
                """<item id="img2" href="img/Cover.jpg" media-type="image/jpeg"/>""",
            extra = mapOf("OEBPS/img/otra.png" to byteArrayOf(9), "OEBPS/img/Cover.jpg" to png),
        )
        extracted(ref(byName)).cover shouldBe CoverImage(png, "image/jpeg")
        // la de <meta name="cover"> manda sobre el nombre, y puede nombrar la ruta en vez del id
        val byMeta = book(
            listOf("a.xhtml" to "<p>Texto.</p>"),
            metadata = TestEpubs.DEFAULT_METADATA + """<meta name="cover" content="img/otra.png"/>""",
            manifestExtra = """<item id="img1" href="img/otra.png" media-type="image/png"/>""" +
                """<item id="img2" href="img/cover.jpg" media-type="image/jpeg"/>""",
            extra = mapOf("OEBPS/img/otra.png" to byteArrayOf(9), "OEBPS/img/cover.jpg" to png),
        )
        extracted(ref(byMeta)).cover shouldBe CoverImage(byteArrayOf(9), "image/png")
    }

    @Test
    fun laSerieDeEpub3SaleDeBelongsToCollectionYUnNumeroQueNoEsFinitoNoEsNinguno() = runTest {
        fun withSeries(metadata: String) = book(listOf("a.xhtml" to "<p>Texto.</p>"), metadata = metadata)
        val epub3 = TestEpubs.DEFAULT_METADATA +
            """<meta property="belongs-to-collection" id="c1">Otra colección</meta>""" +
            """<meta property="belongs-to-collection" id="c2">Episodios nacionales</meta>""" +
            """<meta refines="#c2" property="collection-type">series</meta>""" +
            """<meta refines="#c2" property="group-position">3</meta>"""
        var info = extractor().open(ref(withSeries(epub3))).shouldBeInstanceOf<OpenResult.Opened>().info
        info.series shouldBe "Episodios nacionales"
        info.seriesIndex shouldBe 3.0
        for (index in listOf("NaN", "Infinity", "-Infinity", "1e999", "segundo", "")) {
            val calibre = TestEpubs.DEFAULT_METADATA +
                """<meta name="calibre:series" content="Clásicos"/>""" +
                """<meta name="calibre:series_index" content="$index"/>"""
            info = extractor().open(ref(withSeries(calibre))).shouldBeInstanceOf<OpenResult.Opened>().info
            withClue(index) {
                info.series shouldBe "Clásicos"
                info.seriesIndex shouldBe null
            }
        }
        extractor().open(ref(withSeries(TestEpubs.DEFAULT_METADATA))).shouldBeInstanceOf<OpenResult.Opened>()
            .info.series shouldBe null
    }

    @Test
    fun losAutoresSonLosCreadoresSinOtroPapelYSinTituloElNombreDelFichero() = runTest {
        val metadata = """
            <dc:creator id="a1">Emilia Pardo Bazán</dc:creator>
            <dc:creator id="t1">Una Traductora</dc:creator>
            <meta refines="#t1" property="role" scheme="marc:relators">trl</meta>
            <dc:creator id="a2">Leopoldo Alas</dc:creator>
        """
        val bytes = book(listOf("a.xhtml" to "<p>Texto.</p>"), metadata = metadata)
        val info = extractor().open(ref(bytes, "Mi libro.epub")).shouldBeInstanceOf<OpenResult.Opened>().info
        info.author shouldBe "Emilia Pardo Bazán y Leopoldo Alas"
        info.title shouldBe "Mi libro"
    }

    /** G905: un nombre de fichero con guiones bajos da un título con espacios, y los blancos seguidos quedan en uno. */
    @Test
    fun sinTituloLosGuionesBajosDelNombreDelFicheroSonEspacios() = runTest {
        val metadata = """<dc:creator id="a1">Alguien</dc:creator>"""
        val bytes = book(listOf("a.xhtml" to "<p>Texto.</p>"), metadata = metadata)
        val opened = extractor().open(ref(bytes, "El_libro_sin__espacios_.epub"))
        opened.shouldBeInstanceOf<OpenResult.Opened>().info.title shouldBe "El libro sin espacios"
    }

    @Test
    fun unLibroConDrmEsIlegibleConSuMotivoYNoSeLeeNada() = runTest {
        unreadable(EpubFixtures.bytes("${EpubFixtures.DRM}.epub")) shouldBe UnreadableReasons.DRM
        leftovers().shouldBeEmpty()
    }

    @Test
    fun laOfuscacionDeFuentesNoEsDrmYCifrarConEllaLoQueSeLeeComoTextoSi() = runTest {
        // con índice de EPUB 3 y de EPUB 2, para que cifrar cualquiera de los dos se pueda decir
        fun withEncryption(
            target: String,
            algorithm: String?,
        ) = book(
            listOf("a.xhtml" to "<p>Texto en claro.</p>"),
            navItems = """<li><a href="a.xhtml">Uno</a></li>""",
            manifestExtra = """<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>""",
            extra = mapOf(
                "OEBPS/toc.ncx" to NCX.toByteArray(),
                "META-INF/encryption.xml" to encryption(target, algorithm).toByteArray(),
            ),
        )
        text(withEncryption("OEBPS/fuentes/letra.otf", FONT_OBFUSCATION)) shouldBe CLEAR_TEXT
        text(withEncryption("OEBPS/fuentes/letra.otf", "http://ns.adobe.com/pdf/enc#RC")) shouldBe CLEAR_TEXT
        unreadable(withEncryption("OEBPS/fuentes/letra.otf", AES)) shouldBe UnreadableReasons.DRM
        // lo que se lee como texto, cifrado con lo que sea, es DRM: el capítulo, el índice de los dos y el OPF
        for (target in listOf("OEBPS/a.xhtml", "OEBPS/nav.xhtml", "OEBPS/toc.ncx", TestEpubs.OPF_PATH)) {
            withClue(target) { unreadable(withEncryption(target, FONT_OBFUSCATION)) shouldBe UnreadableReasons.DRM }
        }
        // un EncryptedData que no dice su algoritmo cuenta como cifrado, aunque sea de una fuente
        unreadable(withEncryption("OEBPS/fuentes/letra.otf", algorithm = null)) shouldBe UnreadableReasons.DRM
    }

    @Test
    fun loQueNoEsUnEpubLegibleEsIlegibleConSuMotivoYSinDejarCopias() = runTest {
        val opf = TestEpubs.opf(ITEM_A, """<itemref idref="a"/>""")
        val withoutSpine = TestEpubs.opf("", "").replace("<spine></spine>", "")
        val cases = mapOf(
            "no es un ZIP" to "esto no es un zip".toByteArray(),
            "sin contenedor" to TestEpubs.raw(mapOf("OEBPS/content.opf" to opf), withContainer = false),
            "sin rootfile" to TestEpubs.raw(mapOf("META-INF/container.xml" to "<container/>"), withContainer = false),
            "sin OPF" to TestEpubs.raw(emptyMap()),
            "OPF que no es XML" to TestEpubs.raw(mapOf(TestEpubs.OPF_PATH to "<package><metadata>")),
            "OPF sin spine" to TestEpubs.raw(mapOf(TestEpubs.OPF_PATH to withoutSpine)),
        )
        for ((case, bytes) in cases) {
            val reason = unreadable(bytes)
            withClue(case) { reason.isNotBlank() shouldBe true }
        }
        unreadable(cases.getValue("sin contenedor")) shouldContain "META-INF/container.xml"
        unreadable(cases.getValue("sin OPF")) shouldContain TestEpubs.OPF_PATH
        val missing = DocumentRef(Uri.fromFile(File(dir, "no-existe.epub")).toString(), "no-existe.epub", null)
        extractor().open(missing).shouldBeInstanceOf<OpenResult.Unreadable>()
        leftovers().shouldBeEmpty()
    }

    @Test
    fun lasEntidadesDeUnaDtdNoSeExpandenNiSeAbreNadaDeFuera() = runTest {
        val dtd = """<!DOCTYPE package [<!ENTITY t "TITULO EXPANDIDO"><!ENTITY ext SYSTEM "file:///etc/hosts">]>"""
        for (entity in listOf("&t;", "&ext;")) {
            val opf = TestEpubs.opf(
                """<item id="a" href="a.xhtml" media-type="application/xhtml+xml"/>""",
                """<itemref idref="a"/>""",
                metadata = "<dc:title>$entity</dc:title>",
            ).replaceFirst("?>", "?>$dtd")
            val bytes = TestEpubs.raw(
                mapOf(TestEpubs.OPF_PATH to opf, "OEBPS/a.xhtml" to TestEpubs.xhtml("<p>Texto.</p>")),
            )
            val opened = extractor().open(ref(bytes))
            withClue(entity) { opened.shouldBeInstanceOf<OpenResult.Unreadable>() }
        }
    }

    @Test
    fun losTopesDelZipDeLoQueSeLeeYDeLaCopiaHacenIlegibleUnEpubQueLosPasa() = runTest {
        val chapters = (1..4).map { "c$it.xhtml" to "<p>${"palabra ".repeat(400)}</p>" }
        val bytes = book(chapters)
        unreadable(bytes, EpubLimits(maxEntries = 4)) shouldContain "ficheros"
        unreadable(bytes, EpubLimits(maxEntryBytes = 1_000)) shouldContain "c1.xhtml pasa de 1000 bytes"
        unreadable(bytes, EpubLimits(maxReadBytes = 300)) shouldContain "lo que hay que leer del EPUB pasa de 300 bytes"
        // el de la copia a la caché, que mira el fichero comprimido tal como llega
        unreadable(bytes, EpubLimits(maxFileBytes = bytes.size.toLong() - 1)) shouldContain "el fichero pasa de"
        val enough = EpubLimits(maxEntries = 7, maxEntryBytes = 4_000)
        extracted(ref(bytes), enough).doc.pages.single().lines.size shouldBe 4
        leftovers().shouldBeEmpty()
    }

    @Test
    fun laCancelacionSeMiraEntreDocumentoYDocumento() = runTest {
        val parent = Job()
        val progress = ArrayList<Int>()
        val ref = fixture(EpubFixtures.CHAPTERS)
        // se cancela al acabar el primer documento: el segundo ya no se lee
        val cancelAfterFirst: (Int, Int) -> Unit = { done, _ ->
            progress += done
            parent.cancel()
        }
        shouldThrow<CancellationException> {
            withContext(parent) { extractor().extract(ref, onProgress = cancelAfterFirst) }
        }
        progress shouldContainExactly listOf(1)
        leftovers().shouldBeEmpty()
    }

    @Test
    fun loQueLanzaElProgresoLeLlegaTalCualAQuienLoPasa() = runTest {
        val failure = shouldThrow<IOException> {
            extractor().extract(
                fixture(EpubFixtures.CHAPTERS),
                onProgress = { _, _ -> throw IOException("del llamador") },
            )
        }
        failure.message shouldBe "del llamador"
        leftovers().shouldBeEmpty()
    }

    @Test
    fun sinPedirLaPagina0NoQuedaNadaQueExtraer() = runTest {
        val ref = fixture(EpubFixtures.NOTES)
        val none = extractor().extract(ref, pages = setOf(1)).shouldBeInstanceOf<ExtractResult.Extracted>()
        none.doc.pages.shouldBeEmpty()
        val all = extractor().extract(ref, pages = setOf(0)).shouldBeInstanceOf<ExtractResult.Extracted>()
        all.doc.pages.size shouldBe 1
    }

    @Test
    fun unDocumentoQueElOpfNombraYElZipNoTieneSeSalta() = runTest {
        val opf = TestEpubs.opf(
            """<item id="a" href="a.xhtml" media-type="application/xhtml+xml"/>""" +
                """<item id="b" href="falta.xhtml" media-type="application/xhtml+xml"/>""" +
                """<item id="c" href="c.xhtml" media-type="application/xhtml+xml"/>""",
            """<itemref idref="a"/><itemref idref="b"/><itemref idref="c"/>""",
        )
        val files = mapOf(
            TestEpubs.OPF_PATH to opf,
            "OEBPS/a.xhtml" to TestEpubs.xhtml("<p>Uno.</p>"),
            "OEBPS/c.xhtml" to TestEpubs.xhtml("<p>Tres.</p>"),
        )
        text(TestEpubs.raw(files)) shouldBe "Uno.\nTres."
    }

    @Test
    fun elNcxDaLaProfundidadDeSusNavPointsYNoLeeLoDeFueraDelNavMap() = runTest {
        val ncx = """
            <?xml version="1.0" encoding="UTF-8"?>
            <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
              <docTitle><text>No es una entrada</text></docTitle>
              <navMap>
                <navPoint id="p1"><navLabel><text>Parte primera</text></navLabel><content src="a.xhtml"/>
                  <navPoint id="p2"><navLabel><text> Uno </text></navLabel><content src="b.xhtml#u"/></navPoint>
                </navPoint>
              </navMap>
              <pageList><pageTarget type="normal" value="1"><navLabel><text>1</text></navLabel>
                <content src="b.xhtml"/></pageTarget></pageList>
            </ncx>
        """.trimIndent()
        val opf = TestEpubs.opf(
            """<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>""" +
                """<item id="a" href="a.xhtml" media-type="application/xhtml+xml"/>""" +
                """<item id="b" href="b.xhtml" media-type="application/xhtml+xml"/>""",
            """<itemref idref="a"/><itemref idref="b"/>""",
            spineAttributes = """ toc="ncx"""",
            version = "2.0",
        )
        val files = mapOf(
            TestEpubs.OPF_PATH to opf,
            "OEBPS/toc.ncx" to ncx,
            "OEBPS/a.xhtml" to TestEpubs.xhtml("<p>Prefacio.</p>"),
            "OEBPS/b.xhtml" to TestEpubs.xhtml("<p>Antes.</p><p id=\"u\">Texto.</p>"),
        )
        text(TestEpubs.raw(files)) shouldBe "# Parte primera\nPrefacio.\nAntes.\n## Uno\nTexto."
    }

    @Test
    fun conNavYNcxMandaElNavYUnNcxRotoNoImpideLeerElLibro() = runTest {
        val opf = TestEpubs.opf(
            """<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>""" +
                """<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>""" +
                """<item id="a" href="a.xhtml" media-type="application/xhtml+xml"/>""",
            """<itemref idref="a"/>""",
            spineAttributes = """ toc="ncx"""",
        )
        val files = mapOf(
            TestEpubs.OPF_PATH to opf,
            "OEBPS/toc.ncx" to "<ncx><navMap><navPoint>",
            "OEBPS/nav.xhtml" to TestEpubs.nav("""<li><a href="a.xhtml">Del nav</a></li>"""),
            "OEBPS/a.xhtml" to TestEpubs.xhtml("<p>Texto.</p>"),
        )
        text(TestEpubs.raw(files)) shouldBe "# Del nav\nTexto."
        text(TestEpubs.raw(files - "OEBPS/nav.xhtml")) shouldBe "Texto."
    }

    private companion object {
        const val FONT_OBFUSCATION = "http://www.idpf.org/2008/embedding"
        const val AES = "http://www.w3.org/2001/04/xmlenc#aes128-cbc"
        const val ITEM_A = """<item id="a" href="a.xhtml" media-type="application/xhtml+xml"/>"""

        /** Lo que se lee de los libros con fuentes ofuscadas: el índice da el título, y el capítulo, su texto. */
        const val CLEAR_TEXT = "# Uno\nTexto en claro."

        /** Un `toc.ncx` con una entrada, «Uno», al capítulo `a.xhtml`. */
        val NCX = listOf(
            """<?xml version="1.0" encoding="UTF-8"?>""",
            """<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><navMap>""",
            """<navPoint id="p1"><navLabel><text>Uno</text></navLabel><content src="a.xhtml"/></navPoint>""",
            "</navMap></ncx>",
        ).joinToString("\n")

        /** Un `encryption.xml` que cifra [target] con [algorithm], o sin `EncryptionMethod` si es null. */
        fun encryption(
            target: String,
            algorithm: String?,
        ): String = listOfNotNull(
            """<?xml version="1.0" encoding="UTF-8"?>""",
            """<encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container"""",
            """    xmlns:enc="http://www.w3.org/2001/04/xmlenc#">""",
            "  <enc:EncryptedData>",
            algorithm?.let { """    <enc:EncryptionMethod Algorithm="$it"/>""" },
            """    <enc:CipherData><enc:CipherReference URI="$target"/></enc:CipherData>""",
            "  </enc:EncryptedData>",
            "</encryption>",
        ).joinToString("\n")
    }
}
