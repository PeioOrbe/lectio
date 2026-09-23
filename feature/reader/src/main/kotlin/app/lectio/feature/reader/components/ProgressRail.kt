package app.lectio.feature.reader.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import app.lectio.core.designsystem.theme.ReaderColors

/** El carril de progreso de docs/07 §2.1: por ítems, 2 dp de alto, abajo. */
internal fun DrawScope.drawProgressRail(
    size: Int,
    i: Int,
    colors: ReaderColors,
    g: ReaderGeometry,
) {
    val width = g.railRight - g.railLeft
    drawRect(colors.guide, Offset(g.railLeft, g.railY), Size(width, g.railHeight))
    val fraction = if (size == 0) 1f else (i + 1).toFloat() / size
    drawRect(
        colors.onBackground.copy(alpha = RAIL_ALPHA),
        Offset(g.railLeft, g.railY),
        Size(width * fraction, g.railHeight),
    )
}

private const val RAIL_ALPHA = 0.6f
