package app.lectio.feature.drills

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectio.core.model.DrillType

/** Entrada de navegación de los ejercicios (docs/02 §4): la lista, y de ella la pasada o el calentamiento. */
@Composable
fun DrillsRoute(
    onOpenDrill: (DrillType) -> Unit,
    onOpenWarmup: () -> Unit,
    onBack: () -> Unit,
    viewModel: DrillsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    DrillsScreen(state) { intent ->
        when (intent) {
            is DrillsIntent.Open -> onOpenDrill(intent.type)
            DrillsIntent.OpenWarmup -> onOpenWarmup()
            DrillsIntent.Back -> onBack()
        }
    }
}
