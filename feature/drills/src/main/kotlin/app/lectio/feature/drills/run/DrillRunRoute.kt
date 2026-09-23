package app.lectio.feature.drills.run

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import app.lectio.engine.drills.field.FieldGeometry
import app.lectio.feature.drills.DrillDensity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Entrada de navegación de una pasada (docs/fase-6-diseno.md §4): en la práctica libre sin [sessionId];
 * como paso de una sesión con plan, con [sessionId] y [stepIndex], y al terminar llama a [onStepDone] en
 * vez de cerrar la sesión, que es del anfitrión.
 *
 * Además del ViewModel resuelve lo que solo la interfaz sabe: la pantalla —su ancho, los píxeles por
 * milímetro **físicos** (`xdpi`) y el ancho de la «m» con la letra de los estímulos—, el dispositivo al
 * empezar, cada ensayo medido y colocado en `Dispatchers.Default` antes de presentarlo, y la ventana de
 * la presentación (`PresentationWindowEffects`) durante toda la pantalla, para que el refresco que se lee
 * al empezar sea ya el del modo pedido. Pasar a segundo plano abandona la pasada; atrás pregunta.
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
                val metrics = SurfaceMetrics(
                    widthPx = size.width,
                    pxPerMm = FieldGeometry.pxPerMmFromDpi(context.resources.displayMetrics.xdpi.toDouble()),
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
        DrillRunScreen(state, compiled) { intent ->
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
    )
}

/** La letra más ancha de la fuente, cuyo avance se reserva por carácter en el campo visual (docs/04 §8.1). */
private const val WIDEST_LETTER = "m"
private const val MARGIN_DP = 16
private const val WORD_GAP_DP = 16
private const val LINE_GAP_DP = 12
