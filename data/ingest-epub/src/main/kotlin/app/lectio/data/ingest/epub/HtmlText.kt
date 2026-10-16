package app.lectio.data.ingest.epub

import java.io.ByteArrayInputStream
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Los documentos HTML y XHTML de dentro del libro, con Jsoup (G598, G600). **Solo se analizan bytes que ya
 * están en el ZIP**: Jsoup sabe abrir conexiones, y aquí no se abre ninguna (CLAUDE.md, regla 7; lo vigila
 * la guarda de fuentes de `NetworkPermissionOriginTest`). Tampoco sigue la DTD de un `<!DOCTYPE>`: el
 * analizador de HTML no la lee.
 */
internal object Html {
    /**
     * La codificación la decide Jsoup: la marca de orden de bytes, la declaración XML o el `<meta charset>`
     * y, si no hay ninguna, UTF-8, que es la de un EPUB. Las entidades (`&nbsp;`, `&#8212;`) se decodifican.
     */
    fun parse(bytes: ByteArray): Document = Jsoup.parse(ByteArrayInputStream(bytes), null, "")
}

/** Un trozo de texto con su cursiva y su negrita. */
internal data class StyledText(
    val text: String,
    val italic: Boolean,
    val bold: Boolean,
)

/** El texto como lo pinta un navegador: los espacios de HTML juntados en uno. */
internal object HtmlText {
    /**
     * Los trozos de un párrafo, con los espacios de HTML —espacio, tabulador, saltos y avance de página— juntados
     * en uno también de un trozo al siguiente, sin espacios en los extremos y con los trozos seguidos del mismo
     * estilo unidos. El espacio sin ruptura no es de HTML y se queda (lo trata la normalización, docs/05 §3.1).
     * El guion blando se quita: en un EPUB solo dice dónde se puede partir una palabra, y el libro no tiene
     * renglones propios que partir.
     */
    fun runs(pieces: List<StyledText>): List<StyledText> {
        val out = ArrayList<StyledText>(pieces.size)
        val collapser = Collapser()
        for (piece in pieces) {
            val text = collapser.collapse(piece.text)
            if (text.isNotEmpty()) append(out, piece.copy(text = text))
        }
        return trimmedEnd(out)
    }

    /** Lo que cruza de un trozo al siguiente al juntar espacios: si lo último que quedó fue un espacio. */
    private class Collapser {
        private var afterSpace = true // al principio de la línea, como tras un espacio: los del extremo se van

        fun collapse(raw: String): String {
            val text = StringBuilder(raw.length)
            for (c in raw) {
                val kept = when {
                    c.code == SOFT_HYPHEN -> null
                    isCollapsible(c) -> if (afterSpace) null else ' '
                    else -> c
                }
                if (kept != null) {
                    text.append(kept)
                    afterSpace = kept == ' '
                }
            }
            return text.toString()
        }
    }

    /** [text] con los espacios de HTML juntados y sin los de los extremos: el de un título. */
    fun collapse(text: String): String =
        runs(listOf(StyledText(text, italic = false, bold = false))).joinToString("") { it.text }

    /** Las palabras de un atributo de lista (`class`, `epub:type`, `role`). */
    fun tokens(value: String): List<String> = value.split(WHITESPACE).filter { it.isNotEmpty() }

    /** Sin espacios de ningún tipo de más ni en los extremos: el de una etiqueta del índice. */
    fun clean(value: String): String = value.replace(WHITESPACE, " ").trim()

    private fun append(
        out: MutableList<StyledText>,
        run: StyledText,
    ) {
        val last = out.lastOrNull()
        if (last != null && last.italic == run.italic && last.bold == run.bold) {
            out[out.lastIndex] = last.copy(text = last.text + run.text)
        } else {
            out += run
        }
    }

    /** Sin el espacio del final, que es como mucho uno, en el último trozo; si se queda vacío, fuera. */
    private fun trimmedEnd(out: MutableList<StyledText>): List<StyledText> {
        val last = out.lastOrNull()
        if (last != null && last.text.endsWith(' ')) {
            val text = last.text.dropLast(1)
            if (text.isEmpty()) out.removeAt(out.lastIndex) else out[out.lastIndex] = last.copy(text = text)
        }
        return out
    }

    private fun isCollapsible(c: Char): Boolean = c == ' ' || c == '\t' || c == '\n' || c == '\r' || c.code == FORM_FEED

    private const val SOFT_HYPHEN = 0xAD
    private const val FORM_FEED = 0x0C
    private val WHITESPACE = Regex("\\s+")
}

/**
 * Un párrafo que solo es un adorno de cambio de escena: `* * *`, `***`, `⁂`, `~`, `#`, una viñeta, un
 * florón o cualquier símbolo de los bloques de dingbats, símbolos varios o formas geométricas, hasta
 * [MAX_MARKS] sin contar espacios, y ni una letra ni una cifra. Las rayas y los puntos no cuentan: «—…» es
 * un silencio en un diálogo, no un cambio de escena.
 */
internal object Ornaments {
    private const val MAX_MARKS = 12

    /** `*` `#` `~` `§` `·` `•` `※` `⁂` `⁎` `∗`, por su código para que ninguno se pierda por el camino. */
    private val MARKS: Set<Int> = setOf(0x2A, 0x23, 0x7E, 0xA7, 0xB7, 0x2022, 0x203B, 0x2042, 0x204E, 0x2217)

    /** Formas geométricas, símbolos varios y dingbats (❦, ✻, ★…). */
    private val SYMBOL_BLOCKS: List<IntRange> = listOf(0x25A0..0x25FF, 0x2600..0x26FF, 0x2700..0x27BF)

    fun isSceneBreak(text: String): Boolean {
        val marks = text.filterNot { it.isWhitespace() }
        return marks.length in 1..MAX_MARKS && marks.all { isOrnament(it.code) }
    }

    private fun isOrnament(code: Int): Boolean = code in MARKS || SYMBOL_BLOCKS.any { code in it }
}

/** Qué es cada elemento del XHTML para la lectura (G598). */
internal object HtmlElements {
    /** Lo que no se lee: navegación, apartes, figuras, imágenes, código y lo que no se pinta. */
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

    /** Notas y llamadas de nota (EPUB 3 y DPUB-ARIA): ni las notas ni sus números se leen. */
    private val NOTE_TYPES = setOf(
        "footnote",
        "footnotes",
        "endnote",
        "endnotes",
        "rearnote",
        "rearnotes",
        "noteref",
        "note",
    )
    private val NOTE_ROLES = setOf("doc-footnote", "doc-endnote", "doc-endnotes", "doc-noteref", "doc-backlink")

    /** Un epígrafe por su clase; `epigrafe`, sin tilde, es la de las plantillas de libros en español. */
    private val EPIGRAPH_CLASSES = setOf("epigraph", "epigrafe")

    /** Lo que de una llamada volada (`<sup><a href>12</a></sup>`) es su número: corto y sin espacios. */
    private const val MAX_NOTE_MARK = 4

    private val DISPLAY_NONE = Regex("""display\s*:\s*none""", RegexOption.IGNORE_CASE)
    private val ITALIC_STYLE = Regex("""font-style\s*:\s*(italic|oblique)""", RegexOption.IGNORE_CASE)
    private val BOLD_STYLE = Regex("""font-weight\s*:\s*(bold|bolder|[6-9]00)""", RegexOption.IGNORE_CASE)

    fun isSkipped(element: Element): Boolean =
        element.normalName() in SKIPPED || isNote(element) || isHidden(element) || isNoteMark(element)

    fun headingLevel(element: Element): Int? = HEADINGS[element.normalName()]

    fun isBlock(element: Element): Boolean = element.normalName() in BLOCKS

    fun isItalic(element: Element): Boolean =
        element.normalName() in ITALIC || ITALIC_STYLE.containsMatchIn(element.attr("style"))

    fun isBold(element: Element): Boolean =
        element.normalName() in BOLD || BOLD_STYLE.containsMatchIn(element.attr("style"))

    /** Una cita en bloque: `<blockquote>`, o un epígrafe por su `epub:type`, su `role` o su clase. */
    fun isQuote(element: Element): Boolean = element.normalName() == "blockquote" ||
        "epigraph" in HtmlText.tokens(element.attr("epub:type")) ||
        "doc-epigraph" in HtmlText.tokens(element.attr("role")) ||
        HtmlText.tokens(element.className()).any { it.lowercase() in EPIGRAPH_CLASSES }

    private fun isNote(element: Element): Boolean =
        HtmlText.tokens(element.attr("epub:type")).any { it in NOTE_TYPES } ||
            HtmlText.tokens(element.attr("role")).any { it in NOTE_ROLES }

    private fun isHidden(element: Element): Boolean =
        element.hasAttr("hidden") || DISPLAY_NONE.containsMatchIn(element.attr("style"))

    /**
     * Un `<sup>` con un enlace y un número corto: la llamada de una nota que no lleva su `epub:type`. Lo
     * primero es la etiqueta: el texto de un elemento recorre todo lo que tiene debajo, y se pregunta por
     * cada elemento del capítulo.
     */
    private fun isNoteMark(element: Element): Boolean {
        if (element.normalName() != "sup" || element.selectFirst("a[href]") == null) return false
        val mark = element.text().trim()
        return mark.length <= MAX_NOTE_MARK && mark.none { it.isWhitespace() }
    }
}
