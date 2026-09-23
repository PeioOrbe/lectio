package app.lectio.feature.drills.warmup

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectio.core.ui.presentation.PresentationWindowEffects

/**
 * Entrada de navegación del calentamiento (docs/fase-6-diseno.md §4): libre, sin [sessionId]; como paso de
 * una sesión con plan, con [sessionId] y [stepIndex], y al terminarlo o saltarlo llama a [onStepDone]. La
 * pantalla se queda encendida y sin barras mientras dura, como en la presentación.
 */
@Composable
fun WarmupRoute(
    sessionId: String?,
    stepIndex: Int?,
    minutes: Int,
    onExit: () -> Unit,
    onStepDone: (sessionId: String) -> Unit,
    viewModel: WarmupViewModel = hiltViewModel(),
) {
    LaunchedEffect(sessionId, stepIndex, minutes) { viewModel.start(sessionId, stepIndex, minutes) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                WarmupEvent.Exit -> onExit()
                is WarmupEvent.StepDone -> onStepDone(event.sessionId)
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { viewModel.onIntent(WarmupIntent.WentToBackground) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onIntent(WarmupIntent.CameToForeground) }
    if (state is WarmupUiState.Running) PresentationWindowEffects()
    WarmupScreen(state, viewModel::onIntent)
}
