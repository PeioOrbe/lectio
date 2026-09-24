package app.lectio.feature.reader.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.drawText
import app.lectio.core.designsystem.theme.ReaderColors
import app.lectio.core.model.GuideLevel
import app.lectio.core.ui.presentation.rememberShownItem
import app.lectio.feature.reader.block.BlockRunner
import app.lectio.feature.reader.block.PagedBlock

/**
 * **Modo 5 — fijaciones guiadas** (docs/07 §2.3): el texto no se mueve; lo que se mueve es el
 * resalte. Una página de texto real y, encima, la zona que toca, con la ayuda que diga el nivel de
 * guía (docs/04 §4.4):
 *
 * | Nivel | Qué se ve |
 * |---|---|
 * | 3 | Zona resaltada con fondo, punto de fijación marcado y el resto del texto atenuado |
 * | 2 | Zona resaltada, el resto legible |
 * | 1 | Solo un punto de fijación tenue, sin resalte |
 * | 0 | Nada: solo el ritmo, que se nota en el cambio de página |
 *
 * El bucle de fotograma es el del RSVP ([rememberShownItem]): el índice solo lo lee la fase de
 * dibujo, así que avanzar de zona redibuja el lienzo sin recomponer. La página cambia en el mismo
 * fotograma en que la primera zona de la siguiente aparece, sin animación (docs/10 §57b).
 */
@Composable
fun PagedSurface(
    block: PagedBlock,
    runner: BlockRunner,
    presenting: Boolean,
    colors: ReaderColors,
    geometry: ReaderGeometry,
    onBlockEnded: () -> Unit,
    onFrame: (frameTimeNanos: Long) -> Unit,
    modifier: Modifier = Modifier,
    showContent: Boolean = true,
) {
    val shown = rememberShownItem(runner.clock, runner.currentItem, presenting, onFrame, onBlockEnded)
    // Si la página ya estaba a la vista con su zona —la fijación de 1 s tras un toque—, la zona no se
    // apaga un fotograma al arrancar el reloj: el ítem es el mismo. Tras la cuenta atrás, que no
    // enseña la página, la zona sí espera a su primer fotograma, que es cuando empieza a contar.
    // Un campo sin estado, no un `State`: escribirlo no debe recomponer (revisión de E).
    val previous = remember { VisibleBefore() }
    val zoneWasVisible = previous.visible && showContent
    SideEffect { previous.visible = showContent }
    Canvas(modifier.fillMaxSize()) {
        val i = shown.index.intValue.coerceIn(0, block.size - 1)
        drawProgressRail(block.size, i, colors, geometry)
        // El texto no se mueve: se dibuja siempre, también en el primer fotograma de una reanudación.
        // Esperar con la página entera la hacía parpadear.
        if (showContent) {
            drawPage(block, i, block.zones.page[i], colors, geometry, highlight = shown.started.value || zoneWasVisible)
        }
    }
}

/** Si la página se veía en la composición anterior: ver [PagedSurface]. */
private class VisibleBefore {
    var visible = false
}

/**
 * La página [page] en la pantalla, columna a columna, con la zona del ítem [i] si [highlight] y si la
 * zona está en esa página. En el modo 5 la página es la de la zona; en el modo 1 con marcapasos es la
 * que pasa quien lee, y el resalte solo se ve cuando coinciden (docs/07 §2.4: se puede ignorar).
 *
 * Cada columna es un tramo de renglones del mismo texto maquetado (`PagedLayout`): se dibuja el texto
 * entero desplazado hasta ella y recortado a sus renglones, del primero al final del último —y no a la
 * altura de la página, que dejaba asomar por abajo el comienzo del renglón siguiente, el que abre la
 * otra columna o la otra página—. La zona está en coordenadas del texto y se pinta solo en la columna
 * de su renglón; su punto de fijación va bajo el renglón y puede salir de su caja, así que se recorta a
 * la página y no a los renglones.
 */
@Suppress("LongParameterList") // lo que decide qué se pinta, sin estado propio
internal fun DrawScope.drawPage(
    block: PagedBlock,
    i: Int,
    page: Int,
    colors: ReaderColors,
    g: ReaderGeometry,
    highlight: Boolean,
) {
    val z = block.zones
    val hasZone = highlight && !z.left[i].isNaN() && z.page[i] == page
    // Con guía 3 la página se atenúa también mientras la zona espera al reloj: si no, el primer
    // fotograma tras la cuenta atrás salía a plena luz y la página destellaba (revisión de E).
    // Lo que no se atenúa es una página cuya zona está en otra, la del marcapasos del modo 1.
    val dimmed = block.guide.dimsRest && (hasZone || !highlight)
    // con los extremos en enteros, y no con slotsOf, que es un IntRange nuevo en cada redibujo (docs/02 §5)
    for (slot in page * block.paged.columns until block.paged.endSlotOf(page)) {
        drawSlot(block, slot, zone = if (hasZone) i else NO_ZONE, dimmed, colors, g)
    }
}

/**
 * La columna [slot] de la página: sus renglones, recortados del primero al final del último, y la zona
 * [zone] si cae en ella ([NO_ZONE] si la página no tiene zona que pintar).
 */
@Suppress("LongParameterList") // lo que decide qué se pinta, sin estado propio
private fun DrawScope.drawSlot(
    block: PagedBlock,
    slot: Int,
    zone: Int,
    dimmed: Boolean,
    colors: ReaderColors,
    g: ReaderGeometry,
) {
    val paged = block.paged
    val z = block.zones
    val guide = block.guide
    val layout = paged.layout
    val top = paged.slotTop(slot)
    val linesBottom = paged.slotBottom(slot)
    val pageBottom = top + block.geometry.pageHeight
    val zoneHere = zone != NO_ZONE && z.top[zone] >= top && z.top[zone] < linesBottom
    translate(left = block.geometry.leftOf(paged.columnOf(slot)), top = block.geometry.pageTop - top) {
        clipRect(left = -size.width, top = top, right = size.width * 2, bottom = minOf(linesBottom, pageBottom)) {
            if (zoneHere && guide.highlightsZone) drawZone(block, zone, colors, g)
            drawText(
                layout,
                color = if (dimmed) colors.onBackground.copy(alpha = DIMMED_ALPHA) else colors.onBackground,
            )
            if (dimmed && zoneHere) {
                clipRect(left = z.left[zone], top = z.top[zone], right = z.right[zone], bottom = z.bottom[zone]) {
                    drawText(layout, color = colors.onBackground)
                }
            }
        }
        if (zoneHere && guide.showsFixationPoint) {
            clipRect(left = -size.width, top = top, right = size.width * 2, bottom = pageBottom) {
                drawPoint(block, zone, colors, g)
            }
        }
    }
}

/** Sin zona que pintar en la página. */
private const val NO_ZONE = -1

/** El fondo de la zona activa, algo más ancho que el texto para que no roce las letras. */
private fun DrawScope.drawZone(
    block: PagedBlock,
    i: Int,
    colors: ReaderColors,
    g: ReaderGeometry,
) {
    val z = block.zones
    val pad = g.dotRadius * ZONE_PAD_RADII
    drawRoundRect(
        color = colors.guide.copy(alpha = ZONE_ALPHA),
        topLeft = Offset(z.left[i] - pad, z.top[i]),
        size = Size(z.right[i] - z.left[i] + 2 * pad, z.bottom[i] - z.top[i]),
        cornerRadius = CornerRadius(pad, pad),
    )
}

/** El punto de fijación, bajo la letra ancla: marcado en el nivel 3, tenue en el 1. */
private fun DrawScope.drawPoint(
    block: PagedBlock,
    i: Int,
    colors: ReaderColors,
    g: ReaderGeometry,
) {
    val z = block.zones
    val marked = block.guide == GuideLevel.ZONE_AND_DIM
    val color = if (marked) colors.anchor else colors.onBackground.copy(alpha = FAINT_ALPHA)
    val center = Offset(z.pointX[i], z.pointY[i] + g.dotRadius * POINT_GAP_RADII)
    drawCircle(color, radius = g.dotRadius, center = center)
}

/** Lo que queda del resto del texto con guía 3: se lee si hace falta, pero no llama la atención. */
private const val DIMMED_ALPHA = 0.35f

/** El fondo de la zona: visible sin tapar el texto. */
private const val ZONE_ALPHA = 0.45f

/** El punto tenue del nivel 1, como el de la pausa del RSVP. */
private const val FAINT_ALPHA = 0.45f

private const val ZONE_PAD_RADII = 2f
private const val POINT_GAP_RADII = 2.5f
