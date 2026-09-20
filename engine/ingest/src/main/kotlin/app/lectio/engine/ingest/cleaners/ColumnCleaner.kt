package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.CleanResult
import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.TextCleaner
import app.lectio.engine.ingest.TextLine

/**
 * Los umbrales de la detección de columnas (docs/05 §3.6). Las fracciones son del ancho de la
 * página, así que valen igual en A5 que en A4.
 */
data class ColumnConfig(
    /** Ancho de la ventana del histograma de las x de inicio: las líneas de una columna caen en ella. */
    val binWidthPt: Float = 4f,
    /**
     * Distancia mínima entre las dos modas. La sangría de párrafo da una segunda moda a 1 em del
     * margen, y una cita, a 2 o 3 em: nada de eso llega a un cuarto de página.
     */
    val minSeparationFraction: Float = 0.25f,
    /**
     * Dónde tiene que estar, como poco, la moda derecha. «Pasado el centro», con algo de margen:
     * con los márgenes de encuadernación una columna derecha puede empezar un poco antes de la mitad.
     */
    val minRightModeFraction: Float = 0.47f,
    /** Líneas con texto que necesita cada columna: con menos, no hay columna sino unas líneas sueltas. */
    val minLinesPerColumn: Int = 4,
    /**
     * De las líneas que empiezan en la moda izquierda, las que tienen que acabar antes de la
     * columna derecha. En una página de una columna solo acaban antes las últimas de párrafo.
     */
    val minFitFraction: Double = 0.6,
    /**
     * Ancho mediano mínimo de las líneas de cada columna. Descarta un índice, con los números de
     * página alineados a la derecha, que también da dos modas separadas.
     */
    val minColumnWidthFraction: Float = 0.2f,
    /**
     * El valle entre las modas: la ventana más poblada entre las dos, contra la moda menor. Por
     * encima de esta proporción no hay valle claro y la página se deja como está.
     */
    val maxValleyRatio: Double = 0.5,
    /**
     * Lo que se aparta del margen izquierdo sin salir de la columna (sangrías, citas), en cuerpos
     * de letra: esas líneas no están en el valle.
     */
    val indentAllowanceEm: Float = 3f,
) {
    init {
        require(binWidthPt > 0f) { "ventana del histograma no positiva: $binWidthPt" }
        require(minLinesPerColumn >= 1) { "una columna necesita al menos una línea: $minLinesPerColumn" }
        require(minFitFraction in 0.0..1.0) { "fracción de encaje fuera de [0, 1]: $minFitFraction" }
        require(maxValleyRatio >= 0.0) { "proporción del valle negativa: $maxValleyRatio" }
    }
}

/**
 * Dos columnas (docs/05 §3.6). Por página, un histograma de las x donde empiezan las líneas: dos
 * modas bien separadas, con un valle claro entre ellas, son dos columnas, y entonces el orden de
 * lectura pasa a ser toda la columna izquierda, de arriba abajo, y después toda la derecha. Sin
 * esto, un PDF a dos columnas da frases alternadas sin sentido.
 *
 * El extractor corta cada renglón donde hay un hueco grande ([TextLine]), así que en dos columnas
 * cada renglón llega como dos líneas, una por columna. El hueco entre columnas queda a mitad entre
 * el borde derecho de la columna izquierda, que es el de su renglón más largo (con el texto sin
 * justificar los bordes se reparten en decenas de puntos, y el más frecuente puede quedar muy
 * dentro de la columna), y el inicio de la derecha.
 *
 * Una línea que empieza a la izquierda del hueco y entra en la columna derecha más de un cuerpo de
 * letra (un título a todo el ancho) no es de ninguna: separa lo que tiene encima de lo que tiene
 * debajo, y cada tramo se lee columna a columna. Así un título arriba se queda arriba, un pie de
 * figura abajo se queda abajo, y un título a media página separa dos tramos de columnas. La que
 * cruza el hueco sin llegar a entrar en la derecha no se sabe de qué columna es: se lee con la
 * izquierda, donde empieza, y cuenta en el valle, así que baja la confianza.
 *
 * Para no dispararse en una página de una columna con sangrías, además de las dos modas exige que
 * la derecha esté pasado el centro, que las líneas de la izquierda quepan en su mitad, que cada
 * columna tenga líneas suficientes y que sean anchas ([ColumnConfig]).
 *
 * No quita nada: solo reordena. [CleanResult.affected] son las páginas reordenadas y
 * [CleanResult.confidence], la claridad del valle de la página más dudosa.
 */
class ColumnCleaner(private val config: ColumnConfig = ColumnConfig()) : TextCleaner {
    override val id: String = CleanerIds.COLUMNS

    override fun clean(doc: DocumentModel): CleanResult {
        if (!doc.meta.hasGeometry) return CleanResult(doc)
        val em = BodyFont.of(doc).size.takeIf { it > 0f } ?: FALLBACK_EM_PT
        var reordered = 0
        var confidence = 1.0
        val pages = doc.pages.map { page ->
            val layout = detect(page, em)
            if (layout == null) {
                page
            } else {
                confidence = minOf(confidence, layout.confidence)
                val lines = reorder(page.lines, layout)
                if (lines != page.lines) reordered++
                page.copy(lines = lines)
            }
        }
        return CleanResult(doc.copy(pages = pages), confidence = confidence, affected = reordered)
    }

    /** Dónde está el hueco entre columnas de [page], o null si la página no tiene dos columnas. */
    private fun detect(
        page: Page,
        em: Float,
    ): Layout? {
        val text = page.lines.filter { it.text.isNotBlank() }
        val indent = config.indentAllowanceEm * em
        val modes = if (page.widthPt > 0f &&
            text.size >= 2 * config.minLinesPerColumn
        ) {
            findModes(text, page.widthPt)
        } else {
            null
        }
        val layout = modes?.let { m -> findGutter(text, m, indent)?.let { Layout(it, m.right.start + em) } }
        if (modes == null || layout == null || !columnsHold(text, layout, page.widthPt)) return null
        val ratio = valleyRatio(text, modes, indent, layout)
        return if (ratio > config.maxValleyRatio) null else layout.copy(confidence = (1.0 - ratio).coerceIn(0.0, 1.0))
    }

    private data class Layout(
        /** El hueco entre columnas, a mitad entre el borde derecho de la izquierda y el inicio de la derecha. */
        val gutterX: Float,
        /**
         * Una línea que empieza a la izquierda del hueco y acaba más allá de esto, un cuerpo de letra
         * dentro de la columna derecha, está a todo el ancho.
         */
        val fullFrom: Float,
        val confidence: Double = 1.0,
    )

    /** Las dos modas de las x de inicio: la de la mitad izquierda y la de pasado el centro, bien separadas. */
    private fun findModes(
        text: List<TextLine>,
        w: Float,
    ): Modes? {
        val left = densest(text.map { it.x }.filter { it < w / 2 })
        val right = densest(text.map { it.x }.filter { it >= w * config.minRightModeFraction })
        return if (left != null && right != null && right.start - left.start >= w * config.minSeparationFraction) {
            Modes(left, right)
        } else {
            null
        }
    }

    /**
     * Dónde está el hueco entre columnas, si las líneas que empiezan en la moda izquierda acaban,
     * casi todas, antes de la derecha: a mitad entre el borde derecho de la columna izquierda (el de
     * su línea más larga) y el inicio de la derecha. Con el más largo, ningún renglón de la columna
     * izquierda pasa del hueco, esté o no justificada.
     */
    private fun findGutter(
        text: List<TextLine>,
        modes: Modes,
        indent: Float,
    ): Float? {
        val cluster = text.filter { it.x >= modes.left.start && it.x <= modes.left.start + indent }
        val fitting = cluster.filter { it.right < modes.right.start }
        val fits = fitting.isNotEmpty() && fitting.size >= config.minFitFraction * cluster.size
        return if (fits) (fitting.maxOf { it.right } + modes.right.start) / 2 else null
    }

    /** Cada columna tiene líneas suficientes y son anchas: no son unos números alineados a la derecha. */
    private fun columnsHold(
        text: List<TextLine>,
        layout: Layout,
        w: Float,
    ): Boolean {
        val sides = text.groupBy { sideOf(it, layout) }
        val minWidth = w * config.minColumnWidthFraction
        return listOf(Side.LEFT, Side.RIGHT).all { side ->
            val lines = sides[side].orEmpty()
            lines.size >= config.minLinesPerColumn && median(lines.map { it.width }) >= minWidth
        }
    }

    /**
     * Las líneas que no se sabe de qué columna son contra la moda menor: 0 es un valle vacío. Son la
     * ventana más poblada de las que empiezan entre las dos modas más las que cruzan el hueco sin
     * entrar en la columna derecha. No cuentan las sangrías de la columna izquierda ni las líneas a
     * todo el ancho, como un título centrado: esas ya tienen explicación.
     */
    private fun valleyRatio(
        text: List<TextLine>,
        modes: Modes,
        indent: Float,
        layout: Layout,
    ): Double {
        val (crossing, rest) = text.filter { sideOf(it, layout) != Side.FULL }.partition { crosses(it, layout) }
        val inValley = rest.map { it.x }.filter {
            it > modes.left.start + indent && it < modes.right.start - config.binWidthPt
        }
        val valley = (densest(inValley)?.count ?: 0) + crossing.size
        return valley.toDouble() / minOf(modes.left.count, modes.right.count)
    }

    private data class Modes(
        val left: Window,
        val right: Window,
    )

    private enum class Side { LEFT, RIGHT, FULL }

    /** Una ventana del histograma: empieza en [start] y tiene [count] valores. */
    private data class Window(
        val start: Float,
        val count: Int,
    )

    /**
     * La ventana de [ColumnConfig.binWidthPt] con más valores, como un histograma cuyas cubetas
     * empiezan en cada valor: una columna cuyas líneas empiezan en 49,9 y 50,1 no se parte entre dos
     * cubetas fijas. En empate, la de más a la izquierda.
     */
    private fun densest(values: List<Float>): Window? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        var best: Window? = null
        var j = 0
        for (i in sorted.indices) {
            if (j < i) j = i
            while (j + 1 < sorted.size && sorted[j + 1] < sorted[i] + config.binWidthPt) j++
            val count = j - i + 1
            if (best == null || count > best.count) best = Window(sorted[i], count)
        }
        return best
    }

    private companion object {
        /** El cuerpo habitual de un libro, si el documento no tiene líneas de cuerpo con tamaño. */
        const val FALLBACK_EM_PT = 11f

        fun sideOf(
            line: TextLine,
            layout: Layout,
        ): Side = when {
            line.x >= layout.gutterX -> Side.RIGHT
            line.right > layout.fullFrom -> Side.FULL
            else -> Side.LEFT
        }

        /** Empieza a la izquierda del hueco y acaba pasado él, sin entrar en la columna derecha. */
        fun crosses(
            line: TextLine,
            layout: Layout,
        ): Boolean = line.x < layout.gutterX && line.right > layout.gutterX && line.right <= layout.fullFrom

        /**
         * Las líneas a todo el ancho, de arriba abajo, parten la página en tramos; cada tramo se lee
         * columna a columna, y cada columna, de arriba abajo. Ninguna línea se pierde ni se repite.
         */
        fun reorder(
            lines: List<TextLine>,
            layout: Layout,
        ): List<TextLine> {
            val full = lines.filter { sideOf(it, layout) == Side.FULL }.sortedBy { it.y }
            val bands = List(full.size + 1) { Pair(ArrayList<TextLine>(), ArrayList<TextLine>()) }
            for (line in lines) {
                val side = sideOf(line, layout)
                if (side == Side.FULL) continue
                val band = bands[full.count { it.y < line.y }]
                if (side == Side.LEFT) band.first += line else band.second += line
            }
            val out = ArrayList<TextLine>(lines.size)
            bands.forEachIndexed { k, (left, right) ->
                out += left.sortedBy { it.y }
                out += right.sortedBy { it.y }
                full.getOrNull(k)?.let { out += it }
            }
            return out
        }

        fun median(values: List<Float>): Float = values.sorted()[values.size / 2]
    }
}
