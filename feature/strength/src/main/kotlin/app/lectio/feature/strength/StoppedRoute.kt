package app.lectio.feature.strength

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Entrada de navegación de «Sesión terminada» (destino `StrengthStopped(sessionId)`; fase 12, G750). Sustituye a la de
 * grabación en la pila, así que atrás —el del sistema o «Volver a Fuerza», [onBackToStrength]— vuelve a Fuerza.
 * [sessionId] llega como argumento, como en `RecordingRoute`.
 */
@Composable
fun StoppedRoute(
    sessionId: String,
    onBackToStrength: () -> Unit,
    viewModel: StoppedViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(sessionId) { viewModel.bind(sessionId) }
    StoppedScreen(state) { intent ->
        when (intent) {
            StoppedIntent.BackToStrength -> onBackToStrength()
            StoppedIntent.RetryUpload -> viewModel.onIntent(intent)
        }
    }
}
