package app.lectio.data.ingest.pdf

import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.TextLine
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.Writer
import java.util.IdentityHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Una página extraída. Si PdfBox no pudo leerla, sale sin líneas y [failure] dice por qué: el resto
 * del documento no se pierde por ella.
 */
internal data class StrippedPage(
    val page: Page,
    val failure: String? = null,
)

/**
 * El `PDFTextStripper` de PdfBox con posiciones (docs/05 §2.1): en lugar de escribir texto, recoge
 * los glifos de cada renglón y los convierte en líneas y trozos con [LineAssembler].
 *
 * Se apoya en PdfBox para lo difícil: ordenar los glifos por posición (`sortByPosition`), agrupar
 * los que comparten línea base, fundir los diacríticos sueltos y descartar el texto duplicado de
 * las falsas negritas. De cada glifo toma `xDirAdj` y `yDirAdj` (la línea base, medida desde
 * arriba), su ancho y su alto.
 *
 * **Una sola pasada.** `writeText` recorre siempre el árbol de páginas entero, así que se llama una
 * vez, con el rango de la primera a la última página pedidas, y [processPage] se salta sin leerlas
 * las de en medio que no se pidieron. Llamarlo página a página era cuadrático: para un libro de
 * 1.000 páginas, un millón de páginas recorridas.
 *
 * **Una página rota no tumba el documento.** PdfBox tolera casi todo al cargar, pero al procesar el
 * contenido de una página puede lanzar (una fuente Type0 sin `DescendantFonts`, un programa CFF o
 * TrueType mal formado). Esa página sale vacía, con el motivo en [StrippedPage.failure], y se sigue
 * con la siguiente: `PDFStreamEngine` reinicia su estado en cada página.
 *
 * **Tamaño de la fuente.** No es `fontSizeInPt`: en PdfBox 2.0 ese valor es un entero truncado
 * (10,5 pt da 10) que además ignora la matriz de transformación de la página. Se usa la escala
 * vertical de la matriz de renderizado del glifo (`yScale`), que es el cuerpo real en puntos; solo
 * si vale 0 se recurre a `fontSizeInPt`.
 *
 * **Ancho y alto de la página.** `xDirAdj` y `yDirAdj` se miden en el marco de la dirección del
 * texto, que PdfBox saca de la matriz de cada glifo, sobre el `cropBox` sin girar; `/Rotate` no
 * entra, porque solo lo aplica el visor. Si la mayoría de los glifos de la página van a 90° o 270°
 * (una página apaisada con `/Rotate` y el texto girado para leerse derecho, o una tabla tumbada),
 * el ancho y el alto se intercambian; si van a 0°, no, aunque la página lleve `/Rotate` (una página
 * que alguien giró en un visor). Una página sin texto sale con las medidas que enseña el visor.
 *
 * **Nombre y negrita**: [FontStyle]. Se guardan por diccionario de fuente, no por `PDFont`: PdfBox
 * guarda sus fuentes con referencias débiles para poder soltarlas, y una fuente con diccionario
 * directo da un `PDFont` nuevo en cada `Tf`. El diccionario es parte del documento, así que el mapa
 * no retiene nada que el documento no retenga ya.
 *
 * No es seguro entre hilos: cada extracción crea el suyo.
 */
internal class PositionalStripper(private val config: PdfExtractorConfig = PdfExtractorConfig()) : PDFTextStripper() {
    private val assembler = LineAssembler(config)
    private val pending = ArrayList<RawItem>()
    private val lines = ArrayList<TextLine>()
    private val styles = IdentityHashMap<COSDictionary, FontStyle>()

    /** Glifos de la página por dirección del texto: 0°, 90°, 180° y 270°. */
    private val directions = IntArray(QUARTERS)

    private var wanted: List<Int> = emptyList()
    private var next = 0
    private var onPage: (StrippedPage) -> Unit = {}

    init {
        sortByPosition = true
    }

    /**
     * Las páginas [indices] de [document] (desde 0, en orden creciente y sin repetir), cada una con
     * su índice original, entregadas a [onPage] en orden según se terminan. Una página sin contenido
     * sale vacía y sin fallo. Lo que lance [onPage] (la cancelación, por ejemplo) corta la pasada y
     * sale de aquí tal cual.
     */
    fun extract(
        document: PDDocument,
        indices: List<Int>,
        onPage: (StrippedPage) -> Unit,
    ) {
        require(indices.zipWithNext().all { (a, b) -> a < b }) { "páginas desordenadas o repetidas: $indices" }
        if (indices.isEmpty()) return
        wanted = indices
        next = 0
        this.onPage = onPage
        try {
            setStartPage(indices.first() + 1)
            setEndPage(indices.last() + 1)
            writeText(document, DiscardingWriter)
            emitSkippedBefore(Int.MAX_VALUE)
        } finally {
            this.onPage = {}
        }
    }

    /** Solo las páginas pedidas; antes, las pedidas que PdfBox se saltó por no tener contenido. */
    @Suppress("TooGenericExceptionCaught") // ver PdfDocumentExtractor.guarded
    override fun processPage(page: PDPage) {
        val index = currentPageNo - 1
        emitSkippedBefore(index)
        if (next >= wanted.size || wanted[next] != index) return
        next++
        pending.clear()
        lines.clear()
        directions.fill(0)
        val failure = try {
            super.processPage(page)
            flushLine()
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lines.clear()
            directions.fill(0)
            describe(e)
        }
        // Fuera del try: lo que lance onPage no es un fallo de la página.
        onPage(StrippedPage(pageOf(index, page, lines.toList()), failure))
    }

    override fun writeString(
        text: String,
        textPositions: List<TextPosition>,
    ) {
        for (position in textPositions) {
            val unicode = position.unicode ?: continue
            pending += RawItem.Char(glyphOf(position, unicode))
            directions[Math.floorMod((position.dir / QUARTER_TURN).roundToInt(), QUARTERS)]++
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

    /**
     * PdfBox no llama a [processPage] con las páginas que no tienen contenido (una hoja en blanco):
     * las pedidas que quedan por detrás de [index] salen vacías. Si una no está en el árbol de
     * páginas (un `/Count` que miente), sale vacía y como fallo.
     */
    private fun emitSkippedBefore(index: Int) {
        while (next < wanted.size && wanted[next] < index) {
            val skipped = wanted[next++]
            directions.fill(0)
            val pdPage = runCatching { document.getPage(skipped) }.getOrNull()
            onPage(
                if (pdPage != null) {
                    StrippedPage(pageOf(skipped, pdPage, emptyList()))
                } else {
                    StrippedPage(Page(skipped, 0f, 0f, emptyList()), "la página no está en el árbol de páginas")
                },
            )
        }
    }

    private fun pageOf(
        index: Int,
        pdPage: PDPage,
        lines: List<TextLine>,
    ): Page {
        val box = pdPage.cropBox
        val sideways = if (directions.any { it > 0 }) {
            directions[DIR_90] + directions[DIR_270] > directions[DIR_0] + directions[DIR_180]
        } else {
            Math.floorMod(pdPage.rotation, HALF_TURN) != 0
        }
        return Page(
            index = index,
            widthPt = if (sideways) box.height else box.width,
            heightPt = if (sideways) box.width else box.height,
            lines = lines,
        )
    }

    private fun glyphOf(
        position: TextPosition,
        unicode: String,
    ): Glyph {
        val font = position.font
        val style = if (font == null) FontStyle.NONE else styles.getOrPut(font.cosObject) { FontStyle.of(font, config) }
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
        const val QUARTERS = 4
        const val QUARTER_TURN = 90f
        const val HALF_TURN = 180

        /** Posiciones de [directions]: el texto a 0°, 90°, 180° y 270°. */
        const val DIR_0 = 0
        const val DIR_90 = 1
        const val DIR_180 = 2
        const val DIR_270 = 3
    }
}
