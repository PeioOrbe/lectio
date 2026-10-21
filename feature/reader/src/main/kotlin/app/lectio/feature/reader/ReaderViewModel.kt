package app.lectio.feature.reader

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.FixationLimits
import app.lectio.core.model.GuideLevel
import app.lectio.core.model.InteractionType
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.domain.AbandonTrainingSession
import app.lectio.domain.CalibrationText
import app.lectio.domain.CompleteReadingStep
import app.lectio.domain.DeviceContext
import app.lectio.domain.EnsureSegments
import app.lectio.domain.ObserveBookProgress
import app.lectio.domain.ObserveBookQuizOffer
import app.lectio.domain.ObserveTextOverview
import app.lectio.domain.PrepareReading
import app.lectio.domain.PrepareStepReading
import app.lectio.domain.ReadingMaterial
import app.lectio.domain.RecordBlock
import app.lectio.domain.RecordStepBlock
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.SuggestedStart
import app.lectio.engine.adaptive.LevelTable
import app.lectio.engine.scheduling.frameNanosOf
import app.lectio.feature.reader.ReaderUiState.Reading
import app.lectio.feature.reader.block.BlockRunner
import app.lectio.feature.reader.block.PagedBlock
import app.lectio.feature.reader.block.Presented
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Lo que el lector pide a la navegación. */
sealed interface ReaderEvent {
    data object Exit : ReaderEvent

    /**
     * El trozo siguiente del mismo texto (docs/10 §70d). Sale por la navegación y no por dentro
     * porque es otro material y otra sesión, con su propia entrada en la pila. Repetir el trozo que
     * ya está abierto no pasa por aquí: lo hace el propio lector.
     */
    data class ReadChunk(
        val textId: String,
        val segmentId: String,
        /** El trozo siguiente se lee en el mismo modo que este, venga de donde venga la lectura. */
        val guided: Boolean,
    ) : ReaderEvent

    /**
     * Medir la comprensión de lo que se acaba de leer (docs/07 §5). Sale por la navegación porque
     * es otra pantalla con su propio ViewModel: el lector ya ha cerrado la sesión y no tiene nada
     * más que hacer con ella.
     */
    data class Measure(val sessionId: String) : ReaderEvent

    /**
     * El paso de una sesión con plan está hecho (docs/02 §4): cerrado, con la sesión
     * abierta. La navegación vuelve al anfitrión de la sesión, que pregunta por el paso siguiente.
     */
    data class StepDone(val sessionId: String) : ReaderEvent

    /**
     * El cuestionario del libro de [textId] (fase 9) o, con [chapterSegmentId], el de ese capítulo (fase 11,
     * G609), desde el resumen de una tanda de corrido. Sale por la navegación porque es otra pantalla con su
     * propio ViewModel, y lo natural es que sustituya al lector: la tanda ya está cerrada y no queda nada que
     * hacer en él. Sin valor por defecto: quien lo manda dice siempre de qué alcance es.
     */
    data class OpenBookQuiz(
        val textId: String,
        /** El segmento CHAPTER del cuestionario de un capítulo; null, el del libro. */
        val chapterSegmentId: String?,
    ) : ReaderEvent

    /**
     * Dónde se quedó una tanda de corrido al pararla, al llegar al final del libro o al no saber qué trozo
     * sigue (fase 11, G628): el trozo y la palabra contada desde 0 dentro de él —al final del libro, una más
     * allá de la última—. Lo recoge el lector en páginas que mandó entrenar desde una de ellas, para volver a
     * esa palabra. **No es navegar**: el lector se queda donde está, con el resumen de la tanda, y la
     * navegación solo lo apunta si debajo hay un lector en páginas; si no, no hace nada.
     */
    data class StoppedAt(
        val segmentId: String,
        val word: Int,
    ) : ReaderEvent

    /**
     * Empieza otra tanda en el mismo lector: «Seguir leyendo» desde el resumen de una tanda parada (fase 11, D15).
     * Lo que dijo la anterior con [StoppedAt] ya no es dónde está la lectura, y la navegación lo quita del lector en
     * páginas de debajo. Si esta tanda se para, dice lo suyo con su [StoppedAt]; si se sale sin pararla —atrás entre
     * dos trozos, «Volver» en un error—, las páginas no reciben ningún regreso y aterrizan en el marcador del libro
     * (ajuste 2), que sí sabe lo que se leyó. Como [StoppedAt], **no es navegar**.
     */
    data object NewSitting : ReaderEvent
}

/**
 * El lector de los modos 2 a 5 (docs/02 §2.2): la pantalla de una lectura, de preparar el texto al
 * resumen. Reparte el trabajo en dos piezas y hace de pegamento:
 *
 * - [ReadingPass], la pasada por el texto: la reproducción, el punto de guardado (G17) y el cierre de
 *   cada fragmento. No sabe de sesiones.
 * - [SessionBinding], la sesión con la que se lee: qué texto, dónde empieza, dónde van los fragmentos y
 *   qué no se puede cambiar. [FreeSession] abre su sesión y la cierra al terminar el texto;
 *   [StepSession] lee un paso de una sesión con plan ya abierta y, al terminar, lo cierra y dice «paso
 *   hecho» sin cerrar la sesión.
 *
 * Lo que queda aquí es lo de la pantalla: el estado y los eventos, los avisos, qué hace cada intent, un
 * ajuste que congela el snapshot (hueco G12: la sesión se cierra y otra sigue en la misma palabra y a
 * la misma velocidad, pasando otra vez por la medida del texto; en un paso no existe), el resumen y
 * repetir. La presentación
 * fotograma a fotograma tampoco pasa por aquí: vive en [BlockRunner] y la mueve la pantalla con
 * `withFrameNanos`.
 *
 * El bloque de calibración (docs/08 §7) recorre el mismo camino sin sesión —sin binding—: lo que se
 * mide es la presentación, y por eso no se presenta por otro sitio.
 *
 * **De corrido** (fase 9) es una [FreeSession] que encadena: al acabar un trozo no hay resumen, sino otra
 * pasada sobre el trozo siguiente a la velocidad que se llevaba, sin navegar —navegar crearía una entrada
 * de la pila y un ViewModel por trozo, y perdería la suma de la tanda—. Parar, o llegar al final del libro,
 * enseña el resumen de la tanda ([ReaderUiState.SittingEnded]) sin salir del lector, con «Seguir leyendo»,
 * al final el cuestionario del libro y, si está listo, el del último capítulo que la tanda dejó leído entero
 * (fase 11, G609). Entre dos trozos solo la cuenta atrás de siempre: ningún `delay`
 * nuevo (regla 4), y el trozo siguiente se prepara cuando el anterior ya no presenta (docs/02 §5). Desde el
 * lector en páginas (fase 11) la tanda empieza en la palabra que se pide, y al terminarse dice dónde se
 * quedó ([ReaderEvent.StoppedAt]) para que las páginas vuelvan ahí; «Seguir leyendo» lo retira, porque la
 * tanda nueva ya no está ahí ([ReaderEvent.NewSitting]).
 *
 * **Lo que falla al escribir** (docs/07 §8) no se lleva el proceso: todo lo que escribe en la base —abrir la
 * sesión, cada fragmento, cerrarla, salir— corre en [guarded], cuyo manejador lo registra y deja la pantalla
 * en [ErrorReason.SAVE_FAILED], que dice que lo no guardado se ha perdido. También corren ahí las pocas
 * lecturas que no son tolerantes —los ajustes al volver, el texto de calibración—, para que nada del lector
 * quede sin red; por eso la frase dice «leer o guardar» y no nombra solo un guardado. Nunca se enseña el
 * mensaje de la excepción. Un paso ya hecho, o de una sesión cerrada, no es un error: sigue con la sesión
 * ([ReaderEvent.StepDone], docs/02 §4). Y un texto sin cuerpo tras restaurar desde la nube lo dice así
 * ([ErrorReason.BODY_MISSING], docs/03 §5.1).
 *
 * **Tras matar el proceso** (docs/10 §103d, docs/07 §7) la ruta vuelve a llamar a [start] con sus mismos
 * argumentos, que no dicen qué sesión abrió esta entrada. Por eso el lector la apunta en su
 * [SavedStateHandle] ([OPENED_SESSION_KEY]) cada vez que una lectura libre abre o retoma una —la primera,
 * la de cada trozo de corrido, la de «Leer otra vez» y la de G12—, y al volver manda esa: abierta, se
 * retoma por sus fragmentos y en su palabra, con la ventana de 30 minutos; cerrada —la muerte llegó en el
 * resumen—, el lector sale sin empezar otra lectura, que gastaría otra variante o volvería al primer
 * trozo de un libro ya terminado. Un paso lleva su sesión en la ruta, y la calibración no abre ninguna:
 * ninguno de los dos la apunta. Con ella se apunta la palabra en que empezó ([OPENED_WORD_KEY], D16): una
 * sesión que muere en los avisos o en la cuenta atrás no ha guardado ningún fragmento con palabra, y es el
 * único sitio donde está por dónde empezaba.
 */
@Suppress("TooManyFunctions") // una función por transición de la pantalla; la lógica está en la pasada y la sesión
@HiltViewModel
class ReaderViewModel internal constructor(
    private val use: ReaderUseCases,
    private val settings: SettingsRepository,
    /** Reloj de pared para `startedAt` de cada fragmento; la presentación no lo usa (regla 4). */
    private val clock: Clock,
    /** Donde se trocea y se tokeniza (docs/02 §5): [Dispatchers.Default] en la app; el del test en las pruebas. */
    private val work: CoroutineDispatcher,
    /**
     * Dónde va lo que falla en [guarded]: `Log.w` en la app. Es una costura porque los tests del
     * lector corren en la JVM sin Robolectric, donde `Log` no existe, y para que puedan ver qué se registró.
     */
    private val warn: (String, Throwable) -> Unit = { message, error -> Log.w(TAG, message, error) },
    /**
     * Lo que sobrevive a la muerte del proceso en esta entrada de la navegación: la sesión libre que abrió
     * ([OPENED_SESSION_KEY]). En la app lo da Hilt; en el arnés, uno vacío o el de un lector anterior.
     */
    private val savedState: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    @Inject
    @Suppress("LongParameterList") // un caso de uso por dependencia, como los inyecta Hilt
    constructor(
        prepareReading: PrepareReading,
        lifecycle: SessionLifecycle,
        recordBlock: RecordBlock,
        sessions: SessionRepository,
        settings: SettingsRepository,
        ensureSegments: EnsureSegments,
        observeTextOverview: ObserveTextOverview,
        suggestedStart: SuggestedStart,
        levelTable: LevelTable,
        prepareStep: PrepareStepReading,
        recordStep: RecordStepBlock,
        completeStep: CompleteReadingStep,
        abandonSession: AbandonTrainingSession,
        bookProgress: ObserveBookProgress,
        bookQuizOffer: ObserveBookQuizOffer,
        clock: Clock,
        savedState: SavedStateHandle,
    ) : this(
        ReaderUseCases(
            prepareReading,
            lifecycle,
            recordBlock,
            sessions,
            ensureSegments,
            observeTextOverview,
            suggestedStart,
            levelTable,
            StepUseCases(prepareStep, recordStep, completeStep, abandonSession),
            bookProgress,
            bookQuizOffer,
        ),
        settings,
        clock,
        Dispatchers.Default,
        savedState = savedState,
    )

    private val _uiState = MutableStateFlow<ReaderUiState>(ReaderUiState.Loading)
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    /**
     * El ámbito de todo lo que escribe en la base (docs/07 §8): el de [viewModelScope] —su trabajo supervisor
     * y su hilo— con un manejador que recoge lo que una escritura lance. Como los hijos de un trabajo
     * supervisor son raíz para el manejador, una escritura que falla no cancela a las demás ni se lleva el
     * proceso; la cancelación no lo dispara. La pantalla pasa a [ErrorReason.SAVE_FAILED]: lo que no llegó a
     * guardarse se ha perdido, y el «Volver» de siempre sale de la lectura. Van también aquí `load` y
     * `syncSettings`, que solo leen: un fallo suyo es raro —la preparación ya es tolerante, y queda leer los
     * ajustes—, y la frase de [ErrorReason.SAVE_FAILED] lo cubre sin afirmar un guardado fallido.
     */
    private val guarded = CoroutineScope(
        viewModelScope.coroutineContext + CoroutineExceptionHandler { _, error -> saveFailed(error) },
    )

    /**
     * Por un canal y no por un flujo compartido, como en el modo 1 (docs/02 §1.1: `Channel` para los eventos
     * de una sola entrega): lo que llega sin nadie escuchando —la salida o el cuestionario justo cuando la
     * actividad se recrea— espera a que la ruta vuelva a escuchar. El flujo compartido sin réplica lo
     * descartaba: el lector se quedaba sin salir, ya cerrando, o la sesión del programa, cerrada y sin
     * cuestionario.
     */
    private val _events = Channel<ReaderEvent>(Channel.BUFFERED)
    val events: Flow<ReaderEvent> = _events.receiveAsFlow()

    /** El texto tokenizado con el snapshot vigente; la pantalla lo mide y devuelve un [Presented]. */
    private val _material = MutableStateFlow<ReadingMaterial?>(null)
    val material: StateFlow<ReadingMaterial?> = _material.asStateFlow()

    /**
     * Si se lee sobre la página con zonas (modo 5, docs/07 §2.3) en vez de en el centro de la
     * pantalla. Lo pide la navegación al empezar; al retomar lo dice la sesión, que guardó su modo.
     * La pantalla lo lee para saber con qué compilador medir el texto.
     */
    private val _guided = MutableStateFlow(false)
    val guided: StateFlow<Boolean> = _guided.asStateFlow()

    /** Con qué sesión se lee; null en el bloque de calibración, que no abre ninguna. */
    private var binding: SessionBinding? = null

    /** La pasada en curso: empieza al arrancar y otra vez al repetir el trozo. */
    private lateinit var pass: ReadingPass

    private var warningsShown = false
    private var startedOnce = false
    private var pendingReading: Reading? = null
    private var device: DeviceContext? = null

    /**
     * Un cuestionario del resumen de la tanda —el del libro o el del capítulo— ya se pidió a la navegación: no
     * se vuelve a pedir ninguno ([openBookQuiz]).
     */
    private var quizRequested = false

    /**
     * La sesión cuyo cuestionario ya se pidió a la navegación ([requestMeasure]): «Medir» no se vuelve a
     * pedir para ella. Es por sesión y no un booleano para que «Leer otra vez», que abre otra, pueda medir.
     */
    private var measureRequestedFor: String? = null

    /**
     * [segmentId] es el trozo que se quiere leer; sin él, el primero del texto (docs/05 §5). Con
     * [sessionId], la sesión que se retoma. Con [levelId], una sesión del programa de ese nivel
     * (docs/07 §6): siempre en el modo 5. Arranca una vez por instancia: otro trozo es otra entrada
     * de la navegación.
     *
     * Con [stepIndex] (y [sessionId]) se lee **ese paso** de esa sesión con plan ([StepSession]): el
     * texto, el trozo, el modo y la configuración salen del paso, y lo demás que llegue se ignora.
     *
     * Con [continuous] se pide leer **de corrido** (fase 9): el trozo y la palabra salen del marcador del
     * libro y [segmentId] no cuenta; con [sessionId] se retoma esa sesión y después se sigue encadenando. Es
     * una petición: un texto curado o una lectura con nivel se leen como siempre (`ContinuousReading.applies`).
     *
     * Con [startWord] (fase 11, «Entrenar desde aquí» en el lector en páginas), de corrido y sin [sessionId],
     * la tanda empieza en el trozo [segmentId] y en esa palabra, contada desde 0 dentro del trozo, en vez de
     * en el marcador del libro. Al parar, el lector dice dónde se quedó ([ReaderEvent.StoppedAt]).
     *
     * Si esta entrada ya abrió una sesión libre antes de que el sistema matara el proceso
     * ([OPENED_SESSION_KEY]), manda ella sobre [sessionId] y sobre [startWord] ([restoreOpened]): la palabra
     * pedida es la de antes de leer, y la sesión sabe por dónde iba; si caducó, el marcador lo sabe también.
     * Si esa sesión no llegó a guardar ninguna palabra —el sistema la mató en los avisos o en la cuenta atrás—, no
     * sabe por dónde iba: vuelve a empezar donde empezó, que esta entrada apuntó con ella ([OPENED_WORD_KEY], D16).
     * En la de «Entrenar desde aquí» es [startWord], también con el marcador en otro trozo.
     */
    // Los argumentos de la ruta del lector, uno a uno; y tres salidas: ya empezado, restaurado tras matar el
    // proceso, o empezar de verdad.
    @Suppress("LongParameterList", "ReturnCount")
    fun start(
        textId: String?,
        segmentId: String?,
        sessionId: String?,
        guided: Boolean = false,
        levelId: Int? = null,
        stepIndex: Int? = null,
        continuous: Boolean = false,
        startWord: Int? = null,
    ) {
        if (startedOnce) return
        startedOnce = true
        fun free(
            text: String,
            resume: String?,
            fromWord: Int?,
            restoredWord: Int? = null,
        ) = FreeSession(
            use = use,
            textId = text,
            requestedSegmentId = segmentId,
            resumeSessionId = resume,
            requestedGuided = guided,
            levelId = levelId,
            requestedContinuous = continuous,
            requestedStartWord = fromWord,
            restoredStartWord = restoredWord,
            onOpened = ::rememberOpened,
        )
        val opened = savedState.get<String>(OPENED_SESSION_KEY)
        if (stepIndex == null && textId != null && opened != null) {
            // sin la palabra pedida: la sesión que se retoma sabe por dónde iba y, si no guardó ninguna, esta
            // entrada apuntó dónde empezó (D16)
            val openedAt = savedState.get<Int>(OPENED_WORD_KEY)
            val restored = free(textId, resume = opened, fromWord = null, restoredWord = openedAt)
            guarded.launch { restoreOpened(opened, restored) }
            return
        }
        binding = when {
            stepIndex != null && sessionId != null -> StepSession(use, sessionId, stepIndex)
            stepIndex == null && textId != null -> free(textId, resume = sessionId, fromWord = startWord)
            else -> null
        }
        if (binding == null) {
            // la navegación pidió un paso sin sesión, o una lectura sin texto: no hay nada que leer
            val reason = if (stepIndex != null) ErrorReason.STEP_UNAVAILABLE else ErrorReason.TEXT_NOT_FOUND
            _uiState.value = ReaderUiState.Error(reason)
            return
        }
        beginPass()
    }

    /**
     * La entrada se restaura tras matar el proceso con la sesión libre que había abierto, [sessionId]
     * (docs/10 §103d). Si sigue abierta, se retoma ([restored] la pide como sesión que retomar): por sus
     * fragmentos, en su palabra y con la ventana de 30 minutos, que [FreeSession.prepare] aplica. Si ya está
     * cerrada, la muerte llegó en el resumen —el de un trozo o el de la tanda, que no se guardan—: el lector
     * sale sin empezar ninguna lectura. El resumen y su «Medir» se pierden, pero la sesión queda como se
     * cerró, sin gastar otra variante ni releer el primer trozo de un libro terminado. Si no se puede leer,
     * se pide igual, y la preparación, tolerante, lo trata como no tener sesión que retomar.
     */
    private suspend fun restoreOpened(
        sessionId: String,
        restored: FreeSession,
    ) {
        val saved = tolerantly { use.sessions.get(sessionId) }
        if (saved != null && !saved.isOpen) {
            emit(ReaderEvent.Exit)
            return
        }
        binding = restored
        beginPass()
    }

    /**
     * Apunta la sesión libre que esta entrada acaba de abrir o retomar, para encontrarla tras matar el proceso, y la
     * palabra por la que empieza, [word] (D16): la pedida desde una página, la del marcador, la que trae G12 o la
     * siguiente a la última vista al retomar. Si muere antes de guardar ninguna, es la única pista de dónde iba.
     */
    private fun rememberOpened(
        sessionId: String,
        word: Int,
    ) {
        savedState[OPENED_SESSION_KEY] = sessionId
        savedState[OPENED_WORD_KEY] = word
    }

    /** El bloque de calibración de docs/08 §7: texto fijo a 400 WPM, sin sesión; el informe va a logcat. */
    fun startCalibration() {
        if (startedOnce) return
        startedOnce = true
        beginPass()
    }

    /**
     * Una pasada nueva y el texto preparado para ella. [carried] es lo que lleva a la sesión que se abra:
     * de corrido, la palabra del marcador del trozo siguiente (0 si nadie lo empezó) y la velocidad que se
     * llevaba.
     */
    private fun beginPass(carried: Carried? = null) {
        pass = ReadingPass(guarded, _uiState, clock, binding)
        pass.carried = carried
        guarded.launch { load() }
    }

    /**
     * Preparar el texto —trocear, tokenizar— es trabajo de CPU y va fuera del hilo principal (docs/02
     * §5), como la medida en la ruta; el estado se publica ya de vuelta.
     */
    private suspend fun load() {
        val b = binding
        val m = withContext(work) { if (b == null) use.prepareReading.calibration() else b.prepare() }
        _guided.value = b?.guided ?: false
        when {
            // un paso ya hecho, o de una sesión cerrada: se sigue con la sesión, sin escribir nada (docs/02 §4)
            m == null && b is StepSession && b.gone -> stepGone(b)
            m == null -> _uiState.value = ReaderUiState.Error(unavailable(b))
            m.tokens.none { it.isWord } -> _uiState.value = ReaderUiState.Error(ErrorReason.EMPTY_TEXT)
            else -> _material.value = m
        }
    }

    /**
     * Por qué no hay nada que leer: el texto sin cuerpo tras restaurar desde la nube (docs/03 §5.1), un paso
     * que no es para este lector o un texto que no está. Cada uno con su frase, y ninguna dice lo que no pasó.
     */
    private fun unavailable(b: SessionBinding?): ErrorReason = when {
        b?.bodyMissing == true -> ErrorReason.BODY_MISSING
        b is StepSession -> ErrorReason.STEP_UNAVAILABLE
        else -> ErrorReason.TEXT_NOT_FOUND
    }

    /**
     * El paso pedido ya no es para leer (lo cerró una pasada anterior, o la sesión está cerrada): como al
     * terminarlo, la navegación vuelve al anfitrión, que pregunta a la base qué paso toca. Como en el
     * ejercicio (`DrillRunViewModel`), no es un error que enseñar.
     */
    private fun stepGone(b: StepSession) {
        _uiState.value = ReaderUiState.StepDone
        emit(ReaderEvent.StepDone(b.sessionId))
    }

    /**
     * Algo de [guarded] falló (docs/07 §8), casi siempre una escritura: se registra —el tipo y la traza van al
     * registro, nunca a la pantalla— y la lectura se deja en [ErrorReason.SAVE_FAILED]. Lo que no llegó a
     * guardarse no se recupera, y la pantalla no lo promete.
     */
    private fun saveFailed(error: Throwable) {
        warn("el lector no pudo leer o guardar sus datos (${error::class.simpleName})", error)
        _uiState.value = ReaderUiState.Error(ErrorReason.SAVE_FAILED)
    }

    /**
     * La pantalla ya midió el texto con la geometría real: ahora sí hay sesión, y la pasada empieza. La
     * sesión se abre antes de los avisos y de la cuenta atrás.
     *
     * Los avisos previos son tres, y los tres los mira la ruta: el ahorro de batería ([device]), las
     * animaciones desactivadas y [screenReaderActive], un lector de pantalla que explora al tacto, que durante
     * la presentación no puede decir las palabras (docs/07 §10).
     */
    fun onCompiled(
        compiled: Presented,
        device: DeviceContext,
        animationsDisabled: Boolean,
        screenReaderActive: Boolean = false,
    ) {
        val m = _material.value ?: return
        this.device = device
        guarded.launch {
            val prefs = m.preferences.coherent()
            val carried = pass.carried
            val opening = binding?.open(m, compiled, device, carried)
                ?: Opening(CalibrationText.WPM.coerceIn(prefs.minWpm, prefs.maxWpm), carried?.word ?: 0)
            val runner = pass.begin(m, compiled, frameNanosOf(device.displayRefreshHz), opening)
            val continuous = (binding as? FreeSession)?.continuous == true
            val reading = Reading(
                compiled = compiled,
                runner = runner,
                phase = Phase.COUNTDOWN,
                wpm = opening.wpm,
                snapshot = m.snapshot,
                // tope, paso y vibración vienen congelados en el snapshot (regla 6); el mínimo y las teclas, vivos
                minWpm = prefs.minWpm.coerceAtMost(m.snapshot.maxWpm - 1),
                maxWpm = m.snapshot.maxWpm,
                wpmStep = m.snapshot.wpmStep,
                resultingWpm = runner.resultingWpm,
                volumeKeysAdjustWpm = prefs.volumeKeysAdjustWpm,
                hapticsEnabled = m.snapshot.hapticsEnabled,
                resumed = opening.word > 0,
                calibration = binding == null,
                chunk = ReaderChunks.label(m.chunkPosition),
                started = pass.presented,
                programLevel = binding?.programLevel,
                planned = binding is StepSession,
                speedLocked = (binding as? StepSession)?.speedLocked == true,
                // docs/10 §179c: en un bloque de un experimento el WPM no se pinta ni se cambia
                experiment = (binding as? StepSession)?.experiment == true,
                // de corrido (fase 9): el lugar en el libro y, si el trozo abre un capítulo, su título
                continuous = continuous,
                book = m.book,
                chapterCard = if (continuous) ContinuousReading.chapterCard(m.book, opening.word) else null,
            )
            // una vez por lectura; en una sesión con plan, una vez por sesión y en el paso en que el ahorro
            // de batería la marca (StepSession.warnsAtStart)
            val anyWarning = device.powerSaveActive || animationsDisabled || screenReaderActive
            val warn = !warningsShown && binding?.warnsAtStart != false && anyWarning
            warningsShown = true
            pendingReading = reading
            _uiState.value = if (warn) {
                ReaderUiState.Warnings(
                    device.powerSaveActive,
                    animationsDisabled,
                    screenReaderActive,
                    calibration = binding == null,
                )
            } else {
                reading
            }
        }
    }

    fun onIntent(intent: ReaderIntent) {
        val state = _uiState.value
        when (intent) {
            ReaderIntent.DismissWarnings -> pendingReading?.let { _uiState.value = it }
            ReaderIntent.Leave -> emit(ReaderEvent.Exit)
            ReaderIntent.Measure -> measure()
            // repetir es el mismo material: se vuelve a preparar aquí y no por la navegación, que
            // pediría el destino que ya está abierto y podría no llegar a ninguna parte
            ReaderIntent.ReadAgain, ReaderIntent.RepeatChunk -> readAgain()
            ReaderIntent.NextChunk -> nextChunk()
            ReaderIntent.ContinueReading -> continueReading()
            ReaderIntent.OpenBookQuiz -> openBookQuiz(state, chapter = false)
            ReaderIntent.OpenChapterQuiz -> openBookQuiz(state, chapter = true)
            else -> onPassIntent(state, intent)
        }
    }

    /**
     * «Responder las preguntas del libro» o, con [chapter], «… del capítulo» desde el resumen de la tanda (fases
     * 9 y 11): se pide a la navegación **una sola vez** (R6, hallazgo 23), y uno solo de los dos. El resumen
     * sigue en pantalla, y el lector compuesto y escuchando, mientras dura el fundido hacia el cuestionario: un
     * doble toque, Intro con teclado o una segunda activación de TalkBack emitían otro evento, y la navegación
     * apilaba un segundo cuestionario encima del primero —`StartBookQuiz` no tiene cerrojo—. La navegación
     * sustituye el lector por el cuestionario, así que una vez por lector es una vez por resumen; y tocar el
     * otro botón durante el fundido abriría un segundo cuestionario igual que el doble toque.
     *
     * El del capítulo es el que el resumen ofrece (`SittingSummary.chapterQuiz`); sin oferta no se pide nada.
     */
    private fun openBookQuiz(
        state: ReaderUiState,
        chapter: Boolean,
    ) {
        val summary = (state as? ReaderUiState.SittingEnded)?.summary ?: return
        val chapterSegmentId = if (chapter) summary.chapterQuiz?.chapterSegmentId else null
        if (quizRequested || (chapter && chapterSegmentId == null)) return
        quizRequested = true
        emit(ReaderEvent.OpenBookQuiz(summary.textId, chapterSegmentId))
    }

    /** Lo que llega con una lectura en marcha: primero la pasada, y si no es suyo, [onReadingIntent]. */
    private fun onPassIntent(
        state: ReaderUiState,
        intent: ReaderIntent,
    ) {
        if (state is Reading && !pass.closing && binding?.locks(intent) != true) {
            pass.onIntent(state, intent) || onReadingIntent(state, intent)
        }
    }

    /** Lo que no es de la pasada: volver de segundo plano, el final del texto, salir y los ajustes congelados. */
    private fun onReadingIntent(
        s: Reading,
        intent: ReaderIntent,
    ): Boolean {
        when (intent) {
            ReaderIntent.CameToForeground -> {
                pass.cameBack(s)
                syncSettings()
            }
            ReaderIntent.BlockEnded -> {
                pass.close()
                guarded.launch { finish(s) }
            }
            ReaderIntent.ConfirmExit -> {
                pass.close()
                guarded.launch {
                    pass.closeFragment(s)
                    val b = binding
                    if (b is FreeSession && b.continuous) {
                        stopSitting(b)
                    } else {
                        b?.abandon()
                        emit(ReaderEvent.Exit)
                    }
                }
            }
            else -> return onFrozenChange(s, intent)
        }
        return true
    }

    /** Lo que congela el snapshot (regla 6): cada cambio pasa por G12. */
    @Suppress("CyclomaticComplexMethod") // un caso por intent, sin lógica anidada
    private fun onFrozenChange(
        s: Reading,
        intent: ReaderIntent,
    ): Boolean {
        when (intent) {
            // se niega lo que el panel enseña (el snapshot), no lo guardado, que puede haber cambiado en Ajustes
            ReaderIntent.ToggleOrp -> reconfigure(s) { it.copy(orpEnabled = !s.snapshot.orpEnabled) }
            // sobre una página no hay guía central ni otro tamaño de letra: cerrar la sesión por ello
            // no cambiaría nada de lo que se ve
            ReaderIntent.ToggleCenterGuide -> if (s.compiled !is PagedBlock) {
                reconfigure(s) { it.copy(centerGuideVisible = !s.snapshot.centerGuideVisible) }
            }
            is ReaderIntent.SetTimingMode -> reconfigure(s) { it.copy(timingMode = intent.mode) }
            // en el límite no cambia nada: reabrir la sesión por eso la cerraría como incompleta sin motivo
            is ReaderIntent.SetFontSize -> intent.sp.coerceIn(MIN_SP, MAX_SP).let { sp ->
                if (sp != s.snapshot.fontSizeSp &&
                    s.compiled !is PagedBlock
                ) {
                    reconfigure(s) { it.copy(fontSizeSp = sp) }
                }
            }
            is ReaderIntent.SetTheme -> reconfigure(s) { it.copy(readerTheme = intent.theme) }
            // como con el tamaño de letra: en el tope no cambia nada, y reabrir la sesión por eso
            // la cerraría como incompleta sin motivo (la tecla 9 con seis ya puestas)
            is ReaderIntent.SetWordsPerFixation -> intent.words.coerceIn(
                FixationLimits.MIN_WORDS_PER_FIXATION,
                FixationLimits.MAX_WORDS_PER_FIXATION,
            ).let { w -> if (w != s.snapshot.wordsPerFixation) reconfigure(s) { it.copy(wordsPerFixation = w) } }
            is ReaderIntent.SetFixationsPerLine -> intent.fixations.coerceIn(
                FixationLimits.MIN_FIXATIONS_PER_LINE,
                FixationLimits.MAX_FIXATIONS_PER_LINE,
            ).let { f -> if (f != s.snapshot.fixationsPerLine) reconfigure(s) { it.copy(fixationsPerLine = f) } }
            is ReaderIntent.SetGuideLevel -> GuideLevel.of(intent.level).level.let { level ->
                if (level != s.snapshot.guideLevel) reconfigure(s) { it.copy(guideLevel = level) }
            }
            ReaderIntent.CycleGuideLevel -> {
                val next = GuideLevel.of(s.snapshot.guideLevel).level - 1
                val level = if (next < GuideLevel.MIN_LEVEL) GuideLevel.MAX_LEVEL else next
                reconfigure(s) { it.copy(guideLevel = level) }
            }
            else -> return false
        }
        return true
    }

    /**
     * Un ajuste que congela el snapshot cambia de sesión (hueco G12): se cierra la actual como
     * incompleta, se guarda el ajuste y se vuelve a preparar el texto, que la pantalla mide otra vez.
     * La pasada sigue en la misma palabra y a la misma velocidad. La pantalla pasa a cargar en el
     * acto, para que nada siga presentando mientras se guarda. En un paso no existe: el paso no deja
     * pedirlo ([StepSession.locks]), y si llegara, cerraría la sesión entera.
     */
    private fun reconfigure(
        s: Reading,
        change: (UserPreferences) -> UserPreferences,
    ) {
        if (binding is StepSession) return
        pass.carried = Carried(s.runner.currentWord, s.wpm)
        pass.interrupt(s)
        _material.value = null
        _uiState.value = ReaderUiState.Loading
        guarded.launch {
            pass.closeFragment(s)
            binding?.abandon()
            settings.update(change)
            load()
        }
    }

    /**
     * Al volver de Ajustes, o de segundo plano, los ajustes pueden haber cambiado respecto a los que
     * se prepararon. En una lectura libre, lo que congela el snapshot pasa por G12 (sesión nueva en la
     * misma palabra), y desde el auditor de datos eso incluye el tope, el paso y la vibración; lo demás
     * —el mínimo, las teclas de volumen— se aplica sin más, y la velocidad se recorta al rango nuevo.
     * Se compara como se presenta la lectura ([FreeSession.reopensAfter]): lo que no cambia lo que se
     * ve —sobre una página, la letra y la guía central; en el programa, lo que impone el nivel— no la
     * reabre.
     *
     * Leer los ajustes suspende, y entretanto puede empezar un punto de guardado (G17): lo leído se
     * aplica cuando termina, sobre la lectura con el runner que lo sigue ([ReadingPass.whenSaved]). Con
     * el que se está guardando, un ajuste congelado cerraba la sesión sin el fragmento en vuelo —que
     * después la reabría al guardarse— y uno que no congela cambiaba la velocidad de un runner ya
     * guardado.
     */
    private fun syncSettings() {
        val b = binding ?: return
        guarded.launch {
            val prefs = settings.preferences.first().coherent()
            pass.whenSaved { applySettings(b, prefs) }
        }
    }

    /** Los ajustes leídos al volver, sobre la lectura de ahora. */
    private fun applySettings(
        b: SessionBinding,
        prefs: UserPreferences,
    ) {
        val s = _uiState.value as? Reading ?: return
        val m = _material.value ?: return
        when (b) {
            is FreeSession -> if (b.reopensAfter(before = m.preferences, now = prefs, snapshot = s.snapshot)) {
                reconfigure(s) { it }
            } else {
                // tope, paso y vibración están en el snapshot: si cambiaron, ya se pasó por G12
                pass.applyUnfrozen(s, prefs)
            }
            // en una sesión con plan nada congelado cambia a mitad, y lo cambiado en Ajustes vale para la
            // próxima sesión (docs/07 §7): ni se reabre nada ni se retoca la velocidad, que en el par es fija
            is StepSession -> Unit
        }
    }

    /** El texto terminó: se guarda el último fragmento y lo que sigue lo decide la sesión. */
    private suspend fun finish(s: Reading) {
        pass.closeFragment(s)
        when (val b = binding) {
            null -> finishCalibration(s)
            is FreeSession -> finishFree(b, s)
            is StepSession -> finishStep(b)
        }
    }

    /**
     * El texto de un paso terminó: el paso se cierra y la navegación vuelve al anfitrión de la sesión, que
     * sigue con el paso siguiente. La sesión sigue abierta; lo que se enseña mientras, el fondo del lector.
     */
    private suspend fun finishStep(b: StepSession) {
        b.finish()
        _uiState.value = ReaderUiState.StepDone
        emit(ReaderEvent.StepDone(b.sessionId))
    }

    /**
     * La sesión se cierra, completa solo si se vio todo, y el resumen sale con sus agregados. Una
     * sesión del programa completa no se queda en él: el cuestionario es parte de ella (docs/07 §7.1)
     * y la navegación sustituye al lector por él. Si lo leído era un trozo, el resumen ofrece el
     * siguiente cuando llega la propuesta de la biblioteca, sin esperarla para enseñarse.
     *
     * De corrido (fase 9) no hay resumen del trozo: sigue la tanda ([continueSitting]).
     */
    private suspend fun finishFree(
        b: FreeSession,
        s: Reading,
    ) {
        val (closed, next) = b.finish() ?: return
        if (next == ReaderProgram.AfterClose.CONTINUE) {
            continueSitting(b, s)
            return
        }
        _uiState.value = ReaderUiState.Finished(
            BlockSummary(
                wordsPresented = closed.wordsPresented,
                activeMillis = closed.activeMillis,
                nominalWpm = closed.nominalWpm,
                achievedWpm = closed.achievedWpm,
                backtrackCount = closed.backtrackCount,
                timingValid = closed.timingValid,
                timingJitterFrames = closed.timingJitterP95Nanos.toDouble() / s.runner.frameNanos,
                completed = closed.completed,
                chunkRead = b.segmentId != null,
                sessionId = closed.id,
                canMeasure = closed.completed,
            ),
        )
        when (next) {
            ReaderProgram.AfterClose.MEASURE -> requestMeasure(closed.id)
            ReaderProgram.AfterClose.OFFER_NEXT_CHUNK -> if (b.offerNextChunk(closed)) {
                _uiState.update { state ->
                    (state as? ReaderUiState.Finished)
                        ?.let { it.copy(summary = it.summary.copy(hasNextChunk = true)) }
                        ?: state
                }
            }
            // CONTINUE ya salió arriba, sin pintar el resumen del trozo
            ReaderProgram.AfterClose.SUMMARY, ReaderProgram.AfterClose.CONTINUE -> Unit
        }
    }

    /**
     * De corrido, con el trozo ya cerrado (fase 9): el siguiente sin leer se prepara en otra pasada, a la
     * velocidad que se llevaba al acabar este y desde su marcador —su primera palabra si nadie lo empezó; si
     * se leyó a medias, la siguiente a la última leída (R7)—, con la cuenta atrás de siempre y sin resumen;
     * los avisos previos no vuelven a salir. Sin trozo detrás, el resumen de la tanda con el final del libro;
     * si no se sabe qué sigue, el resumen de la tanda como si se hubiera parado, y dónde se quedó
     * ([ReaderEvent.StoppedAt]), como al parar ([showStopped]).
     */
    private suspend fun continueSitting(
        b: FreeSession,
        s: Reading,
    ) {
        when (val step = b.advance()) {
            is ContinuousStep.Next -> {
                _uiState.value = ReaderUiState.Loading
                _material.value = null
                beginPass(b.carriedToNext(s.wpm))
            }
            is ContinuousStep.BookEnd -> endSitting(b, step)
            ContinuousStep.Unavailable -> showStopped(b)
        }
    }

    /**
     * Parar de corrido (fase 9): la sesión del trozo se cierra incompleta con el fragmento ya guardado, y
     * sale el resumen de la tanda sin salir del lector ([showStopped]). Ni salida ni cuestionario: la palabra
     * queda para «Seguir leyendo», y de corrido no se mide nada.
     */
    private suspend fun stopSitting(b: FreeSession) {
        b.stop()
        showStopped(b)
    }

    /**
     * El resumen de una tanda parada —o que no sabe qué trozo sigue, que termina igual—, en el lugar al que se
     * llegó. Se dice dónde se quedó ([ReaderEvent.StoppedAt], fase 11), por si quien la abrió fue el lector en
     * páginas: es la misma palabra que la del resumen. Y, después, el cuestionario del último capítulo que la
     * tanda dejó leído entero, si está listo ([offerChapterQuiz], G609).
     */
    private suspend fun showStopped(b: FreeSession) {
        _uiState.value = ReaderUiState.SittingEnded(
            ContinuousReading.summary(b.textId, b.sittingSessions(), b.stoppedPlace(), bookFinished = false),
        )
        handBack(b.stoppedAt())
        offerChapterQuiz(b)
    }

    /**
     * El final del libro de corrido: el resumen de la tanda con el final del trozo como lugar, terminado solo
     * si no queda ningún trozo sin leer (H13), y ese mismo final como lugar al que volver
     * ([ReaderEvent.StoppedAt], fase 11). La oferta del cuestionario del libro llega después, como el trozo
     * siguiente del resumen de un trozo: el resumen no la espera para enseñarse. Detrás, la del último
     * capítulo terminado ([offerChapterQuiz], G609).
     */
    private suspend fun endSitting(
        b: FreeSession,
        end: ContinuousStep.BookEnd,
    ) {
        _uiState.value = ReaderUiState.SittingEnded(
            ContinuousReading.summary(
                textId = b.textId,
                sessions = b.sittingSessions(),
                place = b.endPlace(),
                bookFinished = end.bookFinished,
                reachedBookEnd = true,
                chunksLeft = end.chunksLeft,
            ),
        )
        handBack(b.endAt())
        val offer = b.bookQuizOffer()
        _uiState.update { state ->
            (state as? ReaderUiState.SittingEnded)
                ?.let { it.copy(summary = ContinuousReading.withBookQuiz(it.summary, offer)) }
                ?: state
        }
        offerChapterQuiz(b)
    }

    /**
     * El cuestionario del último capítulo que la tanda dejó leído entero (fase 11, G609 y G633), sobre el
     * resumen ya enseñado: llega después, como el del libro, y solo si sus preguntas están listas (G632,
     * [ContinuousReading.withChapterQuiz]). Si entretanto el resumen se fue —«Seguir leyendo»—, no se toca nada.
     */
    private suspend fun offerChapterQuiz(b: FreeSession) {
        val finished = b.lastFinishedChapterOffer() ?: return
        _uiState.update { state ->
            (state as? ReaderUiState.SittingEnded)
                ?.let { it.copy(summary = ContinuousReading.withChapterQuiz(it.summary, finished)) }
                ?: state
        }
    }

    /**
     * «Seguir leyendo» desde el resumen de la tanda: otra tanda, por la palabra guardada, en una sesión
     * nueva y sin salir del lector. Solo desde ese resumen, y solo en una lectura de corrido.
     *
     * Dónde se paró la anterior deja de valer ([ReaderEvent.NewSitting], D15): sin esto, salir de la tanda nueva
     * sin pararla devolvía las páginas a la parada de antes aunque esta hubiera leído más, y su primera página
     * pasada hacía retroceder el marcador.
     */
    private fun continueReading() {
        val b = binding as? FreeSession ?: return
        if (_uiState.value !is ReaderUiState.SittingEnded) return
        emit(ReaderEvent.NewSitting)
        b.restartFromBookmark()
        _uiState.value = ReaderUiState.Loading
        _material.value = null
        beginPass()
    }

    /** Sin sesión que guardar: el informe entero va a logcat y el resumen enseña los dos números del criterio. */
    private fun finishCalibration(s: Reading) {
        val r = s.runner
        val items = s.compiled.items
        val report = r.recorder.report()
        // las palabras de los ítems vistos, todas las de cada grupo
        val words = (0 until items.size).filter { r.recorder.wasShown(it) }.sumOf { items.wordsIn[it] }
        CalibrationReport.log(device, r)
        _uiState.value = ReaderUiState.Finished(
            BlockSummary(
                wordsPresented = words,
                activeMillis = r.clock.elapsedNanos / RecordBlock.NANOS_PER_MILLI,
                nominalWpm = r.wpm,
                achievedWpm = RecordBlock.wpm(words, r.clock.elapsedNanos),
                backtrackCount = r.interactions.count { it.type == InteractionType.BACK },
                timingValid = report.timingValid,
                timingJitterFrames = report.p95Frames,
                completed = true,
                timingErrorMeanFrames = report.meanAbsFrames,
                calibration = true,
            ),
        )
    }

    /**
     * Medir la comprensión de lo que se acaba de leer. Sale del resumen, que es el único sitio
     * donde hay una sesión cerrada de la que preguntar.
     */
    private fun measure() {
        val summary = (_uiState.value as? ReaderUiState.Finished)?.summary ?: return
        summary.sessionId?.let(::requestMeasure)
    }

    /**
     * Pide a la navegación el cuestionario de [sessionId] **una sola vez** (docs/07 §5 y §7.4: sustituye al
     * lector, una vez). El resumen sigue en pantalla durante el fundido, y un doble toque, Intro con teclado
     * o una segunda activación de TalkBack emitían otro evento; en una sesión del programa, el toque manual
     * llegaba además después del que el lector ya había pedido solo. Como en [openBookQuiz], pero por
     * sesión: «Leer otra vez» abre otra, y esa sí se puede medir.
     */
    private fun requestMeasure(sessionId: String) {
        if (sessionId == measureRequestedFor) return
        measureRequestedFor = sessionId
        emit(ReaderEvent.Measure(sessionId))
    }

    /** El trozo siguiente del mismo texto: lo abre la navegación, con su sesión nueva (docs/10 §70d). */
    private fun nextChunk() {
        when (val b = binding) {
            null -> Unit
            is FreeSession -> b.nextChunk()?.let(::emit)
            // el trozo siguiente de un paso es otro paso: lo pide el anfitrión de la sesión
            is StepSession -> Unit
        }
    }

    /**
     * Lo mismo otra vez, en una sesión nueva y desde la primera palabra: el texto entero de la fase 1
     * («Leer otra vez») o el trozo que se acaba de leer («Repetir este trozo», docs/10 §70d). El
     * material es el mismo porque el trozo ya está elegido ([ReaderChunks.Chosen]); lo que empieza de
     * cero es la pasada, y con ella la cuenta atrás que dice qué trozo es.
     */
    private fun readAgain() {
        when (val b = binding) {
            null -> Unit
            is FreeSession -> b.again()
            // un paso no se repite: no tiene resumen desde el que pedirlo
            is StepSession -> return
        }
        _uiState.value = ReaderUiState.Loading
        _material.value = null
        beginPass()
    }

    private fun emit(event: ReaderEvent) {
        viewModelScope.launch { _events.send(event) }
    }

    /** Dónde se quedó la tanda ([ReaderEvent.StoppedAt]), el trozo y su palabra; nada si no se leía un trozo. */
    private fun handBack(place: Pair<String, Int>?) {
        place?.let { (segmentId, word) -> emit(ReaderEvent.StoppedAt(segmentId, word)) }
    }

    internal companion object {
        private const val MIN_SP = 18f
        private const val MAX_SP = 64f

        /**
         * La clave propia del [SavedStateHandle] con la sesión libre que abrió esta entrada: no pisa los
         * argumentos de la ruta, que van en el mismo sitio.
         */
        const val OPENED_SESSION_KEY = "reader.openedSessionId"

        /**
         * La palabra del trozo, contada desde 0, por la que empezó la sesión de [OPENED_SESSION_KEY] al abrirse o
         * retomarse (fase 11, D16). Se escriben siempre juntas, así que esta habla siempre de aquella; sin ella —la
         * apuntó una versión anterior—, manda el marcador, como antes.
         */
        const val OPENED_WORD_KEY = "reader.openedWord"
    }
}

/** La etiqueta de lo que el lector registra, la misma que el resto de la app. */
private const val TAG = "Lectio"
