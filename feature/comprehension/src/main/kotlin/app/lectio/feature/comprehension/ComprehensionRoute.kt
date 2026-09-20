package app.lectio.feature.comprehension

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Conecta la pantalla con su ViewModel. Los argumentos —`sessionId`, `blockId` y `purpose`— los
 * lee el ViewModel del `SavedStateHandle`, que es lo que hace que sobrevivan a que el sistema
 * mate el proceso a mitad de un cuestionario.
 */
@Composable
fun ComprehensionRoute(
    onDone: () -> Unit,
    viewModel: ComprehensionViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ComprehensionScreen(state = state, onIntent = viewModel::onIntent, onDone = onDone)
}
