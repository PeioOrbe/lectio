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
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Los umbrales de la detección de títulos (docs/05 §3.7). */
data class HeadingConfig(
    /** «Fuente mayor que la modal»: al menos esta proporción del cuerpo. 12,65 pt con un cuerpo de 11. */
    val minSizeRatio: Float = 1.15f,
    /** Un título es corto: como mucho estas palabras, contando todas sus líneas. */
    val maxWords: Int = 12,
    /**
     * Aislado: el hueco que tiene encima supera el interlineado del cuerpo en este factor. Con 1,0 el
     * ruido de redondeo del extractor bastaría; un cuarto de línea más es el espacio entre párrafos
     * más estrecho que se ve en libros.
     */
    val isolationFactor: Float = 1.25f,
) {
    init {
        require(maxWords >= 1) { "un título tiene al menos una palabra: $maxWords" }
        require(minSizeRatio > 1f) { "un título por tamaño tiene que ser mayor que el cuerpo: $minSizeRatio" }
    }
}

/**
 * Títulos de sección (docs/05 §3.7). Una línea de cuerpo es título si es corta, no acaba en coma
 * ni en guion, está aislada (hueco encima mayor que el interlineado, o arriba de la página o de la
 * columna) y además:
 *
 * - su fuente es mayor que la del cuerpo (× 1,15 o más), o
 * - está toda en negrita, o
 * - encaja con `^(CAPÍTULO|Capítulo|\d+\.\d*|[IVXLC]+\.)\s`. Como la fuente es la del cuerpo, eso
 *   solo no la distingue de un punto de una lista: además tiene que tener hueco debajo, y no tener
 *   al lado otra línea numerada del mismo nivel. Una lista numerada dentro de un párrafo no es título.
 *
 * Un título con fuente o negrita propia puede ocupar varias líneas seguidas con el mismo estilo:
 * todas juntas son un título si no pasan de [HeadingConfig.maxWords] palabras, y si pasan son un
 * párrafo en negrita, no un título.
 *
 * El nivel sale del rango del tamaño (el mayor de los títulos del documento es el 1; los que tienen
 * el tamaño del cuerpo van detrás de todos) y del patrón (`CAPÍTULO` y los romanos, 1; `1.2`, 2, por
 * el número de partes): se queda el más profundo de los dos.
 *
 * Sin geometría (TXT) solo vale el patrón, y solo si la línea es un párrafo propio y corto. Las
 * líneas que ya llegan como título (los encabezados de Markdown) se respetan tal cual.
 *
 * Los títulos pasan a [LineRole.HEADING]: dan nombre al segmento y no cuentan como palabras del
 * cuerpo (docs/10 §65b). Un [RemovedSpan] por título: la revisión los enseña como apartados.
 */
class HeadingCleaner(private val config: HeadingConfig = HeadingConfig()) : TextCleaner {
    override val id: String = CleanerIds.HEADINGS

    override fun clean(doc: DocumentModel): CleanResult {
        val body = BodyFont.of(doc)
        val blocks = if (doc.meta.hasGeometry) geometricBlocks(doc, body) else plainBlocks(doc)
        val largerSizes = blocks.filter { it.larger }.map { bucket(it.size) }.distinct().sortedDescending()
        val levels = HashMap<Pair<Int, Int>, Int>()
        for (b in blocks) {
            val sizeRank = if (b.larger) largerSizes.indexOf(bucket(b.size)) + 1 else largerSizes.size + 1
            val level = max(sizeRank, b.patternLevel)
            b.lines.forEach { levels[b.page to it] = level }
        }
        val pages = doc.pages.mapIndexed { p, page ->
            page.copy(
                lines = page.lines.mapIndexed { i, line ->
                    levels[p to i]?.let { line.copy(role = LineRole.HEADING, headingLevel = it) } ?: line
                },
            )
        }
        val removed = blocks.map { b ->
            val page = doc.pages[b.page]
            val text = b.lines.joinToString(" ") { DocumentComposer.tidy(page.lines[it].text) }
            RemovedSpan(id, page.index, text)
        }
        return CleanResult(doc.copy(pages = pages), removed = removed)
    }

    /** Un título: sus líneas seguidas en una página, su tamaño y el nivel que dice su patrón (0 sin él). */
    private data class Block(
        val page: Int,
        val lines: IntRange,
        val size: Float,
        val larger: Boolean,
        val patternLevel: Int,
    )

    private fun geometricBlocks(
        doc: DocumentModel,
        body: BodyFont,
    ): List<Block> {
        val blocks = ArrayList<Block>()
        doc.pages.forEachIndexed { p, page ->
            val ctx = PageContext(p, page.lines, body.leadingOn(page.index) * config.isolationFactor, body.size)
            var i = 0
            while (i < page.lines.size) {
                val block = blockAt(ctx, i)
                if (block != null) blocks += block
                i = if (block != null) block.lines.last + 1 else i + 1
            }
        }
        return blocks
    }

    /** Lo que hace falta para mirar una línea de una página con geometría. */
    private class PageContext(
        val page: Int,
        val lines: List<TextLine>,
        /** El hueco por encima del cual una línea está aislada. */
        val isolationGap: Float,
        val bodySize: Float,
    ) {
        fun isolated(i: Int): Boolean = gapAbove(lines, i)?.let { it > isolationGap } ?: true

        fun isBody(i: Int): Boolean =
            lines.getOrNull(i)?.let { it.role == LineRole.BODY && it.text.isNotBlank() } == true
    }

    /** El título que empieza en la línea [i], o null. */
    private fun blockAt(
        ctx: PageContext,
        i: Int,
    ): Block? {
        val line = ctx.lines[i]
        val larger = ctx.bodySize > 0f && line.fontSize >= ctx.bodySize * config.minSizeRatio
        val styled = larger || line.isBold
        val pattern = patternLevel(line.text)
        val end = when {
            !ctx.isBody(i) || !ctx.isolated(i) -> null
            styled -> styledEnd(ctx, i)
            pattern > 0 && isLonePatternLine(ctx, i) -> i
            else -> null
        }
        return end?.takeIf { isShortAndClosed(ctx.lines.subList(i, it + 1)) }
            ?.let { Block(ctx.page, i..it, line.fontSize, larger, pattern) }
    }

    /** Corto contando todas sus líneas, y la última no acaba en coma ni en guion. */
    private fun isShortAndClosed(lines: List<TextLine>): Boolean =
        wordCount(lines.joinToString(" ") { it.text }) <= config.maxWords && !endsOpen(lines.last().text)

    /** La última línea seguida con el mismo estilo que la [i], sin hueco entre ellas. */
    private fun styledEnd(
        ctx: PageContext,
        i: Int,
    ): Int {
        val first = ctx.lines[i]
        var end = i
        while (ctx.isBody(end + 1) && !ctx.isolated(end + 1) && sameStyle(first, ctx.lines[end + 1])) end++
        return end
    }

    /** Una línea con patrón y la fuente del cuerpo: título solo si tiene hueco debajo y no es de una lista. */
    private fun isLonePatternLine(
        ctx: PageContext,
        i: Int,
    ): Boolean {
        val below = !ctx.isBody(i + 1) || ctx.isolated(i + 1)
        val prev = ctx.lines.getOrNull(i - 1)?.text
        val next = ctx.lines.getOrNull(i + 1)?.text
        return below && !isListItem(prev, ctx.lines[i].text, next)
    }

    /** Sin geometría: el patrón, en un párrafo propio y corto que no es un punto de una lista. */
    private fun plainBlocks(doc: DocumentModel): List<Block> {
        val flat = doc.pages.flatMapIndexed { p, page -> page.lines.mapIndexed { i, line -> Triple(p, i, line) } }
        val filled = flat.indices.filter { flat[it].third.text.isNotBlank() }
        return filled.withIndex().mapNotNull { (n, k) ->
            val (p, i, line) = flat[k]
            val pattern = patternLevel(line.text)
            val own = (k == 0 || endsParagraph(flat[k - 1].third)) && endsParagraph(line)
            val prev = filled.getOrNull(n - 1)?.let { flat[it].third.text }
            val next = filled.getOrNull(n + 1)?.let { flat[it].third.text }
            val ok = line.role == LineRole.BODY &&
                pattern > 0 &&
                own &&
                !isListItem(prev, line.text, next) &&
                isShortAndClosed(listOf(line))
            if (ok) Block(p, i..i, 0f, larger = false, patternLevel = pattern) else null
        }
    }

    private fun endsParagraph(line: TextLine): Boolean = line.role != LineRole.BODY ||
        line.text.isBlank() ||
        line.breakAfter == LineBreak.PARAGRAPH ||
        line.breakAfter == LineBreak.UNDECIDED

    private fun sameStyle(
        a: TextLine,
        b: TextLine,
    ): Boolean = abs(a.fontSize - b.fontSize) <= SIZE_TOLERANCE_PT && a.isBold == b.isBold

    private fun bucket(size: Float): Int = (size * BodyFont.BUCKETS_PER_PT).roundToInt()

    private companion object {
        private const val SIZE_TOLERANCE_PT = 0.5f

        /**
         * El patrón de docs/05 §3.7 con una ampliación: `\d+\.\d*` no reconoce «1.2. Método» ni
         * «1.2.3 Método», así que la numeración admite varias partes y un punto final.
         */
        private val PATTERN = Regex("^\\s*(CAPÍTULO|Capítulo|\\d+\\.(?:\\d+\\.?)*|[IVXLC]+\\.)\\s")

        /** Lo que no puede cerrar un título: sigue en la línea siguiente. */
        private const val OPEN_ENDINGS = ",-\u2010\u2011"

        /**
         * El nivel que dice el patrón: 1 para `CAPÍTULO` y los romanos, el número de partes para
         * `1.2`; 0 sin patrón.
         */
        fun patternLevel(text: String): Int {
            val head = PATTERN.find(text)?.groupValues?.get(1) ?: return 0
            return if (head.first().isDigit()) head.split('.').count { it.isNotEmpty() } else 1
        }

        /** Qué clase de numeración lleva: dos líneas seguidas con la misma son una lista. */
        private fun listKey(text: String?): String? {
            val head = text?.let { PATTERN.find(it)?.groupValues?.get(1) }
            return when {
                head == null || head.startsWith("CAP", ignoreCase = true) -> null
                head.first().isDigit() -> "n" + head.split('.').count { it.isNotEmpty() }
                else -> "r"
            }
        }

        fun isListItem(
            prev: String?,
            text: String,
            next: String?,
        ): Boolean {
            val key = listKey(text) ?: return false
            return listKey(prev) == key || listKey(next) == key
        }

        fun endsOpen(text: String): Boolean = text.trimEnd().lastOrNull()?.let { it in OPEN_ENDINGS } == true
    }
}
