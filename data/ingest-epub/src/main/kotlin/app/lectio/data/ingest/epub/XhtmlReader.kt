package app.lectio.data.ingest.epub

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeFilter
import org.jsoup.select.NodeTraversor

/** Lo que sale de un documento de contenido, antes de ser líneas del libro. */
internal sealed interface XhtmlBlock {
    /** Un párrafo de cuerpo: un `<p>`, un `<li>`, el texto suelto de un `<div>`… [quote] si es de una cita. */
    data class Paragraph(
        val runs: List<StyledText>,
        val quote: Boolean,
    ) : XhtmlBlock

    /** Un `<h1>`–`<h6>`, con su nivel de etiqueta; el que acaba teniendo lo decide el índice ([TocLayout]). */
    data class Title(
        val text: String,
        val level: Int,
    ) : XhtmlBlock

    /** Un cambio de escena: un `<hr>` o un párrafo que solo es un adorno ([Ornaments]). No lleva texto. */
    data object SceneBreak : XhtmlBlock
}

/**
 * Dónde está un elemento con `id`: los bloques que salieron de él son `[start, end)`. [inHeading] si el
 * elemento es un título o está dentro de uno, y entonces el título es el bloque [start].
 */
internal data class XhtmlAnchor(
    val start: Int,
    val end: Int,
    val inHeading: Boolean,
)

/** Un documento de contenido leído: sus bloques en orden y dónde cae cada `id`, que es lo que nombra el índice. */
internal class XhtmlContent(
    val blocks: List<XhtmlBlock>,
    val anchors: Map<String, XhtmlAnchor>,
) {
    /** El primer título en `[from, until)`, o null. */
    fun firstTitle(
        from: Int,
        until: Int,
    ): Int? = (from until minOf(until, blocks.size)).firstOrNull { blocks[it] is XhtmlBlock.Title }
}

/**
 * Del XHTML de un capítulo a bloques (docs/05 §2.2, G598), recorriendo el `<body>` sin recursión, con
 * `NodeTraversor`: un capítulo con miles de elementos anidados no desborda la pila.
 *
 * - `<p>`, `<li>`, el texto de un `<div>` y el de cualquier otro bloque ([HtmlElements.isBlock]) son un
 *   párrafo cada uno; lo que un bloque tiene antes y después de un bloque anidado son párrafos distintos.
 * - `<h1>`–`<h6>` son títulos, con todo su texto en una línea; `<br>` es un espacio, también en un título.
 * - `<em>`, `<i>` y `<cite>` son cursiva, y `<strong>` y `<b>` negrita, también por su `style` en línea.
 * - Un `<blockquote>` o un epígrafe marcan como cita todos los párrafos de dentro.
 * - `<hr>` y un párrafo que solo es un adorno son un cambio de escena, sin texto.
 * - No se lee nada de [HtmlElements.isSkipped]: navegación, apartes, figuras, imágenes, scripts, lo oculto,
 *   las notas y sus llamadas.
 */
internal object XhtmlReader {
    fun read(bytes: ByteArray): XhtmlContent = read(Html.parse(bytes))

    fun read(document: Document): XhtmlContent {
        val walker = XhtmlWalker()
        NodeTraversor.filter(walker, document.body())
        return walker.finish()
    }
}

/** El recorrido de un `<body>`: va dejando bloques y anclas a medida que entra y sale de cada nodo. */
private class XhtmlWalker : NodeFilter {
    private val blocks = ArrayList<XhtmlBlock>()
    private val anchors = HashMap<String, XhtmlAnchor>()
    private val openAnchors = ArrayList<OpenAnchor>()

    /** El párrafo que se está juntando. */
    private val pieces = ArrayList<StyledText>()
    private var heading: OpenHeading? = null
    private var italic = 0
    private var bold = 0
    private var quote = 0

    override fun head(
        node: Node,
        depth: Int,
    ): NodeFilter.FilterResult = when {
        node is TextNode -> {
            text(node.wholeText)
            NodeFilter.FilterResult.CONTINUE
        }
        node !is Element -> NodeFilter.FilterResult.CONTINUE
        HtmlElements.isSkipped(node) -> NodeFilter.FilterResult.SKIP_ENTIRELY
        else -> {
            enter(node)
            NodeFilter.FilterResult.CONTINUE
        }
    }

    override fun tail(
        node: Node,
        depth: Int,
    ): NodeFilter.FilterResult {
        if (node is Element) leave(node)
        return NodeFilter.FilterResult.CONTINUE
    }

    fun finish(): XhtmlContent {
        flush()
        heading?.let { closeHeading(it) }
        return XhtmlContent(blocks.toList(), anchors.toMap())
    }

    private fun enter(element: Element) {
        val level = HtmlElements.headingLevel(element)
        val name = element.normalName()
        when {
            // dentro de un título todo es texto del título: un bloque o un salto, un espacio
            heading != null -> if (name == "br" || HtmlElements.isBlock(element)) text(" ")
            level != null -> {
                flush()
                heading = OpenHeading(element, level)
            }
            name == "br" -> text(" ")
            name == "hr" -> {
                flush()
                blocks += XhtmlBlock.SceneBreak
            }
            HtmlElements.isBlock(element) -> flush()
        }
        if (HtmlElements.isItalic(element)) italic++
        if (HtmlElements.isBold(element)) bold++
        if (HtmlElements.isQuote(element)) quote++
        // después de cerrar el párrafo de antes: el ancla empieza en lo que sale de este elemento
        if (element.id().isNotEmpty()) openAnchors += OpenAnchor(element, blocks.size, inHeading = heading != null)
    }

    private fun leave(element: Element) {
        val current = heading
        when {
            current != null && current.element === element -> closeHeading(current)
            // el párrafo se cierra antes de bajar los contadores: una cita sabe que lo es al cerrarse
            current == null && HtmlElements.isBlock(element) -> flush()
        }
        if (HtmlElements.isItalic(element)) italic--
        if (HtmlElements.isBold(element)) bold--
        if (HtmlElements.isQuote(element)) quote--
        val anchor = openAnchors.lastOrNull()
        if (anchor != null && anchor.element === element) {
            openAnchors.removeAt(openAnchors.lastIndex)
            anchors.putIfAbsent(anchor.element.id(), XhtmlAnchor(anchor.start, blocks.size, anchor.inHeading))
        }
    }

    private fun text(value: String) {
        val current = heading
        if (current != null) current.text.append(value) else pieces += StyledText(value, italic > 0, bold > 0)
    }

    private fun flush() {
        if (pieces.isEmpty()) return
        val runs = HtmlText.runs(pieces)
        pieces.clear()
        val text = runs.joinToString("") { it.text }
        when {
            text.isBlank() -> Unit
            Ornaments.isSceneBreak(text) -> blocks += XhtmlBlock.SceneBreak
            else -> blocks += XhtmlBlock.Paragraph(runs, quote = quote > 0)
        }
    }

    private fun closeHeading(current: OpenHeading) {
        val text = HtmlText.collapse(current.text.toString())
        if (text.isNotBlank()) blocks += XhtmlBlock.Title(text, current.level)
        heading = null
    }

    private class OpenHeading(
        val element: Element,
        val level: Int,
    ) {
        val text = StringBuilder()
    }

    private class OpenAnchor(
        val element: Element,
        val start: Int,
        val inHeading: Boolean,
    )
}
