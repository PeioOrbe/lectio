package app.lectio.engine.ingest

import app.lectio.core.model.StyleSpan
import app.lectio.core.model.StyledHeading
import app.lectio.core.model.TextStyles

/**
 * Lo que queda de unos estilos al pasarlos de un cuerpo a otro: [styles], ya sobre el cuerpo nuevo, y los
 * tramos ([TextStyles.spans], cambios de escena incluidos) que se perdieron, en dos cifras que no se solapan
 * porque la revisión dice cada una con su causa (G599):
 *
 * - [lostSpans], los que caían en un párrafo que cambió o se quitó: alguno de sus párrafos ya no está en el
 *   cuerpo nuevo.
 * - [lostByCap], los que se perdieron solo porque la edición era demasiado grande para emparejar los
 *   párrafos (`StyleRemap`, el tope de combinaciones): todos sus párrafos siguen en el cuerpo nuevo con el
 *   mismo texto, y no se sabe si se tocaron. Decir que venían «de los párrafos que editaste» sería falso
 *   (revisión de la capa B, B21 y B27).
 */
data class RemapResult(
    val styles: TextStyles,
    val lostSpans: Int,
    val lostByCap: Int = 0,
)

/**
 * Recoloca los estilos de un texto cuando su cuerpo cambia en la revisión (fase 11, G599): el editor de
 * texto plano (docs/05 §4) no conoce la cursiva, y lo que el usuario escribe es otro cuerpo con otros
 * offsets.
 *
 * Se hace **por párrafos**, que es lo único que se puede afirmar sin adivinar: los párrafos idénticos en
 * los dos cuerpos, en el mismo orden, conservan sus tramos y sus títulos, desplazados a donde están ahora;
 * los de un párrafo que cambió —aunque sea una letra— se pierden, porque dentro de un párrafo editado no
 * se sabe qué palabras siguen siendo las que estaban en cursiva. Un tramo que cruza varios párrafos se
 * conserva solo si todos siguen intactos y seguidos.
 *
 * Qué párrafo es cuál lo decide la subsecuencia común más larga de los dos, tras quitar lo que coincide al
 * principio y al final, que en una corrección es casi todo. Si lo que queda en medio es enorme (más de
 * [MAX_CELLS] combinaciones), no se empareja y sus tramos se pierden: un emparejamiento a ciegas sería peor
 * que decirlo. El tope se alcanza de verdad: el editor de la revisión admite unos 60.000 caracteres, que en
 * un poemario con un párrafo por verso son más de mil párrafos, y basta con tocar el primero y el último.
 * Por eso lo que se pierde así se cuenta aparte ([RemapResult.lostByCap]) cuando sus párrafos siguen en el
 * cuerpo nuevo con el mismo texto: no se puede achacar a la edición.
 *
 * Lo que está al final del cuerpo viejo —un título sin cuerpo detrás— sigue al final del nuevo. Los títulos
 * de un párrafo cambiado también se pierden, y **no se cuentan** en [RemapResult.lostSpans]: tras una
 * edición, los títulos que valen son los que el editor escribió (`EditableText.parse`), y quien recoloca
 * los toma de ahí.
 */
object StyleRemap {
    /** Las combinaciones de párrafos que se comparan como mucho: una tabla de 4 MB. */
    private const val MAX_CELLS = 1_000_000L

    fun remap(
        styles: TextStyles,
        before: String,
        after: String,
    ): RemapResult = remap(styles, before, after, MAX_CELLS)

    internal fun remap(
        styles: TextStyles,
        before: String,
        after: String,
        maxCells: Long,
    ): RemapResult {
        if (before == after) return RemapResult(styles, lostSpans = 0)
        val mover = Mover(Paragraphs(before), Paragraphs(after), before.length, after.length, maxCells)
        val spans = ArrayList<StyleSpan>(styles.spans.size)
        var byCap = 0
        for (span in styles.spans) {
            val moved = mover.span(span)
            when {
                moved != null -> spans += moved
                mover.lostByCap(span) -> byCap++
            }
        }
        val headings = styles.headings.mapNotNull { mover.heading(it) }
        return RemapResult(
            TextStyles(spans, headings),
            lostSpans = styles.spans.size - spans.size - byCap,
            lostByCap = byCap,
        )
    }

    /** Lleva offsets del cuerpo viejo al nuevo por los párrafos emparejados. */
    private class Mover(
        private val old: Paragraphs,
        private val new: Paragraphs,
        private val oldLength: Int,
        private val newLength: Int,
        maxCells: Long,
    ) {
        private val match = ParagraphMatch.of(old, new, maxCells)

        /**
         * Si [span], que no se pudo llevar, se perdió solo por el tope: alguno de sus párrafos se quedó sin
         * mirar aunque su texto sigue en el tramo nuevo, y ninguno consta como cambiado —los demás están
         * emparejados o en el mismo caso—.
         */
        fun lostByCap(span: StyleSpan): Boolean {
            val paragraphs = paragraphsOf(span) ?: return false
            return paragraphs.any { match.unplaced(it) } && paragraphs.all { match[it] >= 0 || match.unplaced(it) }
        }

        /** Los párrafos del cuerpo viejo que toca [span], o null si no cae dentro de ninguno. */
        private fun paragraphsOf(span: StyleSpan): IntRange? {
            val from = old.indexAt(span.start)
            val ok = from >= 0 && span.start < oldLength && span.end <= oldLength
            return if (ok) from..old.indexAt(if (span.end > span.start) span.end - 1 else span.start) else null
        }

        fun span(span: StyleSpan): StyleSpan? {
            val shift = when {
                span.end > oldLength -> null
                span.start == oldLength -> newLength - oldLength
                else -> shiftOf(span.start, if (span.end > span.start) span.end - 1 else span.start)
            }
            return shift?.let { span.copy(start = span.start + it, end = span.end + it) }
        }

        fun heading(heading: StyledHeading): StyledHeading? {
            val shift = when {
                heading.bodyOffset > oldLength -> null
                heading.bodyOffset == oldLength -> newLength - oldLength
                else -> shiftOf(heading.bodyOffset, heading.bodyOffset)
            }
            return shift?.let { heading.copy(bodyOffset = heading.bodyOffset + it) }
        }

        /**
         * Cuánto se mueve lo que va de [first] a [last] (las dos incluidas) si todos sus párrafos siguen
         * intactos y seguidos en el cuerpo nuevo; null si no.
         */
        private fun shiftOf(
            first: Int,
            last: Int,
        ): Int? {
            val from = old.indexAt(first)
            val to = old.indexAt(last)
            // intactos y seguidos: el párrafo k va al que sigue, en el nuevo, al que le tocó al primero
            val intact = from >= 0 && match[from] >= 0 && (from..to).all { k -> match[k] == match[from] + (k - from) }
            return if (intact) new.start(match[from]) - old.start(from) else null
        }
    }
}

/**
 * Qué párrafo del cuerpo nuevo es cada uno del viejo ([get]): el que tiene su mismo texto según la
 * subsecuencia común más larga, o -1 si cambió, se quitó o no se miró. [unplaced] dice cuáles no se miraron
 * por el tope aunque su texto sigue en el tramo nuevo: de esos no se sabe si cambiaron.
 */
internal class ParagraphMatching(
    private val match: IntArray,
    private val unplaced: BooleanArray,
) {
    operator fun get(k: Int): Int = match[k]

    fun unplaced(k: Int): Boolean = unplaced[k]
}

/** Empareja los párrafos de dos cuerpos ([ParagraphMatching]). */
internal object ParagraphMatch {
    fun of(
        old: Paragraphs,
        new: Paragraphs,
        maxCells: Long,
    ): ParagraphMatching {
        // cada texto distinto, un número: comparar párrafos es comparar enteros
        val ids = HashMap<String, Int>()
        val a = IntArray(old.size) { ids.getOrPut(old.text(it)) { ids.size } }
        val b = IntArray(new.size) { ids.getOrPut(new.text(it)) { ids.size } }
        val match = IntArray(a.size) { -1 }
        var prefix = 0
        while (prefix < a.size && prefix < b.size && a[prefix] == b[prefix]) {
            match[prefix] = prefix
            prefix++
        }
        var suffix = 0
        while (suffix < minOf(a.size, b.size) - prefix && a[a.lastIndex - suffix] == b[b.lastIndex - suffix]) {
            match[a.lastIndex - suffix] = b.lastIndex - suffix
            suffix++
        }
        val middle = Middle(a, b, start = prefix, n = a.size - suffix - prefix, m = b.size - suffix - prefix)
        val unplaced = BooleanArray(a.size)
        val fits = (middle.n + 1).toLong() * (middle.m + 1) <= maxCells
        if (fits) middle.matchInto(match) else middle.markUnplaced(unplaced)
        return ParagraphMatching(match, unplaced)
    }

    /**
     * El tramo de en medio, `a[start, start + n)` frente a `b[start, start + m)`: los dos empiezan donde
     * acaba lo común del principio, que mide lo mismo en los dos.
     */
    private class Middle(
        private val a: IntArray,
        private val b: IntArray,
        private val start: Int,
        val n: Int,
        val m: Int,
    ) {
        /** La subsecuencia común más larga, por la tabla de sufijos de siempre. */
        fun matchInto(match: IntArray) {
            if (n == 0 || m == 0) return
            val width = m + 1
            // lcs[i * width + j]: la más larga entre a[i..] y b[j..] del tramo
            val lcs = IntArray((n + 1) * width)
            for (i in n - 1 downTo 0) {
                for (j in m - 1 downTo 0) {
                    lcs[i * width + j] = if (same(i, j)) {
                        lcs[(i + 1) * width + j + 1] + 1
                    } else {
                        maxOf(lcs[(i + 1) * width + j], lcs[i * width + j + 1])
                    }
                }
            }
            var i = 0
            var j = 0
            while (i < n && j < m) {
                when {
                    same(i, j) -> {
                        match[start + i] = start + j
                        i++
                        j++
                    }
                    lcs[(i + 1) * width + j] >= lcs[i * width + j + 1] -> i++
                    else -> j++
                }
            }
        }

        /**
         * Sin emparejar, por el tope: marca los párrafos del tramo viejo cuyo texto sale en el tramo nuevo, que
         * pueden seguir intactos. Es lineal: un conjunto con los textos del tramo nuevo.
         */
        fun markUnplaced(unplaced: BooleanArray) {
            val inNew = HashSet<Int>(m)
            for (j in 0 until m) inNew += b[start + j]
            for (i in 0 until n) if (a[start + i] in inNew) unplaced[start + i] = true
        }

        private fun same(
            i: Int,
            j: Int,
        ): Boolean = a[start + i] == b[start + j]
    }
}
