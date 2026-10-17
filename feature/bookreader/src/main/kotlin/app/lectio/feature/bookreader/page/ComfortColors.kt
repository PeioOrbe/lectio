package app.lectio.feature.bookreader.page

import androidx.compose.ui.graphics.Color
import app.lectio.core.model.HighlightColor
import app.lectio.core.model.ReaderTheme

// Lo que la página rica pinta además del texto (capa C, §4 «Dibujo»): los subrayados (G594), la selección y
// el adorno del cambio de escena. Todo va **debajo** del texto o aparte de él, y con transparencia: el texto
// se sigue leyendo sobre cualquier subrayado y sobre la selección con al menos el 4,5:1 de WCAG AA en los
// cuatro temas, que es lo que vigila `ComfortColorsTest` (como `ReaderColorsTest` vigila el texto sobre el
// fondo).
//
// Cada capa por separado, sobre el fondo: el lienzo ([drawComfortPage]) nunca pone dos bajo la misma letra.
// Apiladas no llegarían: la selección sobre el amarillo del tema oscuro deja el texto en 3,4:1.
//
// Un subrayado se guarda por su nombre ([HighlightColor]): el color que se pinta lo decide aquí el tema, así
// que el mismo amarillo sale más apagado en los temas oscuros, donde un amarillo vivo al 45 % dejaría el
// texto claro por debajo del 4,5:1.

/** La transparencia de un subrayado en los temas claros (claro y sepia). */
private const val LIGHT_HIGHLIGHT_ALPHA = 0.35f

/** La de los temas oscuros (oscuro y alto contraste): más alta, porque los tonos son más apagados. */
private const val DARK_HIGHLIGHT_ALPHA = 0.45f

/** La selección: el color del texto a esta transparencia, gris en cualquier tema y distinto de los cuatro. */
private const val SELECTION_ALPHA = 0.25f

/** El adorno del cambio de escena: el color del texto al 60 % (§4 «Bloques»). */
private const val DECORATION_ALPHA = 0.6f

// Los tonos de cada subrayado, antes de su transparencia. En los temas claros, vivos; en los oscuros, más
// apagados. Los contrastes con el texto, compuestos sobre el fondo, los da `ComfortColorsTest`: el peor es
// el amarillo del tema oscuro, con 5,7:1.
private val YELLOW_ON_LIGHT = Color(0xFFFFD23F)
private val GREEN_ON_LIGHT = Color(0xFF5CC46B)
private val BLUE_ON_LIGHT = Color(0xFF4C9BEA)
private val PINK_ON_LIGHT = Color(0xFFF2709C)
private val YELLOW_ON_DARK = Color(0xFFD9A92B)
private val GREEN_ON_DARK = Color(0xFF4FA85A)
private val BLUE_ON_DARK = Color(0xFF4A8FD9)
private val PINK_ON_DARK = Color(0xFFD9617F)

/**
 * El color con que se pinta un subrayado [color] en el tema [theme], **ya con su transparencia**: al 35 % en
 * los temas claros y al 45 % en los oscuros. Se pinta debajo del texto, que no cambia de color.
 */
fun highlightColor(
    color: HighlightColor,
    theme: ReaderTheme,
): Color {
    val dark = theme.isDarkPage()
    val tone = when (color) {
        HighlightColor.YELLOW -> if (dark) YELLOW_ON_DARK else YELLOW_ON_LIGHT
        HighlightColor.GREEN -> if (dark) GREEN_ON_DARK else GREEN_ON_LIGHT
        HighlightColor.BLUE -> if (dark) BLUE_ON_DARK else BLUE_ON_LIGHT
        HighlightColor.PINK -> if (dark) PINK_ON_DARK else PINK_ON_LIGHT
    }
    return tone.copy(alpha = if (dark) DARK_HIGHLIGHT_ALPHA else LIGHT_HIGHLIGHT_ALPHA)
}

/**
 * El color de la selección para un texto de color [text]: el mismo, al 25 %. Sale de él y no del tema para
 * que [drawComfortPage] no necesite más que el color del texto; sobre el fondo de cualquiera de los cuatro
 * temas deja el texto por encima del 4,5:1 y no se confunde con ningún subrayado. Sobre un subrayado no se
 * pinta nunca: dentro de la selección, el lienzo no pinta los subrayados.
 */
fun selectionColor(text: Color): Color = text.copy(alpha = text.alpha * SELECTION_ALPHA)

/**
 * El color del adorno de un cambio de escena —tres puntos dibujados, ningún glifo— para un texto de color
 * [text]: el mismo, al 60 %. Es el `decor` que se le pasa a [drawComfortPage].
 */
fun decorationColor(text: Color): Color = text.copy(alpha = text.alpha * DECORATION_ALPHA)

/**
 * Si la página de este tema es oscura: el texto claro sobre un fondo casi negro. Es lo que decide la
 * transparencia de un subrayado y sus tonos. Un tema nuevo no compila hasta decir cuál es.
 */
internal fun ReaderTheme.isDarkPage(): Boolean = when (this) {
    ReaderTheme.DARK, ReaderTheme.HIGH_CONTRAST -> true
    ReaderTheme.LIGHT, ReaderTheme.SEPIA -> false
}
