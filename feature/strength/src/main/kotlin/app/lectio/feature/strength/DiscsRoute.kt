package app.lectio.feature.strength

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.SurfaceRequest
import androidx.compose.runtime.Composable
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

/**
 * Entrada de navegación de los discos, sus colores y el peso corporal (destino `StrengthDiscs`; fase 12, capa E,
 * G768). Cuelga de Fuerza, y atrás ([onBack]) vuelve a ella. Aquí vive lo que necesita una actividad:
 *
 * - **El permiso de la cámara**, que se pide **al tocar «Fotografiar»** y no al entrar —esta pantalla se abre también
 *   para apuntar el peso, que no la necesita—, y se vuelve a mirar al reanudar, como en Fuerza. Y como en Fuerza, que
 *   Android ya no pregunta se dice solo cuando la petición lo demuestra ([afterRequest], L6-5).
 * - **El encuadre**, que pinta `CameraXViewfinder` entero en su caja (`ContentScale.Fit`), como en Fuerza: el recuadro
 *   del color se dibuja sobre el fotograma tal como se ve, y con la proporción que da la cámara.
 *
 * **Atrás deshace primero lo abierto**: «Fotografiar» o «Editar», y si no hay nada abierto, sale.
 */
@Composable
fun DiscsRoute(
    onBack: () -> Unit,
    viewModel: DiscsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val request by viewModel.viewfinderRequest.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var access by remember { mutableStateOf(cameraAccess(context)) }
    var rationaleBefore by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        access = afterRequest(granted, before = rationaleBefore, after = cameraRationale(context))
        viewModel.onCameraAccess(access)
    }
    val requestCamera = {
        rationaleBefore = cameraRationale(context)
        launchOrIgnore { askCamera.launch(Manifest.permission.CAMERA) }
    }
    LifecycleResumeEffect(viewModel) {
        access = keeping(access, cameraAccess(context))
        viewModel.onCameraAccess(access)
        viewModel.onResume()
        onPauseOrDispose { viewModel.onPause() }
    }
    val back = {
        val undo = state.undo
        if (undo != null) viewModel.onIntent(undo) else onBack()
    }
    BackHandler(enabled = state.undo != null) { back() }

    DiscsScreen(
        state = state,
        onIntent = { intent ->
            when (intent) {
                DiscsIntent.Back -> back()
                DiscsIntent.AllowCamera -> requestCamera()
                DiscsIntent.OpenAppSettings -> openAppSettings(context)
                is DiscsIntent.TakePhoto -> {
                    viewModel.onIntent(intent)
                    // sin el permiso, se pide aquí; si Android ya no pregunta, la pantalla dice dónde se da
                    if (access in ASKABLE) requestCamera()
                }
                else -> viewModel.onIntent(intent)
            }
        },
        viewfinder = { modifier ->
            request?.let { surface ->
                CameraXViewfinder(surfaceRequest = surface, modifier = modifier, contentScale = ContentScale.Fit)
            }
        },
        frameAspect = frameAspectOf(request),
    )
}

/** Con qué acceso «Fotografiar» pide el permiso: con los que Android todavía pregunta. */
private val ASKABLE = setOf(CameraAccess.UNKNOWN, CameraAccess.DENIED)

/** La proporción del fotograma que da la cámara, lado corto entre lado largo; null mientras no hay encuadre. */
private fun frameAspectOf(request: SurfaceRequest?): Float? =
    request?.resolution?.let { minOf(it.width, it.height).toFloat() / maxOf(it.width, it.height) }
