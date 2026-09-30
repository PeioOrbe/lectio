package app.lectio.feature.experiments

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectio.core.ui.presentation.deviceContext

/**
 * Entrada de navegación de un experimento con su informe (destino `ExperimentRun(runId)`, docs/02 §4 y
 * docs/08 §3.2). El `runId` lo lee el ViewModel del `SavedStateHandle`.
 *
 * «Empezar la sesión N» escribe la sesión de la plaza que toca con sus dos pasos y ata la plaza
 * (`StartExperimentSession`); [onStartSession] recibe su id y la navegación va al anfitrión de la
 * sesión (`TrainingSession(sessionId)`), que la lleva paso a paso, igual que «Entrenar» y el perfil.
 * **Si la plaza ya la había cumplido otra sesión no se navega**: no se ha escrito nada y esa lectura no
 * contaría, así que la pantalla lo dice (`RunUiState.slotTaken`).
 *
 * El dispositivo con que empieza la sesión se lee **al tocar el botón** (`deviceContext`, como el lector,
 * los ejercicios y «Entrenar»): el ahorro de batería de ese momento es el que la deja fuera del análisis.
 *
 * Se vuelve a leer en `RESUMED` y no al componerse, como la lista y «Entrenar»: al volver de una sesión
 * las plazas cumplidas son otras y el informe entero cambia. Aquí no hay barrido de sesiones pendientes
 * detrás —el plan de un experimento no conoce `SuggestedStart` a propósito—, así que refrescar solo
 * vuelve a leer; el `RESUMED` es para no recargar el informe en la vista previa del atrás predictivo.
 */
@Composable
fun RunRoute(
    onStartSession: (sessionId: String) -> Unit,
    onBack: () -> Unit,
    viewModel: RunViewModel = hiltViewModel(),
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
    RunScreen(state) { intent ->
        when (intent) {
            RunIntent.StartSession -> viewModel.start(deviceContext(context))
            RunIntent.Back -> onBack()
            is RunIntent.ChangeConclusion,
            RunIntent.SaveConclusion,
            RunIntent.AskClose,
            RunIntent.CancelClose,
            RunIntent.ConfirmClose,
            RunIntent.Retry,
            -> viewModel.onIntent(intent)
        }
    }
}
