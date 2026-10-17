package app.lectio.feature.strength

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Entrada de navegación del panel de la fuerza (destino `StrengthPanel`; fase 12, capa E, G768). Cuelga de Fuerza, y
 * atrás ([onBack]) vuelve a ella.
 */
@Composable
fun StrengthPanelRoute(
    onBack: () -> Unit,
    viewModel: StrengthPanelViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    StrengthPanelScreen(state) { intent ->
        when (intent) {
            PanelIntent.Back -> onBack()
            is PanelIntent.Select -> viewModel.onIntent(intent)
        }
    }
}
