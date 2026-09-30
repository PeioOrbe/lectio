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
 * Entrada de navegación de la lista de experimentos (destino `Experiments`, docs/02 §4).
 *
 * - [onPreregister] abre el formulario de docs/08 §2 (`ExperimentSetup`) con la plantilla elegida, que
 *   viaja por su **nombre**: `ExperimentId` no es serializable y una ruta tipada lleva primitivos.
 * - [onOpenRun] abre un experimento ya preregistrado con su informe (`ExperimentRun`).
 * - [onStartSession] recibe el id de la sesión que «Empezar la ronda» acaba de escribir, y la
 *   navegación va al anfitrión de la sesión (`TrainingSession(sessionId)`), que la lleva prueba a
 *   prueba, igual que «Entrenar» y el perfil.
 *
 * El dispositivo con que empieza la ronda se lee **al tocar el botón** (`deviceContext`, como el lector,
 * los ejercicios y «Entrenar»): el ahorro de batería de ese momento es el que la deja fuera del análisis.
 *
 * Se vuelve a leer en `RESUMED` y no al componerse, como «Entrenar» (KDoc de `TrainRoute`): pedirle el
 * plan de la ronda a `PlanTransferSession` pasa por `SuggestedStart`, que barre las sesiones pendientes.
 * Con una pantalla apilada encima, la vista previa del atrás predictivo compone esta sin pasar de
 * `STARTED`, y un barrido lanzado entonces aplicaría sin comprensión ni fatiga la sesión cuyo cierre
 * sigue abierto.
 */
@Composable
fun ExperimentsRoute(
    onPreregister: (templateId: String) -> Unit,
    onOpenRun: (runId: String) -> Unit,
    onStartSession: (sessionId: String) -> Unit,
    onBack: () -> Unit,
    viewModel: ExperimentsViewModel = hiltViewModel(),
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
    ExperimentsScreen(state) { intent ->
        when (intent) {
            is ExperimentsIntent.Preregister -> onPreregister(intent.id.name)
            is ExperimentsIntent.OpenRun -> onOpenRun(intent.runId)
            ExperimentsIntent.StartRound -> viewModel.start(deviceContext(context))
            ExperimentsIntent.Back -> onBack()
            ExperimentsIntent.Retry -> viewModel.onIntent(intent)
        }
    }
}
