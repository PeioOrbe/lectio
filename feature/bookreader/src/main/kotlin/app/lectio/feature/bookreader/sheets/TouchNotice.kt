package app.lectio.feature.bookreader.sheets

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Avisa con [onTouched] de cada toque que cae dentro, en la primera pasada y sin consumir nada: es lo mismo que
 * hace la pantalla del lector con la página (G620), puesto en una hoja, que es otra ventana y no ve los toques
 * que ve la pantalla. Con él, tocar dentro de un panel reinicia también el plazo de la pantalla encendida (G907).
 * No consume nada: la hoja sigue recibiendo el toque como siempre.
 */
@Composable
internal fun Modifier.notifiesTouch(onTouched: () -> Unit): Modifier {
    val current by rememberUpdatedState(onTouched)
    return pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            current()
        }
    }
}
