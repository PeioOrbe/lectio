package app.lectio.feature.bookreader.page

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path

/**
 * Un camino ya calculado y su color: un subrayado de la página, en coordenadas de la página, listo para
 * [drawComfortPage]. Se calcula una vez por página y versión de las marcas ([HighlightPaths.of]), no al dibujar.
 * [noteMark] es dónde va la señal de su nota ([HighlightPaths.noteMarkOf]), solo si el subrayado tiene una (G904).
 */
data class PagePaint(
    val path: Path,
    val color: Color,
    val noteMark: Offset? = null,
)

/**
 * Los caminos de los subrayados de una página (capa C, §4 «Dibujo»): de tramos del **cuerpo** a formas en
 * coordenadas de la página, listas para [drawComfortPage]. Se calculan una vez por página y versión de las
 * marcas, nunca al dibujar.
 *
 * Cada tramo se cruza con los renglones de cada trozo de la página y solo con ellos: de un párrafo partido
 * entre dos páginas se pinta la parte de esta. El paso del cuerpo a la maqueta va por el [OffsetMap] del
 * trozo (la costura de los guiones, ajuste 5), y un trozo cuyo mapa no cubre ningún carácter del cuerpo —un
 * título, que no está en él (docs/10 §65b)— no se subraya nunca; un adorno de escena tampoco, lleve o no su
 * maqueta en blanco. Las formas siguen las letras **como se dibujan**: en un renglón justificado, con sus
 * espacios ensanchados o encogidos ([DrawnLine]), no donde las pone la maqueta sin justificar.
 */
internal object HighlightPaths {
    /**
     * Un [PagePaint] por cada tramo de [ranges] que se ve en [page], con su color; los que no tocan la página
     * no dan nada. Los tramos son del cuerpo e incluyen sus dos extremos (`inicio until fin`).
     */
    fun of(
        page: LaidOutPage,
        ranges: List<Pair<IntRange, Color>>,
    ): List<PagePaint> = ranges.mapNotNull { (range, color) -> pathOf(page, range)?.let { PagePaint(it, color) } }

    /**
     * El camino del tramo del cuerpo [range] en [page], uniendo lo que cae en cada trozo, o null si no cae en
     * ninguno. Es también el de la selección.
     */
    fun pathOf(
        page: LaidOutPage,
        range: IntRange,
    ): Path? {
        if (range.isEmpty()) return null
        var union: Path? = null
        page.slices.forEach { slice ->
            slice.pathFor(range.first, range.last + 1)?.let { piece ->
                union = (union ?: Path()).apply { addPath(piece) }
            }
        }
        return union
    }

    /**
     * Dónde va la señal de un subrayado con nota (G904): el borde derecho de su último renglón en [page], a la
     * altura del techo del renglón —la esquina por donde acaba el camino de [pathOf]—, o null si el tramo no cae en
     * la página. El lienzo pinta ahí un punto pequeño, encima del texto, para que un subrayado con nota se distinga
     * de uno sin ella sin tener que tocarlo.
     */
    fun noteMarkOf(
        page: LaidOutPage,
        range: IntRange,
    ): Offset? {
        if (range.isEmpty()) return null
        var mark: Offset? = null
        page.slices.forEach { slice -> slice.endOf(range.first, range.last + 1)?.let { mark = it } }
        return mark
    }
}

/**
 * El final dibujado del tramo del cuerpo `[start, end)` en este trozo, en coordenadas de la página: el borde
 * derecho de su último renglón, en el techo del renglón, o null si no se cruzan. Es la esquina por donde acaba
 * [pathFor], con la misma cuenta que [drawnPathOf] hace para el último renglón.
 */
private fun LaidOutSlice.endOf(
    start: Int,
    end: Int,
): Offset? {
    val layout = layout
    val range = layoutRangeOf(start, end)
    return if (layout == null || range == null) {
        null
    } else {
        val line = layout.getLineForOffset(range.last)
        val x = DrawnLine.of(layout, line).x(range.last + 1).coerceAtMost(layout.size.width.toFloat())
        Offset(x, layout.getLineTop(line)) + originOf(layout)
    }
}

/**
 * El cruce del tramo del cuerpo `[start, end)` con los renglones de este trozo, pasado a offsets de su
 * maqueta, o null si no se cruzan, el trozo no tiene maqueta o es un adorno. Se cruza **en el cuerpo** y
 * después se pasa a la maqueta, acotado a los renglones del trozo: un tramo que empieza antes del párrafo no
 * da un offset negativo, y uno que sigue en el renglón de otra página no se sale de esta.
 */
private fun LaidOutSlice.layoutRangeOf(
    start: Int,
    end: Int,
): IntRange? {
    val layout = layout?.takeIf { decoration == null } ?: return null
    val lines = layout.getLineStart(firstLine)..layout.getLineEnd(lastLine)
    val from = maxOf(start, offsets.toBody(lines.first))
    val to = minOf(end, offsets.toBody(lines.last))
    val layoutFrom = offsets.toLayout(from).coerceIn(lines)
    val layoutTo = offsets.toLayout(to).coerceIn(lines)
    return (layoutFrom until layoutTo).takeIf { from < to && !it.isEmpty() }
}

/**
 * El camino del tramo del cuerpo `[start, end)` en este trozo, ya en coordenadas de la página, o null. Sale de
 * [drawnPathOf] y no de `getPathForRange`, que lo calcula con el renglón sin justificar. Lleva un rectángulo
 * por renglón y solo de los renglones que el tramo toca: uno que acaba justo donde empieza un renglón no
 * alarga sus límites a ese renglón, que puede ser de la página siguiente, y es por esos límites por donde se
 * coloca la barra de la selección ([PageHitTester.boundsOf]).
 */
private fun LaidOutSlice.pathFor(
    start: Int,
    end: Int,
): Path? {
    val layout = layout ?: return null
    return layoutRangeOf(start, end)?.let { range ->
        layout.drawnPathOf(range.first, range.last + 1).apply { translate(originOf(layout)) }
    }
}
