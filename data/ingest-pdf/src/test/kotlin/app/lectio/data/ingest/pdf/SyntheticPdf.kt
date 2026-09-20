package app.lectio.data.ingest.pdf

import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.util.Matrix
import java.io.ByteArrayInputStream
import java.io.File

/**
 * PDF pequeños construidos en el propio test para los casos que los fixtures de docs/05 §7 no
 * cubren: páginas giradas, páginas sin contenido y páginas que PdfBox no puede procesar. Todas en
 * A5 vertical (420 × 595 pt) sin girar; la y de [text] se mide desde arriba, en la página sin girar.
 */
internal class SyntheticPdf {
    private val doc = PDDocument()

    /** Una página con [lines] escritas en Times a 11 pt, de arriba abajo cada 14 pt desde y = 100. */
    fun upright(
        vararg lines: String,
        rotation: Int = 0,
    ) = page(rotation) { cs ->
        lines.forEachIndexed { i, line ->
            text(cs, Matrix.getTranslateInstance(LEFT, HEIGHT - (TOP + i * LEADING)), line)
        }
    }

    /**
     * Una página con [lines] giradas un cuarto de vuelta a la izquierda (se leen de abajo arriba en
     * la página sin girar), la primera a la derecha. Con `/Rotate 90` el visor la enseña apaisada y
     * derecha: la línea i empieza en x = [LEFT] del visor, con su línea base a y = [TOP] + 14 i.
     */
    fun sideways(
        vararg lines: String,
        rotation: Int = 0,
    ) = page(rotation) { cs ->
        // El visor gira 90° a la derecha: su x es la y de la página y su y (desde arriba) es la x.
        lines.forEachIndexed { i, line -> text(cs, Matrix(0f, 1f, -1f, 0f, TOP + i * LEADING, LEFT), line) }
    }

    /** Una página con contenido pero sin texto: un rectángulo, como un escaneo sin capa de texto. */
    fun drawingOnly(rotation: Int = 0) = page(rotation) { cs ->
        cs.addRect(LEFT, LEFT, WIDTH / 2, HEIGHT / 2)
        cs.fill()
    }

    /** Una página sin flujo de contenido: PdfBox ni siquiera la procesa. */
    fun blank(rotation: Int = 0) {
        doc.addPage(PDPage(PDRectangle(WIDTH, HEIGHT)).also { it.rotation = rotation })
    }

    /**
     * Una página que PdfBox no puede procesar: su fuente es una Type0 sin `DescendantFonts`, y el
     * operador `Tf` lanza una `IOException` que `PDFStreamEngine` no se traga.
     */
    fun broken() {
        val page = PDPage(PDRectangle(WIDTH, HEIGHT))
        val type0 = COSDictionary().apply {
            setItem(COSName.TYPE, COSName.FONT)
            setItem(COSName.SUBTYPE, COSName.TYPE0)
            setName(COSName.BASE_FONT, "Rota")
            setItem(COSName.ENCODING, COSName.IDENTITY_H)
        }
        val fonts = COSDictionary().apply { setItem(COSName.getPDFName("F1"), type0) }
        page.resources = PDResources(COSDictionary().apply { setItem(COSName.FONT, fonts) })
        val content = "BT /F1 12 Tf 50 500 Td <0041> Tj ET".toByteArray(Charsets.US_ASCII)
        page.setContents(PDStream(doc, ByteArrayInputStream(content)))
        doc.addPage(page)
    }

    /** Cifra el documento con su contraseña antes de guardarlo (docs/05 §2.1). */
    fun protect(policy: StandardProtectionPolicy) {
        doc.protect(policy)
    }

    fun save(file: File): File = file.also {
        doc.save(it)
        doc.close()
    }

    private fun page(
        rotation: Int,
        draw: (PDPageContentStream) -> Unit,
    ) {
        val page = PDPage(PDRectangle(WIDTH, HEIGHT)).also { it.rotation = rotation }
        doc.addPage(page)
        PDPageContentStream(doc, page).use(draw)
    }

    private fun text(
        cs: PDPageContentStream,
        matrix: Matrix,
        line: String,
    ) {
        cs.beginText()
        cs.setFont(PDType1Font.TIMES_ROMAN, SIZE)
        cs.setTextMatrix(matrix)
        cs.showText(line)
        cs.endText()
    }

    companion object {
        const val WIDTH = 420f
        const val HEIGHT = 595f
        const val LEFT = 50f
        const val TOP = 100f
        const val LEADING = 14f
        const val SIZE = 11f
    }
}
