package app.lectio.feature.strength

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Entrada de navegación de «Sesión terminada» (destino `StrengthStopped(sessionId)`; fase 12, G750 y G760). Sustituye a
 * la de grabación en la pila, así que atrás —el del sistema o «Volver a Fuerza», [onBackToStrength]— vuelve a Fuerza.
 * [sessionId] llega como argumento, como en `RecordingRoute`.
 *
 * Mientras se contestan las preguntas del final, atrás vuelve al resumen y no a Fuerza: salir de aquí deja lo que no se
 * contestó «sin confirmar» para siempre (`StoppedViewModel`), y eso no puede pasar por un gesto de más.
 */
@Composable
fun StoppedRoute(
    sessionId: String,
    onBackToStrength: () -> Unit,
    viewModel: StoppedViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(sessionId) { viewModel.bind(sessionId) }
    BackHandler(enabled = state.question != null) { viewModel.onIntent(StoppedIntent.StopAnswering) }
    StoppedScreen(state) { intent ->
        viewModel.onIntent(intent)
        if (intent == StoppedIntent.BackToStrength) onBackToStrength()
    }
}
