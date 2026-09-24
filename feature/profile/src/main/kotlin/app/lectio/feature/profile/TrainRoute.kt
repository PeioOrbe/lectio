package app.lectio.feature.profile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectio.core.ui.presentation.deviceContext

/**
 * Entrada de navegación de «Entrenar» (destino `Train`, docs/02 §4). «Empezar» escribe la sesión con
 * todos sus pasos y [onStartSession] recibe su id: la navegación va al anfitrión de la sesión
 * (`TrainingSession(sessionId)`, docs/fase-6-diseno.md §4), que lleva paso a paso. El plan se vuelve a
 * pedir cada vez que la pantalla pasa a primer plano, que es cuando se vuelve de una sesión.
 *
 * En `RESUMED` y no al componerse, como el inicio (KDoc de `HomeViewModel`): pedir el plan pasa por
 * `SuggestedStart`, que barre las sesiones pendientes. Con una sesión apilada encima de «Entrenar», la
 * vista previa del atrás predictivo compone «Entrenar» sin pasar de `STARTED`: un barrido lanzado
 * entonces aplicaría sin comprensión ni fatiga la sesión cuyo cierre sigue abierto, y para siempre, si el
 * gesto se cancela.
 *
 * El dispositivo con que empieza la sesión se lee al tocar «Empezar» (`deviceContext`, como el lector y
 * los ejercicios): el ahorro de batería de ese momento es el que la deja fuera del análisis.
 */
@Composable
fun TrainRoute(
    onStartSession: (sessionId: String) -> Unit,
    onOpenLibrary: () -> Unit,
    onImportFile: () -> Unit,
    onBack: () -> Unit,
    viewModel: TrainViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val started by viewModel.startedSession.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose { }
    }
    LaunchedEffect(started) {
        started?.let { sessionId ->
            viewModel.onStartHandled()
            onStartSession(sessionId)
        }
    }
    TrainScreen(state) { intent ->
        when (intent) {
            TrainIntent.Start -> viewModel.start(deviceContext(context))
            TrainIntent.OpenLibrary -> onOpenLibrary()
            TrainIntent.ImportFile -> onImportFile()
            TrainIntent.Back -> onBack()
            is TrainIntent.Choose -> viewModel.onIntent(intent)
        }
    }
}

/**
 * La firma de «Entrenar» de la fase 5, que abría el lector con el texto del nivel. **Es un puente**
 * mientras la navegación (`LectioNavHost`, de la tarea E2 de la oleada 3) no llame a la de
 * `onStartSession`: sin él, `:app` no compila en esta rama. «Empezar» escribe la sesión igual, pero no
 * va a ninguna parte, porque el anfitrión de la sesión todavía no existe aquí. Se borra al integrar.
 */
@Deprecated("La sesión con plan se abre por su anfitrión: usa la de onStartSession")
@Composable
fun TrainRoute(
    @Suppress("UNUSED_PARAMETER") onStart: (textId: String, segmentId: String?, levelId: Int) -> Unit,
    onOpenLibrary: () -> Unit,
    onImportFile: () -> Unit,
    onBack: () -> Unit,
    viewModel: TrainViewModel = hiltViewModel(),
) {
    TrainRoute(
        onStartSession = {},
        onOpenLibrary = onOpenLibrary,
        onImportFile = onImportFile,
        onBack = onBack,
        viewModel = viewModel,
    )
}
