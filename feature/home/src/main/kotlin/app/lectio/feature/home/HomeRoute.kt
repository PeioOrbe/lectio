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
 * La tarjeta de seguir hace lo mismo que la ficha (G652, G658): «Seguir leyendo» abre las **páginas** del
 * libro ([onReadInPages]) y «Entrenar», el RSVP **de corrido** ([onReadContinuously]). Los dos aterrizan en el
 * marcador del libro, así que no se le pasa ningún trozo a ninguno. La tarjeta solo es de textos propios, y con
 * ella se fue el «Seguir» trozo a trozo de un curado, que volvía a leer desde la palabra 0 una primera lectura
 * ya gastada. Y retomar una lectura libre de un texto propio sigue encadenando: [onResumeSession] lleva
 * `continuous` para que el lector, después de terminar el trozo retomado, pase al siguiente. Sin valor por
 * defecto ninguno de los dos: con uno vacío, el botón de la tarjeta no haría nada.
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
    onReadInPages: (textId: String) -> Unit,
    onReadContinuously: (textId: String) -> Unit,
    onResumeSession: (sessionId: String, textId: String, continuous: Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onResumePlan: (sessionId: String) -> Unit,
    onOpenDrills: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenExperiments: () -> Unit,
    onOpenStrength: () -> Unit,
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
            HomeIntent.ContinueReading -> state.continueReading?.let { onReadInPages(it.textId) }
            HomeIntent.TrainContinuing -> state.continueReading?.let { onReadContinuously(it.textId) }
            HomeIntent.Resume -> state.resume?.let { onResumeSession(it.sessionId, it.textId, it.continuous) }
            HomeIntent.ResumePlan -> state.resumePlan?.let { onResumePlan(it.sessionId) }
            HomeIntent.OpenDrills -> onOpenDrills()
            HomeIntent.OpenStats -> onOpenStats()
            HomeIntent.OpenExperiments -> onOpenExperiments()
            HomeIntent.OpenStrength -> onOpenStrength()
            HomeIntent.OpenSettings -> onOpenSettings()
        }
    }
}
