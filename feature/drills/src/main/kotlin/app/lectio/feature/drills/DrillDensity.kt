package app.lectio.feature.drills

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

/**
 * Dentro de la presentación de un ejercicio la letra no sigue la escala del sistema (docs/07 §10), igual
 * que en el lector (`ReaderDensity`, que desde la fase 11 vive en `:core:ui` y comparten el modo 1 y el lector
 * cómodo; este es su gemelo de los ejercicios, con su propia comprobación): el
 * tamaño de los estímulos cambia lo que se percibe en una exposición breve, y en el campo visual entra en
 * la geometría congelada. Fuera —la introducción, el resumen, la lista— la app respeta la escala.
 *
 * Todo lo que mide —`rememberTextMeasurer`, el ancho de la «m» de la geometría— tiene que quedar debajo de
 * esto, o mediría con otra escala que la que dibuja.
 */
@Composable
fun DrillDensity(content: @Composable () -> Unit) {
    val system = LocalDensity.current
    val fixed = remember(system.density) { Density(system.density, fontScale = 1f) }
    CompositionLocalProvider(LocalDensity provides fixed, content = content)
}
