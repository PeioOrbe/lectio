package app.lectio.data.ingest.pdf

import app.lectio.engine.ingest.TextLine
import app.lectio.engine.ingest.TextRun
import kotlin.math.abs
import kotlin.math.max

/**
 * Un glifo tal como lo entrega PdfBox, ya con las medidas del modelo (docs/05 §1): coordenadas en
 * puntos desde la esquina superior izquierda y [y] en la línea base.
 */
internal data class Glyph(
    val text: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val fontSize: Float,
    val fontName: String?,
    val isBold: Boolean,
) {
    val isBlank: Boolean get() = text.isBlank()
}

/** Lo que PdfBox da de un renglón, en orden de x: glifos y los huecos que él tomó por espacio. */
internal sealed interface RawItem {
    data class Char(val glyph: Glyph) : RawItem

    /**
     * Un espacio que no está en el PDF como glifo: PdfBox lo deduce de un hueco entre dos glifos.
     * Es lo normal en los PDF de LaTeX, que colocan cada palabra por su cuenta.
     */
    data object WordSeparator : RawItem
}

/**
 * Convierte un renglón de PdfBox en [TextLine] y [TextRun] (docs/05 §1).
 *
 * - **La línea se parte** donde entre dos glifos visibles hay un hueco de
 *   [PdfExtractorConfig.lineGapFactor] cuerpos o más: el corredor entre dos columnas. PdfBox junta
 *   en un mismo renglón todo lo que comparte línea base, las dos columnas incluidas.
 * - **El trozo se parte** donde cambia la fuente, la negrita, el tamaño o la línea base: así una
 *   llamada de nota volada queda en su propio trozo, con su tamaño y su altura.
 * - **Los espacios nunca abren un trozo**: se quedan al final del trozo anterior. Una línea no
 *   empieza ni termina en espacio: el blanco se guarda hasta que llega el siguiente glifo visible
 *   de la misma línea, y se descarta si no llega. Así da igual que el PDF escriba o no un espacio
 *   al final de cada renglón, y el separador que PdfBox deduce en el corredor entre dos columnas
 *   no se queda pegado a la línea de la izquierda. Las medidas de un trozo son las de sus glifos
 *   visibles.
 * - **Los espacios del PDF se copian; los deducidos no se suman**: un espacio que PdfBox deduce de
 *   un hueco no se añade a otro blanco, esté antes o después, y los glifos de espacio del PDF
 *   quedan tal cual (dos seguidos son dos).
 */
internal class LineAssembler(private val config: PdfExtractorConfig = PdfExtractorConfig()) {
    fun assemble(items: List<RawItem>): List<TextLine> {
        val state = State()
        for (item in items) {
            when (item) {
                RawItem.WordSeparator -> state.separator()
                is RawItem.Char -> if (item.glyph.isBlank) state.blank(item.glyph.text) else state.add(item.glyph)
            }
        }
        state.closeLine()
        return state.lines
    }

    private inner class State {
        val lines = ArrayList<TextLine>()
        private val runs = ArrayList<TextRun>()
        private var run: RunBuilder? = null
        private var previous: Glyph? = null

        /** El blanco que espera al siguiente glifo visible de la línea. */
        private val pendingBlank = StringBuilder()

        /** [pendingBlank] es solo el espacio que dedujo PdfBox, sin ningún glifo de espacio del PDF. */
        private var deducedOnly = false

        /**
         * Un espacio que es un glifo del PDF: se copia tal cual (la normalización de §3.1 lo unifica).
         * Si antes había un espacio deducido, lo sustituye: PdfBox deduce uno cuando el kerning abre
         * hueco antes de un glifo de espacio (`[(palabra) -300 ( siguiente)] TJ`), y es el mismo.
         */
        fun blank(text: String) {
            if (run == null) return
            if (deducedOnly) pendingBlank.clear()
            deducedOnly = false
            pendingBlank.append(text)
        }

        /** Un espacio deducido por PdfBox: uno normal, y nunca junto a otro blanco. */
        fun separator() {
            if (run != null && pendingBlank.isEmpty()) {
                pendingBlank.append(' ')
                deducedOnly = true
            }
        }

        fun add(glyph: Glyph) {
            val last = previous
            if (last != null && isColumnGap(last, glyph)) closeLine()
            run?.append(pendingBlank)
            pendingBlank.clear()
            deducedOnly = false
            val current = run
            if (current != null && current.accepts(glyph)) {
                current.add(glyph)
            } else {
                current?.let { runs += it.build() }
                run = RunBuilder(glyph)
            }
            previous = glyph
        }

        fun closeLine() {
            run?.let { runs += it.build() }
            run = null
            previous = null
            pendingBlank.clear()
            deducedOnly = false
            if (runs.isNotEmpty()) lines += TextLine(runs.toList())
            runs.clear()
        }
    }

    private fun isColumnGap(
        left: Glyph,
        right: Glyph,
    ): Boolean = right.x - (left.x + left.width) >= config.lineGapFactor * max(left.fontSize, right.fontSize)

    private inner class RunBuilder(private val first: Glyph) {
        private val text = StringBuilder(first.text)
        private var right = first.x + first.width
        private var height = first.height

        fun accepts(glyph: Glyph): Boolean = glyph.fontName == first.fontName &&
            glyph.isBold == first.isBold &&
            abs(glyph.fontSize - first.fontSize) <= config.fontSizeTolerancePt &&
            abs(glyph.y - first.y) <= config.baselineShiftFactor * max(glyph.fontSize, first.fontSize)

        fun add(glyph: Glyph) {
            text.append(glyph.text)
            right = max(right, glyph.x + glyph.width)
            height = max(height, glyph.height)
        }

        fun append(blank: CharSequence) {
            text.append(blank)
        }

        fun build(): TextRun = TextRun(
            text = text.toString(),
            x = first.x,
            y = first.y,
            width = right - first.x,
            height = height,
            fontSize = first.fontSize,
            fontName = first.fontName,
            isBold = first.isBold,
        )
    }
}
