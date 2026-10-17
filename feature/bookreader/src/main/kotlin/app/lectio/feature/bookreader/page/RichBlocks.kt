package app.lectio.feature.bookreader.page

import app.lectio.core.model.StyleKind
import app.lectio.core.model.StyleSpan
import app.lectio.core.model.TextStyles

/**
 * Los bloques de una sección del cuerpo, en el orden en que se leen (§4 «Bloques»): títulos, cambios de
 * escena y párrafos, cada uno con lo que la página rica necesita para medirlo. Kotlin puro.
 *
 * - **Párrafos.** Las rachas sin `\n`, sin los blancos de los extremos: el texto es la subcadena exacta del
 *   cuerpo (`bodyStart` es su primer carácter que no es blanco), así que el mapa a la maqueta es la identidad
 *   desplazada ([OffsetMap.startingAt]). Una racha en blanco no es párrafo.
 * - **Títulos.** No están en el cuerpo: salen de `styles.headings`. Los que caen entre el principio del
 *   capítulo y su primer carácter son su título: [HeadingRole.TITLE] el primero y [HeadingRole.SUBTITLE] los
 *   demás; los de más adentro, [HeadingRole.INNER]. Si el arranque no trae ninguno —un texto sin estilos—, el
 *   título es la etiqueta **entera** del segmento CHAPTER, sin inventar un subtítulo; un texto sin capítulos
 *   no tiene título.
 * - **Cambios de escena.** [StyleKind.SCENE_BREAK] da un [RichBlock.SceneBreak], salvo en el arranque del
 *   capítulo o donde hay un título: ahí ya hay un corte, y el adorno sobraría.
 * - **Citas.** Un párrafo con [StyleKind.QUOTE] es [ParagraphKind.QUOTE]; los que van justo detrás del título,
 *   antes de cualquier otra cosa, son el epígrafe ([ParagraphKind.EPIGRAPH]).
 * - **Sangría.** El primer renglón de un párrafo normal se sangra, salvo el primero del capítulo y el que va
 *   detrás de un título, un cambio de escena o una cita.
 * - **Cursiva y negrita.** [StyleKind.ITALIC] y [StyleKind.BOLD], recortadas a cada párrafo en offsets locales.
 *
 * Lo que depende de lo anterior —el epígrafe, la sangría del primer párrafo de una sección— se mira en el
 * cuerpo, no en la sección anterior: los bloques de un capítulo partido en secciones son los mismos que los
 * del capítulo entero. Como en [TextStyles], los títulos y los cambios de escena van al principio de un
 * párrafo (o al final del cuerpo); uno que caiga a mitad de párrafo se pone delante del siguiente.
 *
 * La sección es una de las de [Sections]: empieza en un principio de párrafo y, si no es la primera del
 * capítulo, después de su primer carácter.
 */
object RichBlocks {
    fun of(
        body: String,
        range: SectionRange,
        styles: TextStyles,
        chapter: ChapterRange,
    ): List<RichBlock> = SectionWalk(ChapterView(body, styles, chapter), range).blocks()
}

/** Lo que vale para el capítulo entero, sea cual sea la sección que se pide. */
private class ChapterView(
    val body: String,
    val styles: TextStyles,
    val chapter: ChapterRange,
) {
    /** El primer carácter del capítulo que no es blanco; el final del capítulo si no hay ninguno. */
    val textStart: Int = firstNonBlank(body, chapter.bodyStart, chapter.bodyEnd)

    val quotes = QuoteIndex(styles.spans.filter { it.kind == StyleKind.QUOTE })

    val titles: List<RichBlock.Heading> = titlesOf()

    /** Los offsets de los títulos y los cambios de escena de dentro del capítulo, pasado su arranque. */
    private val marks: List<Int> = run {
        val headings = styles.headings.map { it.bodyOffset }
        val breaks = styles.spans.filter { it.kind == StyleKind.SCENE_BREAK }.map { it.start }
        (headings + breaks).filter { it > textStart && it < chapter.bodyEnd }
    }

    /**
     * Donde acaba el epígrafe: el primer párrafo detrás del título que no es una cita, o lo primero que no es
     * un párrafo. Sin título no hay epígrafe.
     */
    val epigraphEnd: Int = run {
        val firstMark = marks.minOrNull() ?: chapter.bodyEnd
        val firstProse = paragraphsIn(body, textStart, firstMark).firstOrNull { !quotes.covers(it) }
        if (titles.isEmpty()) textStart else firstProse?.first ?: firstMark
    }

    /** El arranque del capítulo, de su principio a su primer carácter: donde van su título y sus subtítulos. */
    fun inTitleZone(offset: Int): Boolean {
        val inChapter = offset < chapter.bodyEnd || chapter.bodyEnd >= body.length
        return offset >= chapter.bodyStart && offset <= textStart && inChapter
    }

    /** Si algún título o cambio de escena de dentro del capítulo cae en `[from, to)`. */
    fun hasMarkIn(
        from: Int,
        to: Int,
    ): Boolean = marks.any { it >= from && it < to }

    private fun titlesOf(): List<RichBlock.Heading> {
        val zone = styles.headings.filter { inTitleZone(it.bodyOffset) }
        val label = chapter.label.takeIf { chapter.segmentId != null && it.isNotBlank() }
        return when {
            zone.isNotEmpty() -> zone.mapIndexed { i, h ->
                val role = if (i == 0) HeadingRole.TITLE else HeadingRole.SUBTITLE
                RichBlock.Heading(h.text, role, h.level, h.bodyOffset)
            }
            label != null -> listOf(RichBlock.Heading(label, HeadingRole.TITLE, 1, chapter.bodyStart))
            else -> emptyList()
        }
    }
}

/** El recorrido de una sección: los títulos y las escenas que le tocan, intercalados con sus párrafos. */
private class SectionWalk(
    private val view: ChapterView,
    private val range: SectionRange,
) {
    private val opensChapter = range.bodyStart <= view.textStart
    private val runs = view.styles.spans.filter {
        (it.kind == StyleKind.ITALIC || it.kind == StyleKind.BOLD) &&
            it.start < range.bodyEnd &&
            it.end > range.bodyStart
    }

    fun blocks(): List<RichBlock> {
        val pending = ArrayDeque(marks())
        val blocks = ArrayList<RichBlock>()
        var afterBreak = startsAfterBreak()
        for (paragraph in paragraphsIn(view.body, range.bodyStart, range.bodyEnd)) {
            while (pending.isNotEmpty() && pending.first().bodyOffset <= paragraph.first) {
                blocks += pending.removeFirst()
                afterBreak = true
            }
            val block = paragraphOf(paragraph.first, paragraph.last + 1, afterBreak)
            blocks += block
            afterBreak = block.kind != ParagraphKind.NORMAL
        }
        blocks += pending
        return blocks
    }

    /** Los títulos y los cambios de escena de la sección, por su offset. */
    private fun marks(): List<RichBlock> {
        val inner = view.styles.headings
            .filter { inSection(it.bodyOffset) && !view.inTitleZone(it.bodyOffset) }
            .map { RichBlock.Heading(it.text, HeadingRole.INNER, it.level, it.bodyOffset) }
        val headed = inner.map { it.bodyOffset }.toSet()
        val breaks = view.styles.spans
            .filter { it.kind == StyleKind.SCENE_BREAK && inSection(it.start) && it.start > view.textStart }
            .map { it.start }
            .filter { it !in headed }
            .distinct()
            .map { RichBlock.SceneBreak(it) }
        val titles = if (opensChapter) view.titles else emptyList()
        return (titles + inner + breaks).sortedBy { it.bodyOffset }
    }

    /** Lo de la sección y, en la que acaba el cuerpo, lo que va detrás de su último párrafo. */
    private fun inSection(offset: Int): Boolean =
        offset in range.bodyStart until range.bodyEnd || (offset == range.bodyEnd && offset == view.body.length)

    private fun paragraphOf(
        start: Int,
        end: Int,
        afterBreak: Boolean,
    ): RichBlock.Paragraph {
        val kind = when {
            !view.quotes.covers(start until end) -> ParagraphKind.NORMAL
            start < view.epigraphEnd -> ParagraphKind.EPIGRAPH
            else -> ParagraphKind.QUOTE
        }
        val spans = runs
            .filter { it.start < end && it.end > start }
            .map { LocalSpan(it.kind, maxOf(it.start, start) - start, minOf(it.end, end) - start) }
        return RichBlock.Paragraph(start, end, kind, kind == ParagraphKind.NORMAL && !afterBreak, spans)
    }

    /**
     * Si el primer párrafo de la sección va detrás de un corte, mirando lo que hay antes en el cuerpo y no en
     * la sección anterior: el arranque del capítulo, una cita, o un título o una escena entre el párrafo
     * anterior y este. Así un capítulo da los mismos bloques entero que partido.
     */
    private fun startsAfterBreak(): Boolean {
        val chapterStart = view.chapter.bodyStart
        val previousEnd = lastNonBlankEnd(view.body, chapterStart, range.bodyStart)
        val previousStart = view.body.lastIndexOf('\n', previousEnd - 1).coerceAtLeast(chapterStart - 1) + 1
        val previous = firstNonBlank(view.body, previousStart, previousEnd) until previousEnd
        return opensChapter ||
            previous.isEmpty() ||
            view.quotes.covers(previous) ||
            view.hasMarkIn(previous.first + 1, range.bodyStart)
    }
}

/** Las citas del texto, unidas y ordenadas, para preguntar si un párrafo es de alguna. */
private class QuoteIndex(spans: List<StyleSpan>) {
    private val starts: IntArray
    private val ends: IntArray

    init {
        val mergedStarts = ArrayList<Int>()
        val mergedEnds = ArrayList<Int>()
        for (span in spans.filter { it.end > it.start }.sortedBy { it.start }) {
            if (mergedEnds.isNotEmpty() && span.start <= mergedEnds.last()) {
                mergedEnds[mergedEnds.lastIndex] = maxOf(mergedEnds.last(), span.end)
            } else {
                mergedStarts += span.start
                mergedEnds += span.end
            }
        }
        starts = mergedStarts.toIntArray()
        ends = mergedEnds.toIntArray()
    }

    /** Si alguna cita toca los caracteres de [paragraph]; uno vacío no toca ninguna. */
    fun covers(paragraph: IntRange): Boolean {
        // la primera cita que acaba después del principio del párrafo
        var low = 0
        var high = ends.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (ends[mid] <= paragraph.first) low = mid + 1 else high = mid
        }
        return !paragraph.isEmpty() && low < starts.size && starts[low] <= paragraph.last
    }
}

/** Los párrafos de `[from, to)`: cada racha sin `\n` sin sus blancos, como `[primero, último]`; las vacías no. */
private fun paragraphsIn(
    body: String,
    from: Int,
    to: Int,
): Sequence<IntRange> = sequence {
    var position = from
    while (position < to) {
        val newline = body.indexOf('\n', position).let { if (it < 0 || it > to) to else it }
        val start = firstNonBlank(body, position, newline)
        if (start < newline) yield(start until lastNonBlankEnd(body, start, newline))
        position = newline + 1
    }
}

/** El primer carácter de `[from, to)` que no es blanco, o [to]. */
private fun firstNonBlank(
    body: String,
    from: Int,
    to: Int,
): Int {
    var index = from
    while (index < to && body[index].isWhitespace()) index++
    return index
}

/** Uno más que el último carácter de `[from, to)` que no es blanco; [from] si son todos blancos. */
private fun lastNonBlankEnd(
    body: String,
    from: Int,
    to: Int,
): Int {
    var end = to
    while (end > from && body[end - 1].isWhitespace()) end--
    return end
}
