package app.lectio.core.ui.marks

import androidx.compose.ui.graphics.Color
import app.lectio.core.model.HighlightColor

// Los tonos de cada subrayado (G594), opacos: el lector cómodo les pone su transparencia para pintarlos debajo del
// texto (`highlightColor` en `:feature:bookreader`), y la ficha los usa tal cual en la barra de cada marca. Viven
// aquí y no en el lector porque los usan los dos (G639): un tono copiado en dos sitios se separa sin que nadie lo
// note. En los temas claros, vivos; en los oscuros, más apagados, porque un amarillo vivo debajo de un texto claro
// lo dejaría por debajo del 4,5:1 (lo vigila `ComfortColorsTest`, con la transparencia del lector).

private val YELLOW_ON_LIGHT = Color(0xFFFFD23F)
private val GREEN_ON_LIGHT = Color(0xFF5CC46B)
private val BLUE_ON_LIGHT = Color(0xFF4C9BEA)
private val PINK_ON_LIGHT = Color(0xFFF2709C)
private val YELLOW_ON_DARK = Color(0xFFD9A92B)
private val GREEN_ON_DARK = Color(0xFF4FA85A)
private val BLUE_ON_DARK = Color(0xFF4A8FD9)
private val PINK_ON_DARK = Color(0xFFD9617F)

/**
 * El tono opaco del subrayado [color] sobre un fondo oscuro ([dark]) o claro. Un subrayado se guarda por su nombre
 * y el color que se pinta lo decide la interfaz: el mismo amarillo sale más apagado sobre un fondo oscuro.
 */
fun markTone(
    color: HighlightColor,
    dark: Boolean,
): Color = when (color) {
    HighlightColor.YELLOW -> if (dark) YELLOW_ON_DARK else YELLOW_ON_LIGHT
    HighlightColor.GREEN -> if (dark) GREEN_ON_DARK else GREEN_ON_LIGHT
    HighlightColor.BLUE -> if (dark) BLUE_ON_DARK else BLUE_ON_LIGHT
    HighlightColor.PINK -> if (dark) PINK_ON_DARK else PINK_ON_LIGHT
}
