package app.lectio.feature.strength

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Entrada de navegación de la grabación (destino `StrengthRecording(sessionId)`; fase 12, G750; contrato de la capa B
 * §6.1). [sessionId] llega de la ruta como argumento, no por el `SavedStateHandle`: así renombrarlo no compila en vez
 * de dejar la pantalla sin saber qué sesión mirar.
 *
 * - **Atrás no para nada** (`BackHandler`): dice cómo se para. Una sesión de 45 minutos no se puede cortar por un toque
 *   sin querer en el gesto de atrás, con el usuario a dos metros de la tableta.
 * - **La pantalla se queda encendida** (`FLAG_KEEP_SCREEN_ON`) mientras esta pantalla está compuesta: es lo que se ve
 *   desde el rack. El aspecto de las barras del sistema sigue siendo el del tema de la app, como en el lector
 *   (`SystemBars.kt`, en :app).
 * - Al acabar, [onEnded] lleva a «Sesión terminada», que **sustituye** a esta: atrás desde allí vuelve a Fuerza y no a
 *   una grabación que ya no graba.
 */
@Composable
fun RecordingRoute(
    sessionId: String,
    onEnded: (sessionId: String) -> Unit,
    viewModel: RecordingViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val ended by viewModel.ended.collectAsStateWithLifecycle()
    LaunchedEffect(sessionId) { viewModel.bind(sessionId) }
    LaunchedEffect(ended) {
        ended?.let { id ->
            viewModel.onEndedHandled()
            onEnded(id)
        }
    }
    BackHandler { viewModel.onIntent(RecordingIntent.Back) }
    KeepScreenOn()
    RecordingScreen(state, viewModel::onIntent)
}

/** `FLAG_KEEP_SCREEN_ON` en la ventana mientras se compone; sin actividad —una vista previa— no hace nada. */
@Composable
private fun KeepScreenOn() {
    val activity = LocalActivity.current
    DisposableEffect(activity) {
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
}
