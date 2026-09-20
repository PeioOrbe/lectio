package app.lectio.data.ingest.text

import app.lectio.engine.ingest.DocMeta
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.LineRole
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.TextLine
import app.lectio.engine.ingest.TextRun
import org.commonmark.ext.front.matter.YamlFrontMatterExtension
import org.commonmark.ext.front.matter.YamlFrontMatterVisitor
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.Code
import org.commonmark.node.Document
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.ListBlock
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.Text
import org.commonmark.parser.Parser

/**
 * Markdown → [DocumentModel] (docs/05 §2.3) con commonmark-java, las tablas de GFM y el frontmatter
 * YAML. Se queda con la prosa y descarta lo demás:
 *
 * - **Títulos** (`#`…`######` y los subrayados) → líneas [LineRole.HEADING] con su nivel: dan
 *   nombre a los segmentos y no cuentan como palabras del cuerpo (docs/10 §65b).
 * - **Párrafos**, también los de citas y listas, que son prosa → líneas de cuerpo. El texto de los
 *   enlaces se queda, el énfasis pierde sus marcas, el código en línea conserva su texto, y las
 *   imágenes y las etiquetas HTML en línea desaparecen.
 * - **Fuera**: bloques de código (con valla o sangrados), tablas, HTML en bloque, separadores y el
 *   frontmatter, del que se toman `title`, `author` y `lang` para [DocMeta].
 * - **Notas** al estilo `[^1]`: las llamadas se quitan del texto (estropean el ORP como las voladas
 *   de un PDF, docs/05 §3.8) y cada definición `[^1]: …` pasa a una línea [LineRole.FOOTNOTE],
 *   `1 …`, que queda accesible sin leerse en la sesión (docs/10 §63b).
 *
 * Un párrafo no va en una sola línea: se parte donde el fichero tenía un salto (blando o duro, o
 * `<br>`) en líneas unidas por [LineBreak.SPACE], y la última termina el párrafo. Se compone
 * igual que una sola línea, pero así el limpiador de palabras cortadas (§3.4) ve los guiones de
 * final de línea de un Markdown cortado a mano, como en un TXT.
 *
 * El parser de commonmark es seguro entre hilos, así que hay uno solo.
 */
object MarkdownParser {
    private val parser: Parser = Parser.builder()
        .extensions(listOf(TablesExtension.create(), YamlFrontMatterExtension.create()))
        .build()

    fun parse(markdown: String): DocumentModel {
        val document = parser.parse(protectFootnoteDefinitions(markdown))
        val lines = Walker().also { it.block(document) }.lines
        val front = YamlFrontMatterVisitor.readData(document).mapKeys { it.key.lowercase() }
        return DocumentModel(
            pages = listOf(Page(index = 0, widthPt = 0f, heightPt = 0f, lines = lines)),
            meta = DocMeta(
                title = front.value("title"),
                author = front.value("author", "authors"),
                language = front.value("lang", "language"),
                hasGeometry = false,
            ),
        )
    }

    /**
     * Escapa el corchete de cada definición de nota que empieza línea (también dentro de una cita).
     * Sin la extensión de notas, commonmark lee `[^2]: Ibídem.` como la definición de un enlace:
     * la borraría del árbol y convertiría cada llamada `[^2]` en un enlace a «Ibídem.». Escapada,
     * queda como un párrafo que empieza por `[^2]:`, y [Walker] la reconoce.
     */
    private fun protectFootnoteDefinitions(markdown: String): String =
        DEFINITION_LINE.replace(markdown) { m -> m.groupValues[1] + "\\" + m.groupValues[2] }

    /** Recorre los bloques en orden y deja las líneas del documento en [lines]. */
    private class Walker {
        val lines = ArrayList<TextLine>()

        fun block(node: Node) {
            when (node) {
                is Heading -> heading(node)
                is Paragraph -> paragraph(node)
                is Document, is BlockQuote, is ListBlock, is ListItem -> children(node).forEach(::block)
                // código, tablas, HTML, separadores, frontmatter, definiciones de enlaces
                else -> Unit
            }
        }

        private fun heading(node: Heading) {
            val text = inlineLines(node).joinToString(" ") { render(it) }.trim()
            if (text.isNotEmpty()) {
                lines += line(text, LineRole.HEADING, LineBreak.PARAGRAPH, headingLevel = node.level)
            }
        }

        private fun paragraph(node: Paragraph) {
            val body = ArrayList<String>()
            val notes = ArrayList<StringBuilder>()
            for (pieces in inlineLines(node)) {
                val definition = FOOTNOTE_DEFINITION.find(pieces.joinToString("") { it.text })
                when {
                    definition != null -> notes += StringBuilder(definition.groupValues[1]).append(' ')
                        .append(render(dropChars(pieces, definition.value.length)))
                    notes.isNotEmpty() -> notes.last().append(' ').append(render(pieces))
                    else -> body += render(pieces)
                }
            }
            // sin espacios en los extremos: lo que quede tras quitar una imagen no debe tapar un guion final
            val kept = body.map { it.trim() }.filter { it.isNotEmpty() }
            kept.forEachIndexed { i, text ->
                lines += line(text, LineRole.BODY, if (i == kept.lastIndex) LineBreak.PARAGRAPH else LineBreak.SPACE)
            }
            notes.forEach { lines += line(it.toString().trim(), LineRole.FOOTNOTE, LineBreak.PARAGRAPH) }
        }

        private fun line(
            text: String,
            role: LineRole,
            breakAfter: LineBreak,
            headingLevel: Int = 0,
        ) = TextLine(listOf(TextRun(text)), role = role, breakAfter = breakAfter, headingLevel = headingLevel)
    }

    /** Un trozo de texto de una línea; el código en línea se distingue porque las llamadas de nota no se le quitan. */
    private class Piece(
        val text: String,
        val code: Boolean,
    )

    /** El texto de los hijos de [node], partido en líneas donde el fichero tenía un salto. */
    private fun inlineLines(node: Node): List<List<Piece>> {
        val out = mutableListOf(mutableListOf<Piece>())
        fun visit(n: Node) {
            when (n) {
                is Text -> out.last() += Piece(n.literal, code = false)
                is Code -> out.last() += Piece(n.literal, code = true)
                is SoftLineBreak, is HardLineBreak -> out += mutableListOf<Piece>()
                is HtmlInline -> if (LINE_BREAK_TAG.matches(n.literal)) out += mutableListOf<Piece>()
                is Image -> Unit
                // énfasis, enlaces y lo que traiga una extensión: cuenta su texto
                else -> children(n).forEach(::visit)
            }
        }
        children(node).forEach(::visit)
        return out
    }

    /** Las piezas unidas, sin las llamadas de nota fuera del código. */
    private fun render(pieces: List<Piece>): String =
        pieces.joinToString("") { if (it.code) it.text else FOOTNOTE_REFERENCE.replace(it.text, "") }

    /** [pieces] sin sus primeros [count] caracteres. */
    private fun dropChars(
        pieces: List<Piece>,
        count: Int,
    ): List<Piece> {
        var left = count
        val out = ArrayList<Piece>()
        for (p in pieces) {
            when {
                left >= p.text.length -> left -= p.text.length
                left > 0 -> {
                    out += Piece(p.text.substring(left), p.code)
                    left = 0
                }
                else -> out += p
            }
        }
        return out
    }

    private fun children(node: Node): Sequence<Node> = generateSequence(node.firstChild) { it.next }

    /** El primer valor no vacío de la primera clave que lo tenga; una lista se une con comas. */
    private fun Map<String, List<String>>.value(vararg keys: String): String? = keys.firstNotNullOfOrNull { key ->
        this[key].orEmpty().map(::unquote).filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }

    private fun unquote(value: String): String {
        val v = value.trim()
        val quoted = v.length >= 2 && v.first() == v.last() && v.first() in QUOTES
        return if (quoted) v.substring(1, v.length - 1).trim() else v
    }

    private const val QUOTES = "\"'"

    /** Una definición de nota al principio de una línea del fichero, con el prefijo de cita si lo hay. */
    private val DEFINITION_LINE = Regex("^( {0,3}(?:>[ \\t]?)*)(\\[\\^[^\\]\\s]+\\]:)", RegexOption.MULTILINE)

    /** Una definición de nota al principio de una línea de párrafo, ya sin el escape: `[^1]: `. */
    private val FOOTNOTE_DEFINITION = Regex("^\\[\\^([^\\]\\s]+)\\]:[ \\t]*")

    /**
     * Una llamada de nota: `[^1]`, `[^nota]`, con los espacios que la precedan. Sin ellos, `final [^1].`
     * dejaría `final .`, y ese punto suelto sería un ítem del RSVP (docs/04 §1) y le quitaría a «final»
     * el punto que cierra la frase.
     */
    private val FOOTNOTE_REFERENCE = Regex("[ \\t]*\\[\\^[^\\]\\s]+\\]")

    /** `<br>`, `<br/>`, `<br />`: un salto de línea escrito en HTML. */
    private val LINE_BREAK_TAG = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
}
