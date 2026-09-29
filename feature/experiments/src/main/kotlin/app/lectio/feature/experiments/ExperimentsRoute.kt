package app.lectio.feature.experiments

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Entrada de navegación de la lista de experimentos (destino `Experiments`, docs/02 §4).
 *
 * - [onPreregister] abre el formulario de docs/08 §2 (`ExperimentSetup`) con la plantilla elegida, que
 *   viaja por su **nombre**: `ExperimentId` no es serializable y una ruta tipada lleva primitivos.
 * - [onOpenRun] abre un experimento ya preregistrado con su informe (`ExperimentRun`).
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
    onBack: () -> Unit,
    viewModel: ExperimentsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose { }
    }
    ExperimentsScreen(state) { intent ->
        when (intent) {
            is ExperimentsIntent.Preregister -> onPreregister(intent.id.name)
            is ExperimentsIntent.OpenRun -> onOpenRun(intent.runId)
            ExperimentsIntent.Back -> onBack()
            ExperimentsIntent.Retry -> viewModel.onIntent(intent)
        }
    }
}
