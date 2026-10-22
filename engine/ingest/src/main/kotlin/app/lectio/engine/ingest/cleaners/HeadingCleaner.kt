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
 * - o su texto es el nombre de una sección de bibliografía y nada más («Bibliografía»,
 *   «Referencias», «Referencias bibliográficas», «Obras citadas», «Bibliography», «References»,
 *   «Works cited»), con la numeración del apartado delante o sin ella, con un punto o dos puntos al
 *   final o sin nada, y sin distinguir mayúsculas. Muchos libros y artículos lo escriben con la letra
 *   del cuerpo, y sin título la bibliografía no se detecta: la busca [BibliographyCleaner] por él
 *   (revisión de la fase 2, 19-09-2026). La expresión es la suya, [BIBLIOGRAPHY_TITLE], para que no
 *   puedan discrepar: con «Referencias:» o «7. Bibliografía», que las dos formas admiten, la de aquí
 *   pedía el nombre solo y dejaba la sección sin título (20-09-2026).
 *
 * Un título con fuente o negrita propia puede ocupar varias líneas seguidas con el mismo estilo:
 * todas juntas son un título si no pasan de [HeadingConfig.maxWords] palabras, y si pasan son un
 * párrafo en negrita o un epígrafe, no un título, y ninguna de sus líneas se vuelve a mirar sola.
 * Las líneas de un título en letra grande llevan un interlineado a su medida: la siguiente sigue el
 * título si el hueco no pasa del umbral de aislamiento escalado por su tamaño (el de un título de
 * 18 pt sobre un cuerpo de 11 es 18/11 veces el del cuerpo), no por el del cuerpo, que lo partiría.
 *
 * El nivel sale del rango del tamaño (el mayor de los títulos del documento es el 1; los que tienen
 * el tamaño del cuerpo van detrás de todos) y del patrón (`CAPÍTULO` y los romanos, 1; `1.2`, 2, por
 * el número de partes): se queda el más profundo de los dos.
 *
 * Sin geometría (TXT) solo valen el patrón y el nombre de la bibliografía, y solo si la línea es un
 * párrafo propio y corto. Las líneas que ya llegan como título (los encabezados de Markdown) se
 * respetan tal cual.
 *
 * En un documento que marca él mismo sus títulos ([app.lectio.engine.ingest.DocMeta.structured], el EPUB)
 * no se adivina ninguno: los títulos son los que trae, y el documento sale tal cual. Mirar el patrón ahí
 * hacía capítulos de lo que el libro no marca como tal —el «1. El problema» de un apartado en un `<p>`, una
 * frase que empieza por «Capítulo aparte…»— y, con un título de capítulo escrito en un `<p>` que el índice
 * ya había puesto como título, lo duplicaba en un «Capítulo 1 · Capítulo 1» (revisión de la capa B, B1 y
 * B3). Un «Bibliografía» en un `<p>` tampoco se hace título, así que esa bibliografía no se aparta sola: el
 * EPUB que la marca lo hace con su `<h2>`.
 *
 * Los títulos pasan a [LineRole.HEADING]: dan nombre al segmento y no cuentan como palabras del
 * cuerpo (docs/10 §65b). Un [RemovedSpan] por título: la revisión los enseña como apartados.
 */
class HeadingCleaner(private val config: HeadingConfig = HeadingConfig()) : TextCleaner {
    override val id: String = CleanerIds.HEADINGS

    override fun clean(doc: DocumentModel): CleanResult {
        // con estructura propia, los títulos son los que trae: aquí no se adivina ninguno
        if (doc.meta.structured) return CleanResult(doc)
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
                val end = extentAt(ctx, i)
                titleAt(ctx, i, end)?.let { blocks += it }
                i = end + 1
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

    private fun isLarger(
        ctx: PageContext,
        line: TextLine,
    ): Boolean = ctx.bodySize > 0f && line.fontSize >= ctx.bodySize * config.minSizeRatio

    /**
     * La última línea de lo que empieza en la [i]: un bloque aislado con fuente o negrita propia
     * llega hasta su última línea con el mismo estilo, sea o no un título; lo demás es una línea.
     */
    private fun extentAt(
        ctx: PageContext,
        i: Int,
    ): Int {
        val line = ctx.lines[i]
        val styled = isLarger(ctx, line) || line.isBold
        return if (styled && ctx.isBody(i) && ctx.isolated(i)) styledEnd(ctx, i) else i
    }

    /** El título que ocupa las líneas [i]..[end], o null. */
    private fun titleAt(
        ctx: PageContext,
        i: Int,
        end: Int,
    ): Block? {
        val line = ctx.lines[i]
        val larger = isLarger(ctx, line)
        val pattern = patternLevel(line.text)
        val candidate = when {
            !ctx.isBody(i) || !ctx.isolated(i) -> false
            larger || line.isBold || isBibliographyName(line.text) -> true
            else -> pattern > 0 && isLonePatternLine(ctx, i)
        }
        return if (candidate && isShortAndClosed(ctx.lines.subList(i, end + 1))) {
            Block(ctx.page, i..end, line.fontSize, larger, pattern)
        } else {
            null
        }
    }

    /** Corto contando todas sus líneas, y la última no acaba en coma ni en guion. */
    private fun isShortAndClosed(lines: List<TextLine>): Boolean =
        wordCount(lines.joinToString(" ") { it.text }) <= config.maxWords && !endsOpen(lines.last().text)

    /**
     * La última línea seguida con el mismo estilo que la [i], sin hueco entre ellas. El hueco se
     * mide con el umbral de aislamiento escalado por el tamaño de la línea: un título grande lleva
     * un interlineado mayor que el del cuerpo.
     */
    private fun styledEnd(
        ctx: PageContext,
        i: Int,
    ): Int {
        val first = ctx.lines[i]
        val scale = if (ctx.bodySize > 0f) max(1f, first.fontSize / ctx.bodySize) else 1f
        val maxGap = ctx.isolationGap * scale
        fun follows(j: Int): Boolean = ctx.isBody(j) &&
            sameStyle(first, ctx.lines[j]) &&
            gapAbove(ctx.lines, j)?.let { it <= maxGap } == true
        var end = i
        while (follows(end + 1)) end++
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

    /**
     * Sin geometría: el patrón, en un párrafo propio y corto que no es un punto de una lista, o el
     * nombre de la bibliografía en un párrafo propio.
     */
    private fun plainBlocks(doc: DocumentModel): List<Block> {
        val flat = doc.pages.flatMapIndexed { p, page -> page.lines.mapIndexed { i, line -> Triple(p, i, line) } }
        val filled = flat.indices.filter { flat[it].third.text.isNotBlank() }
        return filled.withIndex().mapNotNull { (n, k) ->
            val (p, i, line) = flat[k]
            val pattern = patternLevel(line.text)
            val own = (k == 0 || endsParagraph(flat[k - 1].third)) && endsParagraph(line)
            val prev = filled.getOrNull(n - 1)?.let { flat[it].third.text }
            val next = filled.getOrNull(n + 1)?.let { flat[it].third.text }
            val titled = (pattern > 0 && !isListItem(prev, line.text, next)) || isBibliographyName(line.text)
            val ok = line.role == LineRole.BODY &&
                own &&
                titled &&
                isShortAndClosed(listOf(line))
            if (ok) Block(p, i..i, 0f, larger = false, patternLevel = pattern) else null
        }
    }

    private companion object {
        private const val SIZE_TOLERANCE_PT = 0.5f

        fun endsParagraph(line: TextLine): Boolean = line.role != LineRole.BODY ||
            line.text.isBlank() ||
            line.breakAfter == LineBreak.PARAGRAPH ||
            line.breakAfter == LineBreak.UNDECIDED

        fun sameStyle(
            a: TextLine,
            b: TextLine,
        ): Boolean = abs(a.fontSize - b.fontSize) <= SIZE_TOLERANCE_PT && a.isBold == b.isBold

        fun bucket(size: Float): Int = (size * BodyFont.BUCKETS_PER_PT).roundToInt()

        /**
         * El patrón de docs/05 §3.7 con dos cambios. `\d+\.\d*` no reconoce «1.2. Método» ni
         * «1.2.3 Método», así que la numeración admite varias partes y un punto final. Y cada parte
         * tiene una o dos cifras: con `\d+`, el punto de los miles («1.500 personas», «20.000»)
         * pasaba por la numeración de un apartado. Además, `CAPITULO` sin tilde, como sale en
         * muchos PDF antiguos en mayúsculas.
         */
        private val PATTERN = Regex("^\\s*(CAP[IÍ]TULO|Cap[ií]tulo|(?:\\d{1,2}\\.)+\\d{0,2}|[IVXLC]+\\.)\\s")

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

        /**
         * El nombre de una sección de bibliografía y nada más, con la misma expresión que usa
         * [BibliographyCleaner] para abrir la sección ([BIBLIOGRAPHY_TITLE]): si aquí no fuera
         * título, allí no habría sección.
         */
        fun isBibliographyName(text: String): Boolean = BIBLIOGRAPHY_TITLE.matches(DocumentComposer.tidy(text))
    }
}
