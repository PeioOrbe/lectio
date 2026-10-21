package app.lectio.feature.bookreader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectio.core.model.ComfortPreferences
import app.lectio.core.ui.layout.WIDE_MIN_WIDTH_DP
import app.lectio.core.ui.presentation.ReadingWindowEffects
import app.lectio.core.ui.presentation.deviceContext
import app.lectio.core.ui.reading.WindowFocusEffect
import app.lectio.feature.bookreader.page.LayoutSpec
import kotlinx.coroutines.flow.Flow

/**
 * Entrada de navegación del lector cómodo (fase 11, capas-cd §6): el texto [textId] leído en páginas, a gusto y
 * **fuera de la medida**. Se aterriza en el marcador del libro; con [bodyOffset], en la página de ese offset del
 * cuerpo (un salto, G581), solo la primera vez que esta entrada aterriza.
 *
 * [returned] es dónde se paró el RSVP al que se mandó «Entrenar desde aquí» (G628), que la navegación apunta en esta
 * entrada al volver: la ruta lo pasa al lector en cuanto lo ve y llama a [onReturnHandled] para que no se vuelva a
 * pasar. [onExit] sale del lector, con la sesión ya guardada y cerrada; [onTrainFromHere] abre el RSVP de corrido en
 * el trozo y la palabra de la primera de la página (G605, G627), también con la sesión ya cerrada; [onOpenQuiz]
 * abre el cuestionario de un capítulo, o el del libro sin capítulo, **encima** del lector: atrás vuelve a la página.
 *
 * Ninguno de los callbacks tiene valor por defecto: un destino olvidado tiene que ser un error de compilación y no un
 * botón que no lleva a ninguna parte (docs/09 §13).
 */
@Composable
fun BookReaderRoute(
    textId: String,
    bodyOffset: Int?,
    returned: ReturnedPlace?,
    onReturnHandled: () -> Unit,
    onExit: () -> Unit,
    onTrainFromHere: (textId: String, segmentId: String, startWord: Int) -> Unit,
    onOpenQuiz: (textId: String, chapterSegmentId: String?) -> Unit,
    viewModel: BookReaderViewModel = hiltViewModel(),
) {
    LaunchedEffect(viewModel, textId, bodyOffset) { viewModel.start(textId, bodyOffset) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    BookReaderHost(
        state = state,
        events = viewModel.events,
        onIntent = viewModel::onIntent,
        returned = returned,
        onReturnHandled = onReturnHandled,
        onExit = onExit,
        onTrainFromHere = onTrainFromHere,
        onOpenQuiz = onOpenQuiz,
    )
}

/**
 * Además del ViewModel, lo que solo sabe la interfaz (capas-cd §5 y lo que pide el ViewModel, D2-a):
 *
 * - **La pantalla y el dispositivo.** Manda [BookReaderIntent.Layout] con el tamaño de la pantalla entera —las
 *   barras van encima de la página—, el recorte de la cámara y si es una tableta (`screenWidthDp ≥ 700` 🟦, G618), y
 *   [BookReaderIntent.Device] una vez: sin los dos el lector no aterriza.
 * - **El ciclo de vida.** `ON_PAUSE` es [BookReaderIntent.Background] —se guarda lo leído y el cronómetro se para,
 *   también al ir al diccionario— y `ON_RESUME`, [BookReaderIntent.Foreground]; el foco de la ventana, que la cortina
 *   de notificaciones quita sin `ON_PAUSE`, es [BookReaderIntent.Focus] (G585).
 * - **El regreso del RSVP** ([returned]): se pasa como [BookReaderIntent.Returned] y se da por atendido.
 * - **Atrás** del sistema es siempre [BookReaderIntent.Back]: el orden —la selección, el panel, las barras y salir—
 *   lo decide el lector, que es quien sabe qué hay abierto, y sale con [BookReaderEvent.Exit].
 * - **La ventana** del lector cómodo (G587, G619): las barras del sistema ocultas y la pantalla encendida mientras
 *   [BookReaderUiState.Reading.screenHeld], que el lector suelta a los 10 minutos sin tocar nada (G620). **No** la de
 *   la presentación: leer en páginas no toma la puerta de la cola del PC ni el modo de más refresco.
 */
@Suppress("LongParameterList") // un destino de navegación por evento, cada uno con su nombre
@Composable
internal fun BookReaderHost(
    state: BookReaderUiState,
    events: Flow<BookReaderEvent>,
    onIntent: (BookReaderIntent) -> Unit,
    returned: ReturnedPlace?,
    onReturnHandled: () -> Unit,
    onExit: () -> Unit,
    onTrainFromHere: (textId: String, segmentId: String, startWord: Int) -> Unit,
    onOpenQuiz: (textId: String, chapterSegmentId: String?) -> Unit,
) {
    val send by rememberUpdatedState(onIntent)
    val exit by rememberUpdatedState(onExit)
    val train by rememberUpdatedState(onTrainFromHere)
    val quiz by rememberUpdatedState(onOpenQuiz)
    val handled by rememberUpdatedState(onReturnHandled)
    val context = LocalContext.current

    LaunchedEffect(events) {
        events.collect { event ->
            when (event) {
                BookReaderEvent.Exit -> exit()
                is BookReaderEvent.Train -> train(event.textId, event.segmentId, event.startWord)
                is BookReaderEvent.OpenQuiz -> quiz(event.textId, event.chapterSegmentId)
            }
        }
    }
    LaunchedEffect(returned) {
        if (returned != null) {
            send(BookReaderIntent.Returned(returned))
            handled()
        }
    }
    LaunchedEffect(Unit) { send(BookReaderIntent.Device(deviceContext(context))) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { send(BookReaderIntent.Background) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { send(BookReaderIntent.Foreground) }
    // sin foco —la cortina bajada— no hay ON_PAUSE: el cronómetro se para igual (docs/07 §2.7)
    WindowFocusEffect { send(BookReaderIntent.Focus(it)) }
    BackHandler { send(BookReaderIntent.Back) }
    ReadingWindowEffects(keepScreenOn = (state as? BookReaderUiState.Reading)?.screenHeld == true)

    MeasuredScreen(onLayout = { send(BookReaderIntent.Layout(it)) }) {
        BookReaderScreen(state, onIntent)
    }
}

/**
 * [content] a pantalla completa, avisando con [onLayout] de lo que mide cada vez que cambia: el tamaño, el recorte de
 * la cámara arriba y abajo, la densidad y si es una tableta. Los ajustes de [LayoutSpec.comfort] no cuentan —el
 * lector pone los suyos—, así que van los de fábrica.
 */
@Composable
private fun MeasuredScreen(
    onLayout: (LayoutSpec) -> Unit,
    content: @Composable () -> Unit,
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val cutout = WindowInsets.displayCutout
    val top = cutout.getTop(density)
    val bottom = cutout.getBottom(density)
    val tablet = LocalConfiguration.current.screenWidthDp >= TABLET_MIN_WIDTH_DP
    val latest by rememberUpdatedState(onLayout)
    LaunchedEffect(size, top, bottom, tablet, density.density) {
        if (size.width > 0 && size.height > 0) {
            latest(
                LayoutSpec(
                    widthPx = size.width,
                    heightPx = size.height,
                    density = density.density,
                    cutoutTopPx = top,
                    cutoutBottomPx = bottom,
                    comfort = ComfortPreferences(),
                    tablet = tablet,
                ),
            )
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { size = it },
    ) {
        content()
    }
}

/**
 * G618 🟦: desde este ancho, en dp, la pantalla es una tableta (márgenes de arriba y abajo, barra en una fila). Es el
 * umbral de toda la app, `WIDE_MIN_WIDTH_DP` de `:core:ui` (G639): aquí solo conserva su nombre.
 */
internal const val TABLET_MIN_WIDTH_DP = WIDE_MIN_WIDTH_DP
