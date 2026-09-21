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
 */
@Composable
fun AdjustmentRoute(
    onDone: () -> Unit,
    viewModel: AdjustmentViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    AdjustmentScreen(state = state, onIntent = viewModel::onIntent, onDone = onDone)
}
