package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.CleanResult
import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.DocMeta
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.TextCleaner
import app.lectio.engine.ingest.TextLine
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pesos y umbrales de la reconstrucción de párrafos (docs/05 §3.5). El documento da las señales y
 * dice que «se ponderan y se decide con umbral»; los números son de la app, una hipótesis sin
 * medir, elegidos para que se cumpla lo único que pide: **ninguna señal aislada basta**. Cada
 * salto suma los pesos de sus señales de fin de párrafo y resta el de la minúscula; con
 * [threshold] o más es fin de párrafo.
 *
 * - **Sangría, salto vertical y cambio de fuente** (1,5): son marcas que la maquetación pone a
 *   propósito para separar párrafos o bloques. Solas no bastan (una línea centrada o una fórmula
 *   dan una sangría o un salto sin que acabe el párrafo), pero con cualquier otra señal, sí.
 * - **Puntuación final** (1): casi todos los párrafos acaban en ella, pero casi todos los finales
 *   de frase caen dentro del párrafo.
 * - **Línea corta** (1 en una columna justificada, 0,5 en bandera): en un texto justificado solo se
 *   queda corta la última línea de un párrafo, así que con la puntuación ya basta; en uno en
 *   bandera una línea se queda corta cada vez que la palabra siguiente es larga, y con un punto
 *   final daría párrafos que no existen.
 * - **Minúscula al principio de la siguiente** (−2): en español un párrafo no empieza en
 *   minúscula. Anula una señal fuerte y otra débil (sangría y punto dan 0,5), pero no tres.
 *
 * Sin geometría (TXT y Markdown, [DocMeta.hasGeometry] a false) solo quedan la puntuación y la
 * minúscula, y el umbral es [plainTextThreshold]: basta el punto final si la línea siguiente no
 * empieza en minúscula.
 */
data class ParagraphConfig(
    val threshold: Double = 2.0,
    val plainTextThreshold: Double = 1.0,
    val terminalPunctuationWeight: Double = 1.0,
    val shortLineWeight: Double = 1.0,
    val raggedShortLineWeight: Double = 0.5,
    val indentWeight: Double = 1.5,
    val verticalGapWeight: Double = 1.5,
    val fontChangeWeight: Double = 1.5,
    val lowercasePenalty: Double = 2.0,
    /** Una línea es corta si acaba antes del 80 % del ancho de su columna (docs/05 §3.5). */
    val shortLineRatio: Float = 0.8f,
    /**
     * Sangría: la línea empieza al menos a media eme de donde empiezan casi todas las de su
     * columna con su mismo cuerpo de letra. Las sangrías de los libros van de una a dos emes, y
     * media deja fuera el ruido de posición del extractor y la puntuación colgada en el margen.
     * Cuenta hacia los dos lados: una línea que sale del margen marca el párrafo de una sangría
     * francesa.
     */
    val indentEm: Float = 0.5f,
    /** Salto vertical: más de un 20 % por encima del interlineado modal de la columna. */
    val verticalGapRatio: Float = 1.2f,
    /** Diferencia de cuerpo de letra, en puntos, desde la que la fuente cambia. */
    val fontSizeTolerancePt: Float = 0.5f,
    /**
     * Una columna está justificada si al menos [justifiedShare] de sus líneas llegan al borde
     * derecho, con [justifiedToleranceEm] de margen. En un texto justificado llegan todas menos
     * las últimas de cada párrafo; en uno en bandera, las pocas que se llenan por casualidad.
     */
    val justifiedToleranceEm: Float = 0.5f,
    val justifiedShare: Float = 0.5f,
    /**
     * Con menos líneas, una columna no tiene medidas propias fiables (la última página de un
     * capítulo, con una línea sangrada, haría de la sangría el margen): se miden con las de las
     * columnas que se le solapan en las páginas de la misma paridad, que en un libro comparten
     * márgenes, y si tampoco llegan, en todas.
     */
    val minColumnLines: Int = 6,
) {
    init {
        require(shortLineRatio in 0f..1f) { "proporción de línea corta fuera de [0, 1]: $shortLineRatio" }
        require(justifiedShare in 0f..1f) { "proporción de líneas justificadas fuera de [0, 1]: $justifiedShare" }
        require(minColumnLines >= 1) { "una columna necesita al menos una línea: $minColumnLines" }
    }
}

/**
 * Reconstrucción de párrafos (docs/05 §3.5, [CleanerIds.PARAGRAPHS]): decide si cada salto de
 * línea del cuerpo es **dentro** de un párrafo ([LineBreak.SPACE]) o **entre** párrafos
 * ([LineBreak.PARAGRAPH]), sumando las señales de [ParagraphConfig].
 *
 * Solo decide los saltos [LineBreak.UNDECIDED]: los que ya decidió otro (el extractor de TXT, la
 * unión de palabras cortadas) se quedan como están. Recorre el flujo del cuerpo ([BodyFlow]), así
 * que el final de una página se compara con el principio de la siguiente aunque haya notas en
 * medio; entre páginas no hay salto vertical que medir, y se decide con el resto de señales.
 *
 * Las medidas —dónde empiezan las líneas, dónde acaban, el interlineado— son las de cada
 * **columna** de cada página: las líneas de una página se agrupan por solape horizontal, así que
 * las dos columnas de un artículo se miden por separado y las páginas pares e impares de un libro,
 * con márgenes distintos, también.
 *
 * Siempre es fin de párrafo la última línea del flujo, la que va antes o después de una línea en
 * blanco y la que va antes de un título. [CleanResult.affected] cuenta los saltos convertidos en
 * espacio.
 */
class ParagraphCleaner(private val config: ParagraphConfig = ParagraphConfig()) : TextCleaner {
    override val id: String = CleanerIds.PARAGRAPHS

    override fun clean(doc: DocumentModel): CleanResult {
        val flow = BodyFlow.of(doc)
        val layout = if (doc.meta.hasGeometry) ColumnLayout(flow, config) else null
        var spaces = 0
        val cleaned = flow.rewrite { i, line ->
            if (line.breakAfter == LineBreak.UNDECIDED) {
                val decided = decide(flow, layout, i)
                if (decided == LineBreak.SPACE) spaces++
                line.copy(breakAfter = decided)
            } else {
                line
            }
        }
        return CleanResult(cleaned, affected = spaces)
    }

    private fun decide(
        flow: BodyFlow,
        layout: ColumnLayout?,
        i: Int,
    ): LineBreak {
        if (i == flow.size - 1 || flow.headingAfter(i)) return LineBreak.PARAGRAPH
        val line = flow.line(i)
        val next = flow.line(i + 1)
        val text = BreakSignals(
            terminalPunctuation = endsSentence(line.text),
            lowercaseNext = startsLowercase(next.text),
        )
        val signals = layout?.signals(i, text) ?: text
        val blank = line.text.isBlank() || next.text.isBlank()
        return if (blank || config.isParagraphEnd(signals)) LineBreak.PARAGRAPH else LineBreak.SPACE
    }
}

/** Las señales de docs/05 §3.5 en el salto entre una línea de cuerpo y la siguiente. */
internal data class BreakSignals(
    /** La línea acaba en `.`, `?`, `!`, `:`, `…`, `»`, `"` o `”`, o en uno de los cinco primeros y un cierre. */
    val terminalPunctuation: Boolean = false,
    /** La línea acaba antes del [ParagraphConfig.shortLineRatio] del ancho de su columna. */
    val shortLine: Boolean = false,
    /** La columna de la línea está justificada: una línea corta dice más. */
    val justified: Boolean = true,
    /** La siguiente empieza con sangría (o sale del margen). */
    val indentedNext: Boolean = false,
    /** Hay más espacio vertical que el interlineado entre las dos, en la misma columna. */
    val verticalGap: Boolean = false,
    /** Cambian el cuerpo o la familia de la letra. */
    val fontChange: Boolean = false,
    /** La siguiente empieza en minúscula: continuación. */
    val lowercaseNext: Boolean = false,
    /** Se midieron las señales geométricas; sin ellas, el umbral es el de texto plano. */
    val geometric: Boolean = false,
)

/** La puntuación del salto: la suma de los pesos de sus señales. */
internal fun ParagraphConfig.score(s: BreakSignals): Double {
    var score = 0.0
    if (s.terminalPunctuation) score += terminalPunctuationWeight
    if (s.shortLine) score += if (s.justified) shortLineWeight else raggedShortLineWeight
    if (s.indentedNext) score += indentWeight
    if (s.verticalGap) score += verticalGapWeight
    if (s.fontChange) score += fontChangeWeight
    if (s.lowercaseNext) score -= lowercasePenalty
    return score
}

internal fun ParagraphConfig.isParagraphEnd(s: BreakSignals): Boolean =
    score(s) >= if (s.geometric) threshold else plainTextThreshold

/** Una columna de una página: sus líneas de cuerpo medibles, en el orden del flujo. */
private class Column(
    /** [app.lectio.engine.ingest.Page.index] de su página. */
    val pageIndex: Int,
    val lines: List<TextLine>,
) {
    val left: Float = lines.minOf { it.x }
    val right: Float = lines.maxOf { it.right }

    /** Distancias verticales entre líneas seguidas de la columna, las que bajan. */
    val gaps: List<Float> = lines.zipWithNext { a, b -> b.y - a.y }.filter { it > 0f }

    fun overlaps(other: Column): Boolean = left < other.right && other.left < right
}

/** Las medidas con las que se juzgan las líneas de una columna. */
private class ColumnStats(
    /** Donde empiezan casi todas las líneas: la moda de sus x, al punto. */
    val left: Float,
    /**
     * La misma moda entre las líneas de cada cuerpo de letra (al medio punto). La sangría se mide
     * contra las de su cuerpo: las líneas de una cita en letra menor empiezan todas más adentro
     * que el texto, y no por eso cada una es un párrafo.
     */
    private val leftBySize: Map<Int, Float>,
    /** El borde derecho más lejano. */
    val right: Float,
    val justified: Boolean,
    /** El interlineado modal, al medio punto; null si no hay dos líneas seguidas. */
    val leading: Float?,
) {
    fun leftFor(line: TextLine): Float = leftBySize[sizeBucket(line)] ?: left
}

/** Las columnas del documento y sus medidas, para las señales geométricas del flujo. */
private class ColumnLayout(
    private val flow: BodyFlow,
    private val config: ParagraphConfig,
) {
    private val columnOf = IntArray(flow.size) { NO_COLUMN }
    private val stats: List<ColumnStats>

    init {
        // las líneas con texto y ancho, por página; las demás no tienen medidas que comparar
        val measurable = LinkedHashMap<Int, MutableList<Int>>()
        for (i in 0 until flow.size) {
            val line = flow.line(i)
            if (line.text.isNotBlank() &&
                line.width > 0f
            ) {
                measurable.getOrPut(flow.pagePosition(i)) { ArrayList() } += i
            }
        }
        val columns = ArrayList<Column>()
        for (members in measurable.values.flatMap(::clusters)) {
            members.forEach { columnOf[it] = columns.size }
            columns += Column(flow.page(members.first()).index, members.map(flow::line))
        }
        stats = columns.map { statsOf(pool(it, columns)) }
    }

    /** [base] con las señales geométricas del salto entre la línea [i] del flujo y la siguiente. */
    fun signals(
        i: Int,
        base: BreakSignals,
    ): BreakSignals {
        val a = columnOf[i]
        val b = columnOf[i + 1]
        if (a == NO_COLUMN || b == NO_COLUMN) return base
        val line = flow.line(i)
        val next = flow.line(i + 1)
        val here = stats[a]
        val there = stats[b]
        val leading = here.leading
        return base.copy(
            shortLine = line.right - here.left < config.shortLineRatio * (here.right - here.left),
            justified = here.justified,
            indentedNext = abs(next.x - there.leftFor(next)) >= config.indentEm * em(next),
            verticalGap = a == b && leading != null && next.y - line.y > leading * config.verticalGapRatio,
            fontChange = fontChanged(line, next, config.fontSizeTolerancePt),
            geometric = true,
        )
    }

    /**
     * Agrupa las líneas de una página por solape horizontal: de izquierda a derecha, una línea que
     * empieza antes de que acabe el grupo en curso es de su columna. Devuelve índices del flujo,
     * cada grupo en su orden.
     */
    private fun clusters(onPage: List<Int>): List<List<Int>> {
        val groups = ArrayList<MutableList<Int>>()
        var right = Float.NEGATIVE_INFINITY
        for (i in onPage.sortedBy { flow.line(it).x }) {
            val line = flow.line(i)
            if (line.x < right) {
                groups.last() += i
                right = maxOf(right, line.right)
            } else {
                groups += mutableListOf(i)
                right = line.right
            }
        }
        return groups.map { it.sorted() }
    }

    /** Las columnas con las que se mide [column]: ella sola si tiene líneas suficientes. */
    private fun pool(
        column: Column,
        all: List<Column>,
    ): List<Column> {
        if (column.lines.size >= config.minColumnLines) return listOf(column)
        val overlapping = all.filter { it.overlaps(column) }
        val sameParity = overlapping.filter { it.pageIndex % 2 == column.pageIndex % 2 }
        return if (sameParity.sumOf { it.lines.size } >= config.minColumnLines) sameParity else overlapping
    }

    private fun statsOf(pool: List<Column>): ColumnStats {
        val lines = pool.flatMap { it.lines }
        val right = lines.maxOf { it.right }
        val flush = lines.count { right - it.right <= config.justifiedToleranceEm * em(it) }
        val gaps = pool.flatMap { it.gaps }
        return ColumnStats(
            left = modalX(lines),
            leftBySize = lines.groupBy(::sizeBucket).mapValues { (_, same) -> modalX(same) },
            right = right,
            justified = flush >= config.justifiedShare * lines.size,
            leading = if (gaps.isEmpty()) null else mode(gaps.map { (it * HALF_POINTS).roundToInt() }) / HALF_POINTS,
        )
    }
}

/** Acaba en puntuación final, sola o seguida de cierres (`.»`, `?)`). */
private fun endsSentence(text: String): Boolean {
    val trimmed = text.trimEnd()
    val last = trimmed.lastOrNull() ?: return false
    return last in SENTENCE_ENDS || trimmed.trimEnd { it in CLOSERS }.lastOrNull()?.let { it in TERMINAL } == true
}

/**
 * La primera letra o cifra es una minúscula. Una enumeración como `a)` o `(iv)` no cuenta: es
 * minúscula y empieza un apartado.
 */
private fun startsLowercase(text: String): Boolean {
    val trimmed = text.trimStart()
    return !ENUMERATOR.containsMatchIn(trimmed) && trimmed.firstOrNull { it.isLetterOrDigit() }?.isLowerCase() == true
}

private fun fontChanged(
    a: TextLine,
    b: TextLine,
    tolerance: Float,
): Boolean {
    val size = a.fontSize > 0f && b.fontSize > 0f && abs(a.fontSize - b.fontSize) > tolerance
    val nameA = a.fontName
    val nameB = b.fontName
    val family = nameA != null && nameB != null && fontFamily(nameA) != fontFamily(nameB)
    return size || family
}

/**
 * La familia de una fuente de PDF: sin el prefijo de subconjunto (`ABCDEF+`), sin el estilo
 * (`-Bold`, `,Italic`), sin el `MT` de Monotype y sin el cuerpo de las de TeX (`CMR10`). Así la
 * cursiva y la negrita de la misma letra no cuentan como cambio de familia.
 */
private fun fontFamily(name: String): String = name
    .substringAfter('+')
    .substringBefore('-')
    .substringBefore(',')
    .removeSuffix("MT")
    .trimEnd { it.isDigit() }

/** Donde empiezan casi todas [lines]: la moda de sus x, al punto. */
private fun modalX(lines: List<TextLine>): Float = mode(lines.map { it.x.roundToInt() }).toFloat()

/** El cuerpo de letra al medio punto, para agrupar líneas del mismo cuerpo. */
private fun sizeBucket(line: TextLine): Int = (line.fontSize * HALF_POINTS).roundToInt()

/** La eme de la línea, su cuerpo de letra; si el extractor no lo dio, uno de libro. */
private fun em(line: TextLine): Float = if (line.fontSize > 0f) line.fontSize else FALLBACK_EM_PT

/** El valor más frecuente; en empate, el menor. */
private fun mode(values: List<Int>): Int = values.groupingBy { it }
    .eachCount()
    .entries
    .maxWith(compareBy<Map.Entry<Int, Int>> { it.value }.thenByDescending { it.key })
    .key

private const val TERMINAL = ".?!:…"
private const val QUOTE_ENDS = "»\"”"
private const val SENTENCE_ENDS = TERMINAL + QUOTE_ENDS
private const val CLOSERS = "»\"”’')]"
private val ENUMERATOR = Regex("""^\(?[a-z]{1,3}\)""")
private const val NO_COLUMN = -1
private const val HALF_POINTS = 2f
private const val FALLBACK_EM_PT = 10f
