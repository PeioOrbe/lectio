package app.lectio.feature.bookreader.page

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText

// El dibujo de una página rica (capa C, §4 «Dibujo»). Se dibuja **la misma** maqueta que se midió para
// cortar (G602), así que lo que se ve es exactamente lo que se paginó.
//
// Las coordenadas de la página son las del lienzo en que se dibuja, y las mismas en que se toca
// ([PageHitTester]) y en que se calculan los subrayados ([HighlightPaths]): un trozo va con el techo de su
// primer renglón en [LaidOutSlice.top] y el 0 horizontal de su maqueta en [LaidOutSlice.left]. Si la página
// se dibuja desplazada, quien la dibuja desplaza también los toques.

/**
 * Dibuja [page]: primero los subrayados ([paints]), después la selección —con [selectionColor] del texto— y
 * encima el texto, de color [text]; los cambios de escena, con el color [decor] (lo normal es
 * [decorationColor] del texto). El fondo no: es de quien dibuja la página.
 *
 * Cada trozo dibuja su maqueta entera, recortada a la franja de sus renglones, así que de un párrafo partido
 * entre dos páginas solo se ven los renglones de esta. El recorte es vertical: a lo ancho llega al borde del
 * lienzo, para no comerse lo que una cursiva asoma por la derecha del renglón.
 *
 * **No asigna nada**: los caminos llegan hechos, y lo demás son cuentas con los renglones de la maqueta. Así
 * pasar página no mide ni crea objetos (§4 «Presupuestos»).
 */
fun DrawScope.drawComfortPage(
    page: LaidOutPage,
    text: Color,
    decor: Color,
    paints: List<PagePaint>,
    selection: Path?,
) {
    // Los caminos ya están en coordenadas de la página y dentro de los renglones de su trozo
    // (HighlightPaths), y los trozos no se pisan: pintarlos todos antes que el texto es lo mismo que
    // pintarlos trozo a trozo. Bucles por índice, sin iteradores.
    for (i in paints.indices) drawPath(paints[i].path, paints[i].color)
    if (selection != null) drawPath(selection, selectionColor(text))
    val lineHeight = referenceLineHeight(page)
    for (i in page.slices.indices) {
        val slice = page.slices[i]
        val layout = slice.layout
        if (layout != null) {
            drawSliceText(slice, layout, text)
        } else if (slice.decoration == Decoration.SCENE_BREAK) {
            drawSceneBreak(slice, lineHeight, decor)
        }
    }
}

/** Los renglones del trozo, recortados a su franja: lo de encima y lo de debajo es de otra página. */
private fun DrawScope.drawSliceText(
    slice: LaidOutSlice,
    layout: TextLayoutResult,
    color: Color,
) {
    clipRect(left = 0f, top = slice.top, right = size.width, bottom = slice.bottomOf(layout)) {
        drawText(layout, color = color, topLeft = slice.originOf(layout))
    }
}

/**
 * El adorno de un cambio de escena: tres puntos centrados en el lienzo —que es el centro del renglón, porque
 * los márgenes son iguales a los dos lados (G618)— y en la franja de los renglones del adorno, que son del
 * alto de un renglón de texto ([lineHeight]). Se dibuja solo en el trozo que lleva su primer renglón: si el
 * corte de página lo parte, el otro trozo es un renglón en blanco y el adorno no sale dos veces. Sin un
 * renglón de texto en la página no hay medida que seguir, y no se dibuja.
 */
private fun DrawScope.drawSceneBreak(
    slice: LaidOutSlice,
    lineHeight: Float,
    color: Color,
) {
    if (slice.firstLine != 0 || lineHeight <= 0f) return
    val lines = slice.lastLine - slice.firstLine + 1
    val centerY = slice.top + lines * lineHeight / 2f
    val radius = lineHeight * SCENE_DOT_RADIUS
    val gap = lineHeight * SCENE_DOT_GAP
    for (k in -1..1) drawCircle(color, radius, Offset(size.width / 2f + k * gap, centerY))
}

/**
 * El alto de un renglón de texto de la página: el del primer renglón más bajo de sus trozos con maqueta. Un
 * título tiene los renglones más altos y un epígrafe algo más bajos; el más bajo es el del cuerpo o, como
 * mucho, el de un epígrafe, que mide el 90 %. 0 si la página no tiene ningún renglón.
 */
private fun referenceLineHeight(page: LaidOutPage): Float {
    var lowest = 0f
    for (i in page.slices.indices) {
        val slice = page.slices[i]
        val layout = slice.layout ?: continue
        val height = layout.getLineBottom(slice.firstLine) - layout.getLineTop(slice.firstLine)
        if (height > 0f && (lowest == 0f || height < lowest)) lowest = height
    }
    return lowest
}

/** El radio de cada punto del adorno, en renglones: el de un punto de la letra, más o menos. */
private const val SCENE_DOT_RADIUS = 0.045f

/** La distancia entre los centros de dos puntos del adorno, en renglones: algo más de un espacio largo. */
private const val SCENE_DOT_GAP = 0.75f

/**
 * Dónde cae, en la página, el (0, 0) de la maqueta de este trozo: el techo de [LaidOutSlice.firstLine] va a
 * [LaidOutSlice.top]. Es la misma cuenta para dibujar, para tocar y para subrayar.
 */
internal fun LaidOutSlice.originOf(layout: TextLayoutResult): Offset = Offset(left, top - layout.getLineTop(firstLine))

/** Dónde acaba, en la página, la franja del trozo: el suelo de [LaidOutSlice.lastLine]. */
internal fun LaidOutSlice.bottomOf(layout: TextLayoutResult): Float =
    top + layout.getLineBottom(lastLine) - layout.getLineTop(firstLine)
