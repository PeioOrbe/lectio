package app.lectio.feature.comprehension

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Conecta la pantalla de fatiga con su ViewModel. Atrás pregunta antes de salir (docs/07 §7.3):
 * salir sin guardar deja la sesión cerrada y medida, y su ajuste lo hará el barrido de pendientes
 * al arrancar, sin fatiga. Al guardar, [onSaved] lleva al resumen con el mismo `sessionId`.
 */
@Composable
fun FatigueRoute(
    onSaved: (sessionId: String) -> Unit,
    onExit: () -> Unit,
    viewModel: FatigueViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    BackHandler { viewModel.onIntent(FatigueIntent.RequestExit) }
    LaunchedEffect(state) { if (state is FatigueUiState.Saved) onSaved(viewModel.sessionId) }
    FatigueScreen(state = state, onIntent = viewModel::onIntent, onExit = onExit)
}
