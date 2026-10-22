package app.lectio.feature.bookreader.page

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.TextLayoutResult

/**
 * Qué hay del cuerpo bajo un punto de la página (capa C, §4 «Selección y toque»): el carácter, la palabra y
 * el rectángulo de un tramo. Los puntos van en las coordenadas en que se dibuja la página ([drawComfortPage])
 * y los offsets que salen son siempre **del cuerpo**: cada trozo pasa los de su maqueta por su [OffsetMap].
 *
 * Solo cuenta lo que se ve en esta página: un párrafo partido entre dos páginas tiene aquí sus renglones y
 * ninguno más, aunque su maqueta los lleve todos (G626, la selección no sale de la página). Y cuenta donde
 * se **dibuja**: en un renglón justificado cada letra está donde la pinta Android, no donde la sitúa su
 * maqueta, que lo mide sin justificar ([DrawnLine]).
 */
internal object PageHitTester {
    /**
     * El offset del cuerpo del **carácter** bajo ([x], [y]): el del trozo de texto cuya franja contiene [y] o,
     * si cae fuera de todas —en un margen o en el aire entre dos bloques—, el del más cercano, acotado a sus
     * renglones. Es lo que siguen las asas de la selección al arrastrarlas. Un punto a la derecha del final
     * de un renglón da su último carácter. Null si la página no tiene texto.
     *
     * Es un carácter y no el borde entre dos: una selección que acaba en él acaba en `offsetAt + 1`. Y como
     * acerca al texto más cercano, un toque que tenga que caer **sobre** el texto —el de un subrayado— no se
     * decide solo con esto.
     */
    fun offsetAt(
        page: LaidOutPage,
        x: Float,
        y: Float,
    ): Int? {
        val nearest = page.textSlices().minByOrNull { (slice, layout) -> slice.distanceTo(layout, y) }
        return nearest?.let { (slice, layout) -> slice.offsets.toBody(slice.charAt(layout, x, y)) }
    }

    /**
     * La palabra del cuerpo bajo ([x], [y]), con sus dos extremos, por `getWordBoundary` de la maqueta: lo que
     * selecciona una pulsación larga. Solo si el punto cae **sobre** un trozo de texto —no en un margen ni
     * entre dos bloques— y lo que hay bajo él tiene alguna letra o cifra: un signo suelto o una raya no son
     * palabra, y los signos que la abren o la cierran («¿», «—», la coma) no son de ella. La palabra se acota
     * a los renglones del trozo.
     */
    fun wordAt(
        page: LaidOutPage,
        x: Float,
        y: Float,
    ): IntRange? {
        val under = page.textSlices().firstOrNull { (slice, layout) -> slice.covers(layout, x, y) }
        return under?.let { (slice, layout) -> slice.wordOf(layout, slice.charAt(layout, x, y)) }
    }

    /**
     * El rectángulo, en coordenadas de la página, que ocupa el tramo del cuerpo `[start, end)` en esta página:
     * donde se pone la barra de la selección. Null si el tramo no se ve en ella.
     */
    fun boundsOf(
        page: LaidOutPage,
        start: Int,
        end: Int,
    ): Rect? = HighlightPaths.pathOf(page, start until end)?.getBounds()?.takeUnless { it.isEmpty }
}

/**
 * Los trozos de la página que tienen texto, con su maqueta: los párrafos y los títulos. No los adornos, aunque
 * el paginador les dé una maqueta en blanco para marcar su franja: esa franja es aire entre dos bloques, y un
 * punto en ella va al texto más cercano y no al offset fijado del adorno, que es el principio del párrafo que
 * lo sigue —quizá en la página siguiente, o el final del cuerpo—.
 */
private fun LaidOutPage.textSlices(): List<Pair<LaidOutSlice, TextLayoutResult>> =
    slices.mapNotNull { slice -> slice.layout?.takeIf { slice.decoration == null }?.let { slice to it } }

/** Cuánto le falta a [y] para entrar en la franja de este trozo: 0 si ya está dentro. */
private fun LaidOutSlice.distanceTo(
    layout: TextLayoutResult,
    y: Float,
): Float = when {
    y < top -> top - y
    y > bottomOf(layout) -> y - bottomOf(layout)
    else -> 0f
}

/** Si ([x], [y]) cae sobre este trozo: dentro de su franja y entre los dos bordes de su maqueta. */
private fun LaidOutSlice.covers(
    layout: TextLayoutResult,
    x: Float,
    y: Float,
): Boolean = y >= top && y < bottomOf(layout) && x >= left && x <= left + layout.size.width

/**
 * El offset de la maqueta del carácter bajo ([x], [y]), con el renglón acotado a los de este trozo: el
 * carácter cuya caja **dibujada** contiene [x] ([DrawnLine.charAt]), así que el centro de una letra da esa
 * letra. No se usa `getOffsetForPosition`, que busca en el renglón sin justificar: en uno justificado daba la
 * letra de al lado, o la palabra de al lado.
 */
private fun LaidOutSlice.charAt(
    layout: TextLayoutResult,
    x: Float,
    y: Float,
): Int {
    val origin = originOf(layout)
    val line = layout.getLineForVerticalPosition(y - origin.y).coerceIn(firstLine, lastLine)
    return DrawnLine.of(layout, line).charAt(x - origin.x)
}

/**
 * La palabra de la maqueta que contiene el carácter [char], acotada a los renglones de este trozo, sin los
 * signos de sus bordes y pasada al cuerpo; null si no le queda ninguna letra ni cifra o no cubre ningún
 * carácter del cuerpo (un título).
 *
 * Los bordes se recortan porque `getWordBoundary` da, al tocar la primera letra de una palabra que abre un
 * signo, la palabra con él: «¿Quién» al tocar la Q, y «Quién» al tocar la u. La palabra es la misma toque
 * donde se toque, y es la que buscaría el diccionario.
 */
private fun LaidOutSlice.wordOf(
    layout: TextLayoutResult,
    char: Int,
): IntRange? {
    val boundary = layout.getWordBoundary(char)
    val lines = layout.getLineStart(firstLine)..layout.getLineEnd(lastLine)
    val text = layout.layoutInput.text.text
    var from = boundary.min.coerceIn(lines)
    var to = boundary.max.coerceIn(lines)
    while (from < to && !text[from].isLetterOrDigit()) from++
    while (to > from && !text[to - 1].isLetterOrDigit()) to--
    val body = offsets.toBody(from) until offsets.toBody(to)
    return body.takeIf { !it.isEmpty() }
}
