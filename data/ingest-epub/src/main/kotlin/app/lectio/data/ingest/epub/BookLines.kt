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
 *   como bloque de la línea ([LineBlock.QUOTE]). Un párrafo que el índice hace título es una línea de título.
 * - Un subtítulo va al nivel de su título: los dos son el título del capítulo («I · The Beginning»).
 * - Las notas que el libro no marca como tales ([NoteBodies]) no se leen, ni un fichero de notas entero.
 * - Un cambio de escena **no es una línea**: es la marca [TextLine.sceneBreakBefore] de la línea de cuerpo
 *   que lo sigue, aunque esté en el documento siguiente, y solo si lo de antes es cuerpo. Uno antes o después
 *   de un título no se marca —el título ya separa (B23)—, varios seguidos son uno, y uno antes de la primera
 *   línea del libro no separa nada.
 * - Una etiqueta del índice que no va seguida de texto antes de un título de su nivel o más alto no se pone:
 *   es la entrada de una portada, de una página de imagen o de unas notas que no se leen, y junto al título
 *   siguiente `SegmentPlanner` haría de los dos un capítulo «Portada · Capítulo 1».
 * - Por lo mismo, **la portadilla** (B7): antes de la primera línea de cuerpo del libro, un título de un
 *   documento sin cuerpo que no va seguido de texto antes de otro título de su nivel o más alto (el título y
 *   el autor del libro) baja por debajo del índice, y no se une al primer capítulo («Don Quijote · Capítulo 1»).
 *   Una «Primera parte» con su propia página y al mismo nivel que sus capítulos en el índice cae en la misma
 *   regla y baja también: es el límite conocido.
 */
internal object BookLines {
    fun of(
        documents: List<SpineDocument>,
        toc: List<TocEntry>,
    ): List<TextLine> {
        val paths = SpinePaths(documents)
        val notes = NoteBodies.of(documents, paths)
        val layout = TocLayout.of(documents, toc, paths, notes)
        val pieces = ArrayList<Piece>()
        documents.forEachIndexed { d, document ->
            if (!notes.isNotesDocument(d)) collect(d, document.content, layout, notes, pieces)
        }
        return lines(Settler(layout.floor).settle(pieces))
    }

    /** Los trozos del documento [document]: sus etiquetas del índice, sus títulos, su cuerpo y sus escenas. */
    private fun collect(
        document: Int,
        content: XhtmlContent,
        layout: TocLayout,
        notes: NoteBodies,
        pieces: MutableList<Piece>,
    ) {
        val blocks = content.blocks
        for (b in 0..blocks.size) {
            layout.labelsAt(document, b).mapTo(pieces) { Piece.Heading(it.text, it.level, Kind.LABEL, document) }
            when (val block = blocks.getOrNull(b)) {
                is XhtmlBlock.Title -> pieces += title(document, b, block, blocks, layout)
                is XhtmlBlock.Paragraph -> paragraph(document, b, block, layout, notes)?.let { pieces += it }
                XhtmlBlock.SceneBreak -> pieces += Piece.Break
                null -> Unit
            }
        }
    }

    /** Un título, al nivel que le da el índice; un subtítulo, al de su título. */
    private fun title(
        document: Int,
        block: Int,
        title: XhtmlBlock.Title,
        blocks: List<XhtmlBlock>,
        layout: TocLayout,
    ): Piece.Heading {
        val main = title.subtitleOf ?: block
        val level = layout.titleLevel(document, main, blocks[main] as? XhtmlBlock.Title ?: title)
        val kind = if (layout.isClaimed(document, main)) Kind.CLAIMED else Kind.OWN
        return Piece.Heading(title.text, level, kind, document)
    }

    /** Un párrafo: cuerpo, un título si el índice lo hace título, o nada si es una nota. */
    private fun paragraph(
        document: Int,
        block: Int,
        paragraph: XhtmlBlock.Paragraph,
        layout: TocLayout,
        notes: NoteBodies,
    ): Piece? {
        val level = layout.paragraphLevel(document, block)
        return when {
            notes.isNote(document, block) -> null
            level != null -> Piece.Heading(paragraph.text, level, Kind.CLAIMED, document)
            else -> Piece.Body(paragraph, document)
        }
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
                // solo tras cuerpo: tras un título, o al principio, el separador no separa nada
                Piece.Break -> sceneBreak = lines.lastOrNull()?.role == LineRole.BODY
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

    /** De dónde sale un título: una etiqueta del índice, un título que el índice nombra o uno que no nombra. */
    private enum class Kind { LABEL, CLAIMED, OWN }

    private sealed interface Piece {
        class Heading(
            val text: String,
            val level: Int,
            val kind: Kind,
            val document: Int,
        ) : Piece {
            fun at(level: Int): Heading = Heading(text, level, kind, document)
        }

        class Body(
            val paragraph: XhtmlBlock.Paragraph,
            val document: Int,
        ) : Piece

        data object Break : Piece
    }

    /**
     * Las etiquetas huérfanas fuera y la portadilla abajo, en una pasada de atrás adelante (B16): a cada título
     * le basta saber si queda cuerpo detrás y cuál es el título más alto que hay antes de ese cuerpo.
     */
    private class Settler(private val floor: Int) {
        private var bodyAhead = false

        /** El nivel más alto (el número más bajo) de los títulos entre aquí y el siguiente cuerpo. */
        private var highestAhead = Int.MAX_VALUE

        fun settle(pieces: List<Piece>): List<Piece> {
            val firstBody = pieces.indexOfFirst { it is Piece.Body }
            val withBody = pieces.mapNotNullTo(HashSet()) { (it as? Piece.Body)?.document }
            val out = ArrayList<Piece>(pieces.size)
            for (i in pieces.indices.reversed()) {
                val frontMatter = firstBody < 0 || i < firstBody
                when (val piece = pieces[i]) {
                    is Piece.Heading -> heading(piece, frontMatter && piece.document !in withBody)?.let { out += it }
                    is Piece.Body -> {
                        bodyAhead = true
                        highestAhead = Int.MAX_VALUE
                        out += piece
                    }
                    Piece.Break -> out += piece
                }
            }
            return out.asReversed()
        }

        /**
         * [heading] como se queda: fuera si es una etiqueta sin texto detrás antes de un título de su nivel o más
         * alto; un nivel por debajo del índice si es un título de la portadilla ([titlePage]) en ese caso.
         */
        private fun heading(
            heading: Piece.Heading,
            titlePage: Boolean,
        ): Piece.Heading? {
            val orphan = !bodyAhead || highestAhead <= heading.level
            val settled = when {
                !orphan -> heading
                heading.kind == Kind.LABEL -> null
                titlePage -> heading.at(maxOf(floor, heading.level + 1))
                else -> heading
            }
            // una etiqueta que no se pone cuenta igual para las de delante: va antes del mismo título que ellas
            highestAhead = minOf(highestAhead, settled?.level ?: heading.level)
            return settled
        }
    }
}
