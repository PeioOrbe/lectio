package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.CleanResult
import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.DocumentComposer
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.LineRole
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.RemovedSpan
import app.lectio.engine.ingest.TextCleaner
import app.lectio.engine.ingest.TextLine
import app.lectio.engine.ingest.TextRun

/** Los umbrales de las notas al pie y de las llamadas voladas (docs/05 §3.8). */
data class FootnoteConfig(
    /** La franja inferior de la página donde puede haber notas: el tercio de docs/05 §3.8. */
    val lowerFraction: Float = ONE_THIRD,
    /**
     * «Fuente menor que la modal»: por debajo de esta fracción del cuerpo. Una nota va a 8 o 9 pt
     * con un cuerpo de 11 (0,73 a 0,82); el margen deja fuera el ruido de redondeo del extractor.
     */
    val maxSizeRatio: Float = 0.93f,
    /** Una llamada volada tiene una fuente menor que esta fracción de la del trozo dominante. */
    val callMaxSizeRatio: Float = 0.8f,
    /** Y su línea base, más alta que la de la línea en más de esta fracción del tamaño de la línea. */
    val callMinRaiseRatio: Float = 0.15f,
) {
    init {
        require(lowerFraction in 0f..1f) { "franja de notas fuera de [0, 1]: $lowerFraction" }
        require(maxSizeRatio > 0f && callMaxSizeRatio > 0f) { "proporciones de tamaño no positivas" }
    }
}

private const val ONE_THIRD = 1f / 3

/**
 * Notas al pie y llamadas voladas (docs/05 §3.8).
 *
 * **Notas.** Una línea del tercio inferior de la página, con fuente menor que la del cuerpo, que
 * empieza por una cifra o un símbolo (`*`, `†`, `‡`, `§`, `¶` o un volado `¹²³`) abre una nota; las
 * líneas pequeñas que la siguen sin marca son su continuación. Pasan a [LineRole.FOOTNOTE]: se
 * separan del flujo y quedan accesibles (docs/10 §63b). Dentro de una nota las líneas se unen con
 * espacio y cada nota acaba en fin de párrafo, así [DocumentComposer] da una nota por elemento. Si
 * la última nota de una página no acaba en punto, las primeras líneas pequeñas sin marca de la
 * página siguiente son su continuación: las notas largas saltan de página.
 *
 * **Llamadas.** En las líneas de cuerpo, un trozo de cifras o símbolos con fuente menor que 0,8
 * veces la del dominante y con la línea base elevada es una llamada: se quita, porque si no
 * «palabra12» llega al RSVP como una palabra y estropea el ORP. También los dígitos volados de
 * Unicode (`¹²³…`) pegados a una palabra. No se quita lo que va pegado a una cifra (`10⁶` es un
 * exponente) ni el `²` o `³` detrás de una palabra de una o dos letras (`m²`, `km³`).
 *
 * Sin geometría (TXT, Markdown) solo se quitan los volados de Unicode. Un [RemovedSpan] por nota y
 * otro por llamada.
 */
class FootnoteCleaner(private val config: FootnoteConfig = FootnoteConfig()) : TextCleaner {
    override val id: String = CleanerIds.FOOTNOTES

    override fun clean(doc: DocumentModel): CleanResult {
        val notes = if (doc.meta.hasGeometry) findNotes(doc) else emptyList()
        val noteBreaks = HashMap<Pair<Int, Int>, LineBreak>()
        notes.forEachIndexed { k, n ->
            val next = notes.getOrNull(k + 1)
            noteBreaks[n.page to n.line] = if (next != null && !next.opens) LineBreak.SPACE else LineBreak.PARAGRAPH
        }
        val removed = noteSpans(doc, notes).toMutableList()
        val pages = doc.pages.mapIndexed { p, page ->
            page.copy(
                lines = page.lines.mapIndexed { i, line ->
                    val noteBreak = noteBreaks[p to i]
                    when {
                        noteBreak != null -> line.copy(
                            role = LineRole.FOOTNOTE,
                            breakAfter = noteBreak,
                            headingLevel = 0,
                        )
                        line.role == LineRole.BODY -> stripCalls(line, doc.meta.hasGeometry) { call ->
                            removed += RemovedSpan(id, page.index, call)
                        }
                        else -> line
                    }
                },
            )
        }
        return CleanResult(doc.copy(pages = pages), removed = removed)
    }

    /** Una línea de nota: página y línea dentro de ella, y si abre una nota nueva o sigue la anterior. */
    private data class NoteLine(
        val page: Int,
        val line: Int,
        val opens: Boolean,
    )

    /** Las líneas de nota de todo el documento, en orden. */
    private fun findNotes(doc: DocumentModel): List<NoteLine> {
        val body = BodyFont.of(doc)
        val notes = ArrayList<NoteLine>()
        var carry = false
        doc.pages.forEachIndexed { p, page ->
            var inNote = false
            var first = true
            page.lines.forEachIndexed { i, line ->
                val small = isNoteCandidate(line, page, body)
                when {
                    line.text.isBlank() -> if (inNote) notes += NoteLine(p, i, opens = false)
                    !small -> inNote = false
                    startsWithMarker(line.text) -> {
                        notes += NoteLine(p, i, opens = true)
                        inNote = true
                    }
                    inNote || (carry && first) -> {
                        notes += NoteLine(p, i, opens = false)
                        inNote = true
                    }
                }
                if (small) first = false
            }
            val last = notes.lastOrNull()
            carry = last != null && last.page == p && !endsSentence(page.lines[last.line].text)
        }
        return notes
    }

    /** Del tercio inferior, de cuerpo todavía y con fuente menor que la del cuerpo. */
    private fun isNoteCandidate(
        line: TextLine,
        page: Page,
        body: BodyFont,
    ): Boolean = line.role == LineRole.BODY &&
        body.size > 0f &&
        page.heightPt > 0f &&
        line.y > page.heightPt * (1f - config.lowerFraction) &&
        line.fontSize < body.size * config.maxSizeRatio &&
        line.text.isNotBlank()

    /** Un [RemovedSpan] por nota, con su texto entero, en la página donde empieza. */
    private fun noteSpans(
        doc: DocumentModel,
        notes: List<NoteLine>,
    ): List<RemovedSpan> {
        val spans = ArrayList<Pair<Int, StringBuilder>>()
        for (n in notes) {
            val text = DocumentComposer.tidy(doc.pages[n.page].lines[n.line].text)
            if (n.opens || spans.isEmpty()) spans += doc.pages[n.page].index to StringBuilder()
            val sb = spans.last().second
            if (text.isNotEmpty()) {
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(text)
            }
        }
        return spans.map { (page, sb) -> RemovedSpan(id, page, sb.toString()) }
    }

    /**
     * La línea sin sus llamadas; [onCall] recibe cada una. Con [geometric], también los trozos
     * volados; sin geometría, solo los dígitos volados de Unicode.
     */
    private fun stripCalls(
        line: TextLine,
        geometric: Boolean,
        onCall: (String) -> Unit,
    ): TextLine {
        val text = line.text
        val ranges = ArrayList<IntRange>()
        if (geometric) ranges += raisedRuns(line)
        for (m in SUPERSCRIPT_RUN.findAll(text)) {
            if (ranges.none { it.first <= m.range.last && m.range.first <= it.last } && isCall(text, m.range)) {
                ranges += m.range
            }
        }
        if (ranges.isEmpty()) return line
        ranges.sortBy { it.first }
        ranges.forEach { onCall(text.substring(it)) }
        return line.copy(runs = removeRanges(line.runs, ranges))
    }

    /** Los trozos que son llamadas voladas, como rangos del texto de la línea sin sus espacios. */
    private fun raisedRuns(line: TextLine): List<IntRange> {
        val text = line.text
        val dominant = line.dominant
        val out = ArrayList<IntRange>()
        var offset = 0
        for (run in line.runs) {
            val start = offset
            offset += run.text.length
            val lead = run.text.length - run.text.trimStart().length
            val core = run.text.trim()
            val raised = run.y < line.y - config.callMinRaiseRatio * line.fontSize
            val small = run.fontSize < dominant.fontSize * config.callMaxSizeRatio
            val looksLikeCall = raised && small && CALL_TEXT.matches(core)
            if (run !== dominant && looksLikeCall) {
                val range = (start + lead) until (start + lead + core.length)
                if (isCall(text, range)) out += range
            }
        }
        return out
    }

    private fun startsWithMarker(text: String): Boolean {
        val c = text.firstOrNull { !it.isWhitespace() } ?: return false
        return c.isDigit() || c in MARKER_SYMBOLS || c in SUPERSCRIPTS
    }

    private fun endsSentence(text: String): Boolean = text.trimEnd().lastOrNull()?.let { it in SENTENCE_END } ?: true

    private companion object {
        const val SUPERSCRIPTS = "¹²³⁴⁵⁶⁷⁸⁹⁰"
        const val MARKER_SYMBOLS = "*†‡§¶"
        const val SENTENCE_END = ".?!»”\")"

        /** Lo que va pegado a una palabra y puede preceder a una llamada: letras y signos de cierre. */
        const val CLOSING = ".,;:?!»”’\")]"

        /** Palabras de hasta dos letras sin tilde con `²` o `³` (`m²`, `km³`): unidades, no llamadas. */
        const val MAX_UNIT_LETTERS = 2

        val SUPERSCRIPT_RUN = Regex("[$SUPERSCRIPTS]+")

        /** Cifras o símbolos, con comas entre varias llamadas (`1,2`). */
        val CALL_TEXT = Regex("[0-9$MARKER_SYMBOLS$SUPERSCRIPTS]+(,[0-9$MARKER_SYMBOLS$SUPERSCRIPTS]+)*")

        /** Una llamada va pegada a una palabra o a su signo de cierre, y no es el exponente de una unidad. */
        fun isCall(
            text: String,
            range: IntRange,
        ): Boolean {
            val prev = text.getOrNull(range.first - 1) ?: return false
            val attached = prev.isLetter() || prev in CLOSING
            val word = text.substring(0, range.first).takeLastWhile { it.isLetter() }
            val unit = text.substring(range) in UNIT_EXPONENTS &&
                word.length in 1..MAX_UNIT_LETTERS &&
                word.all { it in 'a'..'z' || it in 'A'..'Z' }
            return attached && !unit
        }

        private val UNIT_EXPONENTS = setOf("2", "3", "²", "³")

        /** Los trozos sin los caracteres de [ranges] (posiciones del texto de la línea); fuera los vacíos. */
        fun removeRanges(
            runs: List<TextRun>,
            ranges: List<IntRange>,
        ): List<TextRun> {
            var offset = 0
            val kept = runs.map { run ->
                val start = offset
                offset += run.text.length
                val text = buildString {
                    run.text.forEachIndexed { i, c -> if (ranges.none { (start + i) in it }) append(c) }
                }
                run.copy(text = text)
            }.filter { it.text.isNotEmpty() }
            return kept.ifEmpty { listOf(runs.first().copy(text = "")) }
        }
    }
}
