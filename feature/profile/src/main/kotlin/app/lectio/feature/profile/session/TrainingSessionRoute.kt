package app.lectio.feature.profile.session

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectio.domain.StepDestination

/**
 * Entrada de navegación del anfitrión de una sesión con plan (destino `TrainingSession(sessionId)`,
 * docs/fase-6-diseno.md §4). El `sessionId` lo lee el ViewModel del `SavedStateHandle`.
 *
 * - [onOpenStep]: la pantalla del paso que toca. Qué ruta es lo decide la navegación, que es quien conoce
 *   los destinos; la pantalla del paso lo hace, lo marca y vuelve a un anfitrión nuevo.
 * - [onFinished]: la sesión quedó cerrada con todos sus pasos; lo que sigue es la fatiga y el resumen.
 * - [onLeave]: al inicio, tras salir a mitad o desde una sesión que ya no se puede seguir.
 *
 * El anfitrión pregunta a la base qué paso toca al pasar a `RESUMED`, y no al componerse (KDoc de
 * [TrainingSessionViewModel]): con la pantalla de un paso encima, la vista previa del atrás predictivo lo
 * compone en `STARTED`. Atrás pregunta, como «Salir»: salir cierra la sesión como incompleta, y hacerlo sin
 * querer con el gesto se llevaría una sesión de media hora.
 */
@Composable
fun TrainingSessionRoute(
    onOpenStep: (StepDestination) -> Unit,
    onFinished: (sessionId: String) -> Unit,
    onLeave: () -> Unit,
    viewModel: TrainingSessionViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose { }
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is TrainingSessionEvent.OpenStep -> onOpenStep(event.destination)
                is TrainingSessionEvent.Finished -> onFinished(event.sessionId)
                TrainingSessionEvent.Left -> onLeave()
            }
        }
    }
    // con el paso en pantalla, atrás es «Salir»; mientras se cierra la sesión, atrás no la deja a medias
    BackHandler(enabled = state is TrainingSessionUiState.Ready) {
        viewModel.onIntent(TrainingSessionIntent.RequestExit)
    }
    BackHandler(enabled = state == TrainingSessionUiState.Finishing) {}
    TrainingSessionScreen(state, viewModel::onIntent)
}
