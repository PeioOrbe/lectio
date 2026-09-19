package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.DocumentComposer
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineRole
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.TextLine

/**
 * El flujo del cuerpo: las líneas [LineRole.BODY] en el orden en que se leen, de página en
 * página, saltándose las demás. Es lo que recorren la unión de palabras cortadas (docs/05 §3.4) y
 * la reconstrucción de párrafos (§3.5), que deciden cómo se une cada línea de cuerpo con **la
 * siguiente de cuerpo**, no con la siguiente del documento: una nota al pie o una línea de
 * bibliografía entre el final de una página y el principio de la siguiente no corta el flujo,
 * igual que en la composición ([DocumentComposer]).
 *
 * Un título sí lo corta: la composición pone un fin de párrafo después de cada título, decida lo
 * que decida la línea de antes. [headingAfter] lo dice, para que nadie intente unir las dos líneas
 * que lo rodean (quitar el guion de «concen-» y dejar «tración» al otro lado de un título
 * rompería la palabra en dos).
 *
 * Las líneas de cuerpo en blanco están en el flujo: la composición las lee como fin de párrafo, y
 * cada limpiador decide qué hacer con ellas.
 */
internal class BodyFlow private constructor(
    private val doc: DocumentModel,
    private val pageAt: IntArray,
    private val lineAt: IntArray,
    private val headingAfter: BooleanArray,
) {
    /** Cuántas líneas de cuerpo hay. */
    val size: Int get() = pageAt.size

    /** La línea [i] del flujo. */
    fun line(i: Int): TextLine = doc.pages[pageAt[i]].lines[lineAt[i]]

    /** La página donde está la línea [i]. */
    fun page(i: Int): Page = doc.pages[pageAt[i]]

    /** La posición de esa página en [DocumentModel.pages], que no es su [Page.index] si hay rango. */
    fun pagePosition(i: Int): Int = pageAt[i]

    /** Si entre la línea [i] y la siguiente de cuerpo hay un título, o si detrás de [i] solo quedan títulos. */
    fun headingAfter(i: Int): Boolean = headingAfter[i]

    /**
     * El documento con cada línea del flujo sustituida por lo que devuelve [transform], que se
     * llama una vez por línea y en orden. Las líneas que no son de cuerpo, y las páginas donde
     * [transform] no cambió nada, se quedan como estaban (la misma instancia).
     */
    fun rewrite(transform: (index: Int, line: TextLine) -> TextLine): DocumentModel {
        val edited = arrayOfNulls<MutableList<TextLine>>(doc.pages.size)
        for (i in 0 until size) {
            val old = line(i)
            val new = transform(i, old)
            if (new !== old) {
                val lines = edited[pageAt[i]] ?: doc.pages[pageAt[i]].lines.toMutableList()
                lines[lineAt[i]] = new
                edited[pageAt[i]] = lines
            }
        }
        return if (edited.all { it == null }) {
            doc
        } else {
            doc.copy(pages = doc.pages.mapIndexed { p, page -> edited[p]?.let { page.copy(lines = it) } ?: page })
        }
    }

    companion object {
        fun of(doc: DocumentModel): BodyFlow {
            val pages = ArrayList<Int>()
            val lines = ArrayList<Int>()
            val headings = ArrayList<Boolean>()
            doc.pages.forEachIndexed { p, page ->
                page.lines.forEachIndexed { l, line ->
                    when (line.role) {
                        LineRole.BODY -> {
                            pages += p
                            lines += l
                            headings += false
                        }
                        LineRole.HEADING -> if (headings.isNotEmpty()) headings[headings.lastIndex] = true
                        LineRole.FOOTNOTE, LineRole.BIBLIOGRAPHY -> Unit
                    }
                }
            }
            return BodyFlow(doc, pages.toIntArray(), lines.toIntArray(), headings.toBooleanArray())
        }
    }
}
