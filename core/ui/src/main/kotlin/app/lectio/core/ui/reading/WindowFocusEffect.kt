package app.lectio.core.ui.reading

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalWindowInfo

/**
 * Avisa con [onChange] de cada cambio del foco de la ventana, empezando por el que tiene al componerse. La
 * cortina de notificaciones o una ventana del sistema encima quitan el foco sin dar `ON_PAUSE` (docs/10
 * §104b); el lector lo convierte en `ReaderIntent.FocusChanged`. Va aparte para poder probar, con una
 * ventana falsa, que la escucha llega: sin ella el lector seguiría presentando con la cortina bajada.
 *
 * Vive en `:core:ui` desde la fase 11, sacado de `ReaderRoute` sin cambiarlo: el lector cómodo para su
 * cronómetro con la ventana sin foco, como el modo 1 (G585, docs/07 §2.7).
 */
@Composable
fun WindowFocusEffect(onChange: (focused: Boolean) -> Unit) {
    val windowInfo = LocalWindowInfo.current
    val latest by rememberUpdatedState(onChange)
    LaunchedEffect(windowInfo) {
        snapshotFlow { windowInfo.isWindowFocused }.collect { latest(it) }
    }
}
