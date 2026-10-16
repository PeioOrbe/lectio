package app.lectio.feature.drills.run

import android.util.DisplayMetrics
import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectio.core.model.DrillType
import app.lectio.core.ui.presentation.PresentationWindowEffects
import app.lectio.core.ui.presentation.deviceContext
import app.lectio.core.ui.presentation.screenReaderActive
import app.lectio.engine.drills.field.FieldGeometry
import app.lectio.feature.drills.DrillDensity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Entrada de navegación de una pasada (docs/02 §4): en la práctica libre sin [sessionId];
 * como paso de una sesión con plan, con [sessionId] y [stepIndex], y al terminar llama a [onStepDone] en
 * vez de cerrar la sesión, que es del anfitrión.
 *
 * Además del ViewModel resuelve lo que solo la interfaz sabe: la pantalla —su ancho, los píxeles por
 * milímetro **físicos** (`xdpi`) y el ancho de la «m» con la letra de los estímulos—, el dispositivo al
 * empezar, cada ensayo medido y colocado en `Dispatchers.Default` antes de presentarlo, y la ventana de
 * la presentación (`PresentationWindowEffects`) durante toda la pantalla, para que el refresco que se lee
 * al empezar sea ya el del modo pedido. Pasar a segundo plano abandona la pasada; atrás pregunta; y perder
 * el foco de la ventana sin pasar a segundo plano —la cortina de notificaciones baja con la actividad aún
 * en marcha, y `ON_PAUSE` no llega— detiene el ensayo en pantalla, que se repite. Con un lector de pantalla
 * que explora al tacto ([screenReaderActive]), la introducción lo dice antes de empezar (docs/07 §10).
 */
@Composable
fun DrillRunRoute(
    drillType: DrillType,
    sessionId: String?,
    stepIndex: Int?,
    onExit: () -> Unit,
    onStepDone: (sessionId: String) -> Unit,
    viewModel: DrillRunViewModel = hiltViewModel(),
) {
    LaunchedEffect(drillType, sessionId, stepIndex) { viewModel.start(drillType, sessionId, stepIndex) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                DrillRunEvent.Exit -> onExit()
                is DrillRunEvent.StepDone -> onStepDone(event.sessionId)
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { viewModel.onIntent(DrillRunIntent.WentToBackground) }
    val windowInfo = LocalWindowInfo.current
    LaunchedEffect(windowInfo) {
        snapshotFlow { windowInfo.isWindowFocused }.collect { viewModel.onIntent(DrillRunIntent.FocusChanged(it)) }
    }
    BackHandler(enabled = state is DrillRunUiState.InPass) { viewModel.onIntent(DrillRunIntent.RequestExit) }
    // mientras se guarda no se sale: la pasada se perdería con el ViewModel
    BackHandler(enabled = state == DrillRunUiState.Saving) {}
    PresentationWindowEffects()

    var size by remember { mutableStateOf(IntSize.Zero) }
    var compiled by remember { mutableStateOf<CompiledTrial?>(null) }
    val trial = (state as? DrillRunUiState.InPass)?.trial

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { size = it },
    ) {
        DrillDensity {
            val density = LocalDensity.current
            val measurer = rememberTextMeasurer(cacheSize = 0)
            LaunchedEffect(size, density) {
                if (size == IntSize.Zero) return@LaunchedEffect
                val m = withContext(Dispatchers.Default) { measurer.measure(WIDEST_LETTER, DrillStimulusStyle) }
                val metrics = surfaceMetrics(
                    widthPx = size.width,
                    display = context.resources.displayMetrics,
                    marginPx = with(density) { MARGIN_DP.dp.roundToPx() },
                    charWidthPx = m.size.width.toDouble(),
                )
                viewModel.onIntent(DrillRunIntent.Measured(metrics))
            }
            LaunchedEffect(trial, size, density) {
                if (trial == null || size == IntSize.Zero) return@LaunchedEffect
                if (compiled?.trial === trial) return@LaunchedEffect
                val compiler = TrialCompiler(measurer, DrillStimulusStyle, trialLayout(size, density))
                compiled = withContext(Dispatchers.Default) { compiler.compile(trial) }
            }
        }
        // se mira al recomponer la ruta: es barato, y no es una medida
        DrillRunScreen(state, compiled, screenReaderActive(context)) { intent ->
            when (intent) {
                DrillRunIntent.Start -> viewModel.onIntent(DrillRunIntent.Begin(deviceContext(context)))
                else -> viewModel.onIntent(intent)
            }
        }
    }
}

/** La superficie de [size] con los márgenes y los huecos de los estímulos, en píxeles de [density]. */
fun trialLayout(
    size: IntSize,
    density: Density,
): TrialLayout = with(density) {
    TrialLayout(
        widthPx = size.width.toFloat(),
        heightPx = size.height.toFloat(),
        marginPx = MARGIN_DP.dp.toPx(),
        wordGapPx = WORD_GAP_DP.dp.toPx(),
        lineGapPx = LINE_GAP_DP.dp.toPx(),
        maskPaddingPx = MASK_PADDING_DP.dp.toPx(),
        guideSizePx = GUIDE_SIZE_DP.dp.toPx(),
        guideGapPx = GUIDE_GAP_DP.dp.toPx(),
    )
}

/**
 * Lo que la geometría del campo visual sabe de la pantalla (docs/04 §8): los píxeles por milímetro salen de
 * la densidad **física** horizontal ([DisplayMetrics.xdpi]), no de la agrupada de los dp (`densityDpi`),
 * que en un móvil de 403 ppp reales dice 420 y desviaría todos los grados un 4 % (docs/04 §8.1).
 */
internal fun surfaceMetrics(
    widthPx: Int,
    display: DisplayMetrics,
    marginPx: Int,
    charWidthPx: Double,
): SurfaceMetrics = SurfaceMetrics(
    widthPx = widthPx,
    pxPerMm = FieldGeometry.pxPerMmFromDpi(display.xdpi.toDouble()),
    marginPx = marginPx,
    charWidthPx = charWidthPx,
)

/** La letra más ancha de la fuente, cuyo avance se reserva por carácter en el campo visual (docs/04 §8.1). */
private const val WIDEST_LETTER = "m"
private const val MARGIN_DP = 16
private const val WORD_GAP_DP = 16
private const val LINE_GAP_DP = 12
private const val MASK_PADDING_DP = 4
private const val GUIDE_SIZE_DP = 10
private const val GUIDE_GAP_DP = 8
