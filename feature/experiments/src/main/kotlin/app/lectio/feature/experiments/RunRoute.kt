package app.lectio.feature.experiments

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Entrada de navegación de un experimento con su informe (destino `ExperimentRun(runId)`, docs/02 §4 y
 * docs/08 §3.2). El `runId` lo lee el ViewModel del `SavedStateHandle`.
 *
 * **No recibe ninguna salida hacia una sesión**, y no es un olvido: nadie escribe todavía la sesión de
 * un experimento (KDoc de `ExperimentSession`), así que un `onStartSession` que nunca se llamara sería
 * un cable a ninguna parte que el día de mañana nadie sabría si está usado. Cuando esa parte exista, la
 * pantalla ya dice dónde va: la sección de la siguiente sesión.
 *
 * Se vuelve a leer en `RESUMED` y no al componerse, como la lista y «Entrenar»: al volver de una sesión
 * las plazas cumplidas son otras y el informe entero cambia. Aquí no hay barrido de sesiones pendientes
 * detrás —el plan de un experimento no conoce `SuggestedStart` a propósito—, así que refrescar solo
 * vuelve a leer; el `RESUMED` es para no recargar el informe en la vista previa del atrás predictivo.
 */
@Composable
fun RunRoute(
    onBack: () -> Unit,
    viewModel: RunViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose { }
    }
    RunScreen(state) { intent ->
        when (intent) {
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
