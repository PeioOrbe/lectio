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
 * Un título sí lo corta, y también un hueco entre las páginas elegidas ([pageGapAfter]): la
 * composición pone un fin de párrafo después de cada título, decida lo que decida la línea de
 * antes. [headingAfter] lo dice, para que nadie intente unir las dos líneas
 * que lo rodean (quitar el guion de «concen-» y dejar «tración» al otro lado de un título
 * rompería la palabra en dos).
 *
 * Desde la fase 11 también cortan el flujo un **cambio de escena** —en la línea siguiente de cuerpo o en
 * una apartada entre las dos— y un **cambio de bloque**, de prosa a cita o al revés: un tramo SCENE_BREAK
 * va al principio de un párrafo y un QUOTE cubre párrafos enteros, así que ni se juntan esos párrafos ni
 * se une una palabra a través de ellos. [boundaryAfter] lo dice todo junto.
 *
 * Las líneas de cuerpo en blanco están en el flujo: la composición las lee como fin de párrafo, y
 * cada limpiador decide qué hacer con ellas.
 *
 * Las notas al pie y la bibliografía tienen su propio flujo, que se pide con [of] y su papel: sus
 * líneas en orden, de página en página, sin el cuerpo ni los títulos, como las compone
 * [DocumentComposer]. Ahí un título no corta nada, porque la composición no pone fin de párrafo
 * en las notas ni en la bibliografía por un título: [headingAfter] es siempre false.
 */
internal class BodyFlow private constructor(
    private val doc: DocumentModel,
    private val pageAt: IntArray,
    private val lineAt: IntArray,
    private val headingAfter: BooleanArray,
    private val styleBreakAfter: BooleanArray,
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
     * Si la composición no puede unir la línea [i] con la siguiente de cuerpo: hay un título entre las dos
     * ([headingAfter]), un cambio de escena en la siguiente o en una línea apartada en medio, o la siguiente
     * es de otro bloque ([app.lectio.engine.ingest.LineBlock]). Es lo que miran la unión de palabras
     * cortadas (§3.4) y la reconstrucción de párrafos (§3.5).
     */
    fun boundaryAfter(i: Int): Boolean = headingAfter[i] || styleBreakAfter[i]

    /**
     * Si entre la línea [i] y la siguiente de cuerpo hay un **hueco de páginas**: no son la misma
     * página ni dos seguidas por su [Page.index]. Pasa con un rango con huecos (`12-18, 25`, docs/05
     * §5): la última línea de la 18 y la primera de la 25 no tienen nada que ver, así que ni se une su
     * palabra cortada (§3.4) ni se junta su párrafo (§3.5). Con la última línea del flujo, false.
     */
    fun pageGapAfter(i: Int): Boolean {
        if (i >= size - 1) return false
        val here = doc.pages[pageAt[i]].index
        val next = doc.pages[pageAt[i + 1]].index
        return next != here && next != here + 1
    }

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
        /**
         * El flujo de las líneas de [role] de [doc]: el del cuerpo si no se dice otro. [role] no puede
         * ser [LineRole.HEADING]: los títulos no forman un flujo, lo cortan.
         */
        fun of(
            doc: DocumentModel,
            role: LineRole = LineRole.BODY,
        ): BodyFlow {
            require(role != LineRole.HEADING) { "los títulos no forman un flujo" }
            val builder = Builder(doc, role)
            doc.pages.forEachIndexed { p, page ->
                page.lines.forEachIndexed { l, line -> builder.add(p, l, line) }
            }
            return builder.build()
        }
    }

    /** Recorre las líneas en orden y apunta las del flujo y lo que corta el paso a la siguiente. */
    private class Builder(
        private val doc: DocumentModel,
        private val role: LineRole,
    ) {
        private val pages = ArrayList<Int>()
        private val lines = ArrayList<Int>()
        private val headings = ArrayList<Boolean>()
        private val styleBreaks = ArrayList<Boolean>()

        /** Un cambio de escena en una línea apartada desde la última del flujo. */
        private var sceneBetween = false

        fun add(
            p: Int,
            l: Int,
            line: TextLine,
        ) {
            if (line.role == role) {
                // los títulos y los estilos solo cortan el cuerpo: las notas y la bibliografía se componen seguidas
                if (role == LineRole.BODY && pages.isNotEmpty()) {
                    val previous = doc.pages[pages.last()].lines[lines.last()]
                    styleBreaks[styleBreaks.lastIndex] =
                        sceneBetween ||
                        line.sceneBreakBefore ||
                        line.block != previous.block
                }
                pages += p
                lines += l
                headings += false
                styleBreaks += false
                sceneBetween = false
            } else {
                if (line.role == LineRole.HEADING && role == LineRole.BODY && headings.isNotEmpty()) {
                    headings[headings.lastIndex] = true
                }
                if (line.sceneBreakBefore) sceneBetween = true
            }
        }

        fun build(): BodyFlow = BodyFlow(
            doc,
            pages.toIntArray(),
            lines.toIntArray(),
            headings.toBooleanArray(),
            styleBreaks.toBooleanArray(),
        )
    }
}
