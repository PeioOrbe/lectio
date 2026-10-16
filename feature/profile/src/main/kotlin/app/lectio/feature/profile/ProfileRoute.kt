package app.lectio.feature.profile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectio.core.ui.presentation.deviceContext

/**
 * Entrada de navegación del perfil (destino `Profile`, docs/02 §4).
 *
 * «Hacer la línea base» escribe su sesión con todos sus pasos y [onStartSession] recibe su id: la
 * navegación va al anfitrión de la sesión (`TrainingSession(sessionId)`), el mismo de «Entrenar»
 * (docs/02 §4). El dispositivo se lee al tocar el botón, como en el lector y en los
 * ejercicios: el ahorro de batería de ese momento es el que deja la sesión fuera del análisis.
 *
 * El estado de la línea base se vuelve a pedir cada vez que la pantalla pasa a primer plano, que es
 * cuando se vuelve de su sesión.
 *
 * Los dos callbacks no tienen valor por defecto, a propósito: un `= {}` dejaba compilar una navegación
 * que se olvidaba de pasar [onStartSession], y «Hacer la línea base» escribía la sesión sin llevar a
 * ella (docs/09 §13, punto 5). La guarda es el compilador.
 */
@Composable
fun ProfileRoute(
    onBack: () -> Unit,
    onStartSession: (sessionId: String) -> Unit,
    viewModel: ProfileViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val started by viewModel.startedSession.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose { }
    }
    LaunchedEffect(started) {
        started?.let { sessionId ->
            viewModel.onStartHandled()
            onStartSession(sessionId)
        }
    }
    ProfileScreen(
        state = state,
        onIntent = { intent ->
            when (intent) {
                ProfileIntent.StartBaseline -> viewModel.start(deviceContext(context))
                else -> viewModel.onIntent(intent)
            }
        },
        onBack = onBack,
    )
}
