package app.lectio.feature.importer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Pegar texto. Con [prefill], el texto que otra app compartió con Lectio (docs/05 §2.4, docs/10
 * §67b) llega ya en el campo. [onSaved] recibe el primer trozo en `PasteTextSaved.segmentId`.
 */
@Composable
fun PasteTextRoute(
    onSaved: (PasteTextSaved) -> Unit,
    onBack: () -> Unit,
    prefill: String? = null,
    viewModel: PasteTextViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(prefill) { viewModel.prefill(prefill) }
    LaunchedEffect(viewModel) { viewModel.saved.collect(onSaved) }
    PasteTextScreen(state) { intent ->
        if (intent == PasteTextIntent.Back) onBack() else viewModel.onIntent(intent)
    }
}
