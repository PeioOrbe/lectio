package app.lectio.feature.strength

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Entrada de navegación de «Todas las sesiones» (destino `StrengthSessions`; fase 12, capa E, G768). Cuelga de Fuerza:
 * atrás ([onBack]) vuelve a ella, y cada fila abre su registro ([onOpenSession]).
 */
@Composable
fun SessionsRoute(
    onBack: () -> Unit,
    onOpenSession: (sessionId: String) -> Unit,
    viewModel: SessionsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    SessionsScreen(state) { intent ->
        when (intent) {
            SessionsIntent.Back -> onBack()
            is SessionsIntent.Open -> onOpenSession(intent.sessionId)
        }
    }
}
