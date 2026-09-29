package app.lectio.feature.experiments

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectio.core.ui.presentation.deviceContext

/**
 * Entrada de navegación del preregistro (destino `ExperimentSetup(templateId)`, docs/02 §4 y §8 §2).
 * El `templateId` lo lee el ViewModel del `SavedStateHandle`, por el **nombre** de su `ExperimentId`.
 *
 * Dos cosas pasan aquí y no en el ViewModel:
 * - **El nombre de partida es una cadena traducida**, así que lo resuelve la pantalla y se lo pasa
 *   ([SetupViewModel.prefillName]), que solo lo pone mientras no se haya escrito nada.
 * - **El dispositivo con que se preregistra se lee al tocar «Empezar»** (`deviceContext`, como en
 *   «Entrenar»): el modelo del móvil se congela en la fila, porque un experimento vale en un solo
 *   móvil (docs/10 §14a).
 *
 * Al escribirse, [onPreregistered] recibe el identificador del experimento y la navegación va a él
 * (`ExperimentRun(runId)`): lo primero que se ve después de preregistrar es lo que se preregistró.
 */
@Composable
fun SetupRoute(
    onPreregistered: (runId: String) -> Unit,
    onBack: () -> Unit,
    viewModel: SetupViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val preregistered by viewModel.preregistered.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val defaultName = stringResource(experimentName(viewModel.templateId))
    LaunchedEffect(defaultName) { viewModel.prefillName(defaultName) }
    LaunchedEffect(preregistered) {
        preregistered?.let { runId ->
            viewModel.onPreregisteredHandled()
            onPreregistered(runId)
        }
    }
    SetupScreen(state) { intent ->
        when (intent) {
            SetupIntent.Start -> viewModel.start(deviceContext(context))
            SetupIntent.Back -> onBack()
            is SetupIntent.ChangeName,
            is SetupIntent.ChangeHypothesis,
            is SetupIntent.ChangeMetric,
            is SetupIntent.ChangeDirection,
            is SetupIntent.ChangeFavoredArm,
            is SetupIntent.ChangeDifference,
            is SetupIntent.ChangeSessions,
            is SetupIntent.ChangeGenre,
            is SetupIntent.ChangeTargetWpm,
            is SetupIntent.ChangeChunkWords,
            -> viewModel.onIntent(intent)
        }
    }
}
