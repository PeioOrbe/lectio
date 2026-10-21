package app.lectio.feature.reader.conventional

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectio.core.designsystem.theme.LectioReaderTheme
import app.lectio.core.designsystem.theme.LocalReaderColors
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.SessionOrigin
import app.lectio.core.ui.presentation.PresentationWindowEffects
import app.lectio.core.ui.presentation.deviceContext
import app.lectio.core.ui.reading.ReaderDensity
import app.lectio.domain.ReadingMaterial
import app.lectio.feature.reader.block.PagedBlock
import app.lectio.feature.reader.paged.PageCompiler
import app.lectio.feature.reader.paged.pageGeometry
import app.lectio.feature.reader.paged.pagedTextStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Entrada de navegación del modo 1. [origin] dice por qué se lee: `FREE` cuando el lector lo
 * elige, `BASELINE` cuando lo pide la línea base (docs/03 §2.3), y la sesión lo guarda, que es lo
 * que separa después lo que cuenta de lo que no. [paced] pide el marcapasos (docs/07 §2.4), que es
 * otro modo (docs/10 §54d); la línea base no lo admite. [columns] = 2 pide la página en dos columnas
 * estrechas (docs/10 §119c), el texto continuo en columnas que se abre desde Ejercicios; la línea base
 * tampoco lo admite.
 *
 * Con [stepIndex] (y [sessionId]) se lee **ese paso** de una sesión con plan (docs/02 §4):
 * el texto, el trozo, el marcapasos y las columnas los dice el paso. «He terminado» cierra el paso, no la
 * sesión, y llama a [onStepDone]; salir, confirmado, cierra la sesión entera y llama a [onExit], que
 * tiene que llevar al inicio. Un paso que ya no es para leer —hecho, o de una sesión cerrada, también por
 * caducidad— llama a [onStepDone] sin abrir nada, y el anfitrión pregunta a la base qué paso toca.
 */
@Suppress("LongParameterList") // los argumentos de la ruta, uno a uno, y un destino por evento
@Composable
fun ConventionalRoute(
    textId: String,
    segmentId: String?,
    origin: SessionOrigin,
    paced: Boolean,
    onExit: () -> Unit,
    onMeasure: (sessionId: String) -> Unit,
    /**
     * El paso está hecho —o ya no es para leer: hecho antes, o de una sesión cerrada—, y la navegación vuelve
     * al anfitrión de la sesión. Sin valor por defecto: un destino olvidado no compila (docs/09 §13).
     */
    onStepDone: (sessionId: String) -> Unit,
    /** La sesión con plan de [stepIndex]; sin [stepIndex] no cuenta. */
    sessionId: String? = null,
    /** El paso de la sesión con plan [sessionId] que se lee; null en una lectura de un texto. */
    stepIndex: Int? = null,
    /** 1, o 2 para el texto continuo en dos columnas (docs/10 §119c). */
    columns: Int = 1,
    viewModel: ConventionalViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(textId, segmentId, origin, paced, columns, sessionId, stepIndex) {
        viewModel.start(textId, segmentId, origin, paced, columns, sessionId, stepIndex)
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                ConventionalEvent.Exit -> onExit()
                is ConventionalEvent.Measure -> onMeasure(event.sessionId)
                is ConventionalEvent.StepDone -> onStepDone(event.sessionId)
            }
        }
    }
    // pantalla encendida y barras ocultas, como en el lector: aquí también se mide un tiempo
    PresentationWindowEffects()
    // atrás pregunta: salir tira una lectura que no se puede retomar (revisión de E)
    BackHandler { viewModel.onIntent(ConventionalIntent.RequestExit) }
    // el tiempo en segundo plano no es lectura (docs/10 §104b), como en el lector
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { viewModel.onIntent(ConventionalIntent.WentToBackground) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onIntent(ConventionalIntent.CameToForeground) }
    // sin foco —la cortina bajada, un diálogo encima, también el de salir— el reloj se para (docs/07 §2.7, G16)
    val windowInfo = LocalWindowInfo.current
    LaunchedEffect(windowInfo) {
        snapshotFlow { windowInfo.isWindowFocused }.collect { viewModel.onIntent(ConventionalIntent.FocusChanged(it)) }
    }

    // el tema del lector, congelado en la sesión, desde que hay material: el botón no toma el color
    // dinámico del sistema y la página no salta de claro a oscuro al maquetarse
    val theme = when (val s = state) {
        is ConventionalUiState.Reading -> s.theme
        is ConventionalUiState.Measuring -> s.material.snapshot.readerTheme
        else -> ReaderTheme.DARK
    }
    LectioReaderTheme(theme) {
        ReaderDensity {
            when (val s = state) {
                is ConventionalUiState.Measuring -> MeasurePages(s.material) { block ->
                    viewModel.onMeasured(block, deviceContext(context))
                }
                else -> ConventionalScreen(state = state, onIntent = viewModel::onIntent)
            }
        }
    }
}

/**
 * Maqueta el texto en páginas con el tamaño real de la pantalla, fuera del hilo de interfaz (docs/02
 * §5). Con la misma geometría y la misma letra que el modo 5, y las columnas que congeló la lectura.
 */
@Composable
private fun MeasurePages(
    material: ReadingMaterial,
    onMeasured: (PagedBlock) -> Unit,
) {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val density = LocalDensity.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    Box(Modifier.fillMaxSize().background(LocalReaderColors.current.background).onSizeChanged { size = it })
    LaunchedEffect(material, size) {
        if (size == IntSize.Zero) return@LaunchedEffect
        val snapshot = material.snapshot
        val page = pageGeometry(
            widthPx = size.width.toFloat(),
            heightPx = size.height.toFloat(),
            density = density,
            horizontalMarginDp = snapshot.horizontalMarginDp,
            columns = snapshot.columnCount,
        )
        val compiler = PageCompiler(measurer, pagedTextStyle(), page)
        onMeasured(withContext(Dispatchers.Default) { compiler.compile(material) })
    }
}
