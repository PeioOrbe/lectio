package app.lectio.feature.profile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Entrada de navegación de «Entrenar» (destino `Train`, docs/02 §4). [onStart] abre el lector con
 * el texto, el trozo y el nivel del plan: `Reader(textId, segmentId, levelId = levelId)`. El plan se
 * vuelve a pedir cada vez que la pantalla entra en composición, que es cuando se vuelve del lector y
 * del cuestionario con una sesión más.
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
    LaunchedEffect(Unit) { viewModel.refresh() }
    TrainScreen(state) { intent ->
        when (intent) {
            TrainIntent.Start -> (state as? TrainUiState.Ready)?.let { onStart(it.textId, it.segmentId, it.level.id) }
            TrainIntent.OpenLibrary -> onOpenLibrary()
            TrainIntent.ImportFile -> onImportFile()
            TrainIntent.Back -> onBack()
        }
    }
}
