package app.lectio.core.ui.reading

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

/**
 * Dentro del lector la letra no sigue la escala del sistema (docs/07 §10): su tamaño es una variable
 * experimental, se congela en la sesión y tiene que ser el que se pintó. Sin esto, con la letra del
 * sistema al 150 %, una sesión que congelaba 18 sp se leía a 27, y en los modos 1 y 5 cambiaban además
 * los renglones, las páginas y las zonas sin que nada lo registrara (auditoría de datos de la fase 4).
 * Fuera del lector la app respeta la escala, como pide el mismo apartado.
 *
 * Todo lo que maqueta o mide dentro —`rememberTextMeasurer`, la geometría de la página y del RSVP— tiene
 * que quedar debajo de esto, o mediría con otra escala que la que dibuja.
 *
 * Vive en `:core:ui` desde la fase 11: el lector cómodo envuelve con esto su página, y no sus barras ni sus
 * paneles, que siguen la escala del sistema. Se movió sin cambiarlo.
 */
@Composable
fun ReaderDensity(content: @Composable () -> Unit) {
    val system = LocalDensity.current
    val fixed = remember(system.density) { Density(system.density, fontScale = 1f) }
    CompositionLocalProvider(LocalDensity provides fixed, content = content)
}
