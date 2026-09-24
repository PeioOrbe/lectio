package app.lectio.feature.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Entrada de navegación: recoge el ViewModel y traduce los intents en navegación. Tocar un texto
 * abre su ficha en la biblioteca ([onOpenText]) y no el lector: desde la fase 2 se lee por trozos y
 * es la ficha la que dice por cuál (docs/05 §5, docs/10 §70d).
 *
 * Retomar tiene dos salidas: una lectura de un texto vuelve al lector ([onResumeSession]) y una sesión
 * con plan, a su anfitrión ([onResumePlan], docs/fase-6-diseno.md §4), que sigue por su primer paso
 * pendiente. **Ningún callback lleva valor por defecto**: uno sin conectar no hace nada y no se nota, que
 * es lo que pasó con el puente de pantallas de relleno de la oleada 3 (`NavHostWiringTest`).
 */
@Suppress("CyclomaticComplexMethod") // un caso por intent, sin lógica anidada
@Composable
fun HomeRoute(
    onTrain: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenLibrary: () -> Unit,
    onImportFile: () -> Unit,
    onPasteText: () -> Unit,
    onOpenText: (textId: String) -> Unit,
    onReadChunk: (textId: String, segmentId: String) -> Unit,
    onResumeSession: (sessionId: String, textId: String) -> Unit,
    onOpenSettings: () -> Unit,
    onResumePlan: (sessionId: String) -> Unit,
    onOpenDrills: () -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // En RESUMED y no al componerse: la vista previa del atrás predictivo compone el inicio sin pasar
    // de STARTED, y el barrido no debe correr con un cierre restaurado encima (KDoc de HomeViewModel).
    LifecycleResumeEffect(viewModel) {
        viewModel.onResumed()
        onPauseOrDispose { }
    }
    HomeScreen(state) { intent ->
        when (intent) {
            HomeIntent.Train -> onTrain()
            HomeIntent.OpenProfile -> onOpenProfile()
            HomeIntent.OpenLibrary -> onOpenLibrary()
            HomeIntent.ImportFile -> onImportFile()
            HomeIntent.PasteText -> onPasteText()
            is HomeIntent.OpenText -> onOpenText(intent.textId)
            HomeIntent.ContinueReading -> state.continueReading?.let { onReadChunk(it.textId, it.segmentId) }
            HomeIntent.Resume -> state.resume?.let { onResumeSession(it.sessionId, it.textId) }
            HomeIntent.ResumePlan -> state.resumePlan?.let { onResumePlan(it.sessionId) }
            HomeIntent.OpenDrills -> onOpenDrills()
            HomeIntent.OpenSettings -> onOpenSettings()
        }
    }
}
