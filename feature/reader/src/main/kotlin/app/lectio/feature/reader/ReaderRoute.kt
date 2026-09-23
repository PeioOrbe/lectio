package app.lectio.feature.reader

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.unit.IntSize
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.designsystem.theme.LocalReaderColors
import app.lectio.core.designsystem.theme.colors
import app.lectio.core.model.ReaderTheme
import app.lectio.core.ui.presentation.PresentationWindowEffects
import app.lectio.core.ui.presentation.deviceContext
import app.lectio.domain.ReadingMaterial
import app.lectio.feature.reader.block.BlockCompiler
import app.lectio.feature.reader.block.Presented
import app.lectio.feature.reader.components.readerGeometry
import app.lectio.feature.reader.components.readerTextStyle
import app.lectio.feature.reader.components.textBounds
import app.lectio.feature.reader.paged.PageCompiler
import app.lectio.feature.reader.paged.pageGeometry
import app.lectio.feature.reader.paged.pagedTextStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Entrada de navegación del lector sobre un texto de la biblioteca. [segmentId] es el trozo que se
 * lee (docs/05 §5); sin él, el primero del texto. Con [sessionId] retoma una sesión abierta
 * (docs/10 §103d) y el trozo es el que aquella sesión guardó.
 *
 * [onReadChunk] abre el **siguiente** trozo del mismo texto desde el resumen (§70d): siempre otro
 * [segmentId], nunca el que ya está abierto, que el lector repite por dentro sin navegar. La
 * devolución de llamada tiene que crear una entrada nueva del lector —lo natural es sustituir esta,
 * con `popUpTo(<ruta del lector>) { inclusive = true }` y sin `launchSingleTop`—: reutilizar la
 * entrada conservaría este ViewModel, que ya está arrancado, y el trozo nuevo no llegaría a leerse.
 *
 * Con [levelId] la lectura es una sesión del programa de niveles (docs/07 §6, fase 5): modo 5 con la
 * presentación del nivel, y al terminar va derecha al cuestionario por [onMeasure], sin resumen.
 */
@Composable
fun ReaderRoute(
    textId: String,
    segmentId: String?,
    sessionId: String?,
    /** El modo 5 (docs/07 §2.3) en vez del RSVP; al retomar una sesión manda la sesión. */
    guided: Boolean,
    onExit: () -> Unit,
    onOpenSettings: () -> Unit,
    onReadChunk: (textId: String, segmentId: String, guided: Boolean) -> Unit,
    onMeasure: (sessionId: String) -> Unit,
    /** El nivel que planificó la sesión (`PlanProgramSession`); null en una lectura libre. */
    levelId: Int? = null,
    viewModel: ReaderViewModel = hiltViewModel(),
) {
    LaunchedEffect(textId, segmentId, sessionId, guided, levelId) {
        viewModel.start(textId, segmentId, sessionId, guided, levelId)
    }
    ReaderHost(viewModel, onExit, onOpenSettings, onReadChunk, onMeasure)
}

/**
 * El bloque de calibración de docs/08 §7 por el mismo camino que una lectura: medir, compilar y
 * presentar con `withFrameNanos`. No hay sesión; el informe va a logcat con la etiqueta
 * `LectioTiming` (`docs/timing-verification.md`).
 */
@Composable
fun CalibrationRoute(
    onExit: () -> Unit,
    viewModel: ReaderViewModel = hiltViewModel(),
) {
    LaunchedEffect(viewModel) { viewModel.startCalibration() }
    // no hay texto ni trozos: la calibración no pide nunca otro trozo
    ReaderHost(viewModel, onExit, onOpenSettings = onExit, onReadChunk = { _, _, _ -> }, onMeasure = {})
}

/**
 * Además del ViewModel, resuelve lo que solo la interfaz sabe: el tamaño real de la pantalla
 * para medir el texto, el dispositivo (modelo, refresco, ahorro de batería), y las obligaciones
 * de docs/02 §2.3: pantalla encendida, modo inmersivo y el modo de pantalla más alto durante el
 * bloque (hueco G8), que hace `PresentationWindowEffects` de `:core:ui`.
 */
@Composable
private fun ReaderHost(
    viewModel: ReaderViewModel,
    onExit: () -> Unit,
    onOpenSettings: () -> Unit,
    onReadChunk: (textId: String, segmentId: String, guided: Boolean) -> Unit,
    onMeasure: (sessionId: String) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val material by viewModel.material.collectAsStateWithLifecycle()
    val guided by viewModel.guided.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                ReaderEvent.Exit -> onExit()
                is ReaderEvent.ReadChunk -> onReadChunk(event.textId, event.segmentId, event.guided)
                is ReaderEvent.Measure -> onMeasure(event.sessionId)
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { viewModel.onIntent(ReaderIntent.WentToBackground) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onIntent(ReaderIntent.CameToForeground) }
    PresentationWindowEffects()

    val theme = (state as? ReaderUiState.Reading)?.theme ?: material?.snapshot?.readerTheme ?: ReaderTheme.DARK
    LectioTheme(darkTheme = theme == ReaderTheme.DARK || theme == ReaderTheme.HIGH_CONTRAST, dynamicColor = false) {
        CompositionLocalProvider(LocalReaderColors provides theme.colors()) {
            ReaderDensity {
                val m = material
                if (state == ReaderUiState.Loading && m != null) {
                    MeasureAndCompile(m, guided) { compiled ->
                        viewModel.onCompiled(compiled, deviceContext(context), animationsDisabled(context))
                    }
                } else {
                    ReaderScreen(state, viewModel::onIntent, onOpenSettings)
                }
            }
        }
    }
}

/**
 * Mide el texto entero con la geometría real y en `Dispatchers.Default` (docs/02 §5); mientras,
 * la pantalla es el fondo del lector y nada más.
 */
@Composable
private fun MeasureAndCompile(
    material: ReadingMaterial,
    guided: Boolean,
    onCompiled: (Presented) -> Unit,
) {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val density = LocalDensity.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    Box(
        Modifier
            .fillMaxSize()
            .background(LocalReaderColors.current.background)
            .onSizeChanged { size = it },
    )
    LaunchedEffect(material, size, guided) {
        if (size == IntSize.Zero) return@LaunchedEffect
        val snapshot = material.snapshot
        if (guided) {
            // modo 5: la página, a la anchura de la columna y con la letra de la lectura convencional
            val page = pageGeometry(size.width.toFloat(), size.height.toFloat(), density, snapshot.horizontalMarginDp)
            val compiler = PageCompiler(measurer, pagedTextStyle(), page)
            onCompiled(withContext(Dispatchers.Default) { compiler.compile(material) })
            return@LaunchedEffect
        }
        val geometry =
            readerGeometry(
                size.width.toFloat(),
                size.height.toFloat(),
                density,
                snapshot.orpEnabled,
                snapshot.horizontalMarginDp,
            )
        val (left, right) = textBounds(size.width.toFloat(), density, snapshot.horizontalMarginDp)
        val compiler = BlockCompiler(measurer, readerTextStyle(snapshot), left, right, geometry.anchorX)
        val compiled = withContext(Dispatchers.Default) { compiler.compile(material) }
        onCompiled(compiled)
    }
}

/** Con las animaciones desactivadas en Opciones de desarrollador, la medición puede verse afectada (docs/02 §2.3). */
private fun animationsDisabled(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
