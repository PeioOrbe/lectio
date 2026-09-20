package app.lectio.engine.ingest.testing

import app.lectio.engine.ingest.DocMeta
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.LineRole
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.TextLine
import app.lectio.engine.ingest.TextRun

/**
 * Documentos de prueba para los limpiadores. Una página de libro en A5 (420 × 595 pt) con un
 * cuerpo de 11 pt: líneas de 14 pt de interlineado entre y = 60 y y = 540, margen izquierdo de
 * 50 pt y columna de 320 pt. Los limpiadores geométricos se prueban sobre estas medidas.
 */
object Docs {
    const val PAGE_WIDTH = 420f
    const val PAGE_HEIGHT = 595f
    const val LEFT = 50f
    const val COLUMN_WIDTH = 320f
    const val BODY_SIZE = 11f
    const val LEADING = 14f
    const val FIRST_BASELINE = 60f

    /** Ancho aproximado de un carácter del cuerpo, para que [line] tenga un ancho creíble. */
    const val CHAR_WIDTH = 5.2f

    /** Una línea de un solo trozo. Sin [width], la del texto a [CHAR_WIDTH] por carácter. */
    fun line(
        text: String,
        x: Float = LEFT,
        y: Float = FIRST_BASELINE,
        fontSize: Float = BODY_SIZE,
        width: Float = text.length * CHAR_WIDTH * fontSize / BODY_SIZE,
        bold: Boolean = false,
        fontName: String = if (bold) "Times-Bold" else "Times-Roman",
        role: LineRole = LineRole.BODY,
        breakAfter: LineBreak = LineBreak.UNDECIDED,
        headingLevel: Int = 0,
    ): TextLine = TextLine(
        runs = listOf(TextRun(text, x, y, width, fontSize, fontSize, fontName, bold)),
        role = role,
        breakAfter = breakAfter,
        headingLevel = headingLevel,
    )

    /** Una página con [texts] como líneas de cuerpo consecutivas desde [FIRST_BASELINE]. */
    fun page(
        index: Int,
        vararg texts: String,
    ): Page = Page(
        index = index,
        widthPt = PAGE_WIDTH,
        heightPt = PAGE_HEIGHT,
        lines = texts.mapIndexed { i, t -> line(t, y = FIRST_BASELINE + i * LEADING) },
    )

    fun doc(vararg pages: Page): DocumentModel = DocumentModel(pages.toList())

    /**
     * Un documento sin geometría, como el de un TXT: una sola página y las líneas con sus uniones
     * ya decididas por el extractor.
     */
    fun plain(vararg lines: Pair<String, LineBreak>): DocumentModel = DocumentModel(
        pages = listOf(
            Page(0, 0f, 0f, lines.map { (t, b) -> TextLine(listOf(TextRun(t)), breakAfter = b) }),
        ),
        meta = DocMeta(hasGeometry = false),
    )
}
