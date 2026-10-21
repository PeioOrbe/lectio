package app.lectio.feature.strength

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Entrada de navegación de «Sesión terminada» (destino `StrengthStopped(sessionId)`; fase 12, G807 y G817). Sustituye a
 * la de grabación en la pila, así que atrás —el del sistema o «Volver a Fuerza», [onBackToStrength]— vuelve a Fuerza.
 * [sessionId] llega como argumento, como en `RecordingRoute`.
 *
 * **Atrás deshace primero lo abierto**: mientras se contestan las preguntas del final, vuelve al resumen, y con el
 * selector de cargas de «Las cargas de hoy» abierto (capa C2a), lo cierra como su «Volver». Solo sin nada abierto
 * vuelve a Fuerza: salir de aquí deja lo que no se contestó «sin confirmar» para siempre (`StoppedViewModel`), y eso
 * no puede pasar por un gesto de más.
 */
@Composable
fun StoppedRoute(
    sessionId: String,
    onBackToStrength: () -> Unit,
    viewModel: StoppedViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(sessionId) { viewModel.bind(sessionId) }
    BackHandler(enabled = state.question != null || state.correction != null) {
        // con el selector de cargas abierto, lo mismo que su «Volver»: el ViewModel lo cierra (`fix`)
        val back = if (state.question != null) StoppedIntent.StopAnswering else StoppedIntent.Ask(QuestionIntent.Back)
        viewModel.onIntent(back)
    }
    StoppedScreen(state) { intent ->
        viewModel.onIntent(intent)
        if (intent == StoppedIntent.BackToStrength) onBackToStrength()
    }
}
