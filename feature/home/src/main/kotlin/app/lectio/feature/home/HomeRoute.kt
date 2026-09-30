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
 * con plan, a su anfitrión ([onResumePlan], docs/02 §4), que sigue por su primer paso
 * pendiente. **Ningún callback lleva valor por defecto**: uno sin conectar no hace nada y no se nota, que
 * es lo que pasó con el puente de pantallas de relleno de la oleada 3 (`NavHostWiringTest`).
 *
 * «Seguir leyendo» también tiene dos (fase 9): en un texto propio lee **de corrido**
 * ([onReadContinuously]), y el lector elige el trozo y la palabra por el marcador, así que no se le pasa
 * ningún trozo; en uno curado lee el trozo que propone la tarjeta ([onReadChunk]), con su resumen y sus
 * preguntas. Y retomar una lectura libre de un texto propio sigue encadenando: [onResumeSession] lleva
 * `continuous` para que el lector, después de terminar el trozo retomado, pase al siguiente. Sin valor
 * por defecto, [onReadContinuously] tampoco: con uno vacío, «Seguir» en un libro propio no haría nada.
 *
 * [onOpenStats] es la entrada al panel de docs/07 §8.1–8.3 desde la barra superior (decidido el
 * 26-09-2026). Sin ella, el único `navigate(Stats)` de la app estaba en el resumen de una sesión cerrada,
 * así que el panel existía y no había cómo abrirlo hasta terminar una sesión entera: recién instalada la
 * app, nunca. `ReachableDestinationsTest` no lo veía porque alguien sí navegaba a él; lo que no comprueba
 * es que se pueda llegar **cuando quieres**.
 *
 * [onOpenExperiments] es la **única** entrada a la lista de experimentos (docs/08 §2–§3, fase 8), y está
 * aquí por lo mismo: es un destino de primer nivel de docs/02 §4, y llevaba registrado desde la fase 0
 * sobre una pantalla vacía. Colgarlo de otra pantalla lo dejaría alcanzable y no usable.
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
    onReadContinuously: (textId: String) -> Unit,
    onResumeSession: (sessionId: String, textId: String, continuous: Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onResumePlan: (sessionId: String) -> Unit,
    onOpenDrills: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenExperiments: () -> Unit,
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
            HomeIntent.ContinueReading -> state.continueReading?.let {
                if (it.continuous) onReadContinuously(it.textId) else onReadChunk(it.textId, it.segmentId)
            }
            HomeIntent.Resume -> state.resume?.let { onResumeSession(it.sessionId, it.textId, it.continuous) }
            HomeIntent.ResumePlan -> state.resumePlan?.let { onResumePlan(it.sessionId) }
            HomeIntent.OpenDrills -> onOpenDrills()
            HomeIntent.OpenStats -> onOpenStats()
            HomeIntent.OpenExperiments -> onOpenExperiments()
            HomeIntent.OpenSettings -> onOpenSettings()
        }
    }
}
