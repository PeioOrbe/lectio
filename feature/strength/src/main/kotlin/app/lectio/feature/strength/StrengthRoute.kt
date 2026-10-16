package app.lectio.feature.strength

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.compose.CameraXViewfinder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectio.core.ui.presentation.deviceContext

/**
 * Entrada de navegación de la sección de la fuerza (destino `Strength`; fase 12, G750; contrato de la capa B §6.1).
 * Aquí vive lo que necesita una actividad y el ViewModel no tiene:
 *
 * - **El permiso de la cámara**, que se pide **al entrar** —una vez por entrada: `asked` sobrevive a la recomposición y
 *   a volver de «El PC»— y se vuelve a mirar al reanudar, porque volver de los ajustes del sistema puede haberlo dado
 *   sin que nadie avise. Sin él, la pantalla lo dice y no graba.
 * - **El dispositivo con que empieza la sesión**, leído al tocar «Grabar» (`deviceContext`, como la lectura): el
 *   modelo y la versión de la app que la sesión guarda son los de ese momento (contrato §1).
 * - **El encuadre**, que pinta `CameraXViewfinder` con el `SurfaceRequest` del controlador de la cámara, ajustado
 *   **entero** a su caja (`ContentScale.Fit`) y no recortado: lo que se ve es todo lo que se graba, y es lo que hay que
 *   mirar para colocar el trípode.
 *
 * **Atrás espera mientras se empieza** ([StrengthUiState.starting], unos segundos como mucho: la cámara y el directo,
 * `StrengthRecorder.OPEN_WAIT_MILLIS`): salir a mitad dejaría una grabación en marcha sin pantalla delante. No se
 * perdería —esta pantalla, al volver, va a ella—, pero se habría empezado algo que se quería dejar.
 *
 * Al empezar, o al volver con una grabación en curso, [onRecording] lleva a «Grabando».
 */
@Composable
fun StrengthRoute(
    onBack: () -> Unit,
    onOpenPairing: () -> Unit,
    onRecording: (sessionId: String) -> Unit,
    viewModel: StrengthViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val recording by viewModel.recordingSession.collectAsStateWithLifecycle()
    val request by viewModel.viewfinderRequest.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var access by remember { mutableStateOf(cameraAccess(context)) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        access = if (granted) CameraAccess.GRANTED else deniedAccess(context)
        viewModel.onCameraAccess(access)
    }
    LaunchedEffect(Unit) {
        viewModel.onCameraAccess(access)
        if (access != CameraAccess.GRANTED && !asked) {
            asked = true
            launchOrIgnore { askCamera.launch(Manifest.permission.CAMERA) }
        }
    }
    LifecycleResumeEffect(viewModel) {
        access = keeping(access, cameraAccess(context))
        viewModel.onCameraAccess(access)
        viewModel.onResume()
        onPauseOrDispose { viewModel.onPause() }
    }
    LaunchedEffect(recording) {
        recording?.let { sessionId ->
            viewModel.onRecordingHandled()
            onRecording(sessionId)
        }
    }
    BackHandler(enabled = state.starting) {
        // se está empezando: ver el KDoc
    }

    StrengthScreen(
        state = state,
        onIntent = { intent ->
            when (intent) {
                StrengthIntent.Back -> if (!state.starting) onBack()
                StrengthIntent.Record -> viewModel.start(deviceContext(context))
                StrengthIntent.AllowCamera -> launchOrIgnore { askCamera.launch(Manifest.permission.CAMERA) }
                StrengthIntent.OpenAppSettings -> openAppSettings(context)
                StrengthIntent.OpenPairing -> if (!state.starting) onOpenPairing()
                StrengthIntent.RetryPc, StrengthIntent.RetryViewfinder -> viewModel.onIntent(intent)
            }
        },
        viewfinder = { modifier ->
            request?.let { surface ->
                CameraXViewfinder(surfaceRequest = surface, modifier = modifier, contentScale = ContentScale.Fit)
            }
        },
    )
}
