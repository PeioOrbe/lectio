package app.lectio.core.ui.layout

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration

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
