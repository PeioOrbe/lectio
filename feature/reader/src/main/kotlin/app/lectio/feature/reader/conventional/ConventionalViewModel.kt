package app.lectio.feature.reader.conventional

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.FixationLimits
import app.lectio.core.model.GuideLevel
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.domain.ConventionalReading
import app.lectio.domain.DeviceContext
import app.lectio.domain.PacerOutcome
import app.lectio.domain.PacerTimeline
import app.lectio.domain.PrepareReading
import app.lectio.domain.ReadingMaterial
import app.lectio.domain.RecordConventionalBlock
import app.lectio.domain.RereadMark
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SuggestedStart
import app.lectio.engine.difficulty.TextMetrics
import app.lectio.feature.reader.block.BlockRunner
import app.lectio.feature.reader.block.PagedBlock
import app.lectio.feature.reader.paged.asPaged
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Lo que la pantalla del modo 1 puede hacer. */
sealed interface ConventionalIntent {
    /** «He terminado»: cierra la sesión con el tiempo que llevaba el cronómetro. */
    data object Finish : ConventionalIntent

    /** Atrás: pregunta antes de tirar la lectura, como el lector (docs/07 §2.5). */
    data object RequestExit : ConventionalIntent

    data object CancelExit : ConventionalIntent

    /** Salir sin terminar: la sesión se cierra como incompleta, que es lo que es. */
    data object ConfirmExit : ConventionalIntent

    /** La app pasa a segundo plano (docs/10 §104b): el cronómetro y el marcapasos se paran. */
    data object WentToBackground : ConventionalIntent

    data object CameToForeground : ConventionalIntent

    /** Pasar a la página siguiente (+1) o a la anterior (−1). Sin animación (docs/10 §57b). */
    data class TurnPage(val delta: Int) : ConventionalIntent

    /** Un toque: «aquí he releído» (docs/10 §58c), en la página que está a la vista. */
    data object RereadMark : ConventionalIntent

    /** El marcapasos llegó al final del texto; quien lee puede seguir, él ya no avanza. */
    data object PacerEnded : ConventionalIntent
}

sealed interface ConventionalEvent {
    data object Exit : ConventionalEvent

    data class Measure(val sessionId: String) : ConventionalEvent
}

/** El texto en pantalla, mientras se lee. */
sealed interface ConventionalUiState {
    data object Loading : ConventionalUiState

    /** Preparado y sin medir: la pantalla lo maqueta en páginas con su tamaño real. */
    data class Measuring(val material: ReadingMaterial) : ConventionalUiState

    data class Reading(
        val block: PagedBlock,
        /** El tema del lector congelado en la sesión: la página se lee como el resto de modos. */
        val theme: ReaderTheme,
        val page: Int,
        /** El marcapasos (docs/07 §2.4), o null en el modo 1 sin él. */
        val pacer: BlockRunner?,
        /** Si el marcapasos sigue avanzando: llega al final antes o después que quien lee. */
        val pacerRunning: Boolean,
        val marks: Int,
        /**
         * Si quien lee ha llegado ya a la última página. «He terminado» no sale antes: terminar en la
         * primera de tres guardaba el trozo entero en el tiempo de una página, un WPM tres veces más
         * alto dado por completo (revisión de E). Salir antes es abandonar, y se pregunta.
         */
        val reachedEnd: Boolean,
        /** La vibración de los ajustes, congelada en la sesión (docs/03 §2.3). */
        val hapticsEnabled: Boolean,
        val exitRequested: Boolean = false,
    ) : ConventionalUiState {
        val pageCount: Int get() = block.paged.pageCount
    }

    data class Failed(val reason: String) : ConventionalUiState
}

/**
 * **Modo 1 — lectura convencional** (docs/07 §2.4): texto maquetado, **sin ritmo impuesto**, y
 * cronometrado. Es la condición de control de todos los experimentos de docs/08 §3 y lo que la
 * línea base lee (docs/10 §84d). Con marcapasos es **otro modo**, `CONVENTIONAL_PACED` (§54d): una
 * sesión de control con marcapasos no es una sesión de control.
 *
 * Lo que la fase 4 le añade, cada cosa con su decisión:
 * - **Páginas en vez de desplazamiento** (§57b): el desplazamiento continuo mete una variable de
 *   control motor que no se quiere medir. Las pasa quien lee, deslizando.
 * - **Un toque marca «aquí he releído»** (§58c), la versión barata de una regresión. Se guarda con la
 *   primera palabra de la página a la vista, que es todo lo que se sabe sin eye tracking.
 * - **El marcapasos se puede seguir o ignorar** (docs/07 §2.4): es un resalte que avanza por los
 *   renglones al WPM objetivo (§55b), con el mismo mecanismo del modo 5, pero **no pasa la página**.
 *   Si quien lee va por otra página, no se ve; si va más despacio, sigue leyendo. Por eso lo que mide
 *   este modo es el tiempo de quien lee hasta que dice «he terminado», con marcapasos o sin él.
 *
 * El cronómetro es `System.nanoTime` y no el reloj de pared (`CLAUDE.md`, regla 4), y descuenta el
 * tiempo en segundo plano ([ReadingStopwatch]): el tiempo de lectura es **la medida** de este modo.
 */
@HiltViewModel
class ConventionalViewModel internal constructor(
    private val prepare: PrepareReading,
    private val lifecycle: SessionLifecycle,
    private val record: RecordConventionalBlock,
    /** La velocidad y el papel del marcapasos (docs/07 §2.4): del adaptativo cuando lo tiene. */
    private val suggestedStart: SuggestedStart,
    /** Reloj de pared para `startedAt`; el tiempo de lectura no lo usa (regla 4). */
    private val clock: Clock,
    /** El reloj del cronómetro: `System.nanoTime` en la app (regla 4); uno de mentira en las pruebas. */
    nanoTime: () -> Long,
) : ViewModel() {
    @Inject
    constructor(
        prepare: PrepareReading,
        lifecycle: SessionLifecycle,
        record: RecordConventionalBlock,
        suggestedStart: SuggestedStart,
        clock: Clock,
    ) : this(prepare, lifecycle, record, suggestedStart, clock, System::nanoTime)

    private val _uiState = MutableStateFlow<ConventionalUiState>(ConventionalUiState.Loading)
    val uiState: StateFlow<ConventionalUiState> = _uiState.asStateFlow()

    /**
     * Por un canal y no por un flujo compartido: lo que llega sin nadie escuchando —«he terminado»
     * justo cuando la actividad se recrea, o con la app ya en segundo plano— espera a que la ruta vuelva
     * a escuchar. Con `tryEmit` sobre un flujo compartido se perdía, y la sesión quedaba cerrada y sin
     * cuestionario.
     */
    private val _events = Channel<ConventionalEvent>(Channel.BUFFERED)
    val events: Flow<ConventionalEvent> = _events.receiveAsFlow()

    private var material: ReadingMaterial? = null
    private var paced = false
    private var origin = SessionOrigin.FREE

    /**
     * El papel de la sesión (docs/04 §6.5): solo con marcapasos puede ser un sondeo, porque es quien
     * impone el ritmo.
     */
    private var role = SessionRole.STANDARD
    private var session: SessionRecord? = null

    /** La medida de este modo, sin el tiempo en segundo plano (docs/10 §104b). */
    private val stopwatch = ReadingStopwatch(nanoTime)
    private val marks = ArrayList<RereadMark>()

    /** La primera palabra de cada página, para las marcas de relectura. */
    private var firstWordOfPage = IntArray(0)

    fun start(
        textId: String,
        segmentId: String?,
        origin: SessionOrigin,
        paced: Boolean,
    ) {
        if (_uiState.value !is ConventionalUiState.Loading || material != null) return
        this.origin = origin
        // la línea base lee el modo 1 puro, pida lo que pida la navegación: es la condición de control
        this.paced = paced && origin != SessionOrigin.BASELINE
        viewModelScope.launch {
            val prepared = runCatching { prepare(textId, segmentId) }.getOrElse {
                _uiState.value = ConventionalUiState.Failed(it.message.orEmpty())
                return@launch
            }
            val m = asConventional(prepared)
            material = m
            _uiState.value = ConventionalUiState.Measuring(m)
        }
    }

    /**
     * El snapshot congela lo que el modo **aplica**, no lo que diga el ajuste: una fijación por
     * renglón y una palabra por fijación siempre; guía 0 sin marcapasos y el renglón resaltado con él
     * (docs/10 §55b); y el marcapasos activado y a su velocidad, o desactivado. Congelar el nivel de guía
     * del usuario diría «guía 3» de una sesión que no la tuvo, que es la misma columna con dos sentidos
     * que no se puede analizar después. Así el modo 1 es, en sus datos, lo que docs/07 §2.3 dice que es:
     * el modo 5 con una fijación por renglón y guía 0.
     *
     * La velocidad del marcapasos es «el WPM objetivo» (docs/07 §2.4): desde la fase 5, el del
     * adaptativo del bucket —página con ritmo, el género del texto— en cuanto tiene estado, con su
     * papel (un sondeo va por encima de la sostenible a propósito); hasta entonces, la del marcapasos
     * en los ajustes o, si no se guardó otra, la inicial. Si la consulta falla, se lee igual, con los
     * ajustes. Sin marcapasos no hay ritmo que sugerir ni papel que asignar: es la condición de control.
     */
    private suspend fun asConventional(m: ReadingMaterial): ReadingMaterial {
        val snapshot = m.snapshot
        val suggested = if (paced) suggestion(m) else null
        role = suggested?.role ?: SessionRole.STANDARD
        val fromSettings = m.preferences.pacerWpm ?: m.preferences.defaultWpm
        val wpm = (if (suggested?.fromAdaptive == true) suggested.wpm else fromSettings)
            .coerceIn(m.preferences.minWpm, snapshot.maxWpm)
        val frozen = snapshot.copy(
            wordsPerFixation = FixationLimits.MIN_WORDS_PER_FIXATION,
            fixationsPerLine = FixationLimits.MIN_FIXATIONS_PER_LINE,
            guideLevel = if (paced) GuideLevel.ZONE.level else GuideLevel.NONE.level,
            pacerEnabled = paced,
            pacerWpm = if (paced) wpm else null,
        )
        return m.withSnapshot(frozen.asPaged())
    }

    /** Tolera que la consulta al adaptativo falle; la cancelación no es un fallo y sigue su camino. */
    private suspend fun suggestion(m: ReadingMaterial) =
        runCatching { suggestedStart(m.text.genre, ReadingMode.CONVENTIONAL_PACED) }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull()

    /**
     * La pantalla ya maquetó el texto en páginas; ahora sí hay sesión y empieza el cronómetro. El
     * marcapasos, si lo hay, arranca a la vez.
     */
    fun onMeasured(
        block: PagedBlock,
        device: DeviceContext,
    ) {
        val m = material ?: return
        if (session != null) return
        firstWordOfPage = IntArray(block.paged.pageCount) { page -> firstWordOn(block, page) }
        viewModelScope.launch {
            val pacerWpm = m.snapshot.pacerWpm
            session = lifecycle.start(
                material = m,
                mode = if (paced) ReadingMode.CONVENTIONAL_PACED else ReadingMode.CONVENTIONAL,
                device = device,
                // sin marcapasos no hay velocidad pedida, la pone quien lee: 0, como su bloque; con él,
                // la pedida es la suya. Guardar el tope de los ajustes ponía todas las lecturas de
                // control a 900 WPM pedidos en la curva (revisión de E)
                initialWpm = pacerWpm ?: NO_REQUESTED_SPEED,
                origin = origin,
                role = role,
            )
            stopwatch.start()
            val pacer = pacerWpm?.let {
                BlockRunner(block.items, m.tokens, it, frameNanosOf(device), firstItem = 0, clock.instant())
            }
            _uiState.value = ConventionalUiState.Reading(
                block = block,
                theme = m.snapshot.readerTheme,
                page = 0,
                pacer = pacer,
                pacerRunning = pacer != null,
                marks = 0,
                reachedEnd = block.paged.pageCount == 1,
                hapticsEnabled = m.snapshot.hapticsEnabled,
            )
        }
    }

    fun onIntent(intent: ConventionalIntent) {
        when (intent) {
            ConventionalIntent.Finish -> finish()
            ConventionalIntent.RequestExit -> if (_uiState.value is ConventionalUiState.Reading) {
                reading { it.copy(exitRequested = true) }
            } else {
                // sin lectura en marcha no hay nada que perder: ni sesión ni cronómetro
                leave()
            }
            ConventionalIntent.CancelExit -> reading { it.copy(exitRequested = false) }
            ConventionalIntent.ConfirmExit -> leave()
            is ConventionalIntent.TurnPage -> reading { s ->
                val page = (s.page + intent.delta).coerceIn(0, s.pageCount - 1)
                // las páginas se pasan de una en una: llegar a la última es haberlas visto todas
                s.copy(page = page, reachedEnd = s.reachedEnd || page == s.pageCount - 1)
            }
            ConventionalIntent.RereadMark -> reading { s ->
                marks += RereadMark(stopwatch.activeNanos(), firstWordOfPage.getOrElse(s.page) { 0 })
                s.copy(marks = marks.size)
            }
            ConventionalIntent.PacerEnded -> reading { it.copy(pacerRunning = false) }
            ConventionalIntent.WentToBackground -> wentToBackground()
            ConventionalIntent.CameToForeground -> cameToForeground()
        }
    }

    /**
     * Segundo plano (docs/10 §104b): el tiempo fuera no es lectura, y el marcapasos se para donde
     * estaba. Sin esto, una llamada de cinco minutos en mitad de un trozo de dos guardaba 71 WPM como
     * lectura de control, y al volver el resalte saltaba los renglones que no había marcado (revisión
     * de E). Aquí no hay 3·2·1: el texto no se mueve y quien lee sigue donde lo dejó.
     */
    private fun wentToBackground() {
        if (stopwatch.wentAway()) (_uiState.value as? ConventionalUiState.Reading)?.pacer?.clock?.pause()
    }

    private fun cameToForeground() {
        if (stopwatch.cameBack()) (_uiState.value as? ConventionalUiState.Reading)?.pacer?.clock?.resume()
    }

    /**
     * Salir sin terminar: la sesión, si ya había, se cierra como incompleta y queda fuera del
     * análisis. Dejarla abierta hacía que Inicio la ofreciera para retomar, y el cronómetro de este
     * modo no se retoma (SessionLifecycle.resumable).
     */
    private fun leave() {
        val open = session
        session = null
        if (open == null) {
            _events.trySend(ConventionalEvent.Exit)
        } else {
            viewModelScope.launch {
                lifecycle.finish(open, completed = false)
                _events.send(ConventionalEvent.Exit)
            }
        }
    }

    private inline fun reading(change: (ConventionalUiState.Reading) -> ConventionalUiState.Reading) {
        _uiState.update { (it as? ConventionalUiState.Reading)?.let(change) ?: it }
    }

    /**
     * Cierra la sesión con lo que este modo mide —palabras y tiempo de quien lee— y guarda la lectura
     * como un bloque con sus marcas de relectura ([RecordConventionalBlock]).
     */
    private fun finish() {
        val open = session
        val m = material
        // antes de la última página no hay «he terminado»: lo que hay es salir (RequestExit)
        val s = (_uiState.value as? ConventionalUiState.Reading)?.takeIf { it.reachedEnd }
        if (open == null || m == null || s == null) return
        session = null
        val elapsed = stopwatch.activeNanos()
        viewModelScope.launch {
            val metrics = TextMetrics.of(m.content, m.tokens)
            val words = m.segment?.wordCount ?: m.text.wordCount
            val reading = ConventionalReading(
                startedAt = open.startedAt,
                elapsedNanos = elapsed,
                words = words,
                chars = metrics.charCount,
                syllables = metrics.syllableCount,
                marks = marks.toList(),
                pacer = s.pacer?.let { runner ->
                    PacerOutcome(
                        wpm = runner.wpm,
                        itemsShown = (0 until runner.items.size).count { runner.recorder.wasShown(it) },
                        nominalNanosShown = runner.recorder.nominalNanosShown(),
                        timing = runner.recorder.report(),
                        timeline = PacerTimeline(runner.items, runner.recorder, s.block.anchorTrace()),
                    )
                },
            )
            val recorded = record(open, reading, open.mode)
            val closed = lifecycle.finish(recorded, completed = true)
            _events.send(ConventionalEvent.Measure(closed.id))
        }
    }

    private companion object {
        const val NANOS_PER_SECOND = 1_000_000_000.0

        /** Sin marcapasos no hay velocidad pedida: la del bloque (RecordConventionalBlock) y la de la sesión. */
        const val NO_REQUESTED_SPEED = 0

        fun frameNanosOf(device: DeviceContext): Long = (NANOS_PER_SECOND / device.displayRefreshHz).toLong()

        /** La primera palabra de la página [page]: la del primer renglón que no es una pausa. */
        fun firstWordOn(
            block: PagedBlock,
            page: Int,
        ): Int {
            val items = block.items
            for (i in 0 until items.size) {
                if (block.zones.page[i] == page && items.wordsIn[i] > 0) return items.wordIndex[i]
            }
            return 0
        }
    }
}
