// El fichero se llama como el composable que lo justifica, TextDetailHost, y no como su único tipo.
@file:Suppress("MatchingDeclarationName")

package app.lectio.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * A dónde lleva cada botón de la ficha: los mismos callbacks que [TextDetailRoute], sin el id del texto, que pone
 * [TextDetailHost]. Los usan la ruta del móvil y la ficha al lado de la biblioteca en la tableta (G659), que navegan
 * igual: así no hay dos repartos de los mismos botones que se separen sin que nadie lo note.
 *
 * - [onShowAuthor] y [onShowSeries], los enlaces de la cabecera (G661): la biblioteca en ese autor o esa serie; en la
 *   tableta, la pestaña de al lado, sin navegar.
 * - [onRemoving]: se va a quitar el texto. La tableta fija ahí la elección (G659), para que el aviso de quitado no
 *   salte a otro libro en cuanto el quitado deja de estar en la lista; la ficha a pantalla completa no tiene nada que
 *   fijar.
 * - [onBack]: «Atrás», y «Volver a la biblioteca» tras quitarlo.
 *
 * Ninguno lleva valor por defecto: una ficha cableada sin uno compilaría con un botón que no hace nada.
 */
// un callback por destino de la ficha, cada uno con su nombre: agruparlos los escondería
@Suppress("LongParameterList")
internal class TextDetailActions(
    val onRead: (textId: String, segmentId: String) -> Unit,
    val onReadConventional: (textId: String, segmentId: String) -> Unit,
    val onReadGuided: (textId: String, segmentId: String) -> Unit,
    val onReadPaced: (textId: String, segmentId: String) -> Unit,
    val onReadContinuously: (textId: String) -> Unit,
    val onReadInPages: (textId: String, bodyOffset: Int?) -> Unit,
    val onOpenBookQuiz: (textId: String) -> Unit,
    val onShowAuthor: (author: String) -> Unit,
    val onShowSeries: (series: String) -> Unit,
    val onRemoving: (textId: String) -> Unit,
    val onBack: () -> Unit,
) {
    /**
     * Lo que [intent] pide a la navegación, si pide algo. «Seguir leyendo» y «Leer en páginas» abren las páginas en
     * el marcador (sin offset); un capítulo o una marca, en su offset del cuerpo (G654, G655).
     */
    fun dispatch(
        textId: String,
        intent: TextDetailIntent,
    ) {
        when (intent) {
            is TextDetailIntent.OpenChunk,
            is TextDetailIntent.ReadConventional,
            is TextDetailIntent.ReadGuided,
            is TextDetailIntent.ReadPaced,
            -> readChunk(textId, intent)
            TextDetailIntent.ReadContinuously -> onReadContinuously(textId)
            TextDetailIntent.ReadInPages -> onReadInPages(textId, null)
            is TextDetailIntent.OpenChapter -> onReadInPages(textId, intent.bodyStart)
            is TextDetailIntent.OpenMark -> onReadInPages(textId, intent.bodyOffset)
            TextDetailIntent.OpenBookQuiz -> onOpenBookQuiz(textId)
            is TextDetailIntent.ShowAuthor -> onShowAuthor(intent.author)
            is TextDetailIntent.ShowSeries -> onShowSeries(intent.series)
            TextDetailIntent.AskRemove, TextDetailIntent.ConfirmRemove -> onRemoving(textId)
            TextDetailIntent.Back -> onBack()
            else -> Unit
        }
    }

    /** Un trozo con sus preguntas («Medir», «Repetir») o en uno de los tres modos, sobre el mismo trozo (G669). */
    private fun readChunk(
        textId: String,
        intent: TextDetailIntent,
    ) {
        when (intent) {
            is TextDetailIntent.OpenChunk -> onRead(textId, intent.segmentId)
            is TextDetailIntent.ReadConventional -> onReadConventional(textId, intent.segmentId)
            is TextDetailIntent.ReadGuided -> onReadGuided(textId, intent.segmentId)
            is TextDetailIntent.ReadPaced -> onReadPaced(textId, intent.segmentId)
            else -> Unit
        }
    }
}

/**
 * La ficha de [textId] con su ViewModel: lo que hacen igual la ruta del móvil y el panel de la tableta. Dice al
 * ViewModel qué texto mira, abre el trozo que deja trocear un texto de la fase 1 y reparte cada acción entre el
 * ViewModel y la navegación ([TextDetailActions.dispatch]).
 *
 * [embedded]: la ficha va dentro de otra pantalla (la biblioteca en la tableta), sin barra propia ni «Atrás»; el
 * menú ⋮ va arriba a la derecha de la cabecera.
 *
 * El destino de un texto troceado viene en el estado y no por un flujo de eventos: la biblioteca no bloquea la
 * orientación —solo el lector durante el bloque—, y girar el móvil mientras se trocea recrea la actividad. Un evento
 * emitido en esa ventana no lo recogería nadie; el estado sigue ahí cuando la pantalla vuelve.
 *
 * **Solo se pinta, y solo manda, la ficha de [textId]** ([shownFor], [dispatchShown]). En la tableta, al elegir otro
 * libro el ViewModel sigue teniendo un momento el estado del anterior, y sus botones saldrían con el id del nuevo: con
 * un libro propio elegido, pasar a «Corpus» elige solo un curado reservado, y su «Entrenar» —el del libro propio—
 * abriría de corrido el reservado y lo gastaría para la línea base. Hasta que llega el suyo, la ficha está cargando.
 */
@Composable
internal fun TextDetailHost(
    textId: String,
    actions: TextDetailActions,
    embedded: Boolean,
    viewModel: TextDetailViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val current by rememberUpdatedState(actions)
    val shown = state.shownFor(textId)
    LaunchedEffect(viewModel, textId) { viewModel.open(textId) }
    LaunchedEffect(textId, shown.openSegmentId) {
        shown.openSegmentId?.let { segmentId ->
            current.onRead(textId, segmentId)
            viewModel.onIntent(TextDetailIntent.ChunkOpened)
        }
    }
    TextDetailScreen(
        state = shown,
        onIntent = { intent -> current.dispatchShown(shown, textId, intent, viewModel::onIntent) },
        modifier = modifier,
        embedded = embedded,
    )
}

/**
 * Lo que pinta la ficha de [textId]: este estado si es de ese texto; si no —el del libro anterior, o el de partida—,
 * «cargando», que no tiene ningún botón del otro libro.
 */
internal fun TextDetailUiState.shownFor(textId: String): TextDetailUiState =
    if (this.textId == textId) this else TextDetailUiState()

/**
 * Reparte [intent], que sale de la ficha pintada [shown], entre el ViewModel ([toViewModel]) y la navegación, con
 * [textId]. Si [shown] no es la ficha de [textId], no reparte nada: lo que se toca tiene que ser del libro cuyo id
 * lleva. «Atrás» no lleva id y sale siempre, también mientras la ficha carga.
 */
internal fun TextDetailActions.dispatchShown(
    shown: TextDetailUiState,
    textId: String,
    intent: TextDetailIntent,
    toViewModel: (TextDetailIntent) -> Unit,
) {
    if (shown.textId != textId && intent != TextDetailIntent.Back) return
    toViewModel(intent)
    dispatch(textId, intent)
}
