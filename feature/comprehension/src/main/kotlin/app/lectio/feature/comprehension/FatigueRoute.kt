package app.lectio.feature.comprehension

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Conecta la pantalla de fatiga con su ViewModel. Con el formulario delante, atrás pregunta antes
 * de salir (docs/07 §7.3): salir sin guardar deja la sesión cerrada, y su ajuste lo hará más tarde
 * el barrido de pendientes, sin fatiga. Sin formulario —cargando, o si la sesión no se pudo cargar—
 * atrás sale sin preguntar: no hay nada que perder, y un atrás que nadie atiende dejaría al lector
 * atrapado delante de un indicador de carga. Al guardar, [onSaved] lleva al resumen con el mismo
 * `sessionId`.
 */
@Composable
fun FatigueRoute(
    onSaved: (sessionId: String) -> Unit,
    onExit: () -> Unit,
    viewModel: FatigueViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    BackHandler(enabled = state is FatigueUiState.Form) { viewModel.onIntent(FatigueIntent.RequestExit) }
    LaunchedEffect(state) { if (state is FatigueUiState.Saved) onSaved(viewModel.sessionId) }
    FatigueScreen(state = state, onIntent = viewModel::onIntent, onExit = onExit)
}
