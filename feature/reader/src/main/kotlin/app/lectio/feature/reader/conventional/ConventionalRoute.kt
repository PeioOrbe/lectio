package app.lectio.feature.reader.conventional

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectio.core.model.SessionOrigin
import app.lectio.feature.reader.deviceContext

/**
 * Entrada de navegación del modo 1. [origin] dice por qué se lee: `FREE` cuando el lector lo
 * elige, `BASELINE` cuando lo pide la línea base (docs/03 §2.3), y la sesión lo guarda, que es lo
 * que separa después lo que cuenta de lo que no.
 */
@Composable
fun ConventionalRoute(
    textId: String,
    segmentId: String?,
    origin: SessionOrigin,
    onExit: () -> Unit,
    onMeasure: (sessionId: String) -> Unit,
    viewModel: ConventionalViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(textId, segmentId, origin) {
        viewModel.start(textId, segmentId, deviceContext(context), origin)
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                ConventionalEvent.Exit -> onExit()
                is ConventionalEvent.Measure -> onMeasure(event.sessionId)
            }
        }
    }
    ConventionalScreen(state = state, onIntent = viewModel::onIntent)
}
