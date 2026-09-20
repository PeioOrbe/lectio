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
import kotlin.math.max

/** Los umbrales de las notas al pie y de las llamadas voladas (docs/05 §3.8). */
data class FootnoteConfig(
    /** La franja inferior de la página donde se ancla un bloque de notas: el tercio de docs/05 §3.8. */
    val lowerFraction: Float = ONE_THIRD,
    /**
     * Hasta dónde puede subir, desde abajo, un bloque de notas anclado en la franja inferior. Las
     * notas de un libro de humanidades pasan a menudo de la mitad de la página; letra pequeña
     * seguida desde más arriba es una página en letra pequeña (un apéndice, una cita larga), no
     * un bloque de notas, y se deja en el cuerpo.
     */
    val maxNotesFraction: Float = 0.6f,
    /**
     * Dos líneas seguidas de un bloque de notas distan como mucho este múltiplo de su tamaño de
     * letra: el interlineado de una nota ronda 1,2 veces su cuerpo, y el espacio entre dos notas
     * añade algo. Un hueco mayor separa las notas de lo que tienen encima.
     */
    val maxNoteGapFactor: Float = 2.5f,
    /**
     * «Fuente menor que la modal»: por debajo de esta fracción del cuerpo. Una nota va a 8 o 9 pt
     * con un cuerpo de 11 (0,73 a 0,82); el margen deja fuera el ruido de redondeo del extractor.
     * Una cita en bloque a 10 pt también queda por debajo (0,91): lo que la separa de una nota es
     * que tiene cuerpo debajo.
     */
    val maxSizeRatio: Float = 0.93f,
    /** Una llamada volada tiene una fuente menor que esta fracción de la del trozo dominante. */
    val callMaxSizeRatio: Float = 0.8f,
    /** Y su línea base, más alta que la de la línea en más de esta fracción del tamaño de la línea. */
    val callMinRaiseRatio: Float = 0.15f,
) {
    init {
        require(lowerFraction in 0f..1f) { "franja de notas fuera de [0, 1]: $lowerFraction" }
        require(maxNotesFraction in lowerFraction..1f) {
            "el bloque de notas no puede subir menos que su franja: $maxNotesFraction < $lowerFraction"
        }
        require(maxNoteGapFactor > 0f) { "hueco entre notas no positivo: $maxNoteGapFactor" }
        require(maxSizeRatio > 0f && callMaxSizeRatio > 0f) { "proporciones de tamaño no positivas" }
    }
}

private const val ONE_THIRD = 1f / 3

/**
 * Notas al pie y llamadas voladas (docs/05 §3.8).
 *
 * **Notas.** Un bloque de líneas seguidas con fuente menor que la del cuerpo es de notas si llega
 * al tercio inferior de la página y **cierra la página o la columna**: lo que viene después es
 * otra columna (más arriba), nada, o algo que no es prosa (un número de página). Una cita en
 * bloque en letra menor, con cuerpo debajo, no es una nota aunque esté en el tercio inferior. El
 * tercio es el ancla, no el límite: desde él, el bloque sube por las líneas pequeñas contiguas
 * (sin un hueco mayor que [FootnoteConfig.maxNoteGapFactor] veces su letra), porque una nota larga
 * puede empezar a media página; si la letra pequeña sigue más arriba de
 * [FootnoteConfig.maxNotesFraction], es una página en letra pequeña y no se toca.
 *
 * Dentro del bloque, una nota empieza en una línea con marca: `*`, `†`, `‡`, `§`, `¶`, un volado
 * (`¹²³` o un trozo de cifras elevado y pequeño) o de una a tres cifras seguidas de espacio, punto
 * o paréntesis. Con una nota abierta, una marca de cifras solo abre otra si es el número siguiente
 * (o un 1, que es el principio de un capítulo): «1930, p. 45.» o «23 y siguientes» siguen la nota
 * anterior. Las líneas que siguen sin marca son su continuación. Las líneas del bloque antes de la
 * primera marca (un pie de figura) se quedan en el cuerpo.
 *
 * Las notas pasan a [LineRole.FOOTNOTE]: se separan del flujo y quedan accesibles (docs/10 §63b).
 * Dentro de una nota las líneas se unen con espacio y cada nota acaba en fin de párrafo, así
 * [DocumentComposer] da una nota por elemento. Si la última nota de una página no acaba en punto,
 * el primer bloque de notas de la página siguiente empieza por su continuación: las notas largas
 * saltan de página.
 *
 * **Llamadas.** En las líneas de cuerpo, un trozo de cifras o símbolos con fuente menor que 0,8
 * veces la del dominante y con la línea base elevada, pegado a una palabra o a su signo de cierre,
 * es una llamada: se quita, porque si no «palabra12» llega al RSVP como una palabra y estropea el
 * ORP. También los dígitos volados de Unicode (`¹²³…`) pegados a una palabra. Lo que va pegado a
 * una cifra (`10⁶`) o es el `²` o `³` de una unidad de una o dos letras (`m²`, `km³`) es un
 * exponente: se queda, y si llega como trozo elevado de cifras normales se reescribe con volados de
 * Unicode, porque este limpiador es el último que ve la geometría y, pegado, «10» y «11» darían
 * «1011», un número que no está en el texto.
 *
 * Sin geometría (TXT, Markdown) solo se quitan los volados de Unicode. Un [RemovedSpan] por nota y
 * otro por llamada.
 */
class FootnoteCleaner(config: FootnoteConfig = FootnoteConfig()) : TextCleaner {
    override val id: String = CleanerIds.FOOTNOTES

    private val finder = NoteFinder(config)
    private val stripper = CallStripper(config)

    override fun clean(doc: DocumentModel): CleanResult {
        val notes = if (doc.meta.hasGeometry) finder.find(doc) else emptyList()
        val noteBreaks = breaks(doc, notes)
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
                        line.role == LineRole.BODY -> stripper.strip(line, doc.meta.hasGeometry) { call ->
                            removed += RemovedSpan(id, page.index, call)
                        }
                        else -> line
                    }
                },
            )
        }
        return CleanResult(doc.copy(pages = pages), removed = removed)
    }

    /**
     * Cómo se une cada línea de nota con la siguiente: espacio si la siguiente con texto sigue la
     * misma nota, fin de párrafo si abre otra o no hay más. Las líneas vacías no cuentan: el
     * compositor se las salta.
     */
    private fun breaks(
        doc: DocumentModel,
        notes: List<NoteLine>,
    ): Map<Pair<Int, Int>, LineBreak> {
        val out = HashMap<Pair<Int, Int>, LineBreak>()
        var next: NoteLine? = null
        for (n in notes.asReversed()) {
            out[n.page to n.line] = if (next != null && !next.opens) LineBreak.SPACE else LineBreak.PARAGRAPH
            if (doc.pages[n.page].lines[n.line].text.isNotBlank()) next = n
        }
        return out
    }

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
}

/**
 * Una línea de nota: su página (posición en el documento) y su línea dentro de ella, si abre una
 * nota nueva o sigue la anterior, y el número de su nota (null si la marca es un símbolo).
 */
private data class NoteLine(
    val page: Int,
    val line: Int,
    val opens: Boolean,
    val number: Int?,
)

/** La nota abierta: la última marca que se vio. */
private data class OpenNote(val number: Int?)

/** La marca con que empieza una línea: su número, si lo tiene, y si es inequívoca (símbolo o volado). */
private data class Marker(
    val number: Int?,
    val strong: Boolean,
)

/** Más pequeño que el dominante de [line] y con la línea base elevada: un volado. */
private fun FootnoteConfig.isRaised(
    run: TextRun,
    line: TextLine,
): Boolean = run.y < line.y - callMinRaiseRatio * line.fontSize &&
    run.fontSize < line.dominant.fontSize * callMaxSizeRatio

/** Los dígitos volados de Unicode, en el orden de su valor: `⁰` es el 0. */
private const val SUPERSCRIPT_DIGITS = "⁰¹²³⁴⁵⁶⁷⁸⁹"
private const val MARKER_SYMBOLS = "*†‡§¶"

/** Cifras o símbolos, con comas entre varias llamadas (`1,2`). */
private val CALL_TEXT = Regex("[0-9$MARKER_SYMBOLS$SUPERSCRIPT_DIGITS]+(,[0-9$MARKER_SYMBOLS$SUPERSCRIPT_DIGITS]+)*")

/** Dos líneas cuyas bases distan menos que esto están en el mismo renglón. */
private const val SAME_ROW_PT = 1f

/** Dónde están las notas de un documento con geometría (la primera mitad de [FootnoteCleaner]). */
private class NoteFinder(private val config: FootnoteConfig) {
    /** Las líneas de nota de todo el documento, en orden. */
    fun find(doc: DocumentModel): List<NoteLine> {
        val body = BodyFont.of(doc)
        val notes = ArrayList<NoteLine>()
        var carry: OpenNote? = null
        doc.pages.forEachIndexed { p, page ->
            for (run in smallRuns(page, body)) {
                val from = notesFrom(page, run) ?: continue
                notes += markNotes(p, page, run.subList(from, run.size), carry)
                carry = null
            }
            val last = notes.lastOrNull { doc.pages[it.page].lines[it.line].text.isNotBlank() }
            carry = if (last != null && last.page == p && !endsSentence(page.lines[last.line].text)) {
                OpenNote(last.number)
            } else {
                null
            }
        }
        return notes
    }

    /**
     * Los tramos de líneas pequeñas seguidas de una página, como índices de las que tienen texto.
     * Las líneas vacías no cortan un tramo; una línea de cuerpo o una subida (otra columna), sí.
     */
    private fun smallRuns(
        page: Page,
        body: BodyFont,
    ): List<List<Int>> {
        val runs = ArrayList<List<Int>>()
        var current = ArrayList<Int>()
        page.lines.forEachIndexed { i, line ->
            if (line.text.isNotBlank()) {
                val small = isSmall(line, body)
                val continues = small && current.isNotEmpty() && line.y >= page.lines[current.last()].y - SAME_ROW_PT
                if (!continues && current.isNotEmpty()) {
                    runs += current
                    current = ArrayList()
                }
                if (small) current += i
            }
        }
        if (current.isNotEmpty()) runs += current
        return runs
    }

    /** De cuerpo todavía, con texto y con fuente menor que la del cuerpo. */
    private fun isSmall(
        line: TextLine,
        body: BodyFont,
    ): Boolean = line.role == LineRole.BODY &&
        body.size > 0f &&
        line.fontSize < body.size * config.maxSizeRatio &&
        line.text.isNotBlank()

    /**
     * Desde qué posición de [run] puede haber notas, o null si el tramo no es un bloque de notas:
     * no llega al tercio inferior, no cierra la página o la columna, o la letra pequeña sube más
     * de lo que sube un bloque de notas.
     */
    private fun notesFrom(
        page: Page,
        run: List<Int>,
    ): Int? {
        val lines = page.lines
        val anchor = run.indexOfFirst { lines[it].y > page.heightPt * (1f - config.lowerFraction) }
        if (page.heightPt <= 0f || anchor < 0 || !closesColumn(page, run.last())) return null
        var from = anchor
        while (from > 0 && contiguous(lines[run[from - 1]], lines[run[from]])) from--
        return from.takeIf { lines[run[it]].y > page.heightPt * (1f - config.maxNotesFraction) }
    }

    /** [b] sigue a [a] en el mismo bloque: sin un hueco mayor que el de dos notas seguidas. */
    private fun contiguous(
        a: TextLine,
        b: TextLine,
    ): Boolean = b.y - a.y <= config.maxNoteGapFactor * max(a.fontSize, b.fontSize)

    /**
     * Las notas del bloque [block] (índices de líneas de [page], la [p]-ésima): cada marca abre
     * una, y las líneas sin marca (y las vacías) siguen la abierta. [carry] es la nota que viene de
     * la página anterior. Las líneas vacías que cierran el bloque también son de la nota: si no,
     * cortarían el cuerpo.
     */
    private fun markNotes(
        p: Int,
        page: Page,
        block: List<Int>,
        carry: OpenNote?,
    ): List<NoteLine> {
        val notes = ArrayList<NoteLine>()
        var open = carry
        val end = (block.last() + 1 until page.lines.size).firstOrNull { page.lines[it].text.isNotBlank() }
            ?: page.lines.size
        for (i in block.first() until end) {
            val line = page.lines[i]
            val marker = if (line.text.isBlank()) null else markerOf(line)
            val current = open
            if (marker != null && opens(marker, current)) {
                notes += NoteLine(p, i, opens = true, number = marker.number)
                open = OpenNote(marker.number)
            } else if (current != null) {
                notes += NoteLine(p, i, opens = false, number = current.number)
            }
        }
        return notes
    }

    /** La marca con que empieza [line], o null si no parece la de una nota. */
    private fun markerOf(line: TextLine): Marker? {
        val text = line.text.trimStart()
        val first = text.first()
        val lead = line.runs.first { it.text.isNotBlank() }
        val raisedLead = lead !== line.dominant && config.isRaised(lead, line) && CALL_TEXT.matches(lead.text.trim())
        return when {
            first in MARKER_SYMBOLS -> Marker(number = null, strong = true)
            first in SUPERSCRIPT_DIGITS -> Marker(superscriptNumber(text), strong = true)
            raisedLead -> Marker(lead.text.trim().toIntOrNull(), strong = true)
            else -> PLAIN_MARKER.find(text)?.let { Marker(it.groupValues[1].toInt(), strong = false) }
        }
    }

    private companion object {
        const val SENTENCE_END = ".?!»”\")"

        /**
         * La marca de cifras de una nota: de una a tres, seguidas de espacio, punto o paréntesis y
         * después espacio. No lo son un año («1930, p. 45»), una cifra con coma («45, 51 y 60») ni
         * una con punto de miles («1.500»).
         */
        val PLAIN_MARKER = Regex("^(\\d{1,3})[.)]?(?=\\s|$)")

        /**
         * Después de la línea [last] no hay prosa que siga bajando en la misma columna: no hay nada,
         * lo siguiente está más arriba (otra columna) o no es prosa (un número de página, sin letras).
         */
        fun closesColumn(
            page: Page,
            last: Int,
        ): Boolean {
            val end = page.lines[last]
            val next = page.lines.subList(last + 1, page.lines.size).firstOrNull { it.text.isNotBlank() }
                ?: return true
            return next.y < end.y - SAME_ROW_PT || next.role != LineRole.BODY || next.text.none { it.isLetter() }
        }

        /**
         * Si [marker] abre una nota nueva con [open] abierta: siempre si no hay ninguna, si la marca es
         * inequívoca o si la abierta no tiene número; si no, solo el número siguiente o un 1.
         */
        fun opens(
            marker: Marker,
            open: OpenNote?,
        ): Boolean {
            val previous = open?.number
            return when {
                open == null || marker.strong || previous == null -> true
                else -> marker.number == previous + 1 || marker.number == 1
            }
        }

        /** El número de los dígitos volados con que empieza [text]: «¹²» es el 12. */
        fun superscriptNumber(text: String): Int? {
            val digits = text.takeWhile { it in SUPERSCRIPT_DIGITS }
            return digits.map { SUPERSCRIPT_DIGITS.indexOf(it) }.joinToString("").toIntOrNull()
        }

        fun endsSentence(text: String): Boolean = text.trimEnd().lastOrNull()?.let { it in SENTENCE_END } ?: true
    }
}

/** Las llamadas y los exponentes de las líneas de cuerpo (la segunda mitad de [FootnoteCleaner]). */
private class CallStripper(private val config: FootnoteConfig) {
    /**
     * La línea sin sus llamadas y con sus exponentes en volados de Unicode; [onCall] recibe cada
     * llamada. Con [geometric], también los trozos volados; sin geometría, solo los dígitos volados
     * de Unicode, que ya se ven como exponentes.
     */
    fun strip(
        line: TextLine,
        geometric: Boolean,
        onCall: (String) -> Unit,
    ): TextLine {
        val text = line.text
        val calls = ArrayList<IntRange>()
        val exponents = ArrayList<IntRange>()
        if (geometric) raisedRuns(line, calls, exponents)
        for (m in SUPERSCRIPT_RUN.findAll(text)) {
            val taken = (calls + exponents).any { it.first <= m.range.last && m.range.first <= it.last }
            if (!taken && classify(text, m.range) == Raised.CALL) calls += m.range
        }
        if (calls.isEmpty() && exponents.isEmpty()) return line
        calls.sortBy { it.first }
        calls.forEach { onCall(text.substring(it)) }
        return line.copy(runs = rewrite(line.runs, calls, exponents))
    }

    /**
     * Los trozos volados de [line], como rangos del texto de la línea sin sus espacios: a [calls]
     * las llamadas, a [exponents] los exponentes de cifras normales que hay que pasar a volados.
     */
    private fun raisedRuns(
        line: TextLine,
        calls: MutableList<IntRange>,
        exponents: MutableList<IntRange>,
    ) {
        val text = line.text
        var offset = 0
        for (run in line.runs) {
            val start = offset + run.text.length - run.text.trimStart().length
            offset += run.text.length
            val core = run.text.trim()
            if (run === line.dominant || core.isEmpty() || !config.isRaised(run, line)) continue
            val range = start until start + core.length
            val kind = classify(text, range)
            if (kind == Raised.CALL && CALL_TEXT.matches(core)) {
                calls += range
            } else if (kind == Raised.EXPONENT && EXPONENT_TEXT.matches(core)) {
                exponents += range
            }
        }
    }

    /** Qué es un volado según lo que lleva delante. */
    private enum class Raised { CALL, EXPONENT, NONE }

    private companion object {
        const val SUPERSCRIPT_MINUS = '⁻'

        /** Lo que va pegado a una palabra y puede preceder a una llamada: letras y signos de cierre. */
        const val CLOSING = ".,;:?!»”’\")]"

        /** Palabras de hasta dos letras sin tilde con `²` o `³` (`m²`, `km³`): unidades, no llamadas. */
        const val MAX_UNIT_LETTERS = 2

        val SUPERSCRIPT_RUN = Regex("[$SUPERSCRIPT_DIGITS]+")

        /** Un exponente: cifras, con su signo menos si lo lleva (`10⁻³`). */
        val EXPONENT_TEXT = Regex("[-−]?[0-9]+")

        val UNIT_EXPONENTS = setOf("2", "3", "²", "³")

        /**
         * Una llamada va pegada a una palabra o a su signo de cierre; un exponente, a una cifra, o
         * es el `²` o `³` de una unidad. Lo demás (tras un espacio, al principio) no es ninguno.
         */
        fun classify(
            text: String,
            range: IntRange,
        ): Raised {
            val prev = text.getOrNull(range.first - 1) ?: return Raised.NONE
            val word = text.substring(0, range.first).takeLastWhile { it.isLetter() }
            val unit = text.substring(range) in UNIT_EXPONENTS &&
                word.length in 1..MAX_UNIT_LETTERS &&
                word.all { it in 'a'..'z' || it in 'A'..'Z' }
            return when {
                prev.isDigit() || unit -> Raised.EXPONENT
                prev.isLetter() || prev in CLOSING -> Raised.CALL
                else -> Raised.NONE
            }
        }

        /** El volado de Unicode de [c], si es una cifra o un signo menos; si no, [c]. */
        fun superscript(c: Char): Char = when {
            c in '0'..'9' -> SUPERSCRIPT_DIGITS[c - '0']
            c == '-' || c == '−' -> SUPERSCRIPT_MINUS
            else -> c
        }

        /**
         * Los trozos sin los caracteres de [calls] y con los de [exponents] en volados (posiciones
         * del texto de la línea); fuera los trozos vacíos.
         */
        fun rewrite(
            runs: List<TextRun>,
            calls: List<IntRange>,
            exponents: List<IntRange>,
        ): List<TextRun> {
            var offset = 0
            val kept = runs.map { run ->
                val start = offset
                offset += run.text.length
                val text = buildString {
                    run.text.forEachIndexed { i, c ->
                        val at = start + i
                        when {
                            calls.any { at in it } -> Unit
                            exponents.any { at in it } -> append(superscript(c))
                            else -> append(c)
                        }
                    }
                }
                run.copy(text = text)
            }.filter { it.text.isNotEmpty() }
            return kept.ifEmpty { listOf(runs.first().copy(text = "")) }
        }
    }
}
