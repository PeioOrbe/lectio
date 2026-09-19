package app.lectio.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Entrada de navegación de la ficha de un texto (docs/02 §3.1). Leer siempre abre un trozo con su
 * `segmentId` (docs/05 §5): el que toca seguir, el que se repite o uno de la lista. Un texto de la
 * fase 1 no tiene trozos todavía, así que el ViewModel lo trocea y el trozo llega por `opened`.
 */
@Composable
fun TextDetailRoute(
    textId: String,
    onRead: (textId: String, segmentId: String) -> Unit,
    onBack: () -> Unit,
    viewModel: TextDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(textId) { viewModel.open(textId) }
    LaunchedEffect(viewModel) { viewModel.opened.collect { segmentId -> onRead(textId, segmentId) } }
    TextDetailScreen(state) { intent ->
        viewModel.onIntent(intent)
        when (intent) {
            is TextDetailIntent.OpenChunk -> onRead(textId, intent.segmentId)
            TextDetailIntent.Back -> onBack()
            else -> Unit
        }
    }
}
