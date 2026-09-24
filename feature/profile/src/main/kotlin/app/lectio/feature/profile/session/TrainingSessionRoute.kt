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
 * querer con el gesto se llevaría una sesión de media hora. También mientras carga, que es lo que dura la
 * transición de entrada de cada anfitrión nuevo: la pregunta sale al llegar el paso. Tras un fallo, atrás va
 * al inicio sin tocar la sesión; solo con la sesión ya cerrada vuelve a donde se vino.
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
    // Atrás no deja pasar a la pila mientras la sesión pueda seguir abierta: sin esto, al volver de un paso
    // —el anfitrión nuevo está cargando durante toda su transición de entrada— o tras un fallo, atrás salía a
    // «Entrenar» sin preguntar y con la sesión abierta, y «Empezar» abría otra. Solo con la sesión ya
    // cerrada se vuelve a donde se vino.
    BackHandler(enabled = state != TrainingSessionUiState.Closed) {
        when (state) {
            // con el paso en pantalla, o mientras llega, atrás es «Salir», que pregunta
            is TrainingSessionUiState.Ready, TrainingSessionUiState.Loading ->
                viewModel.onIntent(TrainingSessionIntent.RequestExit)
            // no se pudo leer: al inicio sin tocarla, donde se ofrece retomarla
            TrainingSessionUiState.Failed -> viewModel.onIntent(TrainingSessionIntent.GoHome)
            // cerrándose: atrás no la deja a medias
            TrainingSessionUiState.Finishing, TrainingSessionUiState.Closed -> Unit
        }
    }
    TrainingSessionScreen(state, viewModel::onIntent)
}
