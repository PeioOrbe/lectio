package app.lectio.data.ingest.epub

import app.lectio.data.ingest.epub.fixtures.EpubZip
import app.lectio.engine.ingest.DocMeta
import app.lectio.engine.ingest.DocumentComposer
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.EditableText
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.TextLine

/**
 * EPUB pequeños escritos en el propio test, para lo que los fixtures no cubren: cada caso con lo justo. El
 * paquete va siempre en `OEBPS/content.opf` y los capítulos en `OEBPS/`.
 */
internal object TestEpubs {
    const val OPF_PATH = "OEBPS/content.opf"

    val CONTAINER = """
        <?xml version="1.0" encoding="UTF-8"?>
        <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
          <rootfiles>
            <rootfile full-path="$OPF_PATH" media-type="application/oebps-package+xml"/>
          </rootfiles>
        </container>
    """.trimIndent()

    const val DEFAULT_METADATA = "<dc:title>Libro de prueba</dc:title><dc:language>es</dc:language>"

    /**
     * Un OPF con [metadata] dentro de `<metadata>`, [manifest] dentro de `<manifest>` y [spine] dentro de
     * `<spine>`. Sin `trimIndent`: lo que se mete dentro podría mover la sangría común y dejar la declaración
     * XML fuera de la primera columna.
     */
    fun opf(
        manifest: String,
        spine: String,
        metadata: String = DEFAULT_METADATA,
        spineAttributes: String = "",
        version: String = "3.0",
    ): String = listOf(
        """<?xml version="1.0" encoding="UTF-8"?>""",
        """<package xmlns="http://www.idpf.org/2007/opf" version="$version" unique-identifier="uid">""",
        """<metadata xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:opf="http://www.idpf.org/2007/opf">""",
        """<dc:identifier id="uid">urn:uuid:prueba</dc:identifier>""",
        metadata,
        "</metadata>",
        "<manifest>$manifest</manifest>",
        "<spine$spineAttributes>$spine</spine>",
        "</package>",
    ).joinToString(separator = NEWLINE)

    /** Un documento XHTML con [body] dentro de `<body>`. */
    fun xhtml(body: String): String = listOf(
        """<?xml version="1.0" encoding="UTF-8"?>""",
        "<!DOCTYPE html>",
        """<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" lang="es">""",
        "<head><title>Prueba</title></head>",
        "<body>$body</body>",
        "</html>",
    ).joinToString(separator = NEWLINE)

    private const val NEWLINE = "\n"

    private const val NAV_ITEM =
        """<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>"""

    /** Un `nav.xhtml` con [items] como lista del índice (los `<li>` ya escritos). */
    fun nav(items: String): String = xhtml("""<nav epub:type="toc"><ol>$items</ol></nav>""")

    /**
     * Un EPUB 3 con [chapters] (nombre del fichero en `OEBPS/` → cuerpo XHTML) en ese orden en el spine, con
     * [navItems] como índice si se da, y con [extra] (ruta del ZIP → bytes) además. [manifestExtra] va al
     * final del `<manifest>`.
     */
    fun book(
        chapters: List<Pair<String, String>>,
        navItems: String? = null,
        metadata: String = DEFAULT_METADATA,
        manifestExtra: String = "",
        extra: Map<String, ByteArray> = emptyMap(),
    ): ByteArray {
        val items = chapters.mapIndexed { i, (name, _) ->
            """<item id="c$i" href="$name" media-type="application/xhtml+xml"/>"""
        }
        val navItem = if (navItems == null) "" else NAV_ITEM
        val spine = chapters.indices.joinToString("") { """<itemref idref="c$it"/>""" }
        val files = LinkedHashMap<String, ByteArray>()
        files["META-INF/container.xml"] = CONTAINER.toByteArray()
        files[OPF_PATH] = opf(items.joinToString("") + navItem + manifestExtra, spine, metadata).toByteArray()
        navItems?.let { files["OEBPS/nav.xhtml"] = nav(it).toByteArray() }
        chapters.forEach { (name, body) -> files["OEBPS/$name"] = xhtml(body).toByteArray() }
        files += extra
        return EpubZip.write(files)
    }

    /** Un EPUB con estos ficheros tal cual (ruta → texto), más el contenedor si [withContainer]. */
    fun raw(
        files: Map<String, String>,
        withContainer: Boolean = true,
    ): ByteArray {
        val all = LinkedHashMap<String, ByteArray>()
        if (withContainer) all["META-INF/container.xml"] = CONTAINER.toByteArray()
        files.forEach { (path, text) -> all[path] = text.toByteArray() }
        return EpubZip.write(all)
    }

    /** Un documento leído, como lo nombraría el spine. */
    fun document(
        path: String,
        body: String,
    ): SpineDocument = SpineDocument(path, XhtmlReader.read(xhtml(body).toByteArray()))

    /** Las entradas del índice de un `nav.xhtml` en `OEBPS/` con [items]. */
    fun navEntries(items: String): List<TocEntry> =
        NavToc.entries(Html.parse(nav(items).toByteArray()), "OEBPS/nav.xhtml")

    /** Lo que vería el usuario en el editor de la revisión, de unas líneas de un documento sin geometría. */
    fun editable(lines: List<TextLine>): String = EditableText.from(DocumentComposer.compose(model(lines)))

    fun model(lines: List<TextLine>): DocumentModel = DocumentModel(
        pages = listOf(Page(index = 0, widthPt = 0f, heightPt = 0f, lines = lines)),
        meta = DocMeta(hasGeometry = false),
    )
}
