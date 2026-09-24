package app.lectio.feature.comprehension

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Conecta la pantalla con su ViewModel. Los argumentos —`sessionId`, `blockId` y `purpose`— los
 * lee el ViewModel del `SavedStateHandle`, que es lo que hace que sobrevivan a que el sistema
 * mate el proceso a mitad de un cuestionario.
 *
 * [onDone] recibe el `sessionId` porque lo que sigue es la fatiga y después el resumen de esa
 * sesión (docs/02 §4), tanto desde la corrección como desde «sin medir»: una sesión sin comprensión
 * también rellena la fatiga y pasa por el ajuste, que dirá que no había base para mover nada.
 */
@Composable
fun ComprehensionRoute(
    onDone: (sessionId: String) -> Unit,
    viewModel: ComprehensionViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ComprehensionScreen(state = state, onIntent = viewModel::onIntent, onDone = { onDone(viewModel.sessionId) })
}
