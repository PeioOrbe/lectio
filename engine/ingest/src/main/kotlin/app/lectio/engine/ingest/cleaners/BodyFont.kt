package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineRole
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.TextLine
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * La fuente del cuerpo de un documento: la referencia de los limpiadores que comparan tamaños y
 * huecos (docs/05 §3.6, §3.7 y §3.8). Una nota al pie es «menor que la modal», un título «mayor que
 * la modal» y está «aislado» si el hueco que tiene encima supera el interlineado.
 *
 * Se calcula sobre las líneas de cuerpo ([LineRole.BODY]) tal como están en ese punto de la cadena:
 * cada limpiador la vuelve a calcular, y lo que el anterior ya apartó (las notas) no la desvía.
 */
data class BodyFont(
    /**
     * Tamaño modal en puntos, ponderado por caracteres: cuenta cada letra o cifra de cada trozo,
     * así que una llamada volada o un título de tres palabras apenas pesan frente a una página de
     * prosa. 0 si no hay geometría o no hay cuerpo.
     */
    val size: Float,
    /** Interlineado modal de todo el documento: lo que vale en una página sin medida propia. */
    val leading: Float,
    /**
     * Interlineado modal de cada página, por [Page.index]. Falta la página que no tiene dos líneas
     * de cuerpo seguidas del tamaño modal: una página de títulos o de notas no tiene medida propia.
     */
    val pageLeadings: Map<Int, Float> = emptyMap(),
) {
    /** El interlineado de la página [pageIndex], o el del documento si ella no tiene medida. */
    fun leadingOn(pageIndex: Int): Float = pageLeadings[pageIndex] ?: leading

    /** Si [fontSize] es el tamaño del cuerpo, con la tolerancia de redondeo de [BUCKETS_PER_PT]. */
    fun isBodySize(fontSize: Float): Boolean = abs(fontSize - size) <= SIZE_TOLERANCE_PT

    companion object {
        /** Sin geometría: nada con qué comparar. */
        val NONE = BodyFont(size = 0f, leading = 0f)

        /**
         * Los tamaños y los huecos se agrupan de medio en medio punto: PdfBox da 10,98 y 11,02 para
         * la misma fuente según la matriz de la página, y así caen en la misma cubeta.
         */
        const val BUCKETS_PER_PT = 2

        private const val SIZE_TOLERANCE_PT = 0.5f

        /** Un hueco menor es la misma línea partida en dos (las dos columnas de un renglón). */
        private const val MIN_LEADING_PT = 0.5f

        /**
         * Un hueco de más de tres cuerpos es un salto de columna o de bloque, no un interlineado.
         * Sin tope, en una página con pocas líneas un par de saltos de párrafo podrían ganar la moda.
         */
        private const val MAX_LEADING_FACTOR = 3f

        /** Si ninguna página da un interlineado, el habitual de la tipografía: 1,2 cuerpos. */
        private const val DEFAULT_LEADING_FACTOR = 1.2f

        fun of(doc: DocumentModel): BodyFont {
            val sizeBucket = if (doc.meta.hasGeometry) mode(sizeWeights(doc)) else null
            return sizeBucket?.let { withLeadings(doc, it.toFloat() / BUCKETS_PER_PT) } ?: NONE
        }

        /** Letras y cifras de las líneas de cuerpo, por cubeta de tamaño. */
        private fun sizeWeights(doc: DocumentModel): Map<Int, Int> {
            val weights = HashMap<Int, Int>()
            for (line in doc.allLines().filter { it.role == LineRole.BODY }) {
                for (run in line.runs) {
                    val chars = run.text.count { it.isLetterOrDigit() }
                    if (chars > 0 && run.fontSize > 0f) weights.merge(bucket(run.fontSize), chars, Int::plus)
                }
            }
            return weights
        }

        /** La fuente de [size] con el interlineado modal de cada página y el del documento. */
        private fun withLeadings(
            doc: DocumentModel,
            size: Float,
        ): BodyFont {
            val all = HashMap<Int, Int>()
            val perPage = HashMap<Int, Float>()
            for (page in doc.pages) {
                val counts = leadingCounts(page, size)
                counts.forEach { (k, v) -> all.merge(k, v, Int::plus) }
                mode(counts)?.let { perPage[page.index] = it.toFloat() / BUCKETS_PER_PT }
            }
            val leading = mode(all)?.let { it.toFloat() / BUCKETS_PER_PT } ?: (size * DEFAULT_LEADING_FACTOR)
            return BodyFont(size, leading, perPage)
        }

        /** Los huecos entre líneas de cuerpo seguidas, del tamaño modal, que bajan en la página. */
        private fun leadingCounts(
            page: Page,
            size: Float,
        ): Map<Int, Int> {
            val counts = HashMap<Int, Int>()
            val body = page.lines.filter {
                it.role == LineRole.BODY && abs(it.fontSize - size) <= SIZE_TOLERANCE_PT && it.text.isNotBlank()
            }
            for ((a, b) in body.zipWithNext()) {
                val d = b.y - a.y
                if (d > MIN_LEADING_PT && d <= size * MAX_LEADING_FACTOR) counts.merge(bucket(d), 1, Int::plus)
            }
            return counts
        }

        private fun bucket(value: Float): Int = (value * BUCKETS_PER_PT).roundToInt()

        /** La clave de más peso; en empate, la menor, para que el resultado no dependa del orden. */
        private fun mode(weights: Map<Int, Int>): Int? =
            weights.entries.maxWithOrNull(compareBy<Map.Entry<Int, Int>> { it.value }.thenByDescending { it.key })?.key
    }
}

/** Palabras de una línea: grupos separados por espacios que tienen al menos una letra o cifra. */
internal fun wordCount(text: String): Int = text.split(WHITESPACE).count { w -> w.any { it.isLetterOrDigit() } }

/**
 * El hueco que la línea [index] de [lines] tiene encima: la distancia entre su línea base y la de
 * la anterior. null si no hay anterior en la página o si la anterior está más abajo, que es el
 * principio de una columna: en los dos casos la línea está arriba y cuenta como aislada.
 */
internal fun gapAbove(
    lines: List<TextLine>,
    index: Int,
): Float? {
    val prev = lines.getOrNull(index - 1) ?: return null
    val d = lines[index].y - prev.y
    return if (d < -SAME_ROW_PT) null else d
}

/** Dos líneas cuyas bases distan menos que esto están en el mismo renglón. */
private const val SAME_ROW_PT = 1f

private val WHITESPACE = Regex("\\s+")
