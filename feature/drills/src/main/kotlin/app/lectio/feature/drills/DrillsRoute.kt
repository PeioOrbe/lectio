package app.lectio.feature.drills

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectio.core.model.DrillType

/**
 * Entrada de navegación de los ejercicios (docs/02 §4): la lista, y de ella la pasada, el calentamiento o
 * el texto continuo en dos columnas ([onOpenColumnsText], el trozo de «Seguir leyendo» en el modo 1).
 */
@Composable
fun DrillsRoute(
    onOpenDrill: (DrillType) -> Unit,
    onOpenWarmup: () -> Unit,
    onOpenColumnsText: (textId: String, segmentId: String) -> Unit,
    onBack: () -> Unit,
    viewModel: DrillsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    DrillsScreen(state) { intent ->
        when (intent) {
            is DrillsIntent.Open -> onOpenDrill(intent.type)
            DrillsIntent.OpenWarmup -> onOpenWarmup()
            is DrillsIntent.OpenColumnsText -> onOpenColumnsText(intent.textId, intent.segmentId)
            DrillsIntent.Back -> onBack()
        }
    }
}
