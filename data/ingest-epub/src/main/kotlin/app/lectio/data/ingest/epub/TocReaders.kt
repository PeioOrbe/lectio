package app.lectio.data.ingest.epub

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.xmlpull.v1.XmlPullParser

/**
 * Una entrada del índice: su etiqueta, el documento al que lleva (como ruta del ZIP), el `id` de dentro si
 * lo nombra, y su profundidad, desde 1, que será el nivel del título al que apunta ([TocLayout]).
 */
internal data class TocEntry(
    val label: String,
    val path: String,
    val fragment: String?,
    val depth: Int,
)

/**
 * El índice de EPUB 3: el `<nav epub:type="toc">` del documento de navegación (o, si no lo hay, el de
 * `role="doc-toc"`), con Jsoup. La profundidad es la de las listas anidadas. Los otros `<nav>` —`landmarks`,
 * `page-list`— no son el índice y no se leen.
 */
internal object NavToc {
    fun entries(
        document: Document,
        navPath: String,
    ): List<TocEntry> {
        val navs = document.getElementsByTag("nav")
        val toc = navs.firstOrNull { "toc" in HtmlText.tokens(it.attr("epub:type")) }
            ?: navs.firstOrNull { "doc-toc" in HtmlText.tokens(it.attr("role")) }
            ?: return emptyList()
        val base = EpubPaths.directoryOf(navPath)
        return toc.select("a[href]").mapNotNull { link -> entryOf(link, toc, base) }
    }

    private fun entryOf(
        link: Element,
        nav: Element,
        base: String,
    ): TocEntry? {
        val href = link.attr("href")
        val path = EpubPaths.resolve(base, href) ?: return null
        val depth = link.parents().takeWhile { it !== nav }.count { it.normalName() == "ol" || it.normalName() == "ul" }
        return TocEntry(HtmlText.clean(link.text()), path, EpubPaths.fragmentOf(href), depth.coerceAtLeast(1))
    }
}

/**
 * El índice de EPUB 2: los `<navPoint>` del `<navMap>` de `toc.ncx`, con XmlPullParser. La profundidad es la
 * de los `<navPoint>` anidados; lo de fuera del `<navMap>` (el título del libro, las listas de páginas) no es
 * el índice.
 */
internal object NcxToc {
    fun entries(
        bytes: ByteArray,
        ncxPath: String,
    ): List<TocEntry> {
        val scan = NcxScan(EpubPaths.directoryOf(ncxPath))
        XmlDocuments.walk(XmlDocuments.parser(bytes), scan::start, scan::end)
        return scan.entries
    }
}

/** Una pasada por el NCX: la etiqueta de cada `<navPoint>` abierto, y una entrada por cada `<content>`. */
private class NcxScan(
    private val base: String,
) {
    val entries = ArrayList<TocEntry>()

    /** Una por `<navPoint>` abierto: la etiqueta del más hondo es la última. */
    private val labels = ArrayList<String>()
    private var inNavMap = false
    private var inLabel = false

    fun start(parser: XmlPullParser) {
        when (parser.name) {
            "navMap" -> inNavMap = true
            "navPoint" -> if (inNavMap) labels += ""
            "navLabel" -> inLabel = labels.isNotEmpty()
            "text" -> if (inLabel) labels[labels.lastIndex] = HtmlText.clean(XmlDocuments.textOf(parser))
            "content" -> if (labels.isNotEmpty()) content(XmlDocuments.attribute(parser, "src"))
        }
    }

    fun end(parser: XmlPullParser) {
        when (parser.name) {
            "navMap" -> inNavMap = false
            "navPoint" -> if (labels.isNotEmpty()) labels.removeAt(labels.lastIndex)
            "navLabel" -> inLabel = false
        }
    }

    private fun content(src: String?) {
        val path = src?.let { EpubPaths.resolve(base, it) } ?: return
        entries += TocEntry(labels.last(), path, EpubPaths.fragmentOf(src), depth = labels.size)
    }
}
