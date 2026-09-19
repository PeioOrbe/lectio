package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.DocumentComposer
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.TextLine
import app.lectio.engine.ingest.testing.Docs
import app.lectio.engine.ingest.testing.Docs.line
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.map

/**
 * Páginas de prosa española compuestas como las de un libro, para los tests de propiedad de los
 * limpiadores: el texto de [SpanishText] partido en renglones de la página A5 de [Docs], con
 * sangría de 1 em al empezar cada párrafo, los renglones llenos justificados (todo el ancho de la
 * columna) y el último de cada párrafo con su ancho natural.
 */
internal object ProsePages {
    /** Lo que cabe en la página de [Docs] entre la primera línea base y el pie. */
    const val MAX_LINES = 34

    /** Un bloque de la página: un párrafo o un título con su fuente. */
    sealed interface Block

    data class Paragraph(
        val text: String,
    ) : Block

    data class Title(
        val text: String,
        val fontSize: Float = Docs.BODY_SIZE,
        val bold: Boolean = false,
    ) : Block

    /**
     * Compone [blocks] en una columna que empieza en [x] y mide [width]. Un título lleva dos
     * interlineados de hueco encima y debajo; los párrafos van seguidos, sin hueco. Para en
     * [maxLines] renglones.
     */
    fun column(
        blocks: List<Block>,
        x: Float = Docs.LEFT,
        width: Float = Docs.COLUMN_WIDTH,
        maxLines: Int = MAX_LINES,
    ): List<TextLine> {
        val out = ArrayList<TextLine>()
        var y = Docs.FIRST_BASELINE
        for (block in blocks) {
            when (block) {
                is Title -> {
                    if (out.isNotEmpty()) y += Docs.LEADING
                    out += line(block.text, x = x, y = y, fontSize = block.fontSize, bold = block.bold)
                    y += 2 * Docs.LEADING
                }
                is Paragraph -> {
                    out += paragraph(block.text, x, width, y)
                    y = out.last().y + Docs.LEADING
                }
            }
            if (out.size >= maxLines) break
        }
        return out.take(maxLines)
    }

    /** Los renglones de un párrafo desde la línea base [top]: sangría de 1 em en el primero. */
    private fun paragraph(
        text: String,
        x: Float,
        width: Float,
        top: Float,
    ): List<TextLine> = rows(text, width).mapIndexed { i, (row, full) ->
        val indent = if (i == 0) Docs.BODY_SIZE else 0f
        val w = if (full) width - indent else row.length * Docs.CHAR_WIDTH
        line(row, x = x + indent, y = top + i * Docs.LEADING, width = w)
    }

    /** Los párrafos de [text], cada uno un [Paragraph]. */
    fun paragraphs(text: String): List<Block> =
        text.lines().map(DocumentComposer::tidy).filter { it.isNotEmpty() }.map { Paragraph(it) }

    /** Los renglones de un párrafo, y si cada uno va lleno (justificado) o es el último. */
    private fun rows(
        paragraph: String,
        width: Float,
    ): List<Pair<String, Boolean>> {
        val out = ArrayList<Pair<String, Boolean>>()
        val sb = StringBuilder()
        var capacity = ((width - Docs.BODY_SIZE) / Docs.CHAR_WIDTH).toInt()
        for (word in paragraph.split(' ')) {
            if (sb.isNotEmpty() && sb.length + 1 + word.length > capacity) {
                out += sb.toString() to true
                sb.clear()
                capacity = (width / Docs.CHAR_WIDTH).toInt()
            }
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(word)
        }
        if (sb.isNotEmpty()) out += sb.toString() to false
        return out
    }

    fun page(
        index: Int,
        lines: List<TextLine>,
    ): Page = Page(index, Docs.PAGE_WIDTH, Docs.PAGE_HEIGHT, lines)

    /** Una columna a lo ancho de la página. */
    val singleColumn: Arb<Page> = SpanishText.text(minWords = 80, maxWords = 400).map {
        page(0, column(paragraphs(it)))
    }

    /** Las dos columnas de la página A5: 150 pt cada una, con 20 pt de hueco. */
    const val HALF_WIDTH = 150f
    const val RIGHT_X = 220f

    /**
     * Una página a dos columnas en el orden en que la entrega un extractor que ordena por posición
     * (renglón a renglón, de izquierda a derecha), con el orden de lectura esperado.
     */
    val twoColumns: Arb<Pair<Page, List<TextLine>>> = Arb.bind(
        SpanishText.text(minWords = 60, maxWords = 220),
        SpanishText.text(minWords = 60, maxWords = 220),
    ) { a, b ->
        val left = column(paragraphs(a), width = HALF_WIDTH)
        val right = column(paragraphs(b), x = RIGHT_X, width = HALF_WIDTH)
        page(0, (left + right).sortedWith(compareBy({ it.y }, { it.x }))) to left + right
    }
}
