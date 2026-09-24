package app.lectio.feature.profile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Entrada de navegación de «Entrenar» (destino `Train`, docs/02 §4). [onStart] abre el lector con
 * el texto, el trozo y el nivel del plan: `Reader(textId, segmentId, levelId = levelId)`. El plan se
 * vuelve a pedir cada vez que la pantalla pasa a primer plano, que es cuando se vuelve del lector y
 * del cuestionario con una sesión más.
 *
 * En `RESUMED` y no al componerse, como el inicio (KDoc de `HomeViewModel`): pedir el plan pasa por
 * `SuggestedStart`, que barre las sesiones pendientes. En el programa, el cuestionario queda apilado
 * encima de «Entrenar», y la vista previa del atrás predictivo compone «Entrenar» sin pasar de
 * `STARTED`: un barrido lanzado entonces aplicaría sin comprensión ni fatiga la sesión cuyo
 * cuestionario sigue abierto, y para siempre, si el gesto se cancela.
 */
@Composable
fun TrainRoute(
    onStart: (textId: String, segmentId: String?, levelId: Int) -> Unit,
    onOpenLibrary: () -> Unit,
    onImportFile: () -> Unit,
    onBack: () -> Unit,
    viewModel: TrainViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose { }
    }
    TrainScreen(state) { intent ->
        when (intent) {
            TrainIntent.Start -> (state as? TrainUiState.Ready)?.let { onStart(it.textId, it.segmentId, it.level.id) }
            TrainIntent.OpenLibrary -> onOpenLibrary()
            TrainIntent.ImportFile -> onImportFile()
            TrainIntent.Back -> onBack()
        }
    }
}
