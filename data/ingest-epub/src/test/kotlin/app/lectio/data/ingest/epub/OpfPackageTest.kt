package app.lectio.data.ingest.epub

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El paquete (OPF) leído directamente ([OpfReader]): los topes de longitud de sus metadatos, el orden en que
 * se elige la portada y los repetidos del spine. El XmlPullParser es el de Android, por eso va con
 * Robolectric.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class OpfPackageTest {
    private fun opf(
        metadata: String = TestEpubs.DEFAULT_METADATA,
        manifest: String = ITEM_A,
        spine: String = """<itemref idref="a"/>""",
    ): OpfPackage = OpfReader.read(TestEpubs.opf(manifest, spine, metadata).toByteArray(), TestEpubs.OPF_PATH)

    private fun metadata(extra: String): OpfMetadata = opf(metadata = TestEpubs.DEFAULT_METADATA + extra).metadata

    @Test
    fun unTituloQuePasaDeSuTopeNoSeTomaNiRecortadoYSeMiraDespuesDeJuntarLosEspacios() {
        val max = OpfLimits.MAX_TITLE_CHARS
        val tooLong = "<dc:title>${"t".repeat(max + 1)}</dc:title>"
        opf(metadata = "$tooLong<dc:title>El bueno</dc:title>").metadata.title shouldBe "El bueno"
        opf(metadata = tooLong).metadata.title shouldBe null
        opf(metadata = "<dc:title>${"t".repeat(max)}</dc:title>").metadata.title shouldBe "t".repeat(max)
        opf(metadata = "<dc:title>Uno${" ".repeat(max * 2)}dos</dc:title>").metadata.title shouldBe "Uno dos"
    }

    @Test
    fun losAutoresLaSerieYElIdiomaTienenSuTope() {
        val name = OpfLimits.MAX_NAME_CHARS
        val longName = "n".repeat(name + 1)
        metadata("<dc:creator>$longName</dc:creator><dc:creator>Clarín</dc:creator>").authors shouldContainExactly
            listOf("Clarín")
        metadata("""<meta name="calibre:series" content="$longName"/>""").series shouldBe null
        metadata("""<meta name="calibre:series" content="${"n".repeat(name)}"/>""").series shouldBe "n".repeat(name)
        val collection = """<meta property="belongs-to-collection" id="c1">$longName</meta>""" +
            """<meta refines="#c1" property="collection-type">series</meta>"""
        metadata(collection).series shouldBe null
        val language = OpfLimits.MAX_LANGUAGE_CHARS
        opf(metadata = "<dc:title>T</dc:title><dc:language>${"x".repeat(language + 1)}</dc:language>")
            .metadata.language shouldBe null
        opf(metadata = "<dc:title>T</dc:title><dc:language>es-ES</dc:language>").metadata.language shouldBe "es-ES"
    }

    @Test
    fun conMasAutoresDeLosQueCabenNoSeTomaNinguno() {
        fun creators(n: Int) = (1..n).joinToString("") { "<dc:creator>Autor $it</dc:creator>" }
        val max = OpfLimits.MAX_AUTHORS
        metadata(creators(max)).authors.size shouldBe max
        metadata(creators(max + 1)).authors shouldBe emptyList()
    }

    @Test
    fun laPortadaEsLaCoverImageLuegoLaDelMetaYLuegoLaImagenQueSeLlamaCover() {
        data class Case(
            val name: String,
            val metadata: String,
            val manifest: String,
            val cover: String?,
        )
        val meta = TestEpubs.DEFAULT_METADATA + """<meta name="cover" content="img-a"/>"""
        listOf(
            Case(
                "cover-image gana al meta y al nombre",
                meta,
                image("img-a", "a.png") + image("img-b", "b.png", "cover-image") + image("img-c", "cover.jpg"),
                "OEBPS/img/b.png",
            ),
            Case("el meta gana al nombre", meta, image("img-c", "cover.jpg") + image("img-a", "a.png"), A_PNG),
            Case(
                "un meta que nombra un XHTML cae al nombre",
                TestEpubs.DEFAULT_METADATA + """<meta name="cover" content="cover"/>""",
                """<item id="cover" href="cover.xhtml" media-type="application/xhtml+xml"/>""" +
                    image("img-a", "a.png") + image("img1", "cover.jpg"),
                "OEBPS/img/cover.jpg",
            ),
            Case(
                "un meta que nombra la ruta en vez del id",
                TestEpubs.DEFAULT_METADATA + """<meta name="cover" content="img/b.png"/>""",
                image("img-a", "a.png") + image("img-b", "b.png"),
                "OEBPS/img/b.png",
            ),
            Case("sin nada, ninguna", TestEpubs.DEFAULT_METADATA, image("i1", "a.png") + image("i2", "b.png"), null),
        ).forEach { case ->
            withClue(case.name) { opf(case.metadata, ITEM_A + case.manifest).coverItem()?.path shouldBe case.cover }
        }
    }

    @Test
    fun unSpineQueRepiteUnDocumentoConOtrasMayusculasLoLeeUnaVez() {
        val manifest = ITEM_A +
            """<item id="a2" href="A.xhtml" media-type="application/xhtml+xml"/>""" +
            """<item id="a3" href="a.XHTML" media-type="application/xhtml+xml"/>""" +
            """<item id="b" href="b.xhtml" media-type="application/xhtml+xml"/>"""
        val spine = """<itemref idref="a"/><itemref idref="a2"/><itemref idref="b"/><itemref idref="a3"/>"""
        opf(manifest = manifest, spine = spine).readingOrder().map { it.path } shouldContainExactly
            listOf("OEBPS/a.xhtml", "OEBPS/b.xhtml")
    }

    private companion object {
        const val ITEM_A = """<item id="a" href="a.xhtml" media-type="application/xhtml+xml"/>"""
        const val A_PNG = "OEBPS/img/a.png"

        fun image(
            id: String,
            file: String,
            properties: String? = null,
        ): String {
            val type = if (file.endsWith(".png")) "image/png" else "image/jpeg"
            val props = properties?.let { """ properties="$it"""" }.orEmpty()
            return """<item id="$id" href="img/$file" media-type="$type"$props/>"""
        }
    }
}
