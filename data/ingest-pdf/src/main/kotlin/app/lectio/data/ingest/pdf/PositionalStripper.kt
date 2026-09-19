package app.lectio.data.ingest.pdf

import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.TextLine
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.Writer
import java.util.IdentityHashMap
import kotlin.math.abs

/**
 * El `PDFTextStripper` de PdfBox con posiciones (docs/05 §2.1): en lugar de escribir texto, recoge
 * los glifos de cada renglón y los convierte en líneas y trozos con [LineAssembler].
 *
 * Se apoya en PdfBox para lo difícil: ordenar los glifos por posición (`sortByPosition`), agrupar
 * los que comparten línea base, fundir los diacríticos sueltos y descartar el texto duplicado de
 * las falsas negritas. De cada glifo toma `xDirAdj` y `yDirAdj` (la línea base, medida desde
 * arriba), su ancho y su alto.
 *
 * **Tamaño de la fuente.** No es `fontSizeInPt`: en PdfBox 2.0 ese valor es un entero truncado
 * (10,5 pt da 10) que además ignora la matriz de transformación de la página. Se usa la escala
 * vertical de la matriz de renderizado del glifo (`yScale`), que es el cuerpo real en puntos; solo
 * si vale 0 se recurre a `fontSizeInPt`.
 *
 * **Nombre y negrita.** El nombre pierde el prefijo de subconjunto (`ABCDEF+Minion-Bold` →
 * `Minion-Bold`), que cambia de un subconjunto a otro de la misma fuente. Es negrita si el nombre
 * dice Bold, Black, Heavy, Semibold o Demi, si el descriptor declara un peso de 600 o más, o si
 * lleva `ForceBold`.
 *
 * No es seguro entre hilos: cada extracción crea el suyo.
 */
internal class PositionalStripper(config: PdfExtractorConfig = PdfExtractorConfig()) : PDFTextStripper() {
    private val assembler = LineAssembler(config)
    private val pending = ArrayList<RawItem>()
    private val lines = ArrayList<TextLine>()
    private val styles = IdentityHashMap<PDFont?, FontStyle>()

    init {
        sortByPosition = true
    }

    /** La página [index] (desde 0) de [document], con su índice original y sus medidas. */
    fun page(
        document: PDDocument,
        index: Int,
    ): Page {
        pending.clear()
        lines.clear()
        setStartPage(index + 1)
        setEndPage(index + 1)
        writeText(document, DiscardingWriter)
        flushLine()
        val pdPage = document.getPage(index)
        val box = pdPage.cropBox
        // Con la página girada un cuarto de vuelta, el texto que se lee derecho tiene el ancho y el
        // alto cambiados: xDirAdj y yDirAdj se miden en ese marco.
        val quarterTurn = Math.floorMod(pdPage.rotation, HALF_TURN) != 0
        return Page(
            index = index,
            widthPt = if (quarterTurn) box.height else box.width,
            heightPt = if (quarterTurn) box.width else box.height,
            lines = lines.toList(),
        )
    }

    override fun writeString(
        text: String,
        textPositions: List<TextPosition>,
    ) {
        for (position in textPositions) {
            val unicode = position.unicode ?: continue
            pending += RawItem.Char(glyphOf(position, unicode))
        }
    }

    override fun writeWordSeparator() {
        pending += RawItem.WordSeparator
    }

    override fun writeLineSeparator() {
        flushLine()
    }

    /** Un artículo (hilo de lectura) termina sin separador de línea: su último renglón se cierra aquí. */
    override fun endArticle() {
        super.endArticle()
        flushLine()
    }

    private fun flushLine() {
        if (pending.isEmpty()) return
        lines += assembler.assemble(pending)
        pending.clear()
    }

    private fun glyphOf(
        position: TextPosition,
        unicode: String,
    ): Glyph {
        val style = styles.getOrPut(position.font) { FontStyle.of(position.font) }
        val scale = abs(position.yScale)
        return Glyph(
            text = unicode,
            x = position.xDirAdj,
            y = position.yDirAdj,
            width = position.widthDirAdj,
            height = position.heightDir,
            fontSize = if (scale > 0f) scale else position.fontSizeInPt,
            fontName = style.name,
            isBold = style.isBold,
        )
    }

    private data class FontStyle(
        val name: String?,
        val isBold: Boolean,
    ) {
        companion object {
            private val SUBSET_PREFIX = Regex("^[A-Z]{6}\\+")
            private val BOLD_NAME = Regex("bold|black|heavy|demi", RegexOption.IGNORE_CASE)
            private const val BOLD_WEIGHT = 600f

            fun of(font: PDFont?): FontStyle {
                if (font == null) return FontStyle(name = null, isBold = false)
                val descriptor = font.fontDescriptor
                val name = (font.name ?: descriptor?.fontName)?.replace(SUBSET_PREFIX, "")
                val bold = name?.contains(BOLD_NAME) == true ||
                    (descriptor != null && (descriptor.fontWeight >= BOLD_WEIGHT || descriptor.isForceBold))
                return FontStyle(name, bold)
            }
        }
    }

    /** PdfBox escribe el texto plano además de llamar a los ganchos: aquí no se necesita. */
    private object DiscardingWriter : Writer() {
        override fun write(
            cbuf: CharArray,
            off: Int,
            len: Int,
        ) = Unit

        override fun flush() = Unit

        override fun close() = Unit
    }

    private companion object {
        const val HALF_TURN = 180
    }
}
