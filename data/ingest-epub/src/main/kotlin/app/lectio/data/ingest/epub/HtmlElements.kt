package app.lectio.data.ingest.epub

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeFilter
import org.jsoup.select.NodeTraversor

/** Qué es cada elemento del XHTML para la lectura (G598). */
internal object HtmlElements {
    /**
     * Lo que no se lee: navegación, apartes, figuras, imágenes, código y lo que no se pinta. De una imagen suelta
     * solo se lee, a veces, su texto alternativo ([DropCaps], y el de un título en `XhtmlReader`).
     */
    private val SKIPPED = setOf(
        "nav", "aside", "figure", "img", "script", "style", "svg", "math", "head", "title", "noscript", "audio",
        "video", "object", "iframe", "embed", "canvas", "template", "button", "input", "select", "textarea",
        "map", "rt", "rp",
    )

    /** Los que abren un renglón propio: lo que hay antes y después son párrafos distintos. */
    private val BLOCKS = setOf(
        "p", "div", "li", "blockquote", "section", "article", "header", "footer", "main", "body", "ul", "ol",
        "dl", "dt", "dd", "table", "thead", "tbody", "tfoot", "tr", "td", "th", "caption", "pre", "address",
        "center", "hgroup", "details", "summary", "fieldset", "form", "figcaption", "hr",
    )

    private val HEADINGS = mapOf("h1" to 1, "h2" to 2, "h3" to 3, "h4" to 4, "h5" to 5, "h6" to 6)
    private val ITALIC = setOf("em", "i", "cite")
    private val BOLD = setOf("strong", "b")

    /** Las notas (EPUB 3 y DPUB-ARIA): su texto no se lee. La vuelta desde una nota tampoco. */
    private val NOTE_TYPES = setOf("footnote", "footnotes", "endnote", "endnotes", "rearnote", "rearnotes", "note")
    private val NOTE_ROLES = setOf("doc-footnote", "doc-endnote", "doc-endnotes", "doc-backlink")

    /** Las llamadas de nota con su semántica de EPUB 3 o de DPUB-ARIA. */
    private const val NOTE_REF_TYPE = "noteref"
    private const val NOTE_REF_ROLE = "doc-noteref"

    /** Los grupos de título: un título con sus subtítulos (HTML5) o la cabecera de un capítulo. */
    private val TITLE_GROUPS = setOf("hgroup", "header")

    /** Un epígrafe por su clase; `epigrafe`, sin tilde, es la de las plantillas de libros en español. */
    private val EPIGRAPH_CLASSES = setOf("epigraph", "epigrafe")

    private val DISPLAY_NONE = Regex("""display\s*:\s*none""", RegexOption.IGNORE_CASE)
    private val ITALIC_STYLE = Regex("""font-style\s*:\s*(italic|oblique)""", RegexOption.IGNORE_CASE)
    private val BOLD_STYLE = Regex("""font-weight\s*:\s*(bold|bolder|[6-9]00)""", RegexOption.IGNORE_CASE)

    fun isSkipped(element: Element): Boolean =
        element.normalName() in SKIPPED || isNoteBody(element) || isHidden(element)

    fun headingLevel(element: Element): Int? = HEADINGS[element.normalName()]

    fun isBlock(element: Element): Boolean = element.normalName() in BLOCKS

    fun isTitleGroup(element: Element): Boolean = element.normalName() in TITLE_GROUPS

    fun isItalic(element: Element): Boolean =
        element.normalName() in ITALIC || ITALIC_STYLE.containsMatchIn(element.attr("style"))

    fun isBold(element: Element): Boolean =
        element.normalName() in BOLD || BOLD_STYLE.containsMatchIn(element.attr("style"))

    /** Una cita en bloque: `<blockquote>`, o un epígrafe por su `epub:type`, su `role` o su clase. */
    fun isQuote(element: Element): Boolean = element.normalName() == "blockquote" ||
        "epigraph" in HtmlText.tokens(element.attr("epub:type")) ||
        "doc-epigraph" in HtmlText.tokens(element.attr("role")) ||
        HtmlText.tokens(element.className()).any { it.lowercase() in EPIGRAPH_CLASSES }

    /** Una nota, o la vuelta desde ella, marcada como tal: no se lee. */
    fun isNoteBody(element: Element): Boolean = HtmlText.tokens(element.attr("epub:type")).any { it in NOTE_TYPES } ||
        HtmlText.tokens(element.attr("role")).any { it in NOTE_ROLES }

    /** Una llamada de nota marcada como tal (`epub:type="noteref"`, `role="doc-noteref"`). */
    fun isNoteRef(element: Element): Boolean = NOTE_REF_TYPE in HtmlText.tokens(element.attr("epub:type")) ||
        NOTE_REF_ROLE in HtmlText.tokens(element.attr("role"))

    fun isHidden(element: Element): Boolean =
        element.hasAttr("hidden") || DISPLAY_NONE.containsMatchIn(element.attr("style"))
}

/**
 * Las llamadas de nota (docs/05 §3.8) que no hay que leer, con o sin la semántica de EPUB 3 (B2, B20): el
 * número de la llamada pegado a la palabra («palabra12») llega al RSVP como una palabra y estropea el ORP.
 *
 * - Marcadas como tales: `epub:type="noteref"` o `role="doc-noteref"`, con lo que lleven dentro.
 * - Un enlace a un fragmento (`#n1`, `notas.xhtml#n1`) cuyo texto es una marca de nota ([NoteMarks]): entre
 *   corchetes o paréntesis, o símbolos (`*`, `†`), siempre; un número solo, si va pegado a lo de antes (una
 *   letra, una cifra o un signo de cierre), si lleva o está en un `<sup>` o si su clase lo dice
 *   (`fnanchor` de Gutenberg, `_idFootnoteAnchor` de InDesign). Un número tras un espacio («véase el capítulo
 *   3») es texto.
 * - Un `<sup>` con un enlace dentro y una marca corta, como antes; y un `<sup>` sin enlace cuya marca va
 *   pegada a una palabra o a su signo de cierre, como el limpiador de notas clasifica los volados de un PDF:
 *   «siglo XIX¹» es una llamada, pero el `²` de una unidad de una o dos letras (`m²`, `km³`) no.
 *
 * Un `<sup>` de cifras que no es llamada es un **exponente** y se escribe en volados de Unicode
 * ([exponent]): `10<sup>6</sup>` es «10⁶» y no «106», y `m<sup>2</sup>`, «m²». Uno con letras (`1.<sup>er</sup>`,
 * `n.<sup>o</sup>`) es un ordinal o una abreviatura y se lee tal cual. Una nota marcada con una letra suelta sin
 * corchetes («palabra<sup>a</sup>») no se distingue de un ordinal y se queda: es el límite conocido.
 */
internal object NoteCalls {
    /** Lo que de una llamada volada con enlace es su número: corto y sin espacios. */
    private const val MAX_LINKED_MARK = 4

    /** `²` y `³` tras una o dos letras ASCII son el exponente de una unidad (`m²`, `km³`), no una llamada. */
    private val UNIT_EXPONENTS = setOf("2", "3")
    private const val MAX_UNIT_LETTERS = 2

    /** Lo que va pegado a una palabra y puede preceder a una llamada: los signos de cierre, también `”` y `’`. */
    private val CLOSING: Set<Int> = setOf(
        '.'.code, ','.code, ';'.code, ':'.code, '?'.code, '!'.code, '"'.code, ')'.code, ']'.code, 0xBB, 0x201D,
        0x2019,
    )

    /** Las clases de una llamada sin semántica: Gutenberg, InDesign y las plantillas más comunes. */
    private val CALL_CLASSES = setOf(
        "noteref",
        "fnanchor",
        "footnote-ref",
        "footnoteref",
        "_idfootnoteanchor",
        "_idendnoteanchor",
    )

    /** Un exponente: cifras, con su signo si lo lleva. */
    private val EXPONENT = Regex("[-+${Char(0x2212)}]?[0-9]{1,6}")

    /** Un esquema de URL (`http:`, `mailto:`): lo que lleva fuera del libro. */
    private val SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

    /**
     * Si [element] es la llamada de una nota. [before] son los últimos caracteres que se escribieron del
     * párrafo o del título en el que está, vacío al principio.
     */
    fun isCall(
        element: Element,
        before: String,
    ): Boolean = HtmlElements.isNoteRef(element) ||
        when (element.normalName()) {
            "a" -> isLinkCall(element, before)
            "sup" -> isRaisedCall(element, before)
            else -> false
        }

    /** Las cifras de un `<sup>` que no es llamada, en volados de Unicode; null si no es un `<sup>` de cifras. */
    fun exponent(element: Element): String? {
        val text = if (element.normalName() == "sup") NoteMarks.textOf(element) else null
        return text?.filterNot { it.isWhitespace() }?.takeIf { EXPONENT.matches(it) }?.let(NoteMarks::superscript)
    }

    /** A dónde lleva la llamada [element]: su `href` o el del primer enlace de dentro. */
    fun href(element: Element): String? = if (element.normalName() == "a" && element.hasAttr("href")) {
        element.attr("href")
    } else {
        element.selectFirst("a[href]")?.attr("href")
    }

    private fun isLinkCall(
        link: Element,
        before: String,
    ): Boolean {
        val mark = if (isFragmentLink(link.attr("href"))) NoteMarks.of(link) else null
        return when (mark) {
            null -> false
            NoteMark.NUMBER -> glued(before, afterDigit = true) || isRaised(link) || hasCallClass(link)
            NoteMark.SYMBOL, NoteMark.BRACKETED -> true
        }
    }

    private fun isRaisedCall(
        sup: Element,
        before: String,
    ): Boolean {
        val text = NoteMarks.textOf(sup)?.trim() ?: return false
        val short = text.length <= MAX_LINKED_MARK && text.none { it.isWhitespace() }
        val linked = short && sup.selectFirst("a[href]") != null
        val glued = NoteMarks.of(text) != null && glued(before, afterDigit = false)
        return linked || (glued && !isUnit(before, text))
    }

    /** Un enlace a un fragmento de un documento del libro, este u otro. */
    private fun isFragmentLink(href: String): Boolean {
        val hash = href.indexOf('#')
        return hash in 0 until href.length - 1 && !SCHEME.containsMatchIn(href.substring(0, hash).trim())
    }

    private fun isRaised(link: Element): Boolean =
        link.selectFirst("sup") != null || link.parent()?.normalName() == "sup"

    private fun hasCallClass(link: Element): Boolean = listOfNotNull(link, link.parent()).any { element ->
        HtmlText.tokens(element.className()).any { it.lowercase() in CALL_CLASSES }
    }

    /**
     * Lo de antes acaba en una letra o en un signo de cierre, o en una cifra si [afterDigit]: la llamada no va
     * tras un espacio ni al principio. Tras una cifra, un volado sin enlace es un exponente (`10⁶`).
     */
    private fun glued(
        before: String,
        afterDigit: Boolean,
    ): Boolean {
        val last = before.lastOrNull() ?: return false
        val digit = afterDigit && last.isDigit()
        return last.isLetter() || last.code in CLOSING || digit
    }

    /** El `²` o el `³` de una unidad: tras una palabra de una o dos letras ASCII (`m`, `km`). */
    private fun isUnit(
        before: String,
        mark: String,
    ): Boolean {
        val word = before.takeLastWhile { it.isLetter() }
        val ascii = word.all { it in 'a'..'z' || it in 'A'..'Z' }
        return mark in UNIT_EXPONENTS && word.length in 1..MAX_UNIT_LETTERS && ascii
    }
}

/** Qué marca de nota es un texto corto. */
internal enum class NoteMark {
    /** Una a cuatro cifras: «1», «12». */
    NUMBER,

    /** Uno a tres símbolos de nota (`*`, `†`, `‡`, `§`, `¶`) o cifras voladas de Unicode. */
    SYMBOL,

    /** Un número, unos símbolos o una letra entre corchetes o paréntesis: «[1]», «(2)», «[a]». */
    BRACKETED,
}

/** Las marcas de nota y el texto corto de un elemento, sin recorrer de más. */
internal object NoteMarks {
    private const val MAX_DIGITS = 4
    private const val MAX_SYMBOLS = 3

    /** Lo que se lee de un elemento para saber si es una marca: unos pocos caracteres y nodos. */
    private const val MAX_TEXT_CHARS = 24
    private const val MAX_TEXT_NODES = 16

    /** `*` `§` `¶` `†` `‡`, por su código. */
    private val SYMBOLS: Set<Int> = setOf(0x2A, 0xA7, 0xB6, 0x2020, 0x2021)

    /** Las cifras voladas de Unicode, en el orden de su valor: `⁰` es el 0. */
    private val SUPERSCRIPT_DIGITS: List<Int> = listOf(0x2070, 0xB9, 0xB2, 0xB3) + (0x2074..0x2079)
    private const val SUPERSCRIPT_PLUS = 0x207A
    private const val SUPERSCRIPT_MINUS = 0x207B

    fun of(element: Element): NoteMark? = textOf(element)?.let { of(it) }

    fun of(raw: String): NoteMark? {
        val text = raw.filterNot { it.isWhitespace() }
        val inner = listOf("[" to "]", "(" to ")").firstNotNullOfOrNull { (open, close) ->
            text.removeSurrounding(open, close).takeIf { it != text }
        }
        return when {
            inner != null -> NoteMark.BRACKETED.takeIf { isMark(inner) || (inner.length == 1 && inner[0].isLetter()) }
            isNumber(text) -> NoteMark.NUMBER
            isSymbols(text) -> NoteMark.SYMBOL
            else -> null
        }
    }

    /** El texto de [element] si es corto: null si pasa de unos pocos caracteres o de unos pocos nodos. */
    fun textOf(element: Element): String? {
        val collector = TextCollector(MAX_TEXT_CHARS, MAX_TEXT_NODES)
        NodeTraversor.filter(collector, element)
        return collector.textIfComplete()
    }

    /** Las cifras y el signo de [exponent] en volados de Unicode. */
    fun superscript(exponent: String): String = buildString {
        for (c in exponent) {
            val code = when (c) {
                in '0'..'9' -> SUPERSCRIPT_DIGITS[c - '0']
                '+' -> SUPERSCRIPT_PLUS
                else -> SUPERSCRIPT_MINUS
            }
            appendCodePoint(code)
        }
    }

    private fun isMark(text: String): Boolean = isNumber(text) || isSymbols(text)

    private fun isNumber(text: String): Boolean = text.length in 1..MAX_DIGITS && text.all { it in '0'..'9' }

    private fun isSymbols(text: String): Boolean =
        text.length in 1..MAX_SYMBOLS && text.all { it.code in SYMBOLS || it.code in SUPERSCRIPT_DIGITS }
}

/**
 * Una letra capital en imagen (B9): un `<img>` cuyo texto alternativo es una sola letra y que va pegado a
 * lo que sigue, que empieza por letra (`<img alt="T"/>he house`). Da esa letra; cualquier otra imagen no da
 * nada. Si la imagen está sola en su bloque (la capital flotante de Gutenberg, en un `<div>` aparte), no es
 * del párrafo y tampoco.
 */
internal object DropCaps {
    /** Lo que se mira del texto que sigue a la imagen. */
    private const val NEXT_CHARS = 1
    private const val NEXT_NODES = 8

    fun letterOf(image: Element): String? {
        val alt = HtmlText.clean(image.attr("alt"))
        val letter = alt.length == 1 && alt[0].isLetter()
        return alt.takeIf { letter && followedByLetter(image) }
    }

    /** Lo que sigue a [image] en su mismo bloque empieza por una letra, sin espacio en medio. */
    private fun followedByLetter(image: Element): Boolean {
        var node: Node? = image
        while (node != null && node.nextSibling() == null) {
            val parent = node.parent()
            node = if (parent is Element && isInline(parent)) parent else null
        }
        val first = when (val next = node?.nextSibling()) {
            is TextNode -> next.wholeText.firstOrNull()
            is Element -> {
                val collector = TextCollector(NEXT_CHARS, NEXT_NODES)
                NodeTraversor.filter(collector, next)
                collector.text.firstOrNull()
            }
            else -> null
        }
        return first?.isLetter() == true
    }

    private fun isInline(element: Element): Boolean = !HtmlElements.isBlock(element) &&
        HtmlElements.headingLevel(element) == null
}

/**
 * Junta el texto de un elemento hasta [maxChars] caracteres o [maxNodes] nodos, lo primero que llegue, y para
 * ahí: preguntar por el texto de cada `<a>` o `<sup>` de un capítulo no puede costar lo que mide el capítulo.
 */
private class TextCollector(
    private val maxChars: Int,
    private val maxNodes: Int,
) : NodeFilter {
    private val builder = StringBuilder()
    private var nodes = 0
    private var stopped = false

    val text: String get() = builder.toString()

    /** El texto, si se leyó entero sin pasar de los topes; null si no. */
    fun textIfComplete(): String? = if (stopped) null else builder.toString()

    override fun head(
        node: Node,
        depth: Int,
    ): NodeFilter.FilterResult {
        nodes++
        if (node is TextNode) {
            val text = node.wholeText
            builder.append(text, 0, minOf(text.length, maxChars + 1 - builder.length))
        }
        stopped = nodes > maxNodes || builder.length > maxChars
        return if (stopped) NodeFilter.FilterResult.STOP else NodeFilter.FilterResult.CONTINUE
    }

    override fun tail(
        node: Node,
        depth: Int,
    ): NodeFilter.FilterResult = NodeFilter.FilterResult.CONTINUE
}
