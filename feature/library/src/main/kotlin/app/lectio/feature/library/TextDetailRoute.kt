package app.lectio.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Entrada de navegación de la ficha de un texto (docs/02 §3.1). Leer un trozo abre ese trozo con su
 * `segmentId` (docs/05 §5): el que se repite, uno de la lista o, en un texto curado, el que toca seguir.
 * Un texto de la fase 1 no tiene trozos todavía, así que el ViewModel lo trocea y el trozo llega en el
 * estado.
 *
 * En un texto propio, «Seguir leyendo» va **de corrido** (fase 9) con [onReadContinuously]: sin trozo,
 * porque el lector lo elige por el marcador —el trozo y la palabra por los que va la lectura— y al acabar
 * cada trozo empieza el siguiente. [onOpenBookQuiz] abre el cuestionario del libro desde su tarjeta, y
 * [onReadInPages], el lector en páginas (fase 11), que aterriza en el mismo marcador. Ninguno lleva valor
 * por defecto: una ficha cableada sin ellos compilaría con botones que no hacen nada.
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
    onReadContinuously: (textId: String) -> Unit,
    onReadInPages: (textId: String) -> Unit,
    onOpenBookQuiz: (textId: String) -> Unit,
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
            TextDetailIntent.ReadContinuously -> onReadContinuously(textId)
            TextDetailIntent.ReadInPages -> onReadInPages(textId)
            TextDetailIntent.OpenBookQuiz -> onOpenBookQuiz(textId)
            TextDetailIntent.Back -> onBack()
            else -> Unit
        }
    }
}
