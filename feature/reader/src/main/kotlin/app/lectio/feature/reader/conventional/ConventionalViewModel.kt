package app.lectio.feature.reader.conventional

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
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
import app.lectio.engine.scheduling.frameNanosOf
import app.lectio.feature.reader.block.BlockRunner
import app.lectio.feature.reader.block.PagedBlock
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import javax.inject.Inject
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
 *
 * Aquí viven la página, el cronómetro, las marcas y el marcapasos; la sesión con que se lee —qué texto,
 * con qué se congela, cómo se abre y qué pasa al terminar— la lleva un [ConventionalBinding], hoy
 * [FreeConventional].
 */
@HiltViewModel
class ConventionalViewModel internal constructor(
    private val use: ConventionalUseCases,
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
    ) : this(ConventionalUseCases(prepare, lifecycle, record, suggestedStart), clock, System::nanoTime)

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

    /** Con qué sesión se lee (hoy, [FreeConventional]); null hasta que arranca. */
    private var binding: ConventionalBinding? = null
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
        val b = FreeConventional(use, textId, segmentId, origin, paced)
        binding = b
        viewModelScope.launch {
            val m = runCatching { b.prepare() }.getOrElse {
                _uiState.value = ConventionalUiState.Failed(it.message.orEmpty())
                return@launch
            }
            material = m
            _uiState.value = ConventionalUiState.Measuring(m)
        }
    }

    /**
     * La pantalla ya maquetó el texto en páginas; ahora sí hay sesión y empieza el cronómetro. El
     * marcapasos, si lo hay, arranca a la vez.
     */
    fun onMeasured(
        block: PagedBlock,
        device: DeviceContext,
    ) {
        val m = material
        val b = binding
        if (m == null || b == null || session != null) return
        firstWordOfPage = IntArray(block.paged.pageCount) { page -> firstWordOn(block, page) }
        viewModelScope.launch {
            session = b.open(m, device)
            stopwatch.start()
            val pacer = m.snapshot.pacerWpm?.let {
                val frameNanos = frameNanosOf(device.displayRefreshHz)
                BlockRunner(block.items, m.tokens, it, frameNanos, firstItem = 0, clock.instant())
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
     * Salir sin terminar: la sesión, si ya había, se cierra como incompleta ([ConventionalBinding.abandon]).
     * Se suelta antes de cerrarla, para que un «he terminado» que llegue a la vez no la use.
     */
    private fun leave() {
        val open = session
        session = null
        if (open == null) {
            _events.trySend(ConventionalEvent.Exit)
        } else {
            viewModelScope.launch {
                binding?.abandon(open)
                _events.send(ConventionalEvent.Exit)
            }
        }
    }

    private inline fun reading(change: (ConventionalUiState.Reading) -> ConventionalUiState.Reading) {
        _uiState.update { (it as? ConventionalUiState.Reading)?.let(change) ?: it }
    }

    /**
     * «He terminado»: la lectura con lo que este modo mide —palabras y tiempo de quien lee—, y lo que
     * sigue lo decide la sesión.
     */
    private fun finish() {
        val b = binding ?: return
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
            when (b) {
                is FreeConventional -> _events.send(ConventionalEvent.Measure(b.complete(open, reading).id))
            }
        }
    }

    private companion object {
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
