package app.lectio.feature.strength

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Entrada de navegación de «El PC» (destino `StrengthPairing`; fase 12, G750). Cuelga de Fuerza: atrás ([onBack]) y
 * guardar ([onSaved]) vuelven a ella, que al pasar a primer plano pregunta al PC con lo que se acaba de guardar.
 */
@Composable
fun PairingRoute(
    onBack: () -> Unit,
    onSaved: () -> Unit,
    viewModel: PairingViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val saved by viewModel.saved.collectAsStateWithLifecycle()
    LaunchedEffect(saved) {
        if (saved) {
            viewModel.onSavedHandled()
            onSaved()
        }
    }
    PairingScreen(state) { intent ->
        when (intent) {
            PairingIntent.Back -> onBack()
            is PairingIntent.ChangeAddress,
            is PairingIntent.ChangeToken,
            PairingIntent.ToggleTokenVisible,
            PairingIntent.Test,
            PairingIntent.Save,
            -> viewModel.onIntent(intent)
        }
    }
}
