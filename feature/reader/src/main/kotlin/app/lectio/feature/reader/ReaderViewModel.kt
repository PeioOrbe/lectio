package app.lectio.feature.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.BlockKind
import app.lectio.core.model.FixationLimits
import app.lectio.core.model.GuideLevel
import app.lectio.core.model.InteractionType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.domain.BlockOutcome
import app.lectio.domain.BlockSpec
import app.lectio.domain.CalibrationText
import app.lectio.domain.DeviceContext
import app.lectio.domain.EnsureSegments
import app.lectio.domain.ObserveTextOverview
import app.lectio.domain.PrepareReading
import app.lectio.domain.ReadingMaterial
import app.lectio.domain.RecordBlock
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SessionLifecycle.Companion.canResume
import app.lectio.domain.SessionProgress
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.SuggestedStart
import app.lectio.domain.applyTo
import app.lectio.domain.groupsWords
import app.lectio.domain.restore
import app.lectio.engine.adaptive.LevelDefinition
import app.lectio.engine.adaptive.LevelTable
import app.lectio.feature.reader.block.BlockRunner
import app.lectio.feature.reader.block.PagedBlock
import app.lectio.feature.reader.block.Presented
import app.lectio.feature.reader.paged.asPaged
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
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
}

/**
 * La sesión de lectura (docs/02 §2.2): prepara el texto, abre la sesión, lleva el bloque y lo
 * cierra en la base de datos. La presentación fotograma a fotograma no pasa por aquí: vive en
 * [BlockRunner] y la mueve la pantalla con `withFrameNanos`.
 *
 * Bloques, segmentos y sesiones: cambiar el WPM abre un segmento dentro del bloque (G1 revisado);
 * cambiar un ajuste que congela el snapshot cierra la sesión y abre otra en la misma palabra y a
 * la misma velocidad, pasando otra vez por la medida del texto (hueco G12). Pasar a segundo plano
 * cierra el bloque en curso y otro arranca en el mismo ítem al volver, para que la sesión se
 * pueda retomar (§103d, §104b). Una sesión retomada se presenta con el snapshot que congeló.
 *
 * El bloque de calibración (docs/08 §7) recorre el mismo camino sin sesión: lo que se mide es la
 * presentación, y por eso no se presenta por otro sitio.
 *
 * Desde la fase 2 cada sesión lee un trozo (docs/05 §5, docs/10 §68d): el que pide la navegación, el
 * que guardó la sesión que se retoma, o el primero de los que tenga el texto, troceándolo si viene
 * de la fase 1 sin trozos. Al acabar, el resumen ofrece el siguiente o repetir este (§70d).
 *
 * Desde la fase 5 el WPM y el papel de partida los sugiere el adaptativo del bucket cuando tiene
 * estado ([SuggestedStart], docs/07 §2.4); y una lectura con nivel es una **sesión del programa**
 * (docs/07 §6): modo 5 con la presentación del nivel congelada, `origin = LEVEL_PROGRAM`, y al
 * terminar el trozo va derecha al cuestionario, que es parte de la sesión (docs/07 §7.1), sin pasar
 * por el resumen. Salir sin terminar la cierra incompleta, como a cualquier otra. Una sesión del
 * programa retomada, o reabierta por un ajuste, sigue siéndolo; y en ella la guía y las palabras
 * por fijación no se cambian, porque las fija el nivel. Esas decisiones viven en [ReaderProgram].
 */
@Suppress("TooManyFunctions") // una función por transición del lector; repartirlas separaría un estado que es uno
@HiltViewModel
class ReaderViewModel
@Suppress("LongParameterList") // un caso de uso por dependencia, inyectados por Hilt: agruparlos escondería cuáles son
internal constructor(
    private val prepareReading: PrepareReading,
    private val lifecycle: SessionLifecycle,
    private val recordBlock: RecordBlock,
    private val sessions: SessionRepository,
    private val settings: SettingsRepository,
    /** Trocea al abrir un texto de la fase 1, que se guardó sin trozos (docs/05 §5). */
    private val ensureSegments: EnsureSegments,
    /** Qué trozo toca después, para el resumen (docs/10 §70d). */
    private val observeTextOverview: ObserveTextOverview,
    /** El WPM y el papel de partida de cada sesión (docs/07 §2.4): del adaptativo cuando lo tiene. */
    private val suggestedStart: SuggestedStart,
    /** La tabla de niveles (docs/07 §6): la presentación del nivel de una sesión del programa. */
    private val levelTable: LevelTable,
    /** Reloj de pared para `startedAt` de cada bloque; la presentación no lo usa (regla 4). */
    private val clock: Clock,
    /** Donde se trocea y se tokeniza (docs/02 §5): [Dispatchers.Default] en la app; el del test en las pruebas. */
    private val work: CoroutineDispatcher,
) : ViewModel() {
    @Inject
    @Suppress("LongParameterList") // los mismos, sin el despachador: Hilt no lo provee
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
        clock: Clock,
    ) : this(
        prepareReading, lifecycle, recordBlock, sessions, settings, ensureSegments, observeTextOverview,
        suggestedStart, levelTable, clock, Dispatchers.Default,
    )

    private val _uiState = MutableStateFlow<ReaderUiState>(ReaderUiState.Loading)
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<ReaderEvent>()
    val events: SharedFlow<ReaderEvent> = _events.asSharedFlow()

    /** El texto tokenizado con el snapshot vigente; la pantalla lo mide y devuelve [CompiledBlock]. */
    private val _material = MutableStateFlow<ReadingMaterial?>(null)
    val material: StateFlow<ReadingMaterial?> = _material.asStateFlow()

    /**
     * Si se lee sobre la página con zonas (modo 5, docs/07 §2.3) en vez de en el centro de la
     * pantalla. Lo pide la navegación al empezar; al retomar lo dice la sesión, que guardó su modo.
     * La pantalla lo lee para saber con qué compilador medir el texto.
     */
    private val _guided = MutableStateFlow(false)
    val guided: StateFlow<Boolean> = _guided.asStateFlow()
    private var requestedGuided = false

    private var textId: String? = null

    /** El trozo que pidió la navegación, el ya elegido y el que se lee de verdad, una vez preparado. */
    private var requestedSegmentId: String? = null
    private var chosenSegment: ReaderChunks.Chosen? = null
    private var currentSegmentId: String? = null

    /** El que ofrece «Siguiente trozo» en el resumen; se resuelve al cerrar la sesión. */
    private var nextSegmentId: String? = null
    private var session: SessionRecord? = null
    private var progress: SessionProgress? = null
    private var resumeSessionId: String? = null
    private var resumedSession: SessionRecord? = null
    private var startWord = 0
    private var startWpm: Int? = null

    /**
     * El papel de la sesión (docs/04 §6.5), fijado con la primera sugerencia de esta lectura y
     * conservado al reabrir la sesión en la misma palabra (G12): un sondeo interrumpido por un
     * ajuste sigue siendo el mismo sondeo. «Leer otra vez» lo vuelve a pedir.
     */
    private var startRole: SessionRole? = null

    /** El nivel del programa que planificó esta lectura (docs/07 §6); null en una sesión libre. */
    private var programLevel: LevelDefinition? = null
    private var warningsShown = false
    private var startedOnce = false

    /**
     * Ya se presentó algo de esta lectura. Vive aquí y no solo en el estado porque volver a preparar
     * el texto (hueco G12) construye un `Reading` nuevo: sin esto, la posición del trozo reaparecería
     * en la cuenta atrás de después del panel, a mitad de bloque (docs/07 §2.1).
     */
    private var presented = false
    private var pausedByBackground = false
    private var pendingReading: ReaderUiState.Reading? = null
    private var calibration = false
    private var device: DeviceContext? = null

    /** El bloque se está guardando: hasta que termine, ningún intent toca el mismo runner. */
    private var closing = false

    /**
     * [segmentId] es el trozo que se quiere leer; sin él, el primero del texto (docs/05 §5). Con
     * [levelId], una sesión del programa de ese nivel (docs/07 §6): siempre en el modo 5.
     */
    fun start(
        textId: String,
        segmentId: String?,
        sessionId: String?,
        guided: Boolean = false,
        levelId: Int? = null,
    ) {
        if (startedOnce) return
        startedOnce = true
        this.programLevel = ReaderProgram.levelFromRoute(levelId, levelTable)
        this.requestedGuided = guided
        this.textId = textId
        this.requestedSegmentId = segmentId
        this.resumeSessionId = sessionId
        viewModelScope.launch { load() }
    }

    /** El bloque de calibración de docs/08 §7: texto fijo a 400 WPM, sin sesión; el informe va a logcat. */
    fun startCalibration() {
        if (startedOnce) return
        startedOnce = true
        calibration = true
        viewModelScope.launch { load() }
    }

    /**
     * Una sesión que se retoma se prepara con el snapshot que congeló, no con los ajustes de ahora.
     *
     * Trocear y tokenizar son trabajo de CPU sobre el texto entero y van fuera del hilo de interfaz
     * (docs/02 §5), como la medida del bloque en `MeasureAndCompile`; el estado se publica ya de vuelta.
     */
    private suspend fun load() {
        // solo una sesión de este lector: una del modo 1 abierta no se retoma aquí (SessionLifecycle.resumable)
        val resumed = resumeSessionId?.let { sessions.get(it) }?.takeIf { it.isOpen && it.mode.canResume }
        resumeSessionId = null
        resumedSession = resumed
        // La sesión que se retoma manda: se lee como se empezó a leer, con su nivel y su papel. Y lo
        // que decide se queda para las cargas siguientes —reconfigurar, repetir el trozo—, que ya no
        // tienen sesión retomada: sin esto, una sesión del modo 5 retomada desde Inicio volvía al RSVP
        // al primer ajuste, y una del programa se cerraba como libre y sin cuestionario.
        val origin = ReaderProgram.origin(programLevel, startRole, requestedGuided, resumed, calibration, levelTable)
        programLevel = origin.level
        startRole = origin.role
        _guided.value = origin.guided
        requestedGuided = origin.guided
        val m = withContext(work) {
            if (calibration) {
                prepareReading.calibration()
            } else {
                textId?.let { id ->
                    // preparar otra vez (G12, «leer otra vez») lee el trozo ya elegido, sin volver a elegir
                    val chosen = ReaderChunks.choose(
                        previous = chosenSegment,
                        resuming = resumed != null,
                        resumedSegmentId = resumed?.segmentId,
                        requested = requestedSegmentId,
                        firstChunk = { firstChunkOf(id) },
                    )
                    chosenSegment = chosen
                    tolerantly {
                        prepareReading(id, chosen.segmentId, frozen = resumed?.config, adjust = programAdjust)
                    }
                }
            }
        }
        currentSegmentId = m?.segment?.id
        when {
            m == null -> _uiState.value = ReaderUiState.Error(ErrorReason.TEXT_NOT_FOUND)
            m.tokens.none { it.isWord } -> _uiState.value = ReaderUiState.Error(ErrorReason.EMPTY_TEXT)
            else -> _material.value = if (_guided.value) m.withSnapshot(programAdjust(m.snapshot.asPaged())) else m
        }
    }

    /**
     * La presentación del nivel sobre el snapshot (docs/07 §6, `LevelPresentation.applyTo`), o nada
     * en una sesión libre. Entra al congelar (`PrepareReading.adjust`) y otra vez **después** de
     * `asPaged`, que deja una palabra por fijación porque sobre una página no se usa (G79): la
     * sesión del programa guarda la palanca de su nivel aunque el modo 5 no la mueva, para que la
     * fase 8 pueda separar los niveles por su fila. Una sesión retomada del programa trae el nivel
     * que la congeló ([ReaderProgram.levelOf]): `PrepareReading` no toca su snapshot, y después de
     * `asPaged` esto le devuelve las palabras por fijación que guardó, así que se presenta con el suyo.
     */
    private val programAdjust: (SessionConfigSnapshot) -> SessionConfigSnapshot
        get() = programLevel?.let { level -> { snapshot -> level.presentation.applyTo(snapshot) } } ?: { it }

    /**
     * El primer trozo del texto, troceándolo si hace falta (los de la fase 1 se guardaron sin
     * trozos). Si no se puede trocear —un texto con trozos ya leídos, o un fallo al guardar— se lee
     * el texto entero, como en la fase 1: no poder partirlo no es motivo para no dejar leer.
     */
    private suspend fun firstChunkOf(textId: String): String? =
        tolerantly { ensureSegments(textId) }?.let(ReaderChunks::firstChunk)

    /**
     * Tolera que la consulta falle; ni la cancelación ni un error del sistema son un fallo de la
     * consulta. `runCatching` captura cualquier `Throwable`, incluida la `CancellationException` con
     * la que viaja la cancelación de la corrutina: seguir tras ella dejaría escribiendo estado a un
     * lector ya cerrado y confundiría «esto no se pudo trocear» con «la pantalla se fue».
     */
    private suspend fun <T> tolerantly(block: suspend () -> T): T? = runCatching { block() }
        .onFailure { if (it !is Exception || it is CancellationException) throw it }
        .getOrNull()

    /** La pantalla ya midió el texto con la geometría real; ahora sí hay sesión y bloque. */
    fun onCompiled(
        compiled: Presented,
        device: DeviceContext,
        animationsDisabled: Boolean,
    ) {
        val m = _material.value ?: return
        this.device = device
        viewModelScope.launch {
            val prefs = m.preferences.coherent()
            val wpm = if (calibration) {
                session = null
                progress = SessionProgress(m.tokens, compiled.items, m.content)
                CalibrationText.WPM.coerceIn(prefs.minWpm, prefs.maxWpm)
            } else {
                openSession(m, compiled, device)
            }
            closing = false
            val first = compiled.items.firstItemOfWord(startWord).coerceAtLeast(0)
            val runner = BlockRunner(compiled.items, m.tokens, wpm, frameNanosOf(device), first, clock.instant())
            val reading = ReaderUiState.Reading(
                compiled = compiled,
                runner = runner,
                phase = Phase.COUNTDOWN,
                wpm = wpm,
                snapshot = m.snapshot,
                // tope, paso y vibración vienen congelados en el snapshot (regla 6); el mínimo y las teclas, vivos
                minWpm = prefs.minWpm.coerceAtMost(m.snapshot.maxWpm - 1),
                maxWpm = m.snapshot.maxWpm,
                wpmStep = m.snapshot.wpmStep,
                resultingWpm = runner.resultingWpm,
                volumeKeysAdjustWpm = prefs.volumeKeysAdjustWpm,
                hapticsEnabled = m.snapshot.hapticsEnabled,
                resumed = startWord > 0,
                calibration = calibration,
                chunk = ReaderChunks.label(m.chunkPosition),
                started = presented,
                programLevel = programLevel?.id,
            )
            val warn = !warningsShown && (device.powerSaveActive || animationsDisabled)
            warningsShown = true
            pendingReading = reading
            _uiState.value = if (warn) ReaderUiState.Warnings(device.powerSaveActive, animationsDisabled) else reading
        }
    }

    /**
     * Retoma la sesión pedida si sigue abierta y el dispositivo es el mismo (docs/10 §103d), con
     * la velocidad del último segmento guardado; si no, abre una nueva en la misma palabra y a la
     * velocidad que se llevaba (tras G12) o a la inicial. Deja [session] y [progress]; devuelve el WPM.
     */
    private suspend fun openSession(
        m: ReadingMaterial,
        compiled: Presented,
        device: DeviceContext,
    ): Int {
        val prefs = m.preferences.coherent()
        val resumed = resumedSession?.takeIf { it.textId == m.text.id }
        resumedSession = null
        var p = SessionProgress(m.tokens, compiled.items, m.content)
        if (resumed != null) {
            val blocks = sessions.blocksOf(resumed.id)
            startWord = p.restore(resumed, blocks)
            val lastSegment = blocks.lastOrNull()?.let { sessions.segmentsOf(it.id).lastOrNull() }
            val wpm = (lastSegment?.nominalWpm ?: resumed.nominalWpm).coerceIn(prefs.minWpm, prefs.maxWpm)
            val kept = lifecycle.resume(resumed, device)
            if (kept != null) {
                session = kept
                progress = p
                return wpm
            }
            // la tasa de refresco cambió: aquella sesión se cerró; otra empieza aquí, con agregados a cero
            startWpm = wpm
            p = SessionProgress(m.tokens, compiled.items, m.content)
        }
        val mode = modeFor(m.snapshot, _guided.value)
        // docs/07 §2.4, «hasta que el adaptativo fije uno»: el bucket del modo y el género cuando lo
        // tiene; si la consulta falla, se lee igual, con los ajustes
        val suggestion = if (ReaderProgram.needsSuggestion(startWpm)) {
            tolerantly { suggestedStart(m.text.genre, mode) }
        } else {
            null
        }
        val start = ReaderProgram.start(
            carriedWpm = startWpm,
            carriedRole = startRole,
            suggestion = suggestion,
            defaultWpm = prefs.defaultWpm,
            minWpm = prefs.minWpm,
            maxWpm = prefs.maxWpm,
        )
        startWpm = null
        startRole = start.role
        val level = programLevel
        session = lifecycle.start(
            material = m,
            mode = mode,
            device = device,
            initialWpm = start.wpm,
            origin = ReaderProgram.sessionOrigin(level),
            role = start.role,
            levelId = level?.id,
        )
        progress = p
        return start.wpm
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
            ReaderIntent.NextChunk -> readChunk(nextSegmentId)
            else -> if (state is ReaderUiState.Reading && !closing && !lockedByLevel(intent)) {
                onPlaybackIntent(state, intent) || onConfigIntent(state, intent)
            }
        }
    }

    /**
     * En una sesión del programa, la guía y las palabras por fijación son del nivel
     * ([ReaderProgram.lockedByLevel]): el panel y los atajos no las piden, y si llegan no se atienden.
     */
    private fun lockedByLevel(intent: ReaderIntent): Boolean =
        programLevel != null && ReaderProgram.lockedByLevel(intent)

    /**
     * Medir la comprensión de lo que se acaba de leer. Sale del resumen, que es el único sitio
     * donde hay una sesión cerrada de la que preguntar.
     */
    private fun measure() {
        val summary = (_uiState.value as? ReaderUiState.Finished)?.summary ?: return
        summary.sessionId?.let { emit(ReaderEvent.Measure(it)) }
    }

    /** El trozo siguiente del mismo texto: lo abre la navegación, con su sesión nueva (docs/10 §70d). */
    private fun readChunk(segmentId: String?) {
        val id = textId ?: return
        val segment = segmentId ?: return
        emit(ReaderEvent.ReadChunk(id, segment, _guided.value))
    }

    /** Lo que mueve la presentación: pausas, velocidad, saltos, panel y segundo plano. */
    @Suppress("CyclomaticComplexMethod") // un caso por intent, sin lógica anidada
    private fun onPlaybackIntent(
        s: ReaderUiState.Reading,
        intent: ReaderIntent,
    ): Boolean {
        val r = s.runner
        when (intent) {
            // la única entrada a PRESENTING: el reloj se reanuda aquí, venga de donde venga, y
            // `started` retira la posición del trozo, porque lo que viene ya es el bloque (§2.1)
            ReaderIntent.CountdownFinished -> if (s.phase == Phase.COUNTDOWN || s.phase == Phase.FIXATION) {
                r.clock.resume()
                presented = true
                updateReading { it.copy(phase = Phase.PRESENTING, started = true) }
            }
            ReaderIntent.TogglePause -> when (s.phase) {
                Phase.PRESENTING -> pause(r, byBackground = false)
                // tras un toque, punto de fijación de 1 s (§38c); el 3·2·1 es para empezar, panel y segundo plano
                Phase.PAUSED -> resume(r, if (pausedByBackground) Phase.COUNTDOWN else Phase.FIXATION)
                Phase.COUNTDOWN, Phase.FIXATION, Phase.PANEL -> Unit
            }
            ReaderIntent.SpeedUp -> changeSpeed(s, +s.wpmStep, InteractionType.SPEED_UP)
            ReaderIntent.SpeedDown -> changeSpeed(s, -s.wpmStep, InteractionType.SPEED_DOWN)
            ReaderIntent.BackSentence -> r.jumpTo(r.sentenceStart(r.currentItem, back = 1), InteractionType.BACK)
            ReaderIntent.BackParagraph -> r.jumpTo(r.paragraphStart(r.currentItem, back = 1), InteractionType.BACK)
            ReaderIntent.ForwardSentence -> r.jumpTo(r.nextSentenceStart(r.currentItem), InteractionType.FORWARD)
            ReaderIntent.RestartBlock -> r.jumpTo(r.firstItem, InteractionType.RESTART)
            ReaderIntent.OpenPanel -> {
                if (s.phase == Phase.PRESENTING) r.clock.pause()
                setPhase(Phase.PANEL)
            }
            ReaderIntent.ClosePanel -> setPhase(Phase.COUNTDOWN)
            ReaderIntent.WentToBackground -> wentToBackground(s)
            ReaderIntent.CameToForeground -> {
                if (s.phase == Phase.PAUSED && pausedByBackground) resume(r, Phase.COUNTDOWN)
                syncSettings()
            }
            ReaderIntent.BlockEnded -> {
                closing = true
                viewModelScope.launch { finishText(s) }
            }
            else -> return false
        }
        return true
    }

    /** Lo que cambia la configuración o cierra la lectura. */
    @Suppress("CyclomaticComplexMethod") // un caso por intent, sin lógica anidada
    private fun onConfigIntent(
        s: ReaderUiState.Reading,
        intent: ReaderIntent,
    ): Boolean {
        val r = s.runner
        when (intent) {
            // se niega lo que el panel enseña (el snapshot), no lo guardado, que puede haber cambiado en Ajustes
            ReaderIntent.ToggleOrp -> reconfigure(s) { it.copy(orpEnabled = !s.snapshot.orpEnabled) }
            // sobre una página no hay guía central ni otro tamaño de letra: cerrar la sesión por ello
            // no cambiaría nada de lo que se ve
            ReaderIntent.ToggleCenterGuide -> if (s.compiled !is PagedBlock) {
                reconfigure(s) {
                    it.copy(centerGuideVisible = !s.snapshot.centerGuideVisible)
                }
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
            // los diálogos paran el bucle (Reading.presenting); al cerrarse, cuenta atrás como tras el panel
            ReaderIntent.ToggleShortcuts -> {
                val opening = !s.showShortcuts
                if (opening && s.phase == Phase.PRESENTING) r.clock.pause()
                updateReading { it.copy(showShortcuts = opening, phase = afterDialog(s.phase, opening)) }
            }
            ReaderIntent.RequestExit -> {
                if (s.phase == Phase.PRESENTING) r.clock.pause()
                updateReading { it.copy(confirmExit = true) }
            }
            ReaderIntent.CancelExit -> updateReading {
                it.copy(confirmExit = false, phase = afterDialog(s.phase, opening = false))
            }
            ReaderIntent.ConfirmExit -> {
                closing = true
                viewModelScope.launch {
                    closeBlock(s)
                    session?.let { session = lifecycle.finish(it, completed = false) }
                    emit(ReaderEvent.Exit)
                }
            }
            else -> return false
        }
        return true
    }

    private fun afterDialog(
        phase: Phase,
        opening: Boolean,
    ): Phase = if (!opening && phase == Phase.PRESENTING) Phase.COUNTDOWN else phase

    /**
     * Segundo plano (docs/10 §104b): presentando, pausa automática; en la cuenta atrás o la
     * fijación, también, para que al volver haya 3·2·1 y no arranque de golpe. Y en todo caso un
     * punto de guardado: el bloque se cierra y otro sigue en el mismo ítem.
     */
    private fun wentToBackground(s: ReaderUiState.Reading) {
        val r = s.runner
        when (s.phase) {
            Phase.PRESENTING -> pause(r, byBackground = true)
            Phase.COUNTDOWN, Phase.FIXATION -> {
                r.record(InteractionType.PAUSE, null)
                pausedByBackground = true
                setPhase(Phase.PAUSED)
            }
            Phase.PAUSED, Phase.PANEL -> Unit
        }
        checkpoint(s)
    }

    /** Cierra el bloque en curso con la sesión abierta y sigue con otro en el mismo ítem, si hay algo que guardar. */
    private fun checkpoint(s: ReaderUiState.Reading) {
        val r = s.runner
        if (calibration || session == null || !r.hasUnsavedEvents) return
        closing = true
        viewModelScope.launch {
            closeBlock(s)
            val m = _material.value
            val d = device
            if (m != null && d != null) {
                val fresh =
                    BlockRunner(s.compiled.items, m.tokens, s.wpm, frameNanosOf(d), r.currentItem, clock.instant())
                updateReading { it.copy(runner = fresh, resultingWpm = fresh.resultingWpm) }
            }
            closing = false
        }
    }

    private fun pause(
        r: BlockRunner,
        byBackground: Boolean,
    ) {
        r.clock.pause()
        r.record(InteractionType.PAUSE, null)
        pausedByBackground = byBackground
        setPhase(Phase.PAUSED)
    }

    private fun resume(
        r: BlockRunner,
        via: Phase,
    ) {
        pausedByBackground = false
        r.record(InteractionType.RESUME, null)
        setPhase(via)
    }

    private fun setPhase(phase: Phase) = updateReading { it.copy(phase = phase) }

    private fun updateReading(transform: (ReaderUiState.Reading) -> ReaderUiState.Reading) {
        _uiState.update { (it as? ReaderUiState.Reading)?.let(transform) ?: it }
    }

    /** Cambiar la velocidad abre un segmento en el mismo ítem (G1 revisado); el bloque sigue. */
    private fun changeSpeed(
        s: ReaderUiState.Reading,
        delta: Int,
        type: InteractionType,
    ) {
        val wpm = (s.wpm + delta).coerceIn(s.minWpm, s.maxWpm)
        if (wpm == s.wpm) return
        s.runner.changeSpeed(wpm, type)
        updateReading { it.copy(wpm = wpm, resultingWpm = s.runner.resultingWpm) }
    }

    /**
     * Un ajuste que congela el snapshot cambia de sesión (hueco G12): se cierra la actual como
     * incompleta, se guarda el ajuste y se vuelve a preparar el texto, que la pantalla mide otra
     * vez. La lectura sigue en la misma palabra y a la misma velocidad. La pantalla pasa a cargar
     * en el acto, para que nada siga presentando mientras se guarda.
     */
    private fun reconfigure(
        s: ReaderUiState.Reading,
        change: (UserPreferences) -> UserPreferences,
    ) {
        val word = s.runner.currentWord
        startWpm = s.wpm
        if (s.phase == Phase.PRESENTING) s.runner.clock.pause()
        closing = true
        _material.value = null
        _uiState.value = ReaderUiState.Loading
        viewModelScope.launch {
            closeBlock(s)
            session?.let { session = lifecycle.finish(it, completed = false) }
            session = null
            settings.update(change)
            startWord = word
            load()
        }
    }

    /**
     * Al volver de Ajustes, o de segundo plano, los ajustes pueden haber cambiado respecto a los
     * que se prepararon. Lo que congela el snapshot pasa por G12 (sesión nueva en la misma
     * palabra), y desde el auditor de datos eso incluye el tope, el paso y la vibración; lo demás
     * —el mínimo, las teclas de volumen— se aplica sin más, y la velocidad se recorta al rango nuevo.
     */
    private fun syncSettings() {
        if (calibration) return
        viewModelScope.launch {
            val prefs = settings.preferences.first().coherent()
            val s = _uiState.value as? ReaderUiState.Reading ?: return@launch
            val m = _material.value ?: return@launch
            val lexicon = s.snapshot.lexiconId
            val seed = s.snapshot.orpAbSeed

            // se comparan como se congelarían: sobre una página, la letra del RSVP, la guía central y las
            // palabras por fijación no cuentan, y cambiarlas en Ajustes no debe reabrir la sesión (revisión de E)
            fun frozen(p: UserPreferences) =
                SessionConfigSnapshot.of(p, lexicon, seed).let { if (_guided.value) it.asPaged() else it }
            if (frozen(prefs) != frozen(m.preferences)) {
                reconfigure(s) { it }
            } else {
                // tope, paso y vibración están en el snapshot: si cambiaron, ya se pasó por G12
                val minWpm = prefs.minWpm.coerceAtMost(s.maxWpm - 1)
                updateReading { it.copy(minWpm = minWpm, volumeKeysAdjustWpm = prefs.volumeKeysAdjustWpm) }
                val wpm = s.wpm.coerceIn(minWpm, s.maxWpm)
                if (wpm != s.wpm) {
                    val type = if (wpm > s.wpm) InteractionType.SPEED_UP else InteractionType.SPEED_DOWN
                    s.runner.changeSpeed(wpm, type)
                    updateReading { it.copy(wpm = wpm, resultingWpm = s.runner.resultingWpm) }
                }
            }
        }
    }

    private suspend fun finishText(s: ReaderUiState.Reading) {
        if (calibration) finishCalibration(s) else finishSession(s)
    }

    /** Completa solo si se vio todo: un salto hacia delante deja palabras sin ver y la sesión fuera del análisis. */
    private suspend fun finishSession(s: ReaderUiState.Reading) {
        closeBlock(s)
        val p = progress
        val allSeen = p != null && p.firstUnseenWord < 0
        val closed = session?.let { lifecycle.finish(it, completed = allSeen) } ?: return
        session = closed
        val segmentId = currentSegmentId
        _uiState.value = ReaderUiState.Finished(
            BlockSummary(
                wordsPresented = closed.wordsPresented,
                activeMillis = closed.activeMillis,
                nominalWpm = closed.nominalWpm,
                achievedWpm = closed.achievedWpm,
                backtrackCount = closed.backtrackCount,
                timingValid = closed.timingValid,
                timingJitterFrames = closed.timingJitterP95Nanos.toDouble() / s.runner.frameNanos,
                completed = allSeen,
                chunkRead = segmentId != null,
                sessionId = closed.id,
                canMeasure = allSeen,
            ),
        )
        val next = ReaderProgram.afterClose(
            program = programLevel != null,
            completed = allSeen,
            readChunk = segmentId != null,
        )
        when (next) {
            // la sesión del programa no se queda en el resumen: el cuestionario es parte de ella
            // (docs/07 §7.1), y la navegación sustituye al lector por él
            ReaderProgram.AfterClose.MEASURE -> emit(ReaderEvent.Measure(closed.id))
            ReaderProgram.AfterClose.OFFER_NEXT_CHUNK -> segmentId?.let { offerNextChunk(closed.textId, it) }
            ReaderProgram.AfterClose.SUMMARY -> Unit
        }
    }

    /**
     * «Siguiente trozo», si la biblioteca propone uno que no sea el que se acaba de leer (docs/10
     * §70d). Se resuelve después de enseñar el resumen, y no antes: lo leído se enseña en cuanto la
     * sesión está cerrada, sin esperar a una consulta. La sugerencia depende de cómo quedó la sesión,
     * así que se pide con ella ya guardada; si falla, el resumen se queda sin la acción y la ficha
     * del texto la ofrece igual.
     */
    private suspend fun offerNextChunk(
        textId: String?,
        segmentId: String,
    ) {
        val id = textId ?: return
        val suggested = tolerantly { observeTextOverview(id).first()?.suggestion?.continueWith?.segment?.id }
        val next = ReaderChunks.next(segmentId, suggested) ?: return
        nextSegmentId = next
        _uiState.update { state ->
            (state as? ReaderUiState.Finished)
                ?.let { it.copy(summary = it.summary.copy(hasNextChunk = true)) }
                ?: state
        }
    }

    /** Sin sesión que guardar: el informe entero va a logcat y el resumen enseña los dos números del criterio. */
    private fun finishCalibration(s: ReaderUiState.Reading) {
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
     * Lo mismo otra vez, en una sesión nueva y desde la primera palabra: el texto entero de la fase 1
     * («Leer otra vez») o el trozo que se acaba de leer («Repetir este trozo», docs/10 §70d). El
     * material es el mismo porque el trozo ya está elegido ([ReaderChunks.Chosen]); lo que empieza de
     * cero es la lectura, y con ella la cuenta atrás que dice qué trozo es.
     */
    private fun readAgain() {
        startWord = 0
        startWpm = null
        startRole = null
        session = null
        closing = false
        presented = false
        _uiState.value = ReaderUiState.Loading
        _material.value = null
        viewModelScope.launch { load() }
    }

    /** Guarda el bloque en curso una sola vez, si llegó a mostrar algo. */
    private suspend fun closeBlock(s: ReaderUiState.Reading) {
        val current = session
        val p = progress
        val r = s.runner
        if (current == null || p == null || !r.hasUnsavedEvents) return
        r.closed = true
        val outcome = BlockOutcome(
            spec = BlockSpec(modeFor(s.snapshot, _guided.value), kindFor(s.snapshot, _guided.value)),
            items = s.compiled.items,
            recorder = r.recorder,
            startedAt = r.startedAt,
            activeNanos = r.clock.elapsedNanos,
            segments = r.segments.toList(),
            interactions = r.interactions.toList(),
            anchors = s.compiled.anchorTrace(),
        )
        session = recordBlock(current, p, outcome)
    }

    private fun emit(event: ReaderEvent) {
        viewModelScope.launch { _events.emit(event) }
    }

    private companion object {
        const val MIN_SP = 18f
        const val MAX_SP = 64f
        const val NANOS_PER_SECOND = 1_000_000_000.0

        /**
         * El modo de la sesión según lo congelado. Con grupos es el modo 4 lleve ORP o no: si una
         * sesión de grupos se guardara como RSVP, la fase 8 no podría separar las dos condiciones
         * del experimento D. Que lleve ORP ya lo dice el snapshot.
         */
        fun modeFor(
            snapshot: SessionConfigSnapshot,
            guided: Boolean,
        ): ReadingMode = when {
            guided -> ReadingMode.GUIDED_FIXATIONS
            snapshot.groupsWords -> ReadingMode.CHUNKED
            snapshot.orpEnabled -> ReadingMode.RSVP_ORP
            else -> ReadingMode.RSVP
        }

        /** El modo 5 es texto real: el `BlockKind` que docs/03 §2.4 reserva para eso. */
        fun kindFor(
            snapshot: SessionConfigSnapshot,
            guided: Boolean,
        ): BlockKind = when {
            guided -> BlockKind.REAL_TEXT
            snapshot.groupsWords -> BlockKind.CHUNKED
            snapshot.orpEnabled -> BlockKind.RSVP_ORP
            else -> BlockKind.RSVP
        }

        fun frameNanosOf(device: DeviceContext): Long = (NANOS_PER_SECOND / device.displayRefreshHz).toLong()
    }
}
