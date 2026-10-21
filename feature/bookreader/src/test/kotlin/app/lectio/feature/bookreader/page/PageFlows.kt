package app.lectio.feature.bookreader.page

import app.lectio.feature.bookreader.page.PageFlows.Kind
import kotlin.random.Random

/**
 * Bloques medidos de mentira para probar [PageBreaker] sin Compose: renglones de alturas dadas, uno debajo de
 * otro, con los offsets que tendrían en el cuerpo. Un renglón de texto ocupa [LINE_CHARS] caracteres; los de un
 * título o un adorno no están en el cuerpo: llevan un offset del hueco entre el texto de antes y el de después
 * (en los sorteados, alguno antes del principio del texto que les sigue, como un título en el arranque de un
 * capítulo que empieza con blancos).
 */
internal object PageFlows {
    const val LINE_CHARS = 10

    /** Qué bloque es, que decide sus tres marcas. */
    enum class Kind {
        TEXT,

        /** Texto que empieza página. */
        BREAK_TEXT,
        HEADING,

        /** El título que abre un capítulo: empieza página y se pega a lo siguiente. */
        CHAPTER_HEADING,

        /** Un cambio de escena: ni texto ni título. */
        DECORATION,
    }

    /** Un flujo sorteado: el alto de la página, los bloques y el final del capítulo. */
    class Flow(
        val pageHeight: Float,
        val blocks: List<BlockMetrics>,
        val endOffset: Int,
    )

    /** Un renglón de un bloque, por sus dos números. */
    data class Line(
        val block: Int,
        val line: Int,
    )

    fun metrics(
        heights: List<Float>,
        start: Int,
        kind: Kind = Kind.TEXT,
        space: Float = 0f,
    ): BlockMetrics {
        val tops = FloatArray(heights.size)
        val bottoms = FloatArray(heights.size)
        var y = 0f
        heights.forEachIndexed { i, height ->
            tops[i] = y
            y += height
            bottoms[i] = y
        }
        val text = kind == Kind.TEXT || kind == Kind.BREAK_TEXT
        return BlockMetrics(
            lineTops = tops,
            lineBottoms = bottoms,
            lineStarts = IntArray(heights.size) { if (text) start + LINE_CHARS * it else start },
            spaceBefore = space,
            keepWithNext = kind == Kind.HEADING || kind == Kind.CHAPTER_HEADING,
            breakBefore = kind == Kind.BREAK_TEXT || kind == Kind.CHAPTER_HEADING,
            isText = text,
        )
    }

    /**
     * Un capítulo sorteado con [seed]: páginas de 300 a 600 px, renglones de 10 a 30 px y de 1 a 30 bloques —
     * párrafos de 1 a 15 renglones, títulos de 1 o 2 (nunca más de dos seguidos), escenas, algún bloque que
     * empieza página y alguno sin renglones—. Con [giants], de vez en cuando un renglón más alto que la página.
     * Holgado a propósito: en una página caben al menos diez renglones, así que las reglas siempre se pueden
     * cumplir y las propiedades las exigen sin excepciones.
     */
    fun random(
        seed: Long,
        giants: Boolean = false,
    ): Flow {
        val random = Random(seed)
        val pageHeight = 300f + random.nextInt(0, 301)
        val builder = FlowBuilder(random, pageHeight, giants)
        repeat(random.nextInt(1, 31)) { builder.next() }
        return Flow(pageHeight, builder.blocks, builder.offset + random.nextInt(0, 5))
    }

    /** Los renglones en el orden de las páginas. */
    fun placed(pages: List<PageModel>): List<Line> =
        pages.flatMap { page -> page.slices.flatMap { s -> (s.firstLine..s.lastLine).map { Line(s.block, it) } } }

    /** Todos los renglones de [blocks], en orden, numerados desde [firstBlock]. */
    fun all(
        blocks: List<BlockMetrics>,
        firstBlock: Int = 0,
    ): List<Line> = blocks.flatMapIndexed { b, m -> (0 until m.lineCount).map { Line(firstBlock + b, it) } }

    /** En qué página quedó cada renglón. */
    fun pageOf(pages: List<PageModel>): Map<Line, Int> = pages.flatMap { page ->
        page.slices.flatMap { s -> (s.firstLine..s.lastLine).map { Line(s.block, it) to page.index } }
    }.toMap()

    /** Cuántos renglones lleva [page]. */
    fun lineCount(page: PageModel): Int = page.slices.sumOf { it.lastLine - it.firstLine + 1 }
}

/** Quien sortea los bloques de [PageFlows.random], uno detrás de otro, con los offsets corriendo. */
private class FlowBuilder(
    private val random: Random,
    private val pageHeight: Float,
    private val giants: Boolean,
) {
    val blocks = ArrayList<BlockMetrics>()
    var offset = random.nextInt(0, 50)
        private set

    /** Los títulos seguidos que lleva el flujo: nunca más de dos. */
    private var headings = 0

    /** El offset del último bloque: los de lo que no es texto no bajan de ahí. */
    private var lastStart = 0

    fun next() {
        val roll = random.nextInt(100)
        val kind = when {
            roll < 3 -> null
            roll < 18 && headings < 2 -> if (random.nextInt(10) == 0) Kind.CHAPTER_HEADING else Kind.HEADING
            roll < 25 -> Kind.DECORATION
            roll < 28 -> Kind.BREAK_TEXT
            else -> Kind.TEXT
        }
        headings = when (kind) {
            null -> headings
            Kind.HEADING -> headings + 1
            Kind.CHAPTER_HEADING -> 1
            else -> 0
        }
        blocks += if (kind == null) empty() else block(kind)
    }

    private fun block(kind: Kind): BlockMetrics {
        val count = when (kind) {
            Kind.TEXT, Kind.BREAK_TEXT -> random.nextInt(1, 16)
            Kind.HEADING, Kind.CHAPTER_HEADING -> random.nextInt(1, 3)
            Kind.DECORATION -> 2
        }
        val heights = List(count) { height() }
        val space = if (random.nextBoolean()) 0f else random.nextInt(1, 21).toFloat()
        // lo que no es texto va en el hueco de antes del texto que le sigue, sin volver atrás ni llegar al de antes
        val gap = if (kind == Kind.TEXT || kind == Kind.BREAK_TEXT) 0 else random.nextInt(0, PageFlows.LINE_CHARS / 2)
        lastStart = maxOf(lastStart, offset - gap)
        val metrics = PageFlows.metrics(heights, lastStart, kind, space)
        if (metrics.isText) offset += PageFlows.LINE_CHARS * count
        return metrics
    }

    private fun height(): Float = if (giants && random.nextInt(40) == 0) {
        pageHeight * (1.05f + random.nextFloat())
    } else {
        10f + random.nextInt(0, 81) / 4f
    }

    /** Un bloque sin renglones, con marcas sorteadas que no deben notarse. */
    private fun empty(): BlockMetrics = BlockMetrics(
        lineTops = FloatArray(0),
        lineBottoms = FloatArray(0),
        lineStarts = IntArray(0),
        spaceBefore = random.nextInt(0, 30).toFloat(),
        keepWithNext = random.nextBoolean(),
        breakBefore = random.nextBoolean(),
        isText = random.nextBoolean(),
    )
}
