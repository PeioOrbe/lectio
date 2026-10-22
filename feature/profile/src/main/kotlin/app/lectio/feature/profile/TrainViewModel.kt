package app.lectio.feature.profile

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.SessionPlanKind
import app.lectio.domain.ApplyPendingOutcomes
import app.lectio.domain.DeviceContext
import app.lectio.domain.PlanTrainingSession
import app.lectio.domain.ProfileRepository
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SettingsRepository
import app.lectio.domain.StartTrainingSession
import app.lectio.domain.TrainingPlan
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * «Entrenar» (docs/02 §4, docs/07 §6 y §7.1–7.2): la sesión completa o la corta, con el plan que se va a
 * hacer. La que sale elegida al entrar es la que propone el dominio (`preferredSessionKind`: la de
 * Ajustes, o la corta con la racha de fatiga visual de docs/10 §137c), y la otra se elige con un toque:
 * se vuelve a planificar con ella. El plan lo calcula `PlanTrainingSession` sin escribir nada, y
 * «Empezar» lo escribe con todos sus pasos (`StartTrainingSession`) y avisa con el id de la sesión
 * ([startedSession]) para que la navegación vaya a su anfitrión.
 *
 * Se vuelve a planificar cada vez que la pantalla vuelve a estar delante ([refresh]): al volver de una
 * sesión, el plan es otro. Planificar pasa por `SuggestedStart`, que barre las sesiones pendientes, así
 * que solo se hace en `RESUMED` (KDoc de [TrainRoute]) o a petición de quien entrena.
 *
 * **Se barre antes de leer la racha de fatiga** ([applyPending]): una sesión cerrada con la fatiga alta que
 * nadie había aplicado —el proceso murió antes del resumen, o el barrido del inicio sigue en curso— sube la
 * racha al aplicarse, y si se leyera antes, «la corta primero» con la racha ≥ 3 no saldría hasta volver a
 * entrar. El barrido es el mismo del proceso (un solo cerrojo), y el de `SuggestedStart` ya no encuentra nada.
 *
 * Un fallo se dice con la cadena traducida y va al registro con su excepción: los mensajes del
 * dominio están escritos para quien depura, en español y con referencias a la documentación.
 */
@HiltViewModel
class TrainViewModel @Inject constructor(
    private val plan: PlanTrainingSession,
    private val startSession: StartTrainingSession,
    private val settings: SettingsRepository,
    private val profiles: ProfileRepository,
    private val applyPending: ApplyPendingOutcomes,
) : ViewModel() {
    private val _uiState = MutableStateFlow(TrainUiState())
    val uiState: StateFlow<TrainUiState> = _uiState.asStateFlow()

    private val _startedSession = MutableStateFlow<String?>(null)

    /**
     * La sesión que «Empezar» acaba de escribir, hasta que la navegación la recoge ([onStartHandled]).
     * Va aparte del estado de la pantalla: un [refresh] a mitad —la pantalla vuelve a primer plano
     * mientras se escribe— no puede perderla, o la sesión quedaría abierta sin que nadie fuera a ella.
     */
    val startedSession: StateFlow<String?> = _startedSession.asStateFlow()

    /** La que se eligió a mano en esta pantalla; null mientras no se toca, y entonces manda la propuesta. */
    private var chosen: SessionPlanKind? = null

    /** El plan que se enseña, que es el que «Empezar» escribe; null si no hay plan. */
    private var current: TrainingPlan.Ready? = null
    private var loading: Job? = null

    fun onIntent(intent: TrainIntent) {
        when (intent) {
            is TrainIntent.Choose -> choose(intent.kind)
            is TrainIntent.ChooseBook -> chooseBook(intent.textId)
            // los demás los resuelve la ruta: Start necesita el dispositivo, y el resto es navegación
            TrainIntent.Start, TrainIntent.OpenLibrary, TrainIntent.ImportFile, TrainIntent.Back -> Unit
        }
    }

    /**
     * Vuelve a planificar. El plan viejo deja de valer en el acto: mientras se replanifica, su
     * «Empezar» no debe poder escribir una sesión con un trozo que la que acaba de cerrarse ya leyó.
     */
    fun refresh() {
        current = null
        _uiState.update { it.copy(content = TrainContent.Loading, startFailed = false) }
        loading?.cancel()
        loading = viewModelScope.launch {
            // un fallo se dice; la cancelación no es un fallo y sigue su camino
            runCatching { load() }
                .onFailure { failure ->
                    if (failure is CancellationException) throw failure
                    Log.w(TAG, "no se pudo planificar la sesión de entrenamiento", failure)
                    _uiState.update { it.copy(content = TrainContent.Failed) }
                }
        }
    }

    /** Empieza la sesión del plan que se enseña, en [device]; no hace nada sin plan o si ya está empezando. */
    fun start(device: DeviceContext) {
        val planned = current ?: return
        if (_uiState.value.starting) return
        _uiState.update { it.copy(starting = true, startFailed = false) }
        viewModelScope.launch {
            runCatching { startSession(planned, device) }
                .onSuccess { id ->
                    _startedSession.value = id
                    _uiState.update { it.copy(starting = false) }
                }
                .onFailure { failure ->
                    if (failure is CancellationException) throw failure
                    Log.w(TAG, "no se pudo empezar la sesión de entrenamiento", failure)
                    _uiState.update { it.copy(starting = false, startFailed = true) }
                }
        }
    }

    /** La navegación ya fue a la sesión empezada: no hay que volver a ir. */
    fun onStartHandled() {
        _startedSession.value = null
    }

    private fun choose(kind: SessionPlanKind) {
        if (kind == _uiState.value.choice?.selected && chosen == kind) return
        chosen = kind
        _uiState.update { state -> state.copy(choice = state.choice?.copy(selected = kind)) }
        refresh()
    }

    /**
     * El libro se guarda en Ajustes, para que siga elegido al volver de la sesión, y se vuelve a planificar
     * **después** de escribirlo: planificar lee el elegido de las preferencias. El menú cambia en el acto.
     */
    private fun chooseBook(textId: String?) {
        if (textId == _uiState.value.book?.selectedId) return
        _uiState.update { state -> state.copy(book = state.book?.copy(selectedId = textId)) }
        viewModelScope.launch {
            runCatching { settings.update { it.copy(trainingTextId = textId) } }
                .onFailure { failure ->
                    if (failure is CancellationException) throw failure
                    Log.w(TAG, "no se pudo guardar el libro de entrenamiento", failure)
                }
            refresh()
        }
    }

    private suspend fun load() {
        sweepPending()
        val prefs = settings.preferences.first()
        val streak = profiles.get(SessionLifecycle.LOCAL_PROFILE)?.fatigueStreak ?: 0
        val choice = TrainMapping.choice(prefs, streak, chosen)
        _uiState.update { it.copy(choice = choice) }
        // un elegido que ya no es candidato —terminado, quitado— planifica igual que sin elegir, así que el
        // menú, que lo dice, puede leerse después del plan
        val planned = plan(choice.selected, prefs.trainingTextId)
        val book = TrainMapping.books(plan.books(), prefs.trainingTextId)
        current = planned as? TrainingPlan.Ready
        _uiState.update { it.copy(book = book, content = TrainMapping.content(planned, book.selectedId)) }
    }

    /**
     * Las sesiones pendientes, antes de leer la racha que decide la sesión propuesta. Un fallo no impide
     * planificar —tampoco lo impide en `SuggestedStart`— y se registra; la cancelación sigue su camino.
     */
    private suspend fun sweepPending() {
        runCatching { applyPending() }
            .onFailure { failure ->
                if (failure !is Exception || failure is CancellationException) throw failure
                Log.w(TAG, "no se pudieron aplicar las sesiones pendientes antes de planificar", failure)
            }
    }

    private companion object {
        const val TAG = "Lectio"
    }
}
