package app.lectio.data.ingest.pdf.fixtures

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font

/**
 * Un artículo en A4 a dos columnas, como los de una revista: título a todo el ancho en la primera
 * página, secciones numeradas en negrita, número de página abajo. Las dos columnas comparten
 * retícula (mismas líneas base), así que PdfBox junta en un renglón una línea de cada columna.
 */
internal data class ColumnGeometry(
    val pageWidth: Float = 595f,
    val pageHeight: Float = 842f,
    val left: Float = 62f,
    val measure: Float = 225f,
    val gutter: Float = 21f,
    val firstBaseline: Float = 76f,
    val firstPageBaseline: Float = 136f,
    val lastBaseline: Float = 760f,
    val leading: Float = 13f,
    val indent: Float = 12f,
    val bodySize: Float = 10.5f,
    val titleSize: Float = 16f,
    val titleBaseline: Float = 96f,
    /** Número de página: dentro del 8 % inferior (y > 774,6). */
    val folioSize: Float = 9f,
    val folioBaseline: Float = 800f,
) {
    fun columnX(column: Int): Float = left + column * (measure + gutter)
}

/**
 * Compone un texto fuente a dos columnas. Cada palabra se coloca por su cuenta, sin espacios en el
 * PDF, como hace pdfTeX: el extractor tiene que deducir los espacios de los huecos.
 */
internal class ColumnLayout(
    private val geometry: ColumnGeometry,
    private val firstFolio: Int,
    private val problems: MutableList<String>,
    private val report: MutableList<String> = ArrayList(),
) {
    private val body = BodyStyle(Face(PDType1Font.TIMES_ROMAN, geometry.bodySize))
    private val section = BodyStyle(Face(PDType1Font.TIMES_BOLD, geometry.bodySize))
    private val breaker = LineBreaker(body, geometry.measure, problems)

    private data class Placed(
        val page: Int,
        val column: Int,
        val baseline: Float,
        val line: SetLine,
        val isSection: Boolean,
    )

    private inner class Cursor {
        var page = 0
        var column = 0
        var next = geometry.firstPageBaseline

        val atTop: Boolean get() = next == top()

        fun top(): Float = if (page == 0) geometry.firstPageBaseline else geometry.firstBaseline

        fun advance() {
            if (column == 0) {
                column = 1
            } else {
                column = 0
                page++
            }
            next = top()
        }

        /** Sitio para [lines] líneas en la columna actual; si no lo hay, pasa a la siguiente. */
        fun ensure(lines: Int) {
            if (next + (lines - 1) * geometry.leading > geometry.lastBaseline) advance()
        }

        /** Un título de sección: una línea en blanco antes, salvo arriba, y nunca solo al pie de la columna. */
        fun section(text: String): Placed {
            if (!atTop) next += geometry.leading
            ensure(lines = 3)
            return place(SetLine(text.split(' ').map(::LineWord), 0f, false), isSection = true)
        }

        fun place(
            line: SetLine,
            isSection: Boolean = false,
        ): Placed {
            ensure(lines = 1)
            return Placed(page, column, next, line, isSection).also { next += geometry.leading }
        }
    }

    fun render(
        document: PDDocument,
        blocks: List<FixtureSource.Block>,
    ) {
        var title: String? = null
        val placed = ArrayList<Placed>()
        val cursor = Cursor()
        for (block in blocks) {
            when (block) {
                is FixtureSource.Block.Heading -> if (block.level ==
                    1
                ) {
                    title = block.text
                } else {
                    placed += cursor.section(block.text)
                }
                is FixtureSource.Block.Paragraph -> breaker.lines(block.text, geometry.indent).mapTo(placed) {
                    cursor.place(it)
                }
                is FixtureSource.Block.Note -> problems += "un artículo a dos columnas sin notas al pie"
            }
        }
        val pages = placed.maxOf { it.page } + 1
        for (page in 0 until pages) draw(document, page, title, placed.filter { it.page == page })
    }

    private fun draw(
        document: PDDocument,
        page: Int,
        title: String?,
        lines: List<Placed>,
    ) {
        val pdPage = PDPage(PDRectangle(geometry.pageWidth, geometry.pageHeight))
        document.addPage(pdPage)
        PDPageContentStream(document, pdPage).use { cs ->
            val draw = PageDraw(cs, geometry.pageHeight)
            if (page == 0 && title != null) {
                val face = Face(PDType1Font.TIMES_BOLD, geometry.titleSize)
                val words = title.split(' ').map(::LineWord)
                val x = (geometry.pageWidth - face.width(title)) / 2f
                draw.linePositioned(BodyStyle(face), x, geometry.titleBaseline, SetLine(words, 0f, false), 0f)
            }
            for (placed in lines) {
                val x = geometry.columnX(placed.column)
                val style = if (placed.isSection) section else body
                val extra = if (placed.isSection) 0f else breaker.extraSpace(placed.line)
                draw.linePositioned(style, x, placed.baseline, placed.line, extra)
                report += "p%d c%d y=%.0f hueco=%.2f | %s".format(
                    page + 1,
                    placed.column + 1,
                    placed.baseline,
                    body.face.space + extra,
                    placed.line,
                )
            }
            val folio = "${firstFolio + page}"
            draw.centered(
                Face(PDType1Font.TIMES_ROMAN, geometry.folioSize),
                geometry.pageWidth,
                geometry.folioBaseline,
                folio,
            )
        }
    }
}
