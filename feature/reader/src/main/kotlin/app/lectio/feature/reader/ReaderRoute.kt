package app.lectio.feature.reader

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.designsystem.theme.LocalReaderColors
import app.lectio.core.designsystem.theme.colors
import app.lectio.core.model.ReaderTheme
import app.lectio.domain.DeviceContext
import app.lectio.domain.ReadingMaterial
import app.lectio.feature.reader.block.BlockCompiler
import app.lectio.feature.reader.block.CompiledBlock
import app.lectio.feature.reader.components.readerGeometry
import app.lectio.feature.reader.components.readerTextStyle
import app.lectio.feature.reader.components.textBounds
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
 */
@Composable
fun ReaderRoute(
    textId: String,
    segmentId: String?,
    sessionId: String?,
    onExit: () -> Unit,
    onOpenSettings: () -> Unit,
    onReadChunk: (textId: String, segmentId: String) -> Unit,
    onMeasure: (sessionId: String) -> Unit,
    viewModel: ReaderViewModel = hiltViewModel(),
) {
    LaunchedEffect(textId, segmentId, sessionId) { viewModel.start(textId, segmentId, sessionId) }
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
    ReaderHost(viewModel, onExit, onOpenSettings = onExit, onReadChunk = { _, _ -> }, onMeasure = {})
}

/**
 * Además del ViewModel, resuelve lo que solo la interfaz sabe: el tamaño real de la pantalla
 * para medir el texto, el dispositivo (modelo, refresco, ahorro de batería), y las obligaciones
 * de docs/02 §2.3: pantalla encendida, modo inmersivo y el modo de pantalla más alto durante el
 * bloque (hueco G8).
 */
@Composable
private fun ReaderHost(
    viewModel: ReaderViewModel,
    onExit: () -> Unit,
    onOpenSettings: () -> Unit,
    onReadChunk: (textId: String, segmentId: String) -> Unit,
    onMeasure: (sessionId: String) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val material by viewModel.material.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                ReaderEvent.Exit -> onExit()
                is ReaderEvent.ReadChunk -> onReadChunk(event.textId, event.segmentId)
                is ReaderEvent.Measure -> onMeasure(event.sessionId)
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { viewModel.onIntent(ReaderIntent.WentToBackground) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onIntent(ReaderIntent.CameToForeground) }
    ReaderWindowEffects()

    val theme = (state as? ReaderUiState.Reading)?.theme ?: material?.snapshot?.readerTheme ?: ReaderTheme.DARK
    LectioTheme(darkTheme = theme == ReaderTheme.DARK || theme == ReaderTheme.HIGH_CONTRAST, dynamicColor = false) {
        CompositionLocalProvider(LocalReaderColors provides theme.colors()) {
            val m = material
            if (state == ReaderUiState.Loading && m != null) {
                MeasureAndCompile(m) { compiled ->
                    viewModel.onCompiled(compiled, deviceContext(context), animationsDisabled(context))
                }
            } else {
                ReaderScreen(state, viewModel::onIntent, onOpenSettings)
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
    onCompiled: (CompiledBlock) -> Unit,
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
    LaunchedEffect(material, size) {
        if (size == IntSize.Zero) return@LaunchedEffect
        val snapshot = material.snapshot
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

/** Pantalla encendida, barras ocultas y el modo de pantalla de mayor refresco mientras dure el lector. */
@Composable
private fun ReaderWindowEffects() {
    val activity = LocalActivity.current
    val view = LocalView.current
    DisposableEffect(activity, view) {
        val window = activity?.window ?: return@DisposableEffect onDispose {}
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val insets = WindowCompat.getInsetsController(window, view)
        insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets.hide(WindowInsetsCompat.Type.systemBars())
        val previousMode = window.attributes.preferredDisplayModeId
        window.attributes = window.attributes.also { it.preferredDisplayModeId = highestRefreshMode(activity) }
        onDispose {
            window.attributes = window.attributes.also { it.preferredDisplayModeId = previousMode }
            insets.show(WindowInsetsCompat.Type.systemBars())
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}

/** El modo con más refresco entre los de la misma resolución que el actual; 0 si no hay otro. */
private fun highestRefreshMode(context: Context): Int {
    val display = ContextCompat.getDisplayOrDefault(context)
    val current = display.mode
    return display.supportedModes
        .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
        .maxByOrNull { it.refreshRate }
        ?.takeIf { it.refreshRate > current.refreshRate }
        ?.modeId ?: 0
}

/**
 * El dispositivo tal como está ahora (docs/03 §2.3). Lo comparten el lector y el modo 1: los dos
 * abren sesión y las dos filas tienen que describir la misma máquina de la misma manera.
 */
internal fun deviceContext(context: Context): DeviceContext {
    val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    return DeviceContext(
        deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
        appVersionCode = PackageInfoCompat.getLongVersionCode(info).toInt(),
        displayRefreshHz = ContextCompat.getDisplayOrDefault(context).mode.refreshRate,
        powerSaveActive = power.isPowerSaveMode,
    )
}

/** Con las animaciones desactivadas en Opciones de desarrollador, la medición puede verse afectada (docs/02 §2.3). */
private fun animationsDisabled(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
