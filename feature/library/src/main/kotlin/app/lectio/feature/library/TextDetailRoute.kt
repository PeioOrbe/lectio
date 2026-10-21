package app.lectio.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
 * - **El autor y la serie** de la cabecera son enlaces (G661): [onShowAuthor] y [onShowSeries] abren la biblioteca en
 *   ese autor o esa serie.
 *
 * [onOpenBookQuiz] abre el cuestionario del libro desde su tarjeta. Ninguno lleva valor por defecto: una ficha
 * cableada sin ellos compilaría con botones que no hacen nada.
 *
 * A pantalla completa en una ventana ancha (la tableta, desde el inicio), la ficha no pasa de [FULL_SCREEN_MAX_WIDTH]
 * y va centrada (G659): a 900 dp, las filas y los botones a todo lo ancho se leerían mal.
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
    onShowAuthor: (author: String) -> Unit,
    onShowSeries: (series: String) -> Unit,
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
        onShowAuthor,
        onShowSeries,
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
            onShowAuthor = onShowAuthor,
            onShowSeries = onShowSeries,
            // a pantalla completa no hay elección que fijar: al quitarlo, la ficha dice qué pasó y vuelve
            onRemoving = {},
            onBack = onBack,
        )
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter,
    ) {
        TextDetailHost(
            textId = textId,
            actions = actions,
            embedded = false,
            viewModel = viewModel,
            modifier = Modifier.widthIn(max = FULL_SCREEN_MAX_WIDTH),
        )
    }
}

/** G659 🟦: el ancho máximo de la ficha a pantalla completa. */
private val FULL_SCREEN_MAX_WIDTH = 720.dp
