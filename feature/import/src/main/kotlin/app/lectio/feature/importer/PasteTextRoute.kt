package app.lectio.feature.importer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun PasteTextRoute(
    onSaved: (PasteTextSaved) -> Unit,
    onBack: () -> Unit,
    viewModel: PasteTextViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) { viewModel.saved.collect(onSaved) }
    PasteTextScreen(state) { intent ->
        if (intent == PasteTextIntent.Back) onBack() else viewModel.onIntent(intent)
    }
}
