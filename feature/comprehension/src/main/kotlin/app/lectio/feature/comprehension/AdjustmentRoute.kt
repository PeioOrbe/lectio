package app.lectio.feature.comprehension

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Conecta el resumen con su ViewModel. El `sessionId` viaja en la ruta y lo lee el ViewModel del
 * `SavedStateHandle`; «Terminar» es [onDone], que vuelve a donde se empezó a leer (docs/02 §4).
 * Atrás hace lo mismo sin preguntar: el ajuste ya está guardado o, si se sale mientras carga, se
 * termina de guardar igual, porque el ViewModel cierra la sesión sin cancelación.
 *
 * Las otras dos salidas del pie: [onOpenStats], que es el «Ver detalle» que docs/07
 * §7.4 dibuja aquí y que no existía, y [onOpenProbe], la sonda de retención diferida más antigua que ya se
 * puede responder (docs/06 §7). Las dos llevan **encima** del resumen y no en su lugar: volver atrás desde
 * ellas vuelve aquí, donde «Terminar» sigue haciendo lo que hacía. Ninguna tiene valor por defecto, a
 * propósito: una navegación que olvidara una compilaría y dejaría el botón sin hacer nada (docs/09 §13,
 * punto 5). El compilador es la guarda.
 */
@Composable
fun AdjustmentRoute(
    onDone: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenProbe: (probeId: String) -> Unit,
    viewModel: AdjustmentViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val dueProbes by viewModel.dueProbes.collectAsStateWithLifecycle()
    AdjustmentScreen(
        state = state,
        onIntent = viewModel::onIntent,
        onDone = onDone,
        dueProbes = dueProbes,
        onOpenProbe = onOpenProbe,
        onOpenStats = onOpenStats,
    )
}
