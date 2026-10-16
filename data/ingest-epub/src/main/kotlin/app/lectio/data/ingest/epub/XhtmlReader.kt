package app.lectio.data.ingest.epub

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeFilter
import org.jsoup.select.NodeTraversor

/** Lo que sale de un documento de contenido, antes de ser líneas del libro. */
internal sealed interface XhtmlBlock {
    /** El texto del bloque sin estilos; vacío en un cambio de escena. */
    val text: String

    /**
     * Un párrafo de cuerpo: un `<p>`, un `<li>`, el texto suelto de un `<div>`, cada verso de un `<p>` partido
     * con `<br>`… [quote] si es de una cita. [noteTargets] son los `href` de las llamadas de nota que tenía,
     * para apartar las notas a las que llevan ([NoteBodies]).
     */
    data class Paragraph(
        val runs: List<StyledText>,
        val quote: Boolean,
        val noteTargets: List<String> = emptyList(),
    ) : XhtmlBlock {
        override val text: String get() = runs.joinToString("") { it.text }
    }

    /**
     * Un `<h1>`–`<h6>`, con su nivel de etiqueta; el que acaba teniendo lo decide el índice ([TocLayout]). Con
     * [subtitleOf], es un subtítulo de su grupo (`<hgroup>`, `<header>`): el bloque del título del grupo, cuyo
     * nivel comparte.
     */
    data class Title(
        override val text: String,
        val level: Int,
        val subtitleOf: Int? = null,
    ) : XhtmlBlock

    /** Un cambio de escena: un `<hr>` o un párrafo que solo es un adorno ([Ornaments]). No lleva texto. */
    data object SceneBreak : XhtmlBlock {
        override val text: String get() = ""
    }
}

/**
 * Dónde está un elemento con `id`: los bloques que salieron de él son `[start, end)`. [inHeading] si el
 * elemento es un título o está dentro de uno, y entonces el título es el bloque [start]. [skipped] si es de
 * algo que no se lee (oculto, una figura, una nota, una llamada): no salió ningún bloque de él, y su sitio es
 * donde estaba, para que el índice que lo nombra no caiga al principio del documento.
 */
internal data class XhtmlAnchor(
    val start: Int,
    val end: Int,
    val inHeading: Boolean,
    val skipped: Boolean = false,
)

/** Un documento de contenido leído: sus bloques en orden y dónde cae cada `id`, que es lo que nombra el índice. */
internal class XhtmlContent(
    val blocks: List<XhtmlBlock>,
    val anchors: Map<String, XhtmlAnchor>,
)

/**
 * Del XHTML de un capítulo a bloques (docs/05 §2.2, G598), recorriendo el `<body>` sin recursión, con
 * `NodeTraversor`: un capítulo con miles de elementos anidados no desborda la pila.
 *
 * - `<p>`, `<li>`, el texto de un `<div>` y el de cualquier otro bloque ([HtmlElements.isBlock]) son un
 *   párrafo cada uno; lo que un bloque tiene antes y después de un bloque anidado son párrafos distintos.
 * - `<br>` parte el párrafo: cada línea es un párrafo, y un poema o una estrofa conservan sus versos (B8).
 *   Dentro de un título, `<br>` es un espacio.
 * - `<h1>`–`<h6>` son títulos, con todo su texto en una línea; un título sin texto propio toma el texto
 *   alternativo de sus imágenes (`<h2><img alt="Capítulo 1"/></h2>`, B9).
 * - En un `<hgroup>`, o en un `<header>` con un solo título, lo demás que es corto es subtítulo del título del
 *   grupo, con su nivel: una línea más del título y no cuerpo (B5).
 * - `<em>`, `<i>` y `<cite>` son cursiva, y `<strong>` y `<b>` negrita, también por su `style` en línea.
 * - Un `<blockquote>` o un epígrafe marcan como cita todos los párrafos de dentro.
 * - `<hr>` y un párrafo que solo es un adorno son un cambio de escena, sin texto.
 * - No se lee nada de [HtmlElements.isSkipped]: navegación, apartes, figuras, imágenes, scripts, lo oculto y
 *   las notas; ni las llamadas de nota ([NoteCalls]). De una imagen, solo la letra capital ([DropCaps]). Un
 *   `<sup>` de cifras que no es llamada se escribe en volados («10⁶», «m²»).
 * - Cada `id` (y el `name` de un `<a>` de HTML 4) queda como ancla, también el de lo que no se lee (B4).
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
    private val anchors = Anchors()
    private val groups = TitleGroups()
    private val paragraph = ParagraphBuffer()
    private var heading: OpenHeading? = null
    private var italic = 0
    private var bold = 0
    private var quote = 0

    /** Los últimos caracteres escritos del título o del párrafo abierto: si una llamada va pegada a ellos. */
    private val before: String
        get() = heading?.text?.let { it.substring(maxOf(0, it.length - RECENT_CHARS)) } ?: paragraph.recent

    override fun head(
        node: Node,
        depth: Int,
    ): NodeFilter.FilterResult = when {
        node is TextNode -> {
            text(node.wholeText)
            NodeFilter.FilterResult.CONTINUE
        }
        node !is Element -> NodeFilter.FilterResult.CONTINUE
        replaced(node) -> NodeFilter.FilterResult.SKIP_ENTIRELY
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

    /**
     * Lo que no se recorre por dentro: lo que no se lee, una llamada de nota, una imagen y el `<sup>` de un
     * exponente. Escribe lo poco que aportan (la letra capital, el exponente en volados), apunta la llamada en
     * el párrafo y deja su ancla en su sitio. Devuelve si el elemento se queda sin recorrer.
     */
    private fun replaced(element: Element): Boolean {
        val replacement = when {
            HtmlElements.isHidden(element) || HtmlElements.isNoteBody(element) -> ""
            NoteCalls.isCall(element, before) -> paragraph.call(element, inHeading = heading != null)
            element.normalName() == IMG -> image(element)
            else -> NoteCalls.exponent(element) ?: "".takeIf { HtmlElements.isSkipped(element) }
        }
        if (replacement != null) {
            if (replacement.isNotEmpty()) text(replacement)
            anchors.skipped(element, at = blocks.size, inHeading = heading != null)
        }
        return replacement != null
    }

    private fun enter(element: Element) {
        val level = HtmlElements.headingLevel(element)
        val name = element.normalName()
        when {
            // dentro de un título todo es texto del título: un bloque o un salto, un espacio
            heading != null -> if (name == BR || HtmlElements.isBlock(element)) text(" ")
            level != null -> {
                flush()
                heading = OpenHeading(element, level)
            }
            name == HR -> {
                flush()
                blocks += XhtmlBlock.SceneBreak
            }
            // un salto de línea acaba la línea como un párrafo: los versos siguen siendo versos
            name == BR || HtmlElements.isBlock(element) -> flush()
        }
        groups.enter(element, start = blocks.size)
        if (HtmlElements.isItalic(element)) italic++
        if (HtmlElements.isBold(element)) bold++
        if (HtmlElements.isQuote(element)) quote++
        // después de cerrar el párrafo de antes: el ancla empieza en lo que sale de este elemento
        anchors.open(element, start = blocks.size, inHeading = heading != null)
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
        anchors.close(element, end = blocks.size)
        groups.leave(element, blocks)
    }

    private fun text(value: String) {
        val current = heading
        if (current != null) current.text.append(value) else paragraph.append(value, italic > 0, bold > 0)
    }

    /**
     * Una imagen: en un título, su texto alternativo, por si el título no tiene otro; al principio de un párrafo,
     * su letra capital. Cualquier otra, nada.
     */
    private fun image(image: Element): String {
        val current = heading
        current?.alts?.append(image.attr("alt"))?.append(' ')
        val atStart = current == null && !paragraph.hasText
        return if (atStart) DropCaps.letterOf(image).orEmpty() else ""
    }

    private fun flush() {
        paragraph.take(quote = quote > 0)?.let { blocks += it }
    }

    private fun closeHeading(current: OpenHeading) {
        val text = HtmlText.collapse(current.text.toString()).ifBlank { HtmlText.collapse(current.alts.toString()) }
        if (text.isNotBlank()) blocks += XhtmlBlock.Title(text, current.level)
        heading = null
    }

    private class OpenHeading(
        val element: Element,
        val level: Int,
    ) {
        val text = StringBuilder()

        /** El texto alternativo de sus imágenes, para un título que solo es una imagen. */
        val alts = StringBuilder()
    }

    private companion object {
        const val BR = "br"
        const val HR = "hr"
        const val IMG = "img"
    }
}

/** Cuántos caracteres de lo último escrito bastan para saber si una llamada va pegada a una palabra (`km²`). */
private const val RECENT_CHARS = 3

/** El párrafo que se está juntando, con las llamadas de nota que lleva. */
private class ParagraphBuffer {
    private val pieces = ArrayList<StyledText>()
    private val calls = ArrayList<String>()

    /** Los últimos caracteres escritos del párrafo. */
    var recent = ""
        private set

    /** Si el párrafo tiene ya algo que no es un espacio: una llamada antes de eso no es del cuerpo. */
    var hasText = false
        private set

    fun append(
        value: String,
        italic: Boolean,
        bold: Boolean,
    ) {
        pieces += StyledText(value, italic, bold)
        if (value.isNotEmpty()) recent = (recent + value.takeLast(RECENT_CHARS)).takeLast(RECENT_CHARS)
        if (!hasText) hasText = value.any { !it.isWhitespace() }
    }

    /**
     * La llamada de nota [element]: no se escribe, y su destino se apunta si va en el cuerpo, detrás de algo.
     * La de un título no aparta ninguna nota, y la que abre un párrafo es la vuelta desde una nota a su llamada.
     */
    fun call(
        element: Element,
        inHeading: Boolean,
    ): String {
        if (!inHeading && hasText) NoteCalls.href(element)?.let { calls += it }
        return ""
    }

    /** El bloque del párrafo juntado, o null si no tiene texto; y el párrafo vuelve a estar vacío. */
    fun take(quote: Boolean): XhtmlBlock? {
        val runs = if (pieces.isEmpty()) emptyList() else HtmlText.runs(pieces)
        val text = runs.joinToString("") { it.text }
        val block = when {
            text.isBlank() -> null
            Ornaments.isSceneBreak(text) -> XhtmlBlock.SceneBreak
            else -> XhtmlBlock.Paragraph(runs, quote, calls.toList())
        }
        pieces.clear()
        calls.clear()
        recent = ""
        hasText = false
        return block
    }
}

/**
 * Las anclas de un documento: cada `id` (o `name` de un `<a>`) con los bloques que salieron de su elemento. La
 * primera vez que sale un nombre es la que vale.
 */
private class Anchors {
    private val anchors = HashMap<String, XhtmlAnchor>()
    private val open = ArrayList<OpenAnchor>()

    fun open(
        element: Element,
        start: Int,
        inHeading: Boolean,
    ) {
        val id = idOf(element)
        if (id.isNotEmpty()) open += OpenAnchor(element, id, start, inHeading)
    }

    fun close(
        element: Element,
        end: Int,
    ) {
        val anchor = open.lastOrNull()
        if (anchor != null && anchor.element === element) {
            open.removeAt(open.lastIndex)
            anchors.putIfAbsent(anchor.id, XhtmlAnchor(anchor.start, end, anchor.inHeading))
        }
    }

    /** El ancla de algo que no se lee: vacía, donde estaba. */
    fun skipped(
        element: Element,
        at: Int,
        inHeading: Boolean,
    ) {
        val id = idOf(element)
        if (id.isNotEmpty()) anchors.putIfAbsent(id, XhtmlAnchor(at, at, inHeading, skipped = true))
    }

    fun toMap(): Map<String, XhtmlAnchor> = anchors.toMap()

    /** Su `id` o, en un `<a>` de HTML 4 (el de Project Gutenberg), su `name`; vacío si no tiene. */
    private fun idOf(element: Element): String =
        element.id().ifEmpty { if (element.normalName() == "a") element.attr("name") else "" }

    private class OpenAnchor(
        val element: Element,
        val id: String,
        val start: Int,
        val inHeading: Boolean,
    )
}

/**
 * Los grupos de título abiertos (B5): un `<hgroup>`, o un `<header>` con un solo título. Al cerrarse, lo demás
 * del grupo pasa a ser subtítulo de su título: en un `<hgroup>`, todo (el HTML solo deja ahí títulos y
 * párrafos de subtítulo); en un `<header>`, los párrafos cortos ([TitleText.isShort]). Un grupo con más de
 * [MAX_GROUP_BLOCKS] bloques no es una cabecera sino un capítulo envuelto en ella, y no se toca.
 */
private class TitleGroups {
    private val open = ArrayList<Group>()

    fun enter(
        element: Element,
        start: Int,
    ) {
        if (HtmlElements.isTitleGroup(element)) open += Group(element, start, hgroup = element.normalName() == HGROUP)
    }

    fun leave(
        element: Element,
        blocks: MutableList<XhtmlBlock>,
    ) {
        val group = open.lastOrNull()
        if (group != null && group.element === element) {
            open.removeAt(open.lastIndex)
            group.close(blocks)
        }
    }

    private class Group(
        val element: Element,
        val start: Int,
        val hgroup: Boolean,
    ) {
        fun close(blocks: MutableList<XhtmlBlock>) {
            val range = start until blocks.size
            val small = blocks.size - start <= MAX_GROUP_BLOCKS
            val titles = if (small) range.filter { blocks[it] is XhtmlBlock.Title } else emptyList()
            val main = titles.firstOrNull()?.takeIf { hgroup || titles.size == 1 }
            val level = (main?.let { blocks[it] } as? XhtmlBlock.Title)?.level ?: return
            for (i in range) {
                val subtitle = if (i == main) null else subtitleOf(blocks[i])
                if (subtitle != null) blocks[i] = XhtmlBlock.Title(subtitle, level, subtitleOf = main)
            }
        }

        private fun subtitleOf(block: XhtmlBlock): String? = when (block) {
            is XhtmlBlock.Title -> block.text.takeIf { hgroup }
            is XhtmlBlock.Paragraph -> block.text.takeIf { hgroup || TitleText.isShort(it) }
            XhtmlBlock.SceneBreak -> null
        }
    }

    private companion object {
        const val HGROUP = "hgroup"

        /** Un título, un número o una etiqueta, y un subtítulo o dos: lo que cabe en la cabecera de un capítulo. 🟦 */
        const val MAX_GROUP_BLOCKS = 4
    }
}
