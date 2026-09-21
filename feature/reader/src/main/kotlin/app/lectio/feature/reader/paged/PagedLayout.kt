package app.lectio.feature.reader.paged

import androidx.compose.ui.text.TextLayoutResult
import app.lectio.engine.tokenizer.Token

/**
 * Un texto maquetado en páginas: la base del modo 5 (fijaciones guiadas, docs/07 §2.3) y del modo
 * 1 en sus dos variantes (docs/07 §2.4). Los tres presentan **texto real que no se mueve**; lo que
 * cambia entre ellos es qué se dibuja encima: nada, un resalte que avanza por el renglón, o una
 * zona de fijación.
 *
 * Que los tres compartan la misma maquetación no es comodidad, es la condición de docs/07 §2.3: con
 * una fijación por renglón y guía 0, el modo 5 **es** lectura convencional con marcapasos, y eso
 * solo es cierto si los renglones y las páginas son los mismos en los dos.
 *
 * Las páginas cambian sin animación (docs/10 §57b): el desplazamiento continuo mete una variable de
 * control motor que no se quiere medir. Una página son los renglones enteros que caben en
 * [pageHeightPx]; ninguno se parte entre dos.
 */
class PagedLayout(
    /** El texto entero, maquetado a la anchura de la columna. */
    val layout: TextLayoutResult,
    val pageHeightPx: Float,
) {
    private val firstLineOfPage: IntArray
    private val pageOfLine: IntArray

    init {
        val lines = layout.lineCount
        val pageOf = IntArray(lines)
        val firsts = ArrayList<Int>()
        var page = -1
        var top = 0f
        for (line in 0 until lines) {
            val bottom = layout.getLineBottom(line)
            // un renglón que no cabe en la página en curso abre otra; el primero de todos, siempre
            if (page < 0 || bottom - top > pageHeightPx) {
                page++
                firsts += line
                top = layout.getLineTop(line)
            }
            pageOf[line] = page
        }
        if (firsts.isEmpty()) firsts += 0
        firstLineOfPage = firsts.toIntArray()
        pageOfLine = pageOf
    }

    val pageCount: Int get() = firstLineOfPage.size

    fun pageOfLine(line: Int): Int = pageOfLine[line]

    /** Dónde empieza la página [page] en el texto maquetado: lo que se resta para dibujarla arriba. */
    fun pageTop(page: Int): Float = if (layout.lineCount == 0) 0f else layout.getLineTop(firstLineOfPage[page])

    /** Los renglones de la página [page]. */
    fun linesOf(page: Int): IntRange {
        val first = firstLineOfPage[page]
        val last = if (page + 1 < pageCount) firstLineOfPage[page + 1] - 1 else layout.lineCount - 1
        return first..last
    }

    /**
     * Los tokens de cada renglón, en orden: los que **empiezan** en él. La maquetación no pone guiones
     * de corte, pero sí puede partir una palabra —tras el guion de un compuesto, o una más ancha que la
     * columna—, y entonces el token es del renglón donde empieza; quien dibuje su zona la corta en el
     * borde de ese renglón. Los saltos de párrafo no caen en ninguno: son los huecos entre renglones.
     */
    fun tokenLines(tokens: List<Token>): List<IntRange> {
        val ranges = ArrayList<IntRange>(layout.lineCount)
        var line = -1
        var start = -1
        var end = -1
        for (t in tokens.indices) {
            if (tokens[t].kind == Token.Kind.PARAGRAPH_BREAK) continue
            val l = layout.getLineForOffset(tokens[t].start)
            if (l != line) {
                if (line >= 0) ranges += start..end
                line = l
                start = t
            }
            end = t
        }
        if (line >= 0) ranges += start..end
        return ranges
    }
}
