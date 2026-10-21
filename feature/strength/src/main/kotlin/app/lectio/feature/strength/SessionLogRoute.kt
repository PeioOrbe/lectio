package app.lectio.feature.strength

import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File

/**
 * Entrada de navegación del registro de una sesión (destino `StrengthSessionLog(sessionId)`; fase 12, capa E, G825).
 * [sessionId] llega como argumento, como en `RecordingRoute`. Cuelga de Fuerza o de «Todas las sesiones», y atrás
 * ([onBack]) vuelve a la que lo abrió.
 *
 * **Atrás deshace primero lo abierto**: con un clip, lo cierra —y el clip se borra de la tableta—; con «Corregir esta
 * serie», da un paso atrás, como en el descanso; contestando las preguntas que quedan, cierra «Otra» si está abierto y
 * si no, vuelve al registro; y si no hay nada abierto, sale. Lo mismo el «Atrás» de la barra.
 *
 * El clip lo pinta un `VideoView` sobre el fichero de la caché ([ClipPlayer]): el MP4 lleva su giro en la cabecera, y
 * el reproductor del sistema lo enseña de pie.
 */
@Composable
fun SessionLogRoute(
    sessionId: String,
    onBack: () -> Unit,
    viewModel: SessionLogViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(sessionId) { viewModel.bind(sessionId) }
    val opened = state.clip is ClipState.Showing || state.question != null || state.doubt != null
    val back = {
        when {
            state.clip is ClipState.Showing -> viewModel.onIntent(LogIntent.CloseClip)
            state.question != null -> viewModel.onIntent(LogIntent.Ask(QuestionIntent.Back))
            state.doubt?.picker != null -> viewModel.onIntent(LogIntent.Ask(QuestionIntent.Back))
            state.doubt != null -> viewModel.onIntent(LogIntent.StopAnswering)
            else -> onBack()
        }
    }
    BackHandler(enabled = opened) { back() }
    SessionLogScreen(
        state = state,
        onIntent = { intent -> if (intent == LogIntent.Back) back() else viewModel.onIntent(intent) },
        player = { file, modifier -> ClipPlayer(file, modifier) },
    )
}

/**
 * El clip de una serie, con los controles del sistema, empezando en cuanto está listo. Al salir de la composición se
 * para: el fichero lo borra el ViewModel, que es su dueño.
 */
@Composable
private fun ClipPlayer(
    file: File,
    modifier: Modifier,
) {
    AndroidView(
        factory = { context ->
            VideoView(context).apply {
                setMediaController(MediaController(context).also { it.setAnchorView(this) })
                setOnPreparedListener { player -> player.start() }
                setVideoPath(file.absolutePath)
            }
        },
        onRelease = { it.stopPlayback() },
        modifier = modifier,
    )
}
