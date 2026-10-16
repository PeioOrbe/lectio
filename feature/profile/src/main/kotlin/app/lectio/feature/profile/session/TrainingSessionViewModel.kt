package app.lectio.feature.profile.session

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.StepStatus
import app.lectio.domain.AbandonTrainingSession
import app.lectio.domain.CompleteWarmup
import app.lectio.domain.FatigueRepository
import app.lectio.domain.FinishTrainingSession
import app.lectio.domain.NextStep
import app.lectio.domain.NextStepResult
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SessionRepository
import app.lectio.domain.StepDestination
import app.lectio.domain.TextRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * El anfitrión de una sesión con plan (docs/02 §4, docs/07 §7): pregunta al dominio qué paso
 * toca ([NextStep]) y lo enseña; «Empezar» pide a la navegación la pantalla de ese paso, que hace el paso,
 * lo marca y vuelve aquí; en el calentamiento, «Saltar» lo deja saltado ([CompleteWarmup]); «Salir» cierra
 * la sesión como incompleta ([AbandonTrainingSession]); y cuando no queda ningún paso pendiente la cierra
 * ([FinishTrainingSession]) y lleva a la fatiga.
 *
 * **Todo sale de la base** cada vez que la pantalla vuelve a estar delante ([refresh]): no guarda en
 * memoria nada que no esté en ella —el paso que enseña es el último que leyó de la base—, así que tras
 * matar el proceso, o al volver de un paso por atrás, vuelve a preguntar y sigue por el primero pendiente.
 * Lo llama la ruta al pasar a `RESUMED` y no al componerse: con la pantalla de un paso encima, la vista
 * previa del atrás predictivo compone el anfitrión en `STARTED`, y cerrar la sesión entonces —el último paso
 * acaba de marcarse— la cerraría con el gesto a medias. **No barre** las sesiones pendientes (G124): ninguno
 * de sus casos de uso pasa por `SuggestedStart` ni por `ApplyPendingOutcomes`.
 *
 * **Una sesión que se cerró con un paso encima** —salir de una lectura, confirmado, la cierra entera— lleva
 * al inicio sin más: la pantalla del paso vuelve aquí con atrás, y este anfitrión, que había abierto el
 * paso, la ve cerrada con pasos pendientes. Uno que la encuentra ya cerrada sin haber abierto nada lo dice.
 *
 * **Pasados los 30 minutos sin actividad la sesión no se retoma por aquí** (docs/10 §103 b+d): antes de
 * cada pregunta a la base cierra las caducadas ([SessionLifecycle.closeExpired]). Esa ventana solo se
 * aplicaba al ofrecer retomar desde el inicio, y un anfitrión restaurado encima de él tras matar el proceso
 * se la saltaba y seguía por el paso siguiente. Si la que cierra es la suya, con pasos pendientes, va al
 * inicio, igual que si se hubiera retomado desde allí; si no le quedaba ningún paso, se cerró completa
 * (regla D1a) y sigue hacia la fatiga. No es el barrido de G124: cierra, no aplica ningún ajuste.
 *
 * Las escrituras —saltar, cerrar, salir— corren sin cancelación: salir de la pantalla a mitad no las deja
 * a medias. Un fallo se dice y va al registro con su excepción (docs/07 §8).
 */
@HiltViewModel
@Suppress("LongParameterList") // los casos de uso, el ciclo de vida y los tres puertos que lee, con su nombre
class TrainingSessionViewModel @Inject constructor(
    private val savedState: SavedStateHandle,
    private val nextStep: NextStep,
    private val completeWarmup: CompleteWarmup,
    private val finish: FinishTrainingSession,
    private val abandon: AbandonTrainingSession,
    private val lifecycle: SessionLifecycle,
    private val sessions: SessionRepository,
    private val texts: TextRepository,
    private val fatigue: FatigueRepository,
) : ViewModel() {
    /** La sesión: la clave es la propiedad de la ruta `TrainingSession`. */
    val sessionId: String = checkNotNull(savedState["sessionId"])

    private val _uiState = MutableStateFlow<TrainingSessionUiState>(TrainingSessionUiState.Loading)
    val uiState: StateFlow<TrainingSessionUiState> = _uiState.asStateFlow()

    private val eventChannel = Channel<TrainingSessionEvent>(Channel.BUFFERED)
    val events: Flow<TrainingSessionEvent> = eventChannel.receiveAsFlow()

    /** El paso enseñado, tal como lo leyó el último [refresh]: lo que abre «Empezar» y salta «Saltar». */
    private var shown: StepDestination? = null

    /**
     * Las lecturas de la base van de una en una: dos vueltas a primer plano seguidas no cierran la sesión
     * dos veces ni piden dos veces la fatiga.
     */
    private val loading = Mutex()

    /** La fatiga ya se pidió: se pide una sola vez aunque el anfitrión vuelva a ver la sesión cerrada. */
    private var finishedSent = false

    /**
     * Atrás llegó mientras se leía la base (docs/07 §7: atrás es «Salir», que pregunta): la pregunta se hace
     * en cuanto se enseñe el paso. Si lo que sale no es un paso —la sesión está cerrada o terminada, o no se
     * pudo leer—, no hay nada que preguntar y se olvida.
     */
    private var exitPending = false

    /**
     * Este anfitrión abrió la pantalla de un paso: si al volver a él la sesión está cerrada con pasos
     * pendientes, la cerró ese paso al salir, y se va al inicio (KDoc de la clase). En el `SavedStateHandle`,
     * para que lo siga sabiendo tras matar el proceso con el paso encima.
     */
    private var openedStep: Boolean
        get() = savedState[OPENED_STEP] ?: false
        set(value) {
            savedState[OPENED_STEP] = value
        }

    /** Vuelve a preguntar a la base qué paso toca. Lo llama la ruta en cada `ON_RESUME`; ver el KDoc de la clase. */
    fun refresh() {
        viewModelScope.launch { loading.withLock { load() } }
    }

    fun onIntent(intent: TrainingSessionIntent) {
        val ready = _uiState.value as? TrainingSessionUiState.Ready
        when (intent) {
            TrainingSessionIntent.Start -> act {
                openedStep = true
                eventChannel.send(TrainingSessionEvent.OpenStep(it))
            }
            TrainingSessionIntent.Skip -> act { skip(it) }
            TrainingSessionIntent.RequestExit, TrainingSessionIntent.CancelExit -> when {
                ready != null && !ready.busy ->
                    _uiState.value = ready.copy(confirmingExit = intent == TrainingSessionIntent.RequestExit)
                // atrás mientras se lee la base: se pregunta al enseñar el paso
                _uiState.value == TrainingSessionUiState.Loading ->
                    exitPending = intent == TrainingSessionIntent.RequestExit
            }
            TrainingSessionIntent.ConfirmExit -> act {
                withContext(NonCancellable) { abandon(sessionId) }
                eventChannel.send(TrainingSessionEvent.Left)
            }
            TrainingSessionIntent.Retry -> {
                _uiState.value = TrainingSessionUiState.Loading
                refresh()
            }
            TrainingSessionIntent.GoHome -> viewModelScope.launch { eventChannel.send(TrainingSessionEvent.Left) }
        }
    }

    private suspend fun load() {
        shown = null
        val loaded = attempt("no se pudo leer la sesión $sessionId") {
            // abierta antes de cerrar las caducadas: si [NextStep] la ve cerrada, la cerró la ventana de §103
            val wasOpen = sessions.get(sessionId)?.isOpen == true
            lifecycle.closeExpired()
            when (val next = nextStep(sessionId)) {
                is NextStepResult.Next -> ready(next.destination)
                NextStepResult.AllDone -> finishing()
                NextStepResult.Closed -> closed(expiredNow = wasOpen)
            }
        }
        _uiState.value = if (loaded is TrainingSessionUiState.Ready && exitPending) {
            loaded.copy(confirmingExit = true)
        } else {
            loaded
        }
        exitPending = false
    }

    /**
     * La sesión está cerrada. Sin pasos pendientes y sin fatiga ni ajuste, se cerró al terminar —o caducó con
     * todo hecho— y el proceso murió antes de la fatiga: se sigue hacia ella ([finishedBefore]). Con pasos
     * pendientes, se abandonó o caducó: si fue con el paso que abrió este anfitrión encima, al salir de él, o
     * la acaba de cerrar la ventana de 30 minutos ([expiredNow]), se va al inicio; si no, se dice.
     */
    private suspend fun closed(expiredNow: Boolean): TrainingSessionUiState {
        if (finishedBefore()) return finishing()
        if ((openedStep || expiredNow) && sessions.stepsOf(sessionId).any { it.status == StepStatus.PENDING }) {
            eventChannel.send(TrainingSessionEvent.Left)
        }
        return TrainingSessionUiState.Closed
    }

    private suspend fun ready(destination: StepDestination): TrainingSessionUiState {
        val title = (destination as? StepDestination.Reading)?.let { texts.get(it.textId)?.title }
        val planKind = checkNotNull(sessions.get(sessionId)) { "no existe la sesión $sessionId" }.planKind
        shown = destination
        return TrainingSessionUiState.Ready(planKind, TrainingSessionMapping.card(destination, title))
    }

    /**
     * Cierra la sesión y avisa a la navegación. Repetirlo sobre una ya cerrada no cambia nada
     * (`FinishTrainingSession` la devuelve tal cual), que es lo que pasa si el proceso murió entre el cierre
     * y la fatiga y el anfitrión se restauró encima.
     */
    private suspend fun finishing(): TrainingSessionUiState {
        _uiState.value = TrainingSessionUiState.Finishing
        val closed = withContext(NonCancellable) { finish(sessionId) }
        if (!finishedSent) {
            finishedSent = true
            eventChannel.send(TrainingSessionEvent.Finished(closed.id))
        }
        return TrainingSessionUiState.Finishing
    }

    /**
     * Una sesión cerrada sin ningún paso pendiente se cerró al terminar: si el anfitrión la vuelve a ver sin
     * que tenga todavía su fatiga ni su ajuste, el proceso murió antes de llegar a la fatiga, y se sigue hacia
     * ella. Con la fatiga guardada, o con el ajuste ya hecho —el barrido lo hace tras salir de la fatiga sin
     * guardarla—, ya pasó por ahí: pedirla otra vez sustituiría el informe que usó el ajuste
     * (`FatigueRepository.save` sustituye el de la misma sesión) por uno que ya no mueve nada, y la racha de
     * fatiga se lee de esos informes. Una cerrada con pasos pendientes se abandonó o caducó, y no hay fatiga
     * que pedir: lo dirá el barrido cuando la aplique.
     */
    private suspend fun finishedBefore(): Boolean {
        val session = sessions.get(sessionId) ?: return false
        val steps = sessions.stepsOf(sessionId)
        val allDone = !session.isOpen && steps.isNotEmpty() && steps.none { it.status == StepStatus.PENDING }
        return allDone &&
            fatigue.get(sessionId) == null &&
            sessions.closedWithoutOutcome().any { it.id == sessionId }
    }

    private suspend fun skip(destination: StepDestination) {
        check(destination is StepDestination.Warmup) { "solo el calentamiento se salta" }
        withContext(NonCancellable) { completeWarmup(sessionId, destination.step.stepIndex, skipped = true) }
        loading.withLock { load() }
    }

    /**
     * Hace [action] con el paso enseñado, una sola vez: el estado pasa a ocupado hasta la siguiente lectura
     * de la base, así que un doble toque en «Empezar» no abre el paso dos veces. Si falla, se dice.
     */
    private fun act(action: suspend (StepDestination) -> Unit) {
        val ready = (_uiState.value as? TrainingSessionUiState.Ready)?.takeIf { !it.busy }
        val destination = shown
        if (ready == null || destination == null) return
        _uiState.value = ready.copy(busy = true, confirmingExit = false)
        viewModelScope.launch {
            runCatching { action(destination) }
                .onFailure { if (it is CancellationException) throw it }
                .onFailure {
                    Log.w(TAG, "no se pudo seguir con el paso ${destination.step.stepIndex} de $sessionId", it)
                    _uiState.value = TrainingSessionUiState.Failed
                }
        }
    }

    /** [block], o [TrainingSessionUiState.Failed] con el fallo en el registro; la cancelación sigue su camino. */
    private suspend fun attempt(
        what: String,
        block: suspend () -> TrainingSessionUiState,
    ): TrainingSessionUiState = runCatching { block() }
        .onFailure { if (it is CancellationException) throw it }
        .getOrElse {
            Log.w(TAG, what, it)
            shown = null
            TrainingSessionUiState.Failed
        }

    private companion object {
        const val TAG = "Lectio"
        const val OPENED_STEP = "openedStep"
    }
}
