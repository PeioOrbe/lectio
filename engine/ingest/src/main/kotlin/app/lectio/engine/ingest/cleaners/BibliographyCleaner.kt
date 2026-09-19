package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.CleanResult
import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.DocumentComposer
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.LineRole
import app.lectio.engine.ingest.RemovedSpan
import app.lectio.engine.ingest.TextCleaner
import app.lectio.engine.ingest.TextLine

/**
 * Los umbrales de la bibliografía (docs/05 §3.8): la densidad de años y de puntuación que distingue
 * una lista de referencias de un capítulo que se llama «Referencias» por otra razón.
 */
data class BibliographyConfig(
    /**
     * Años por palabra. Una referencia de 8 a 15 palabras lleva uno (0,07 a 0,12); la prosa de
     * historia, con muchas fechas, no pasa de 0,02.
     */
    val minYearsPerWord: Double = 0.04,
    /**
     * Signos de puntuación por palabra. «García, J. (1998). Título. Madrid: Cátedra.» tiene 8 en 7
     * palabras, y una referencia con un título de ocho palabras no baja de 0,57; la prosa, entre 0,1
     * y 0,2, y la de diálogo con incisos y comillas de los generadores de los tests, cerca de 0,4.
     */
    val minPunctuationPerWord: Double = 0.5,
    /** Tolerancia, en puntos, para decir que dos líneas empiezan en la misma x. */
    val indentTolerancePt: Float = 1.5f,
) {
    init {
        require(minYearsPerWord >= 0.0 && minPunctuationPerWord >= 0.0) { "densidades negativas" }
    }
}

/**
 * Bibliografía y referencias (docs/05 §3.8). Un título ([LineRole.HEADING]) que dice
 * «Bibliografía», «Referencias (bibliográficas)», «Obras citadas», «Bibliography», «References» o
 * «Works cited», con numeración delante o sin ella, abre una sección que llega hasta el siguiente
 * título de su nivel o superior, o hasta el final. Si las líneas de cuerpo de la sección tienen
 * muchos años y mucha puntuación ([BibliographyConfig]), el título y la sección pasan a
 * [LineRole.BIBLIOGRAPHY]: se detecta y se ofrece excluirla (docs/10 §64b). Sin ese título no se
 * marca nada, por densa que sea una página: una cronología o una tabla de datos no son bibliografía.
 *
 * Está encendido por defecto; la revisión «ofrece excluirla» dejando apagarlo, y entonces la
 * sección vuelve al cuerpo y su título, a título.
 *
 * Las entradas se separan para que [DocumentComposer] dé una por elemento: por la sangría francesa
 * (o la de primera línea) si la sección tiene dos x de inicio, por las uniones que ya decidió el
 * extractor (TXT) y, si no, porque la línea anterior acaba en punto y esta empieza en mayúscula.
 * Un [RemovedSpan] por título y por entrada; [CleanResult.affected] son las líneas.
 */
class BibliographyCleaner(private val config: BibliographyConfig = BibliographyConfig()) : TextCleaner {
    override val id: String = CleanerIds.BIBLIOGRAPHY

    override fun clean(doc: DocumentModel): CleanResult {
        val flat = doc.pages.flatMapIndexed { p, page -> page.lines.indices.map { i -> p to i } }
        fun lineAt(k: Int): TextLine = flat[k].let { (p, i) -> doc.pages[p].lines[i] }

        val marked = HashMap<Pair<Int, Int>, LineBreak>()
        val removed = ArrayList<RemovedSpan>()
        var k = 0
        while (k < flat.size) {
            val end = sectionEnd(flat.size, k, ::lineAt)
            val section = (k + 1 until end).filter { lineAt(it).role != LineRole.FOOTNOTE }
            if (end > k && isDense(section.map(::lineAt).filter { it.role == LineRole.BODY })) {
                val entries = entries(listOf(k) + section, ::lineAt)
                for (entry in entries) {
                    entry.forEachIndexed { n, idx ->
                        marked[flat[idx]] = if (n < entry.lastIndex) continuing(lineAt(idx)) else LineBreak.PARAGRAPH
                    }
                    val text = entry.joinToString(" ") { DocumentComposer.tidy(lineAt(it).text) }.trim()
                    removed += RemovedSpan(id, doc.pages[flat[entry.first()].first].index, text)
                }
                k = end
            } else {
                k++
            }
        }
        val pages = doc.pages.mapIndexed { p, page ->
            page.copy(
                lines = page.lines.mapIndexed { i, line ->
                    marked[p to i]?.let { line.copy(role = LineRole.BIBLIOGRAPHY, breakAfter = it, headingLevel = 0) }
                        ?: line
                },
            )
        }
        return CleanResult(doc.copy(pages = pages), removed = removed, affected = marked.size)
    }

    /**
     * Si la línea [k] es un título de bibliografía, dónde acaba su sección (exclusivo): en el
     * siguiente título de su nivel o superior, o al final. Si no lo es, [k] mismo.
     */
    private fun sectionEnd(
        size: Int,
        k: Int,
        lineAt: (Int) -> TextLine,
    ): Int {
        val title = lineAt(k)
        if (title.role != LineRole.HEADING || !TITLE.matches(DocumentComposer.tidy(title.text))) return k
        val level = title.headingLevel.coerceAtLeast(1)
        return (k + 1 until size).firstOrNull {
            lineAt(it).let { l -> l.role == LineRole.HEADING && l.headingLevel.coerceAtLeast(1) <= level }
        } ?: size
    }

    /** Muchos años y mucha puntuación por palabra en las líneas de cuerpo de la sección. */
    private fun isDense(lines: List<TextLine>): Boolean {
        val text = lines.joinToString(" ") { it.text }
        val words = wordCount(text)
        val years = YEAR.findAll(text).count()
        val punctuation = text.count { Character.getType(it).toByte() in PUNCTUATION_TYPES }
        return words > 0 &&
            years >= config.minYearsPerWord * words &&
            punctuation >= config.minPunctuationPerWord * words
    }

    /**
     * Las líneas [indices] (el título y su sección, en orden) partidas en entradas. Cada título es una
     * entrada suya; entre dos títulos, las líneas de cuerpo se parten por [startsEntry].
     */
    private fun entries(
        indices: List<Int>,
        lineAt: (Int) -> TextLine,
    ): List<List<Int>> {
        val out = ArrayList<List<Int>>()
        var run = ArrayList<Int>()
        fun flushRun() {
            if (run.isEmpty()) return
            val lines = run.map(lineAt)
            val starts = startsEntry(lines)
            var current = ArrayList<Int>()
            run.forEachIndexed { n, idx ->
                if (starts[n] && current.isNotEmpty()) {
                    out += current
                    current = ArrayList()
                }
                current += idx
            }
            out += current
            run = ArrayList()
        }
        for (idx in indices) {
            val line = lineAt(idx)
            if (line.role == LineRole.HEADING) {
                flushRun()
                out += listOf(idx)
            } else if (line.text.isNotBlank()) {
                run += idx
            }
        }
        flushRun()
        return out
    }

    /** Qué líneas de un tramo de cuerpo abren una entrada. La primera, siempre. */
    private fun startsEntry(lines: List<TextLine>): BooleanArray {
        val minX = lines.minOf { it.x }
        val flush = lines.map { it.x <= minX + config.indentTolerancePt }
        val twoIndents = flush.any { it } && !flush.all { it }
        // La primera línea abre siempre una entrada: si está al margen, la sangría es francesa (las
        // continuaciones van sangradas); si está sangrada, es de primera línea (vuelven al margen).
        val startsFlush = flush.first()
        return BooleanArray(lines.size) { n ->
            val prev = lines.getOrNull(n - 1)
            when {
                prev == null -> true
                prev.breakAfter == LineBreak.PARAGRAPH -> true
                prev.breakAfter == LineBreak.SPACE || prev.breakAfter == LineBreak.NONE -> false
                twoIndents -> flush[n] == startsFlush
                else -> prev.text.trimEnd().endsWith('.') &&
                    lines[n].text.trimStart().firstOrNull()?.isUpperCase() == true
            }
        }
    }

    /** Dentro de una entrada: lo que ya decidió el extractor si era unir; si no, un espacio. */
    private fun continuing(line: TextLine): LineBreak =
        if (line.breakAfter == LineBreak.NONE) LineBreak.NONE else LineBreak.SPACE

    private companion object {
        val TITLE = Regex(
            "^(?:(?:\\d+|[IVXLC]+)(?:\\.\\d+)*\\.?\\s+)?" +
                "(?:Bibliografía|Referencias(?: bibliográficas)?|Obras citadas|Bibliography|References|Works cited)" +
                "\\s*[.:]?$",
            RegexOption.IGNORE_CASE,
        )

        /** Un año de 1500 a 2099 que no es parte de un número más largo. */
        val YEAR = Regex("(?<!\\d)(?:1[5-9]|20)\\d{2}(?!\\d)")

        val PUNCTUATION_TYPES: Set<Byte> = setOf(
            Character.CONNECTOR_PUNCTUATION,
            Character.DASH_PUNCTUATION,
            Character.START_PUNCTUATION,
            Character.END_PUNCTUATION,
            Character.INITIAL_QUOTE_PUNCTUATION,
            Character.FINAL_QUOTE_PUNCTUATION,
            Character.OTHER_PUNCTUATION,
        )
    }
}
