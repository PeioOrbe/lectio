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
     * Signos de puntuación por palabra. Una referencia APA («García, J. (1998). Título. Madrid:
     * Cátedra.») no baja de 0,57 ni con un título de ocho palabras; una Chicago o MLA con el nombre
     * completo y un título largo, sin paréntesis, baja a 0,33–0,45 («Ortega y Gasset, José. La
     * rebelión de las masas. Madrid: Revista de Occidente, 1930.», 6 en 14 palabras). La prosa
     * narrativa queda entre 0,1 y 0,2, pero la de diálogo, con rayas, incisos y comillas, se acerca a
     * 0,4: este umbral solo descarta la prosa corriente, y lo que separa una bibliografía de un
     * diálogo es la densidad de años.
     */
    val minPunctuationPerWord: Double = 0.3,
    /** Tolerancia, en puntos, para decir que dos líneas empiezan en la misma x. */
    val indentTolerancePt: Float = 1.5f,
    /**
     * Dos grupos de x de inicio en una página separados por más de esta fracción de su ancho son
     * dos columnas, cada una con su margen: una sangría no llega ni de lejos.
     */
    val columnGapFraction: Float = 0.25f,
) {
    init {
        require(minYearsPerWord >= 0.0 && minPunctuationPerWord >= 0.0) { "densidades negativas" }
        require(columnGapFraction > 0f) { "separación de columnas no positiva: $columnGapFraction" }
    }
}

/**
 * Los nombres de una sección de bibliografía, como alternativas de una expresión regular que se
 * aplica sin distinguir mayúsculas. Los comparten este limpiador, que abre la sección con ellos, y
 * [HeadingCleaner], que los toma por título aunque tengan la letra del cuerpo.
 */
internal const val BIBLIOGRAPHY_NAMES =
    "Bibliografía|Referencias(?: bibliográficas)?|Obras citadas|Bibliography|References|Works cited"

/**
 * El título de una sección de bibliografía: uno de [BIBLIOGRAPHY_NAMES] y nada más, con numeración
 * delante o sin ella («7. Bibliografía»), con un punto o dos puntos al final o sin nada
 * («Referencias:») y sin distinguir mayúsculas.
 *
 * Una sola expresión para los dos limpiadores, en vez de una parecida en cada uno (revisión de la
 * fase 2, 20-09-2026): [HeadingCleaner] toma por título la línea que encaja aunque tenga la letra
 * del cuerpo, y lo hace para que [BibliographyCleaner] pueda abrir la sección con ella, así que si
 * las dos discreparan habría títulos de bibliografía que no son título, o al revés.
 */
internal val BIBLIOGRAPHY_TITLE = Regex(
    "^(?:(?:\\d+|[IVXLC]+)(?:\\.\\d+)*\\.?\\s+)?(?:$BIBLIOGRAPHY_NAMES)\\s*[.:]?$",
    RegexOption.IGNORE_CASE,
)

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
 * Las entradas se separan para que [DocumentComposer] dé una por elemento: por las uniones que ya
 * decidió el extractor (TXT); por la sangría francesa (o la de primera línea), comparando cada línea
 * con el margen de su página y de su columna, que cambian en un libro con márgenes alternos o en
 * unas referencias a dos columnas; y, donde no hay con qué comparar (todas las líneas de esa página
 * y columna empiezan en la misma x), porque la línea anterior acaba en punto y esta empieza en
 * mayúscula.
 * Un [RemovedSpan] por título y por entrada; [CleanResult.affected] son las líneas.
 */
class BibliographyCleaner(private val config: BibliographyConfig = BibliographyConfig()) : TextCleaner {
    override val id: String = CleanerIds.BIBLIOGRAPHY

    override fun clean(doc: DocumentModel): CleanResult {
        val flat = doc.pages.flatMapIndexed { p, page -> page.lines.indices.map { i -> p to i } }
        fun lineAt(k: Int): TextLine = flat[k].let { (p, i) -> doc.pages[p].lines[i] }
        fun pageOf(k: Int): Int = flat[k].first
        fun widthOf(k: Int): Float = doc.pages[flat[k].first].widthPt

        val marked = HashMap<Pair<Int, Int>, LineBreak>()
        val removed = ArrayList<RemovedSpan>()
        var k = 0
        while (k < flat.size) {
            val end = sectionEnd(flat.size, k, ::lineAt)
            val section = (k + 1 until end).filter { lineAt(it).role != LineRole.FOOTNOTE }
            if (end > k && isDense(section.map(::lineAt).filter { it.role == LineRole.BODY })) {
                val entries = entries(listOf(k) + section, ::lineAt, ::pageOf, ::widthOf)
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
        if (title.role != LineRole.HEADING || !BIBLIOGRAPHY_TITLE.matches(DocumentComposer.tidy(title.text))) return k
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
        pageOf: (Int) -> Int,
        widthOf: (Int) -> Float,
    ): List<List<Int>> {
        val out = ArrayList<List<Int>>()
        var run = ArrayList<Int>()
        fun flushRun() {
            if (run.isEmpty()) return
            val lines = run.map(lineAt)
            val starts = startsEntry(lines, run.map(pageOf), run.map(widthOf))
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

    /**
     * Qué líneas de un tramo de cuerpo abren una entrada. La primera, siempre. [pages] y [widths]
     * son, por línea, la posición de su página y el ancho de esta.
     */
    private fun startsEntry(
        lines: List<TextLine>,
        pages: List<Int>,
        widths: List<Float>,
    ): BooleanArray {
        val flush = flushLevels(lines, pages, widths)
        val startsFlush = startLevel(lines, flush)
        return BooleanArray(lines.size) { n ->
            val prev = lines.getOrNull(n - 1)
            val level = flush[n]
            when {
                prev == null -> true
                prev.breakAfter == LineBreak.PARAGRAPH -> true
                prev.breakAfter == LineBreak.SPACE || prev.breakAfter == LineBreak.NONE -> false
                level != null && startsFlush != null -> level == startsFlush
                else -> endsEntry(prev) && startsCapital(lines[n])
            }
        }
    }

    /**
     * Si cada línea está al margen (true) o sangrada (false) respecto a las demás de su página y su
     * columna: el margen es la x menor de ese grupo, no la del tramo entero, que cruza páginas con
     * márgenes alternos y columnas. null donde todo el grupo empieza en la misma x: sin dos niveles
     * no se sabe si son entradas de una línea o continuaciones.
     */
    private fun flushLevels(
        lines: List<TextLine>,
        pages: List<Int>,
        widths: List<Float>,
    ): List<Boolean?> {
        val levels = HashMap<Int, Boolean>()
        for (onPage in lines.indices.groupBy { pages[it] }.values) {
            val width = widths[onPage.first()]
            val maxStep = if (width > 0f) width * config.columnGapFraction else Float.MAX_VALUE
            columnGroups(onPage, lines, maxStep).forEach { levels += marginLevels(it, lines) }
        }
        return lines.indices.map { levels[it] }
    }

    /** Las líneas [group] de una columna, cada una al margen o no; nada si todas empiezan en la misma x. */
    private fun marginLevels(
        group: List<Int>,
        lines: List<TextLine>,
    ): Map<Int, Boolean> {
        val minX = group.minOf { lines[it].x }
        val atMargin = group.associateWith { lines[it].x <= minX + config.indentTolerancePt }
        return if (atMargin.values.all { it }) emptyMap() else atMargin
    }

    private companion object {
        /**
         * Las líneas [onPage] (índices de [lines], de una misma página) agrupadas por columna: en
         * orden de x, un salto mayor que [maxStep] empieza otra.
         */
        fun columnGroups(
            onPage: List<Int>,
            lines: List<TextLine>,
            maxStep: Float,
        ): List<List<Int>> {
            val byX = onPage.sortedBy { lines[it].x }
            val groups = ArrayList<MutableList<Int>>()
            byX.forEachIndexed { k, n ->
                if (k == 0 || lines[n].x - lines[byX[k - 1]].x > maxStep) groups += ArrayList<Int>()
                groups.last() += n
            }
            return groups
        }

        /**
         * Si las entradas empiezan al margen (sangría francesa: las continuaciones van sangradas) o
         * sangradas (de primera línea: vuelven al margen). Lo dice la primera línea, que siempre abre
         * una; si ella no tiene nivel, lo que tienen la mayoría de las líneas que siguen a un punto.
         */
        fun startLevel(
            lines: List<TextLine>,
            flush: List<Boolean?>,
        ): Boolean? {
            val votes = (1 until lines.size).filter { endsEntry(lines[it - 1]) }.mapNotNull { flush[it] }
            val atMargin = votes.count { it }
            return when {
                flush.first() != null -> flush.first()
                atMargin * 2 > votes.size -> true
                atMargin * 2 < votes.size -> false
                else -> null
            }
        }

        fun endsEntry(line: TextLine): Boolean = line.text.trimEnd().endsWith('.')

        fun startsCapital(line: TextLine): Boolean = line.text.trimStart().firstOrNull()?.isUpperCase() == true

        /** Dentro de una entrada: lo que ya decidió el extractor si era unir; si no, un espacio. */
        fun continuing(line: TextLine): LineBreak =
            if (line.breakAfter == LineBreak.NONE) LineBreak.NONE else LineBreak.SPACE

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
