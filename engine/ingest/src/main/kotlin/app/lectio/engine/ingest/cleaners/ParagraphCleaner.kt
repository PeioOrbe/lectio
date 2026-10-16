package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.CleanResult
import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.DocMeta
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.TextCleaner
import kotlin.math.abs
import kotlin.math.min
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
 * **Sin geometría** (TXT y Markdown, [DocMeta.hasGeometry] a false, o líneas sin medidas) la línea
 * corta se mide en caracteres, contra la longitud de las líneas llenas ([plainLengthQuantile]), y
 * pesa como en un texto justificado: en un texto cortado a mano a 60 u 80 columnas, una línea de
 * dentro del párrafo solo se queda corta si la palabra siguiente ocupa más de una quinta parte de
 * la línea, cosa rara en español. El umbral es el mismo, así que un punto final no basta solo: en
 * un TXT de Gutenberg, una de cada seis u ocho líneas acaba en fin de frase y la siguiente empieza
 * en mayúscula. El contrato con los extractores de texto (docs/05 §2.3) es que deciden ellos los
 * saltos que saben —la línea en blanco y la sangría son fin de párrafo, y en Markdown el resto es
 * espacio— y dejan sin decidir solo los que no saben: los de un texto cortado a mano sin líneas en
 * blanco o pegado desde un visor de PDF.
 */
data class ParagraphConfig(
    val threshold: Double = 2.0,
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
     * Sangría: la línea empieza al menos a media eme del margen de su columna con su mismo cuerpo
     * de letra. Las sangrías de los libros van de una a dos emes, y media deja fuera el ruido de
     * posición del extractor y la puntuación colgada en el margen. Cuenta hacia los dos lados: una
     * línea que sale del margen marca el párrafo de una sangría francesa.
     */
    val indentEm: Float = 0.5f,
    /** Salto vertical: más de un 20 % por encima del interlineado modal de la columna. */
    val verticalGapRatio: Float = 1.2f,
    /** Diferencia de cuerpo de letra, en puntos, desde la que la fuente cambia. */
    val fontSizeTolerancePt: Float = 0.5f,
    /**
     * Una columna está justificada si al menos [justifiedShare] de sus líneas de dentro de un
     * párrafo (las que no acaban en puntuación final) llegan al borde derecho, con
     * [justifiedToleranceEm] de margen. En un texto justificado llegan todas; en uno en bandera,
     * las pocas que se llenan por casualidad. Se cuentan solo esas porque las últimas de párrafo no
     * dicen nada: en una página de diálogo son casi todas, y ninguna llega al borde.
     */
    val justifiedToleranceEm: Float = 0.5f,
    val justifiedShare: Float = 0.5f,
    /**
     * Una columna se mide con sus propias líneas si tiene al menos [minColumnLines] y al menos
     * [minContinuations] **líneas de continuación**, las que siguen a una del mismo párrafo (la
     * anterior no acaba en puntuación final). El margen es la moda de las x de esas líneas, no de
     * todas: en una página de diálogo, con muchas réplicas de una línea, la mayoría de las líneas
     * están sangradas y la moda de todas caería en la sangría. Con menos, la última página de un
     * capítulo o una página de réplicas cortas se miden también con las columnas de las páginas
     * cercanas que las contienen (a [poolToleranceEm] emes), primero las de la misma paridad, que
     * en un libro comparten márgenes, y hasta [poolPageRadius] páginas de distancia.
     */
    val minColumnLines: Int = 6,
    val minContinuations: Int = 3,
    val poolPageRadius: Int = 12,
    val poolToleranceEm: Float = 1.5f,
    /**
     * Sin geometría, la longitud de referencia es el cuantil [plainLengthQuantile] de las
     * longitudes de las líneas, y no la máxima: una URL o una línea que el autor no cortó no
     * cambian la medida.
     */
    val plainLengthQuantile: Float = 0.9f,
) {
    init {
        require(shortLineRatio in 0f..1f) { "proporción de línea corta fuera de [0, 1]: $shortLineRatio" }
        require(justifiedShare in 0f..1f) { "proporción de líneas justificadas fuera de [0, 1]: $justifiedShare" }
        require(plainLengthQuantile in 0f..1f) { "cuantil de longitud fuera de [0, 1]: $plainLengthQuantile" }
        require(minColumnLines >= 1) { "una columna necesita al menos una línea: $minColumnLines" }
        require(minContinuations >= 0) { "líneas de continuación negativas: $minContinuations" }
        require(poolPageRadius >= 0) { "radio de páginas negativo: $poolPageRadius" }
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
 * Las medidas —el margen, el borde derecho, el interlineado— son las de cada **columna** de cada
 * página. Las columnas se separan por el medianil (docs/05 §3.6): el corte vertical que deja a los
 * dos lados más líneas enteras que líneas que lo cruzan. Las que lo cruzan (un resumen a todo el
 * ancho, un autor centrado, el pie de una figura) se miden aparte y no juntan las dos columnas.
 * Las páginas pares e impares de un libro, con márgenes distintos, también se miden por separado.
 *
 * Siempre es fin de párrafo la última línea del flujo, la que va antes o después de una línea en
 * blanco y la que va antes de un título, de un cambio de escena o de un cambio de bloque (de prosa a
 * cita o al revés, fase 11): esos tramos son de párrafos enteros. [CleanResult.affected] cuenta los
 * saltos convertidos en espacio.
 */
class ParagraphCleaner(private val config: ParagraphConfig = ParagraphConfig()) : TextCleaner {
    override val id: String = CleanerIds.PARAGRAPHS

    override fun clean(doc: DocumentModel): CleanResult {
        val flow = BodyFlow.of(doc)
        val lines = FlowLines(flow)
        val layout = if (doc.meta.hasGeometry) ColumnLayout(lines, config) else null
        val plain = PlainLengths(lines, config)
        var spaces = 0
        val cleaned = flow.rewrite { i, line ->
            if (line.breakAfter == LineBreak.UNDECIDED) {
                val decided = decide(lines, layout, plain, i)
                if (decided == LineBreak.SPACE) spaces++
                line.copy(breakAfter = decided)
            } else {
                line
            }
        }
        return CleanResult(cleaned, affected = spaces)
    }

    private fun decide(
        lines: FlowLines,
        layout: ColumnLayout?,
        plain: PlainLengths,
        i: Int,
    ): LineBreak {
        // fin de párrafo sin mirar señales: el final del flujo, un título, un cambio de escena o de bloque,
        // un hueco entre las páginas elegidas (la 18 y la 25 de «12-18, 25» no se siguen, docs/05 §5) y las
        // líneas en blanco
        val forced = i == lines.size - 1 || lines.flow.boundaryAfter(i) || lines.flow.pageGapAfter(i)
        if (forced || lines.blank[i] || lines.blank[i + 1]) return LineBreak.PARAGRAPH
        val text = BreakSignals(
            terminalPunctuation = lines.endsSentence[i],
            lowercaseNext = lines.startsLowercase[i + 1],
        )
        val signals = layout?.signals(i, text) ?: plain.signals(i, text)
        return if (config.isParagraphEnd(signals)) LineBreak.PARAGRAPH else LineBreak.SPACE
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

internal fun ParagraphConfig.isParagraphEnd(s: BreakSignals): Boolean = score(s) >= threshold

/**
 * Lo que las señales miran de cada línea del flujo, leído una sola vez: las medidas de una
 * [app.lectio.engine.ingest.TextLine] buscan su trozo dominante en cada lectura, y al medir las
 * columnas cada línea se mira muchas veces.
 */
private class FlowLines(val flow: BodyFlow) {
    val size: Int = flow.size
    val x = FloatArray(size)
    val right = FloatArray(size)
    val y = FloatArray(size)
    val fontSize = FloatArray(size)
    val family = arrayOfNulls<String>(size)

    /** Caracteres sin los espacios de los extremos, para las líneas sin medidas. */
    val length = IntArray(size)
    val blank = BooleanArray(size)
    val endsSentence = BooleanArray(size)
    val startsLowercase = BooleanArray(size)
    private val breakAfter = arrayOfNulls<LineBreak>(size)

    init {
        for (i in 0 until size) {
            val line = flow.line(i)
            val dominant = line.dominant
            val text = line.text
            x[i] = line.x
            right[i] = line.right
            y[i] = dominant.y
            fontSize[i] = dominant.fontSize
            family[i] = dominant.fontName?.let(::fontFamily)
            length[i] = text.trim().length
            blank[i] = text.isBlank()
            endsSentence[i] = endsSentence(text)
            startsLowercase[i] = startsLowercase(text)
            breakAfter[i] = line.breakAfter
        }
    }

    /** Con texto y con ancho: lo que se puede comparar con las demás líneas de su columna. */
    fun measurable(i: Int): Boolean = !blank[i] && right[i] > x[i]

    /**
     * La línea siguiente es del mismo párrafo sin necesidad de medir nada: otro limpiador ya lo
     * decidió (espacio o palabra unida), o la línea no acaba en puntuación final. Es lo que hace de
     * la siguiente una línea de continuación, que empieza en el margen.
     */
    fun continues(i: Int): Boolean {
        val bothWithText = i + 1 < size && !blank[i] && !blank[i + 1]
        return bothWithText &&
            !flow.boundaryAfter(i) &&
            when (breakAfter[i]) {
                LineBreak.SPACE, LineBreak.NONE -> true
                LineBreak.PARAGRAPH -> false
                else -> !endsSentence[i]
            }
    }

    /** La eme de la línea, su cuerpo de letra; si el extractor no lo dio, uno de libro. */
    fun em(i: Int): Float = if (fontSize[i] > 0f) fontSize[i] else FALLBACK_EM_PT

    /** El cuerpo de letra al medio punto, para agrupar líneas del mismo cuerpo. */
    fun sizeBucket(i: Int): Int = (fontSize[i] * HALF_POINTS).roundToInt()

    fun fontChanged(
        a: Int,
        b: Int,
        tolerance: Float,
    ): Boolean {
        val size = fontSize[a] > 0f && fontSize[b] > 0f && abs(fontSize[a] - fontSize[b]) > tolerance
        val familyA = family[a]
        val familyB = family[b]
        return size || familyA != null && familyB != null && familyA != familyB
    }
}

/**
 * La línea corta sin geometría: en caracteres, contra el cuantil
 * [ParagraphConfig.plainLengthQuantile] de las longitudes del flujo.
 */
private class PlainLengths(
    private val lines: FlowLines,
    private val config: ParagraphConfig,
) {
    private val reference: Int = run {
        val lengths = (0 until lines.size).filterNot { lines.blank[it] }.map { lines.length[it] }.sorted()
        if (lengths.isEmpty()) 0 else lengths[((lengths.size - 1) * config.plainLengthQuantile).roundToInt()]
    }

    fun signals(
        i: Int,
        base: BreakSignals,
    ): BreakSignals = base.copy(shortLine = lines.length[i] < config.shortLineRatio * reference, justified = true)
}

/** Una columna de una página: sus líneas de cuerpo medibles, en el orden del flujo. */
private class Column(
    /** Posición de su página en el documento, para buscar las cercanas. */
    val position: Int,
    /** [app.lectio.engine.ingest.Page.index] de su página, para la paridad. */
    val pageIndex: Int,
    /** Índices del flujo, en orden. */
    val members: IntArray,
    /** Sus líneas cruzan el medianil de la página: no sirven de medida a otras columnas. */
    val spanning: Boolean,
    val left: Float,
    val right: Float,
) {
    /** Las líneas de continuación: su x es el margen. */
    val continuations = ArrayList<Int>()

    /** Las líneas a las que sigue una de continuación: en un texto justificado llegan al borde. */
    val continued = ArrayList<Int>()

    fun covers(
        other: Column,
        tolerance: Float,
    ): Boolean = left - tolerance <= other.left && other.right <= right + tolerance
}

/** Las medidas con las que se juzgan las líneas de una columna. */
private class ColumnStats(
    /** El margen: la moda de las x de las líneas de continuación, al punto. */
    val left: Float,
    /**
     * El mismo margen entre las líneas de cada cuerpo de letra (al medio punto). La sangría se
     * mide contra las de su cuerpo: las líneas de una cita en letra menor empiezan todas más
     * adentro que el texto, y no por eso cada una es un párrafo.
     */
    private val leftBySize: Map<Int, Float>,
    /** El borde derecho más lejano. */
    val right: Float,
    val justified: Boolean,
    /** El interlineado modal, al medio punto; null si no hay dos líneas seguidas. */
    val leading: Float?,
) {
    fun leftFor(sizeBucket: Int): Float = leftBySize[sizeBucket] ?: left
}

/** Las columnas del documento y sus medidas, para las señales geométricas del flujo. */
private class ColumnLayout(
    private val lines: FlowLines,
    private val config: ParagraphConfig,
) {
    private val columnOf = IntArray(lines.size) { NO_COLUMN }
    private val columns = ArrayList<Column>()
    private val columnsByPosition = HashMap<Int, MutableList<Int>>()
    private val stats: List<ColumnStats>

    init {
        // las líneas con texto y ancho, por página; las demás no tienen medidas que comparar
        val measurable = LinkedHashMap<Int, MutableList<Int>>()
        for (i in 0 until lines.size) {
            if (lines.measurable(i)) measurable.getOrPut(lines.flow.pagePosition(i)) { ArrayList() } += i
        }
        for ((position, onPage) in measurable) {
            for ((members, spanning) in columnsOf(onPage, spanning = false)) {
                members.forEach { columnOf[it] = columns.size }
                columnsByPosition.getOrPut(position) { ArrayList() } += columns.size
                columns += Column(
                    position = position,
                    pageIndex = lines.flow.page(members.first()).index,
                    members = members.toIntArray(),
                    spanning = spanning,
                    left = members.minOf { lines.x[it] },
                    right = members.maxOf { lines.right[it] },
                )
            }
        }
        for (i in 0 until lines.size - 1) {
            val a = columnOf[i]
            val b = columnOf[i + 1]
            if (a != NO_COLUMN && b != NO_COLUMN && lines.continues(i)) {
                columns[a].continued += i
                columns[b].continuations += i + 1
            }
        }
        stats = columns.map { statsOf(poolOf(it)) }
    }

    /**
     * [base] con las señales geométricas del salto entre la línea [i] del flujo y la siguiente;
     * null si a alguna de las dos le faltan las medidas.
     */
    fun signals(
        i: Int,
        base: BreakSignals,
    ): BreakSignals? {
        val a = columnOf[i]
        val b = columnOf[i + 1]
        if (a == NO_COLUMN || b == NO_COLUMN) return null
        val here = stats[a]
        val there = stats[b]
        val leading = here.leading
        val next = i + 1
        val indent = abs(lines.x[next] - there.leftFor(lines.sizeBucket(next)))
        return base.copy(
            shortLine = lines.right[i] - here.left < config.shortLineRatio * (here.right - here.left),
            justified = here.justified,
            indentedNext = indent >= config.indentEm * lines.em(next),
            verticalGap = a == b && leading != null && lines.y[next] - lines.y[i] > leading * config.verticalGapRatio,
            fontChange = lines.fontChanged(i, next, config.fontSizeTolerancePt),
        )
    }

    /**
     * Las columnas de una página (docs/05 §3.6), cada una con sus índices del flujo en orden y si
     * cruza el medianil. Se corta por el [gutter] y se sigue cortando cada lado, por si hay tres;
     * las líneas que cruzan el corte forman un grupo aparte.
     */
    private fun columnsOf(
        members: List<Int>,
        spanning: Boolean,
    ): List<Pair<List<Int>, Boolean>> {
        val gutter = if (spanning) null else gutter(members)
        if (gutter == null) return listOf(members to spanning)
        val before = members.filter { lines.right[it] <= gutter }
        val after = members.filter { lines.x[it] >= gutter }
        val across = members.filter { lines.x[it] < gutter && lines.right[it] > gutter }
        return columnsOf(before, spanning = false) + columnsOf(after, spanning = false) +
            if (across.isEmpty()) emptyList() else listOf(across to true)
    }

    /**
     * El medianil: la x que deja líneas enteras a los dos lados y la cruzan menos líneas que las
     * que tiene el lado más corto. Se prueba en el borde derecho de cada línea y se queda la que
     * menos líneas cruzan y, a igualdad, la que deja más líneas en su lado más corto. Un resumen,
     * un autor centrado o el pie de una figura cruzan el medianil, pero son pocas líneas al lado de
     * las de cualquiera de las dos columnas. En una columna sola no hay ninguna x así: casi
     * todas sus líneas cruzan cualquier x de dentro, y a su derecha solo empiezan líneas centradas
     * o alineadas a la derecha. Es el histograma de las x de inicio de §3.6 visto desde los bordes:
     * una línea a todo el ancho no junta las dos columnas, como sí hacía agruparlas por solape.
     */
    private fun gutter(members: List<Int>): Float? {
        if (members.size < 2) return null
        val starts = FloatArray(members.size) { lines.x[members[it]] }.apply { sort() }
        val ends = FloatArray(members.size) { lines.right[members[it]] }.apply { sort() }
        var best: Float? = null
        var bestAcross = Int.MAX_VALUE
        var bestSmaller = 0
        for (k in ends.indices) {
            val g = ends[k]
            if (k + 1 < ends.size && ends[k + 1] == g) continue // la última de las iguales las cuenta todas
            val before = k + 1
            val after = starts.size - firstAtLeast(starts, g)
            val across = members.size - before - after
            val smaller = min(before, after)
            val better = across < bestAcross || across == bestAcross && smaller > bestSmaller
            if (across < smaller && better) {
                best = g
                bestAcross = across
                bestSmaller = smaller
            }
        }
        return best
    }

    /**
     * Las columnas con las que se mide [column]: ella sola si tiene líneas y continuaciones
     * suficientes; si no, también las de las páginas cercanas que la contienen, de la más cercana
     * a la más lejana, primero las de su paridad. Las que cruzan el medianil no sirven a otras.
     */
    private fun poolOf(column: Column): List<Column> {
        val pool = arrayListOf(column)
        var lineCount = column.members.size
        var continuationCount = column.continuations.size
        fun enough() = lineCount >= config.minColumnLines && continuationCount >= config.minContinuations
        val candidates = neighbours(column).iterator()
        while (!enough() && candidates.hasNext()) {
            val other = candidates.next()
            pool += other
            lineCount += other.members.size
            continuationCount += other.continuations.size
        }
        return pool
    }

    /**
     * Las columnas de las páginas a menos de [ParagraphConfig.poolPageRadius] de la de [column]
     * que la contienen, de la más cercana a la más lejana: primero todas las de su paridad y
     * después las demás. Se recorren perezosamente, así que medir una columna cuesta lo que tarda
     * en reunir líneas suficientes y no lo que mide el documento.
     */
    private fun neighbours(column: Column): Sequence<Column> {
        val tolerance = config.poolToleranceEm * lines.em(column.members.first())
        val parity = column.pageIndex % 2
        return sequenceOf(true, false).flatMap { sameParity ->
            (1..config.poolPageRadius).asSequence()
                .flatMap { d -> sequenceOf(column.position - d, column.position + d) }
                .flatMap { columnsByPosition[it].orEmpty().asSequence() }
                .map { columns[it] }
                .filter { (it.pageIndex % 2 == parity) == sameParity }
        }.filter { !it.spanning && it.covers(column, tolerance) }
    }

    private fun statsOf(pool: List<Column>): ColumnStats {
        val all = pool.flatMap { it.members.asList() }
        val continuations = pool.flatMap { it.continuations }
        val right = all.maxOf { lines.right[it] }
        val left = modalX(continuations) ?: modalX(all) ?: pool.first().left
        val continuationsBySize = continuations.groupBy(lines::sizeBucket)
        val leftBySize = all.groupBy(lines::sizeBucket).mapValues { (size, same) ->
            modalX(continuationsBySize[size].orEmpty()) ?: modalX(same) ?: left
        }
        val inside = pool.flatMap { it.continued }.ifEmpty { all }
        val flush = inside.count { right - lines.right[it] <= config.justifiedToleranceEm * lines.em(it) }
        val gaps = ArrayList<Int>()
        for (column in pool) {
            for (k in 1 until column.members.size) {
                val gap = lines.y[column.members[k]] - lines.y[column.members[k - 1]]
                if (gap > 0f) gaps += (gap * HALF_POINTS).roundToInt()
            }
        }
        return ColumnStats(
            left = left,
            leftBySize = leftBySize,
            right = right,
            justified = flush >= config.justifiedShare * inside.size,
            leading = mode(gaps)?.let { it / HALF_POINTS },
        )
    }

    /** Donde empiezan casi todas [members]: la moda de sus x, al punto; null si no hay ninguna. */
    private fun modalX(members: List<Int>): Float? = mode(members.map { lines.x[it].roundToInt() })?.toFloat()
}

/** El primer índice de [sorted] con un valor de al menos [value]; su tamaño si no hay ninguno. */
private fun firstAtLeast(
    sorted: FloatArray,
    value: Float,
): Int {
    var lo = 0
    var hi = sorted.size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (sorted[mid] < value) lo = mid + 1 else hi = mid
    }
    return lo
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

/**
 * La familia de una fuente de PDF, sin lo que solo dice el estilo: la cursiva y la negrita de la
 * misma letra no son un cambio de familia, porque dentro de un párrafo marcan un énfasis o el
 * título de una obra, no un bloque nuevo. Se quitan el prefijo de subconjunto (`ABCDEF+`), lo que
 * va tras `-` o `,` (`Times-Bold`, `Arial,Italic`), el cuerpo de las fuentes de TeX (`CMR10`) y:
 *
 * - en los nombres con minúsculas, las mayúsculas del final (`LinLibertineTI`, `ArialMT`,
 *   `TimesNewRomanPSMT`) y las palabras de estilo pegadas (`FreeSerifBoldItalic`);
 * - en los de solo mayúsculas, que son los de TeX (`CMR`, `CMTI`, `CMBX`, `SFRM`…), el código de
 *   estilo del final. Las de palo seco (`CMSS`), mecanografía (`CMTT`) y matemáticas (`CMMI`) sí
 *   son otra familia.
 */
internal fun fontFamily(name: String): String {
    val base = name.substringAfter('+').substringBefore('-').substringBefore(',').trimEnd { it.isDigit() }
    return if (base.any { it.isLowerCase() }) {
        STYLE_WORDS.replace(base.trimEnd { it.isUpperCase() || it.isDigit() }, "")
    } else {
        TEX_STYLE.replace(base, "")
    }
}

/** El valor más frecuente; en empate, el menor. Null si no hay ninguno. */
private fun mode(values: List<Int>): Int? = values.groupingBy { it }
    .eachCount()
    .entries
    .maxWithOrNull(compareBy<Map.Entry<Int, Int>> { it.value }.thenByDescending { it.key })
    ?.key

private const val TERMINAL = ".?!:…"
private const val QUOTE_ENDS = "»\"”"
private const val SENTENCE_ENDS = TERMINAL + QUOTE_ENDS
private const val CLOSERS = "»\"”’')]"
private val ENUMERATOR = Regex("""^\(?[a-z]{1,3}\)""")
private val STYLE_WORDS =
    Regex("(Bold|Italic|Oblique|Regular|Roman|Book|Medium|Light|Semibold|SemiBold|Black|Heavy|Demi|It)+$")
private val TEX_STYLE = Regex("(BXTI|BXSL|CSC|BX|TI|SL|IT|RM|BI|BD|B|I|R|U)$")
private const val NO_COLUMN = -1
private const val HALF_POINTS = 2f
private const val FALLBACK_EM_PT = 10f
