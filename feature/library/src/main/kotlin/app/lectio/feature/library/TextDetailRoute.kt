package app.lectio.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Entrada de navegación de la ficha de un texto (docs/02 §3.1). Leer siempre abre un trozo con su
 * `segmentId` (docs/05 §5): el que toca seguir, el que se repite o uno de la lista. Un texto de la
 * fase 1 no tiene trozos todavía, así que el ViewModel lo trocea y el trozo llega en el estado.
 *
 * El destino viene en el estado y no por un flujo de eventos: la biblioteca no bloquea la
 * orientación —solo el lector durante el bloque—, y girar el móvil mientras se trocea recrea la
 * actividad. Un evento emitido en esa ventana no lo recogería nadie y el usuario vería un botón
 * que no hace nada; el estado sigue ahí cuando la pantalla vuelve.
 */
@Composable
fun TextDetailRoute(
    textId: String,
    onRead: (textId: String, segmentId: String) -> Unit,
    onReadConventional: (textId: String, segmentId: String) -> Unit,
    onReadGuided: (textId: String, segmentId: String) -> Unit,
    onReadPaced: (textId: String, segmentId: String) -> Unit,
    onBack: () -> Unit,
    viewModel: TextDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val read by rememberUpdatedState(onRead)
    LaunchedEffect(textId) { viewModel.open(textId) }
    LaunchedEffect(state.openSegmentId) {
        state.openSegmentId?.let { segmentId ->
            read(textId, segmentId)
            viewModel.onIntent(TextDetailIntent.ChunkOpened)
        }
    }
    TextDetailScreen(state) { intent ->
        viewModel.onIntent(intent)
        when (intent) {
            is TextDetailIntent.OpenChunk -> onRead(textId, intent.segmentId)
            is TextDetailIntent.ReadConventional -> onReadConventional(textId, intent.segmentId)
            is TextDetailIntent.ReadGuided -> onReadGuided(textId, intent.segmentId)
            is TextDetailIntent.ReadPaced -> onReadPaced(textId, intent.segmentId)
            TextDetailIntent.Back -> onBack()
            else -> Unit
        }
    }
}
