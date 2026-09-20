package app.lectio.data.ingest.pdf.fixtures

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font

/**
 * La página de libro de los fixtures. La y se mide desde arriba, hasta la línea base.
 *
 * Por defecto, A5 con las medidas de `Docs` en los testFixtures de :engine:ingest (cuerpo de 11 pt,
 * interlineado de 14, líneas entre y = 60 y y = 540, margen de 50 y columna de 320): la usan
 * justificado-con-guiones, notas-al-pie y protegido. libro-encabezado-repetido usa otra, [NOVEL],
 * para que la cadena completa no pase solo porque sus umbrales se ajustaron a la página de sus
 * propios tests.
 */
internal data class BookGeometry(
    val pageWidth: Float = 420f,
    val pageHeight: Float = 595f,
    val left: Float = 50f,
    val measure: Float = 320f,
    val firstBaseline: Float = 60f,
    val lastBaseline: Float = 540f,
    val leading: Float = 14f,
    /** Sangría de primera línea: en todos los párrafos, también tras un título, como en la tradición española. */
    val indent: Float = 15f,
    val bodySize: Float = 11f,
    /** Encabezado de página: dentro del 8 % superior (y < 47,6). */
    val headSize: Float = 9f,
    val headBaseline: Float = 36f,
    /** Número de página al pie: dentro del 8 % inferior (y > 547,4). */
    val folioSize: Float = 10f,
    val folioBaseline: Float = 566f,
    /** Página de comienzo de capítulo: el título baja y el texto empieza más abajo, en la retícula. */
    val chapterSize: Float = 16f,
    val chapterBaseline: Float = 130f,
    val chapterBodyStart: Float = 186f,
    /** Notas al pie: letra menor, en el tercio inferior, bajo un filete. */
    val noteSize: Float = 8.5f,
    val noteLeading: Float = 10.5f,
    val callSize: Float = 7f,
    val callRise: Float = 4f,
    val ruleLength: Float = 60f,
) {
    companion object {
        /**
         * Una novela en 13 × 20 cm, el formato más corriente de la narrativa en España: cuerpo de 10
         * sobre 12,5, caja de 276,5 pt con 46 de margen, 37 líneas por página entre y = 62 y y = 512.
         * Encabezado a 8,5 pt a y = 34 (el 8 % superior acaba en 45,4) y folio al pie de la página de
         * capítulo a y = 545 (el 8 % inferior empieza en 521,6).
         */
        val NOVEL = BookGeometry(
            pageWidth = 368.5f,
            pageHeight = 567f,
            left = 46f,
            measure = 276.5f,
            firstBaseline = 62f,
            lastBaseline = 512f,
            leading = 12.5f,
            indent = 12f,
            bodySize = 10f,
            headSize = 8.5f,
            headBaseline = 34f,
            folioSize = 8.5f,
            folioBaseline = 545f,
            chapterSize = 15f,
            chapterBaseline = 120f,
            chapterBodyStart = 174.5f,
        )
    }
}

/**
 * Qué se imprime en cada página además del cuerpo: el número de página (el folio), que empieza en
 * [firstFolio], y los encabezados: [oddHead] en las páginas impares y [evenHead] en las pares, salvo
 * en la que abre capítulo, como en cualquier libro.
 *
 * Con [folioInHead], el folio va en la línea del encabezado, en el margen exterior (a la derecha en
 * las impares, a la izquierda en las pares), como en la mayoría de las novelas españolas: «47
 * [hueco] Las horas lentas». La página que abre capítulo no lleva encabezado y su folio va al pie,
 * centrado. Sin [folioInHead], el folio va siempre al pie, centrado. Los encabezados, en [headFont].
 */
internal data class BookFurniture(
    val firstFolio: Int?,
    val oddHead: String? = null,
    val evenHead: String? = null,
    val folioInHead: Boolean = false,
    val headFont: PDType1Font = PDType1Font.TIMES_ROMAN,
)

/**
 * Compone un texto fuente como páginas de libro: justificado, con sangría, guiones de corte y
 * notas al pie bajo un filete. Un título de nivel 1 abre capítulo en página nueva.
 */
internal class BookLayout(
    private val geometry: BookGeometry,
    private val furniture: BookFurniture,
    private val problems: MutableList<String>,
    private val report: MutableList<String> = ArrayList(),
    private val breakerConfig: BreakerConfig = BreakerConfig(),
) {
    private val roman = PDType1Font.TIMES_ROMAN
    private val body = BodyStyle(
        face = Face(roman, geometry.bodySize),
        callFace = Face(roman, geometry.callSize),
        callRise = geometry.callRise,
    )
    private val noteStyle = BodyStyle(Face(roman, geometry.noteSize))
    private val bodyBreaker = LineBreaker(body, geometry.measure, problems, breakerConfig)
    private val noteBreaker = LineBreaker(noteStyle, geometry.measure, problems, breakerConfig.copy(hyphenate = false))

    private class BookPage {
        var chapter: String? = null
        val body = ArrayList<Pair<Float, SetLine>>()
        val notes = ArrayList<Int>()
    }

    fun render(
        document: PDDocument,
        blocks: List<FixtureSource.Block>,
    ) {
        val notes = blocks.filterIsInstance<FixtureSource.Block.Note>()
            .associate { it.number to noteBreaker.lines("${it.number} ${it.text}", indent = 0f) }
        // Las notas se numeran por orden de aparición, y cada llamada tiene su nota.
        val calls = blocks.filterIsInstance<FixtureSource.Block.Paragraph>()
            .flatMap { p -> FixtureSource.CALL.findAll(p.text).map { it.groupValues[1].toInt() }.toList() }
        if (calls != (1..calls.size).toList() || calls.toSet() != notes.keys) {
            problems += "llamadas $calls y notas ${notes.keys.sorted()}: no van de una en una desde 1"
        }
        val pages = paginate(blocks, notes)
        pages.forEachIndexed { i, page -> draw(document, i, page, notes) }
    }

    private fun paginate(
        blocks: List<FixtureSource.Block>,
        notes: Map<Int, List<SetLine>>,
    ): List<BookPage> {
        val pagination = Pagination(notes)
        for (block in blocks) {
            when (block) {
                is FixtureSource.Block.Heading -> pagination.chapter(block.text)
                is FixtureSource.Block.Paragraph -> bodyBreaker.lines(
                    block.text,
                    geometry.indent,
                ).forEach(pagination::place)
                is FixtureSource.Block.Note -> Unit
            }
        }
        return pagination.pages
    }

    /** Las páginas según se llenan: cada línea va a la página en curso si cabe junto a las notas que llama. */
    private inner class Pagination(
        private val notes: Map<Int, List<SetLine>>,
    ) {
        val pages = arrayListOf(BookPage())
        private var next = geometry.firstBaseline

        /** Un título de nivel 1 abre capítulo en página nueva, con el texto más abajo. */
        fun chapter(title: String) {
            if (pages.last().body.isNotEmpty()) pages += BookPage()
            pages.last().chapter = title
            next = geometry.chapterBodyStart
        }

        fun place(line: SetLine) {
            if (next > bodyLimit(pages.last().notes + line.calls, notes)) {
                pages += BookPage()
                next = geometry.firstBaseline
            }
            pages.last().body += next to line
            pages.last().notes += line.calls
            next = if (line.pageBreakAfter) Float.MAX_VALUE else next + geometry.leading
        }
    }

    /** La última línea base del cuerpo en una página que lleva estas notas. */
    private fun bodyLimit(
        numbers: List<Int>,
        notes: Map<Int, List<SetLine>>,
    ): Float {
        if (numbers.isEmpty()) return geometry.lastBaseline
        return ruleY(numbers.sumOf { notes.getValue(it).size }) - geometry.leading + 2f
    }

    private fun firstNoteBaseline(noteLines: Int): Float =
        geometry.lastBaseline - (noteLines - 1) * geometry.noteLeading

    private fun ruleY(noteLines: Int): Float = firstNoteBaseline(noteLines) - geometry.noteSize - 4f

    private fun draw(
        document: PDDocument,
        index: Int,
        page: BookPage,
        notes: Map<Int, List<SetLine>>,
    ) {
        val pdPage = PDPage(PDRectangle(geometry.pageWidth, geometry.pageHeight))
        document.addPage(pdPage)
        PDPageContentStream(document, pdPage).use { cs ->
            val draw = PageDraw(cs, geometry.pageHeight)
            val folio = furniture.firstFolio?.plus(index)
            val opensChapter = page.chapter != null
            val head = when {
                opensChapter || folio == null -> null
                folio % 2 == 1 -> furniture.oddHead
                else -> furniture.evenHead
            }
            head?.let {
                draw.centered(
                    Face(furniture.headFont, geometry.headSize),
                    geometry.pageWidth,
                    geometry.headBaseline,
                    it,
                )
            }
            page.chapter?.let {
                val face = Face(PDType1Font.TIMES_BOLD, geometry.chapterSize)
                draw.centered(face, geometry.pageWidth, geometry.chapterBaseline, it)
            }
            for ((baseline, line) in page.body) {
                val extra = bodyBreaker.extraSpace(line)
                draw.lineWithSpaces(body, geometry.left, baseline, line, extra)
                report += "p%d y=%.0f hueco=%.2f | %s".format(index + 1, baseline, body.face.space + extra, line)
            }
            drawNotes(draw, page.notes.flatMap { notes.getValue(it) })
            folio?.let { drawFolio(draw, it, inHead = furniture.folioInHead && !opensChapter) }
        }
    }

    /**
     * En la línea del encabezado, en el margen exterior: pegado a la derecha de la caja en las
     * impares y a la izquierda en las pares. Si no, al pie y centrado.
     */
    private fun drawFolio(
        draw: PageDraw,
        folio: Int,
        inHead: Boolean,
    ) {
        val face = Face(roman, geometry.folioSize)
        val text = "$folio"
        if (inHead) {
            val x = if (folio % 2 == 1) geometry.left + geometry.measure - face.width(text) else geometry.left
            draw.text(face, x, geometry.headBaseline, text)
        } else {
            draw.centered(face, geometry.pageWidth, geometry.folioBaseline, text)
        }
    }

    private fun drawNotes(
        draw: PageDraw,
        lines: List<SetLine>,
    ) {
        if (lines.isEmpty()) return
        draw.rule(geometry.left, ruleY(lines.size), geometry.ruleLength, thickness = 0.4f)
        lines.forEachIndexed { i, line ->
            val baseline = firstNoteBaseline(lines.size) + i * geometry.noteLeading
            draw.lineWithSpaces(noteStyle, geometry.left, baseline, line, noteBreaker.extraSpace(line))
        }
    }
}
