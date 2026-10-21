package app.lectio.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.hilt.navigation.compose.hiltViewModel

/**
 * Entrada de navegación de la ficha de un texto (docs/02 §3.1, capa E de la fase 11).
 *
 * - **Un texto propio** (G652): «Seguir leyendo» abre las páginas en el marcador con [onReadInPages] y sin offset, y
 *   «Entrenar», el RSVP de corrido con [onReadContinuously], en la misma palabra. Un capítulo o una marca abren las
 *   páginas en su offset del cuerpo (G654, G655), sin mover el marcador.
 * - **Medir** (G669): el trozo que se propone, con sus preguntas, con [onRead]; los tres modos con
 *   [onReadConventional], [onReadPaced] y [onReadGuided], sobre el mismo trozo.
 * - Un **curado** solo ofrece medir; uno **reservado**, nada que leer (G668).
 * - Un texto de la fase 1 no tiene trozos: el ViewModel lo trocea y el primero llega en el estado.
 *
 * [onOpenBookQuiz] abre el cuestionario del libro desde su tarjeta. Ninguno lleva valor por defecto: una ficha
 * cableada sin ellos compilaría con botones que no hacen nada.
 */
@Composable
fun TextDetailRoute(
    textId: String,
    onRead: (textId: String, segmentId: String) -> Unit,
    onReadConventional: (textId: String, segmentId: String) -> Unit,
    onReadGuided: (textId: String, segmentId: String) -> Unit,
    onReadPaced: (textId: String, segmentId: String) -> Unit,
    onReadContinuously: (textId: String) -> Unit,
    onReadInPages: (textId: String, bodyOffset: Int?) -> Unit,
    onOpenBookQuiz: (textId: String) -> Unit,
    onBack: () -> Unit,
    viewModel: TextDetailViewModel = hiltViewModel(),
) {
    val actions = remember(
        onRead,
        onReadConventional,
        onReadGuided,
        onReadPaced,
        onReadContinuously,
        onReadInPages,
        onOpenBookQuiz,
        onBack,
    ) {
        TextDetailActions(
            onRead = onRead,
            onReadConventional = onReadConventional,
            onReadGuided = onReadGuided,
            onReadPaced = onReadPaced,
            onReadContinuously = onReadContinuously,
            onReadInPages = onReadInPages,
            onOpenBookQuiz = onOpenBookQuiz,
            onBack = onBack,
        )
    }
    TextDetailHost(textId = textId, actions = actions, embedded = false, viewModel = viewModel)
}
