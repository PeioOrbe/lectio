package app.lectio.core.ui.layout

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Desde este ancho de ventana, en dp, la pantalla es ancha (G618, G659): el lector cómodo pone márgenes arriba y
 * abajo y su barra en una fila, y la biblioteca va en dos paneles. Uno solo para los dos, y no una copia en cada
 * `:feature`, que se separarían sin que nadie lo notara (G639). 🟦 hasta medir la tableta (capa F).
 */
const val WIDE_MIN_WIDTH_DP = 700

/**
 * Si la ventana de ahora es ancha: `screenWidthDp` de la configuración, que cambia al girar, al partir la pantalla y
 * al plegar, contra [WIDE_MIN_WIDTH_DP]. Sin dependencia nueva (G618 cambió `WindowSizeClass` por esto).
 */
@Composable
@ReadOnlyComposable
fun isWideWindow(): Boolean = LocalConfiguration.current.screenWidthDp >= WIDE_MIN_WIDTH_DP

/**
 * El ancho máximo de una pantalla de una sola columna en la tableta: el de la ficha a pantalla completa (G659), para
 * que un formulario, un cuestionario o una lista de ajustes no se estiren a 900 dp con renglones de cien caracteres
 * (G897). 🟦
 */
val WIDE_CONTENT_MAX_WIDTH: Dp = 720.dp

/**
 * El ancho máximo de una pantalla de dos columnas en la tableta (G898): en la de 900 dp no limita nada, y deja las
 * dos columnas en unos 420 dp, el ancho de un móvil, para el que están pensadas sus tarjetas. 🟦
 */
val WIDE_TWO_COLUMN_MAX_WIDTH: Dp = 1_040.dp

/** El margen lateral mínimo de una pantalla en la tableta: el del móvil se queda corto con 900 dp (G897). 🟦 */
private val WIDE_MIN_SIDE_MARGIN: Dp = 24.dp

/**
 * El margen lateral del contenido de una pantalla (G897): en el móvil, [phone], el de siempre, para que nada cambie
 * allí; en una ventana ancha, el que deja el contenido en [maxContent] centrado, y nunca menos de 24 dp.
 *
 * Es un margen y no un `widthIn` a propósito: va en el relleno de la lista o de la columna que rueda, así que la
 * pantalla rueda con el dedo en cualquier sitio, también en los márgenes, y la barra de desplazamiento va al borde.
 */
@Composable
@ReadOnlyComposable
fun contentSideMargin(
    phone: Dp,
    maxContent: Dp = WIDE_CONTENT_MAX_WIDTH,
): Dp {
    val width = LocalConfiguration.current.screenWidthDp
    if (width < WIDE_MIN_WIDTH_DP) return phone
    return maxOf(WIDE_MIN_SIDE_MARGIN, (width.dp - maxContent) / 2)
}

/**
 * Una lista de tarjetas en dos columnas si [wide], y en una si no (G898): en el móvil es exactamente la columna de
 * siempre, con [spacing] entre tarjeta y tarjeta; en la tableta, filas de dos, cada una con la mitad del ancho y
 * alineadas arriba. Las alturas no se igualan: medir la altura intrínseca de una tarjeta con un gráfico no se puede.
 * Cada tarjeta se pinta entera y tal cual (regla 2: un WPM no se separa de su comprensión al recolocarla).
 */
@Composable
fun <T> WideGrid(
    items: List<T>,
    wide: Boolean,
    modifier: Modifier = Modifier,
    spacing: Dp = 12.dp,
    content: @Composable (T) -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(spacing)) {
        if (!wide) {
            items.forEach { content(it) }
            return@Column
        }
        items.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing)) {
                pair.forEach { item ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.TopStart) { content(item) }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}
