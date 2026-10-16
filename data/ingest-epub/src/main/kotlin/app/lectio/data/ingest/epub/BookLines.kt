package app.lectio.data.ingest.epub

import app.lectio.engine.ingest.LineBlock
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.LineRole
import app.lectio.engine.ingest.TextLine
import app.lectio.engine.ingest.TextRun

/** Un documento del spine ya leído, con su ruta dentro del ZIP, que es como lo nombra el índice. */
internal class SpineDocument(
    val path: String,
    val content: XhtmlContent,
)

/**
 * Las líneas del libro (G598): los bloques de todos los documentos del spine, en orden, con los títulos al
 * nivel que les da el índice ([TocLayout]) y las etiquetas del índice que no tienen título en el libro
 * metidas en su sitio.
 *
 * - Un párrafo es **una línea** de cuerpo que acaba en fin de párrafo, con un trozo por estilo, y la cita
 *   como bloque de la línea ([LineBlock.QUOTE]).
 * - Un cambio de escena **no es una línea**: es la marca [TextLine.sceneBreakBefore] de la línea de cuerpo
 *   que lo sigue, aunque esté en el documento siguiente. Uno antes de un título no se marca —el título ya
 *   separa—, varios seguidos son uno, y uno antes de la primera línea del libro no separa nada.
 * - Una etiqueta del índice que no va seguida de texto antes de un título de su nivel o más alto no se pone:
 *   es la entrada de una portada, de una página de imagen o de unas notas que no se leen, y junto al título
 *   siguiente `SegmentPlanner` haría de los dos un capítulo «Portada · Capítulo 1».
 */
internal object BookLines {
    fun of(
        documents: List<SpineDocument>,
        toc: List<TocEntry>,
    ): List<TextLine> {
        val layout = TocLayout.of(documents, toc)
        val pieces = ArrayList<Piece>()
        documents.forEachIndexed { d, document ->
            val blocks = document.content.blocks
            for (b in 0..blocks.size) {
                layout.labelsAt(d, b).mapTo(pieces) { Piece.Heading(it.label, it.depth, isLabel = true) }
                when (val block = blocks.getOrNull(b)) {
                    is XhtmlBlock.Title -> pieces += Piece.Heading(block.text, layout.levelOf(d, b, block), false)
                    is XhtmlBlock.Paragraph -> pieces += Piece.Body(block)
                    XhtmlBlock.SceneBreak -> pieces += Piece.Break
                    null -> Unit
                }
            }
        }
        return lines(pieces.filterIndexed { i, _ -> !isOrphanLabel(pieces, i) })
    }

    /** Una etiqueta del índice tras la que no viene texto antes de un título de su nivel o más alto. */
    private fun isOrphanLabel(
        pieces: List<Piece>,
        index: Int,
    ): Boolean {
        val label = (pieces[index] as? Piece.Heading)?.takeIf { it.isLabel } ?: return false
        val next = pieces.subList(index + 1, pieces.size).firstOrNull {
            it is Piece.Body || (it is Piece.Heading && it.level <= label.level)
        }
        return next !is Piece.Body
    }

    private fun lines(pieces: List<Piece>): List<TextLine> {
        val lines = ArrayList<TextLine>(pieces.size)
        var sceneBreak = false
        for (piece in pieces) {
            when (piece) {
                is Piece.Heading -> {
                    lines += headingLine(piece)
                    sceneBreak = false
                }
                is Piece.Body -> {
                    lines += bodyLine(piece.paragraph, sceneBreak)
                    sceneBreak = false
                }
                Piece.Break -> sceneBreak = lines.isNotEmpty()
            }
        }
        return lines
    }

    private fun headingLine(heading: Piece.Heading): TextLine = TextLine(
        runs = listOf(TextRun(heading.text)),
        role = LineRole.HEADING,
        breakAfter = LineBreak.PARAGRAPH,
        headingLevel = heading.level,
    )

    private fun bodyLine(
        paragraph: XhtmlBlock.Paragraph,
        sceneBreak: Boolean,
    ): TextLine = TextLine(
        runs = paragraph.runs.map { TextRun(it.text, isBold = it.bold, isItalic = it.italic) },
        role = LineRole.BODY,
        breakAfter = LineBreak.PARAGRAPH,
        block = if (paragraph.quote) LineBlock.QUOTE else LineBlock.NONE,
        sceneBreakBefore = sceneBreak,
    )

    private sealed interface Piece {
        class Heading(
            val text: String,
            val level: Int,
            /** Una etiqueta del índice puesta donde el libro no tiene título, y no un título del libro. */
            val isLabel: Boolean,
        ) : Piece

        class Body(
            val paragraph: XhtmlBlock.Paragraph,
        ) : Piece

        data object Break : Piece
    }
}

/**
 * Lo que el índice dice de los títulos del libro (G598): **el índice fija el nivel del título al que apunta,
 * sin emitirlo dos veces**. Cada entrada se resuelve a un sitio de un documento del spine:
 *
 * - Sin fragmento (o con uno que no está), el principio del documento, y el título que le toca es el
 *   **primero del documento**.
 * - Con fragmento, el elemento que nombra: si es un título o está dentro de uno, ese título; si no, el
 *   primero que tenga dentro; y si no tiene ninguno, el que venga justo detrás, sin nada en medio (un
 *   `<a id>` vacío delante de un `<h2>`).
 *
 * Un título nombrado por el índice toma la profundidad de la entrada como nivel y **su propio texto**, no
 * el de la etiqueta. Si varias entradas dan con el mismo título, se lo queda la que lo nombra igual (sin
 * distinguir mayúsculas ni espacios), o la primera; las demás se ponen como títulos propios en su sitio,
 * salvo las que lo nombran igual, que ya están. Una entrada que no da con ningún título pone su etiqueta
 * como título, a su nivel, en su sitio. Así nunca salen la etiqueta y el título juntos, que darían un
 * capítulo «X · X».
 *
 * Un título que el índice no nombra queda **por debajo de todos los del índice**: con un índice de dos
 * niveles, un `<h1>` suelto (la portadilla, una nota del traductor) es de nivel 3, y no parte el libro en
 * capítulos que el índice no tiene; un `<h4>` sigue en el 4. Sin índice, cada título conserva el nivel de su
 * etiqueta.
 */
internal class TocLayout private constructor(
    private val claimed: Map<BlockRef, Int>,
    private val labels: Map<BlockRef, List<TocEntry>>,
    /** El nivel mínimo de un título que el índice no nombra; 1 sin índice. */
    private val floor: Int,
) {
    /** Las etiquetas que van antes del bloque [block] del documento [document], en el orden del índice. */
    fun labelsAt(
        document: Int,
        block: Int,
    ): List<TocEntry> = labels[BlockRef(document, block)].orEmpty()

    fun levelOf(
        document: Int,
        block: Int,
        title: XhtmlBlock.Title,
    ): Int = claimed[BlockRef(document, block)] ?: maxOf(title.level, floor)

    private data class BlockRef(
        val document: Int,
        val block: Int,
    )

    /** Dónde cae una entrada: [position] es su sitio, y [claim], el título que le toca, si hay. */
    private class Target(
        val order: Int,
        val entry: TocEntry,
        val document: Int,
        val position: Int,
        val claim: Int?,
    )

    companion object {
        fun of(
            documents: List<SpineDocument>,
            toc: List<TocEntry>,
        ): TocLayout {
            val byPath = HashMap<String, Int>()
            documents.forEachIndexed { i, document -> byPath.putIfAbsent(document.path, i) }
            val targets = toc.withIndex().mapNotNull { (order, entry) ->
                byPath[entry.path]?.let { document -> targetOf(order, entry, document, documents[document].content) }
            }
            val claimed = HashMap<BlockRef, Int>()
            val placed = targets.filter { it.claim == null }.toMutableList()
            val rivalsByTitle = targets.filter { it.claim != null }.groupBy { BlockRef(it.document, it.claim ?: 0) }
            for ((ref, rivals) in rivalsByTitle) {
                val title = (documents[ref.document].content.blocks[ref.block] as? XhtmlBlock.Title)?.text.orEmpty()
                val winner = rivals.firstOrNull { sameText(it.entry.label, title) } ?: rivals.first()
                claimed[ref] = winner.entry.depth
                placed += rivals.filter { it !== winner && !sameText(it.entry.label, title) }
            }
            val labels = placed.filter { it.entry.label.isNotBlank() }
                .sortedBy { it.order }
                .groupBy({ BlockRef(it.document, it.position) }, { it.entry })
            val floor = (targets.maxOfOrNull { it.entry.depth } ?: 0) + 1
            return TocLayout(claimed, labels, floor)
        }

        private fun targetOf(
            order: Int,
            entry: TocEntry,
            document: Int,
            content: XhtmlContent,
        ): Target {
            val anchor = entry.fragment?.let { content.anchors[it] }
            val claim = if (anchor == null) content.firstTitle(0, content.blocks.size) else claimAt(anchor, content)
            return Target(order, entry, document, position = anchor?.start ?: 0, claim = claim)
        }

        private fun claimAt(
            anchor: XhtmlAnchor,
            content: XhtmlContent,
        ): Int? {
            val atStart = anchor.start.takeIf { content.blocks.getOrNull(it) is XhtmlBlock.Title }
            return if (anchor.inHeading) atStart else content.firstTitle(anchor.start, anchor.end) ?: atStart
        }

        private fun sameText(
            a: String,
            b: String,
        ): Boolean = HtmlText.clean(a).equals(HtmlText.clean(b), ignoreCase = true)
    }
}
