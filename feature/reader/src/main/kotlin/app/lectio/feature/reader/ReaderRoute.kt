package app.lectio.feature.reader

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.background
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectio.core.designsystem.theme.LectioReaderTheme
import app.lectio.core.designsystem.theme.LocalReaderColors
import app.lectio.core.model.ReaderTheme
import app.lectio.core.ui.presentation.PresentationWindowEffects
import app.lectio.core.ui.presentation.deviceContext
import app.lectio.core.ui.presentation.screenReaderActive
import app.lectio.core.ui.reading.ReaderDensity
import app.lectio.core.ui.reading.WindowFocusEffect
import app.lectio.domain.ReadingMaterial
import app.lectio.feature.reader.block.BlockCompiler
import app.lectio.feature.reader.block.Presented
import app.lectio.feature.reader.components.readerGeometry
import app.lectio.feature.reader.components.readerTextStyle
import app.lectio.feature.reader.components.textBounds
import app.lectio.feature.reader.paged.PageCompiler
import app.lectio.feature.reader.paged.pageGeometry
import app.lectio.feature.reader.paged.pagedTextStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Entrada de navegación del lector sobre un texto de la biblioteca. [segmentId] es el trozo que se
 * lee (docs/05 §5); sin él, el primero del texto. Con [sessionId] retoma una sesión abierta
 * (docs/10 §103d) y el trozo es el que aquella sesión guardó.
 *
 * [onReadChunk] abre el **siguiente** trozo del mismo texto desde el resumen (§70d): siempre otro
 * [segmentId], nunca el que ya está abierto, que el lector repite por dentro sin navegar. La
 * devolución de llamada tiene que crear una entrada nueva del lector —lo natural es sustituir esta,
 * con `popUpTo(<ruta del lector>) { inclusive = true }` y sin `launchSingleTop`—: reutilizar la
 * entrada conservaría este ViewModel, que ya está arrancado, y el trozo nuevo no llegaría a leerse.
 *
 * Con [levelId] la lectura es una sesión del programa de niveles (docs/07 §6, fase 5): modo 5 con la
 * presentación del nivel, y al terminar va derecha al cuestionario por [onMeasure], sin resumen.
 *
 * Con [stepIndex] (y [sessionId]) se lee **ese paso** de una sesión con plan (docs/02 §4):
 * el texto, el trozo, el modo y la configuración salen del paso, así que [textId], [segmentId], [guided]
 * y [levelId] no cuentan. Al terminar el texto el paso queda cerrado y la sesión abierta, y se llama a
 * [onStepDone] —ni resumen, ni trozo siguiente, ni cuestionario, que son otros pasos—. Salir, confirmado,
 * cierra la sesión entera como incompleta y llama a [onExit], que tiene que llevar al inicio.
 *
 * Con [continuous] se pide **leer de corrido** (fase 9): al acabar un trozo empieza el siguiente dentro de
 * este mismo lector, sin navegar, sin resumen y sin preguntas, cada trozo en su propia sesión. Es una
 * petición y la decide el lector (`ContinuousReading.applies`): un texto curado, una sesión del programa
 * con [levelId] o un paso se leen como siempre. De corrido el trozo lo elige el marcador del libro, así que
 * [segmentId] no cuenta; con [sessionId] se retoma esa sesión y se sigue encadenando después. Parar pasa
 * por el diálogo «¿Parar aquí?» y enseña el resumen de la tanda sin salir del lector, y al llegar al final
 * del libro ese resumen puede ofrecer el cuestionario del libro, que se abre con [onOpenBookQuiz] sin
 * capítulo. Al parar y al final, puede ofrecer también el del último capítulo que la tanda dejó leído entero
 * (fase 11, G609), que se abre con [onOpenBookQuiz] y ese capítulo. Lo natural es que los dos **sustituyan**
 * al lector (`popUpTo(<ruta del lector>) { inclusive = true }`), como el cuestionario de un trozo, para que
 * atrás no vuelva a un lector cuya tanda ya está cerrada, y con `launchSingleTop`: el lector pide uno solo.
 *
 * Con [startWord] (fase 11, «Entrenar desde aquí» en el lector en páginas) y [continuous], la tanda empieza
 * en el trozo [segmentId] y en esa palabra, contada desde 0 dentro del trozo, y no en el marcador. Una entrada
 * que el sistema restaura tras matar el proceso no la vuelve a usar: retoma la sesión que abrió, en su palabra
 * o, si murió sin guardar ninguna, en la que empezó, que el lector apuntó al abrirla.
 *
 * [onStoppedAt] recibe dónde se quedó una tanda de corrido —al pararla, al llegar al final del libro o al no
 * saber qué trozo sigue—: el trozo y la palabra. No navega: el lector sigue en pantalla con el resumen de la
 * tanda. Lo natural es apuntarlo en la entrada de debajo solo si es el lector en páginas, y no hacer nada si
 * no lo es. [onNewSitting] dice que lo apuntado ya no vale: desde ese resumen, «Seguir leyendo» empieza otra
 * tanda en el mismo lector (D15). Lo natural es quitarlo de la entrada de debajo, para que salir sin parar la
 * tanda nueva no devuelva las páginas a la parada de antes.
 *
 * [onStepDone], [onOpenBookQuiz], [onStoppedAt] y [onNewSitting] no tienen valor por defecto, como los demás
 * destinos: un destino olvidado tiene que ser un error de compilación y no un botón que no lleva a ninguna parte
 * (docs/09 §13).
 */
@Composable
fun ReaderRoute(
    /** El texto de una lectura libre o del programa; con [stepIndex], lo dice el paso y puede ser null. */
    textId: String?,
    segmentId: String?,
    sessionId: String?,
    /** El modo 5 (docs/07 §2.3) en vez del RSVP; al retomar una sesión manda la sesión. */
    guided: Boolean,
    onExit: () -> Unit,
    onOpenSettings: () -> Unit,
    onReadChunk: (textId: String, segmentId: String, guided: Boolean) -> Unit,
    onMeasure: (sessionId: String) -> Unit,
    /** El nivel que planificó la sesión (`PlanProgramSession`); null en una lectura libre. */
    levelId: Int? = null,
    /** El paso de la sesión con plan [sessionId] que se lee; null en una lectura de un texto. */
    stepIndex: Int? = null,
    /** El paso está hecho: la navegación vuelve al anfitrión de la sesión. */
    onStepDone: (sessionId: String) -> Unit,
    /** Leer de corrido (fase 9); una petición que el lector puede no atender. */
    continuous: Boolean = false,
    /**
     * «Responder las preguntas del libro» ([chapterSegmentId] null) o «… del capítulo» (ese capítulo), del
     * resumen de la tanda de corrido.
     */
    onOpenBookQuiz: (textId: String, chapterSegmentId: String?) -> Unit,
    /** Dónde se quedó la tanda de corrido, para el lector en páginas de debajo (fase 11). */
    onStoppedAt: (segmentId: String, word: Int) -> Unit,
    /** Otra tanda en el mismo lector: lo dicho con [onStoppedAt] ya no vale (fase 11, D15). */
    onNewSitting: () -> Unit,
    /** La palabra del trozo [segmentId] por la que empieza la tanda de corrido (fase 11); null, el marcador. */
    startWord: Int? = null,
    viewModel: ReaderViewModel = hiltViewModel(),
) {
    LaunchedEffect(textId, segmentId, sessionId, guided, levelId, stepIndex, continuous, startWord) {
        viewModel.start(
            textId,
            segmentId,
            sessionId,
            guided,
            levelId,
            stepIndex,
            continuous = continuous,
            startWord = startWord,
        )
    }
    ReaderHost(
        viewModel = viewModel,
        onExit = onExit,
        onOpenSettings = onOpenSettings,
        onReadChunk = onReadChunk,
        onMeasure = onMeasure,
        onStepDone = onStepDone,
        onOpenBookQuiz = onOpenBookQuiz,
        onStoppedAt = onStoppedAt,
        onNewSitting = onNewSitting,
    )
}

/**
 * El bloque de calibración de docs/08 §7 por el mismo camino que una lectura: medir, compilar y
 * presentar con `withFrameNanos`. No hay sesión; el informe va a logcat con la etiqueta
 * `LectioTiming` (`docs/timing-verification.md`).
 */
@Composable
fun CalibrationRoute(
    onExit: () -> Unit,
    viewModel: ReaderViewModel = hiltViewModel(),
) {
    LaunchedEffect(viewModel) { viewModel.startCalibration() }
    // no hay texto ni trozos: la calibración no pide nunca otro trozo
    ReaderHost(
        viewModel = viewModel,
        onExit = onExit,
        onOpenSettings = onExit,
        onReadChunk = { _, _, _ -> },
        onMeasure = {},
        onStepDone = {},
        onOpenBookQuiz = { _, _ -> },
        // sin tanda de corrido no hay dónde se quedó, ni otra tanda que lo retire
        onStoppedAt = { _, _ -> },
        onNewSitting = {},
    )
}

/**
 * Además del ViewModel, resuelve lo que solo la interfaz sabe: el tamaño real de la pantalla
 * para medir el texto, el dispositivo (modelo, refresco, ahorro de batería), y las obligaciones
 * de docs/02 §2.3: pantalla encendida, modo inmersivo y el modo de pantalla más alto durante el
 * bloque (hueco G8), que hace `PresentationWindowEffects` de `:core:ui`.
 *
 * Y el foco de la ventana (docs/10 §104b, docs/07 §2.7): la cortina de notificaciones bajada, o una ventana
 * del sistema encima, quitan el foco sin dar `ON_PAUSE`, y sin escucharlo el lector seguiría presentando
 * palabras que nadie ve ([ReaderIntent.FocusChanged]), como ya hacen el modo 1 y los ejercicios.
 *
 * Los avisos previos los decide el ViewModel con lo que solo la interfaz sabe: el ahorro de batería, las
 * animaciones y si hay un lector de pantalla que explora al tacto ([screenReaderActive], docs/07 §10).
 *
 * El tema es el del lector con los colores del tema congelado ([LectioReaderTheme]), como en el modo 1:
 * el de la app sin color dinámico dejaba el texto de un botón relleno —«Siguiente trozo»— en el morado
 * de Material sobre el ancla, y la hoja del panel con el fondo del tema oscuro en el sepia.
 */
@Suppress("LongParameterList") // un destino de navegación por evento, cada uno con su nombre
@Composable
private fun ReaderHost(
    viewModel: ReaderViewModel,
    onExit: () -> Unit,
    onOpenSettings: () -> Unit,
    onReadChunk: (textId: String, segmentId: String, guided: Boolean) -> Unit,
    onMeasure: (sessionId: String) -> Unit,
    onStepDone: (sessionId: String) -> Unit,
    onOpenBookQuiz: (textId: String, chapterSegmentId: String?) -> Unit,
    onStoppedAt: (segmentId: String, word: Int) -> Unit,
    onNewSitting: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val material by viewModel.material.collectAsStateWithLifecycle()
    val guided by viewModel.guided.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                ReaderEvent.Exit -> onExit()
                is ReaderEvent.ReadChunk -> onReadChunk(event.textId, event.segmentId, event.guided)
                is ReaderEvent.Measure -> onMeasure(event.sessionId)
                is ReaderEvent.StepDone -> onStepDone(event.sessionId)
                is ReaderEvent.OpenBookQuiz -> onOpenBookQuiz(event.textId, event.chapterSegmentId)
                is ReaderEvent.StoppedAt -> onStoppedAt(event.segmentId, event.word)
                ReaderEvent.NewSitting -> onNewSitting()
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { viewModel.onIntent(ReaderIntent.WentToBackground) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onIntent(ReaderIntent.CameToForeground) }
    // sin foco —la cortina bajada— no hay ON_PAUSE: sin esto se seguiría presentando (docs/10 §104b)
    WindowFocusEffect { viewModel.onIntent(ReaderIntent.FocusChanged(it)) }
    PresentationWindowEffects()

    val theme = (state as? ReaderUiState.Reading)?.theme ?: material?.snapshot?.readerTheme ?: ReaderTheme.DARK
    LectioReaderTheme(theme) {
        ReaderDensity {
            val m = material
            if (state == ReaderUiState.Loading && m != null) {
                MeasureAndCompile(m, guided) { compiled ->
                    viewModel.onCompiled(
                        compiled,
                        deviceContext(context),
                        animationsDisabled(context),
                        screenReaderActive(context),
                    )
                }
            } else {
                ReaderScreen(state, viewModel::onIntent, onOpenSettings)
            }
        }
    }
}

/**
 * Mide el texto entero con la geometría real y en `Dispatchers.Default` (docs/02 §5); mientras,
 * la pantalla es el fondo del lector y nada más.
 */
@Composable
private fun MeasureAndCompile(
    material: ReadingMaterial,
    guided: Boolean,
    onCompiled: (Presented) -> Unit,
) {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val density = LocalDensity.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    Box(
        Modifier
            .fillMaxSize()
            .background(LocalReaderColors.current.background)
            .onSizeChanged { size = it },
    )
    LaunchedEffect(material, size, guided) {
        if (size == IntSize.Zero) return@LaunchedEffect
        val snapshot = material.snapshot
        if (guided) {
            // modo 5: la página, a la anchura de la columna y con la letra de la lectura convencional
            val page = pageGeometry(size.width.toFloat(), size.height.toFloat(), density, snapshot.horizontalMarginDp)
            val compiler = PageCompiler(measurer, pagedTextStyle(), page)
            onCompiled(withContext(Dispatchers.Default) { compiler.compile(material) })
            return@LaunchedEffect
        }
        val geometry =
            readerGeometry(
                size.width.toFloat(),
                size.height.toFloat(),
                density,
                snapshot.orpEnabled,
                snapshot.horizontalMarginDp,
            )
        val (left, right) = textBounds(size.width.toFloat(), density, snapshot.horizontalMarginDp)
        val compiler = BlockCompiler(measurer, readerTextStyle(snapshot), left, right, geometry.anchorX)
        val compiled = withContext(Dispatchers.Default) { compiler.compile(material) }
        onCompiled(compiled)
    }
}

/** Con las animaciones desactivadas en Opciones de desarrollador, la medición puede verse afectada (docs/02 §2.3). */
private fun animationsDisabled(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
