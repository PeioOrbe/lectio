package app.lectio.feature.reader.conventional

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
import androidx.compose.ui.unit.IntSize
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectio.core.model.SessionOrigin
import app.lectio.domain.ReadingMaterial
import app.lectio.feature.reader.ReaderWindowEffects
import app.lectio.feature.reader.block.PagedBlock
import app.lectio.feature.reader.deviceContext
import app.lectio.feature.reader.paged.PageCompiler
import app.lectio.feature.reader.paged.pageGeometry
import app.lectio.feature.reader.paged.pagedTextStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Entrada de navegación del modo 1. [origin] dice por qué se lee: `FREE` cuando el lector lo
 * elige, `BASELINE` cuando lo pide la línea base (docs/03 §2.3), y la sesión lo guarda, que es lo
 * que separa después lo que cuenta de lo que no. [paced] pide el marcapasos (docs/07 §2.4), que es
 * otro modo (docs/10 §54d); la línea base no lo admite.
 */
@Composable
fun ConventionalRoute(
    textId: String,
    segmentId: String?,
    origin: SessionOrigin,
    paced: Boolean,
    onExit: () -> Unit,
    onMeasure: (sessionId: String) -> Unit,
    viewModel: ConventionalViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(textId, segmentId, origin, paced) { viewModel.start(textId, segmentId, origin, paced) }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                ConventionalEvent.Exit -> onExit()
                is ConventionalEvent.Measure -> onMeasure(event.sessionId)
            }
        }
    }
    // pantalla encendida y barras ocultas, como en el lector: aquí también se mide un tiempo
    ReaderWindowEffects()
    when (val s = state) {
        is ConventionalUiState.Measuring -> MeasurePages(s.material) { block ->
            viewModel.onMeasured(block, deviceContext(context))
        }
        else -> ConventionalScreen(state = state, onIntent = viewModel::onIntent)
    }
}

/**
 * Maqueta el texto en páginas con el tamaño real de la pantalla, fuera del hilo de interfaz (docs/02
 * §5). Con la misma geometría y la misma letra que el modo 5.
 */
@Composable
private fun MeasurePages(
    material: ReadingMaterial,
    onMeasured: (PagedBlock) -> Unit,
) {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val density = LocalDensity.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    Box(Modifier.fillMaxSize().onSizeChanged { size = it })
    LaunchedEffect(material, size) {
        if (size == IntSize.Zero) return@LaunchedEffect
        val page =
            pageGeometry(size.width.toFloat(), size.height.toFloat(), density, material.snapshot.horizontalMarginDp)
        val compiler = PageCompiler(measurer, pagedTextStyle(), page)
        onMeasured(withContext(Dispatchers.Default) { compiler.compile(material) })
    }
}
