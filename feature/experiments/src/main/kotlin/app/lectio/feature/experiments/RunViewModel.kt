package app.lectio.feature.experiments

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.domain.ExperimentReport
import app.lectio.domain.ExperimentRepository
import app.lectio.domain.FatigueRepository
import app.lectio.domain.PlanExperimentSession
import app.lectio.domain.SessionRepository
import app.lectio.domain.experimentReportOf
import app.lectio.domain.stepsFor
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * El experimento y su informe (docs/08 §3.2).
 *
 * **Aquí no se calcula ninguna medida.** El informe entero lo arma `experimentReportOf`, que es una
 * función sobre datos ya leídos y por eso no está en el grafo de Hilt (KDoc de `ExperimentsModule`):
 * este ViewModel lee el experimento, sus plazas, las sesiones que las cumplieron, sus pasos y sus
 * informes de fatiga, y se los pasa. El informe **no se guarda**: se recalcula cada vez que se abre,
 * así que no puede envejecer respecto de las sesiones de las que sale.
 *
 * **Lo único que escribe son las dos cosas que se pueden escribir** de un experimento ya preregistrado:
 * cerrarlo ([close]) y la conclusión del lector ([saveConclusion]). La hipótesis y la predicción no
 * tienen camino de escritura en ningún sitio (docs/10 §129a), así que aquí tampoco.
 */
@HiltViewModel
@Suppress("LongParameterList") // los tres repositorios del informe, el plan de la siguiente y el reloj del cierre
class RunViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val experiments: ExperimentRepository,
    private val sessions: SessionRepository,
    private val fatigue: FatigueRepository,
    private val planExperiment: PlanExperimentSession,
    private val clock: Clock,
) : ViewModel() {
    /** El experimento: la clave es la propiedad de la ruta `ExperimentRun`, y viaja como texto. */
    private val runId: String = checkNotNull(savedState["runId"])

    private val _uiState = MutableStateFlow(RunUiState())
    val uiState: StateFlow<RunUiState> = _uiState.asStateFlow()

    private var loading: Job? = null

    /** La conclusión la ha tocado quien lee: la guardada ya no la sobrescribe al recargar. */
    private var conclusionTouched = false

    fun onIntent(intent: RunIntent) {
        when (intent) {
            is RunIntent.ChangeConclusion -> {
                conclusionTouched = true
                _uiState.update {
                    it.copy(conclusion = intent.value, conclusionSaved = false, conclusionFailed = false)
                }
            }
            RunIntent.SaveConclusion -> saveConclusion()
            RunIntent.AskClose -> _uiState.update { it.copy(confirmingClose = true, closeFailed = false) }
            RunIntent.CancelClose -> _uiState.update { it.copy(confirmingClose = false) }
            RunIntent.ConfirmClose -> close()
            RunIntent.Retry -> refresh()
            // navegación: la resuelve la ruta
            RunIntent.Back -> Unit
        }
    }

    /** Vuelve a leerlo todo. Un fallo se dice; la cancelación no es un fallo y sigue su camino. */
    fun refresh() {
        _uiState.update { it.copy(content = RunContent.Loading) }
        loading?.cancel()
        loading = viewModelScope.launch {
            runCatching { load() }
                .onFailure { failure ->
                    if (failure is CancellationException) throw failure
                    Log.w(TAG, "no se pudo leer el experimento $runId", failure)
                    _uiState.update { it.copy(content = RunContent.Failed) }
                }
        }
    }

    private suspend fun load() {
        val run = experiments.run(runId)
        if (run == null) {
            _uiState.update { it.copy(content = RunContent.NotFound) }
            return
        }
        val slots = experiments.slotsOf(runId)
        val report = reportOf(run, slots)
        // el plan es del experimento **en curso**: con uno cerrado delante no hay siguiente sesión que
        // enseñar, y pedirlo traería la plaza de otro
        val next = if (run.endedAt == null) nextSession(report.planned) else null
        _uiState.update { state ->
            state.copy(
                content = RunMapping.content(report, slots, next),
                conclusion = if (conclusionTouched) state.conclusion else run.conclusion.orEmpty(),
            )
        }
    }

    /** El informe, con lo que las plazas cumplidas dejaron guardado y nada más. */
    private suspend fun reportOf(
        run: ExperimentRunRecord,
        slots: List<ExperimentSlotRecord>,
    ): ExperimentReport {
        val sessionIds = slots.mapNotNull { it.sessionId }
        val records: List<SessionRecord> = sessionIds.mapNotNull { sessions.get(it) }
        // `stepsFor` y no `stepsOf`: una sesión de un texto se lee con su paso 0 por espejo, que es lo
        // que hace que el informe vea las mismas lecturas que el panel y que el adaptativo
        val steps: List<SessionStepRecord> = records.flatMap { sessions.stepsFor(it) }
        val reports: List<FatigueReportRecord> = sessionIds.mapNotNull { fatigue.get(it) }
        return experimentReportOf(run, slots, records, steps, reports)
    }

    /**
     * La plaza que toca. Un plan que no se puede armar **no tumba el informe**: lo que el lector vino a
     * ver son los números, y la siguiente sesión es otra cosa. Se dice que no se pudo preparar en vez
     * de dejar la sección vacía.
     */
    private suspend fun nextSession(totalSessions: Int): NextSession? {
        val planned = runCatching { planExperiment() }
        planned.exceptionOrNull()?.let { failure ->
            if (failure is CancellationException) throw failure
            Log.w(TAG, "no se pudo preparar la siguiente sesión del experimento $runId", failure)
        }
        return planned.fold(
            onSuccess = { RunMapping.next(it, runId, totalSessions) },
            onFailure = { NextSession.Failed },
        )
    }

    /**
     * Guarda la conclusión. Es lo único de la fila que se puede reescribir (docs/10 §132b): una
     * interpretación se puede cambiar al volver a mirar los números, y no es una medida.
     */
    private fun saveConclusion() {
        if (_uiState.value.savingConclusion) return
        val text = _uiState.value.conclusion
        _uiState.update { it.copy(savingConclusion = true, conclusionSaved = false, conclusionFailed = false) }
        viewModelScope.launch {
            runCatching { experiments.setConclusion(runId, text) }
                .onSuccess { _uiState.update { state -> state.copy(savingConclusion = false, conclusionSaved = true) } }
                .onFailure { failure ->
                    if (failure is CancellationException) throw failure
                    Log.w(TAG, "no se pudo guardar la conclusión del experimento $runId", failure)
                    _uiState.update { state -> state.copy(savingConclusion = false, conclusionFailed = true) }
                }
        }
    }

    /**
     * Cierra el experimento con el reloj de pared. `ALREADY_DONE` no es un fallo —ya estaba cerrado, y
     * la fecha del cierre de verdad no se mueve—, así que el resultado es el mismo: se vuelve a leer y
     * la pantalla lo enseña cerrado.
     */
    private fun close() {
        if (_uiState.value.closing) return
        _uiState.update { it.copy(closing = true, closeFailed = false) }
        viewModelScope.launch {
            runCatching { experiments.finish(runId, clock.instant()) }
                .onSuccess {
                    _uiState.update { state -> state.copy(closing = false, confirmingClose = false) }
                    refresh()
                }
                .onFailure { failure ->
                    if (failure is CancellationException) throw failure
                    Log.w(TAG, "no se pudo cerrar el experimento $runId", failure)
                    _uiState.update { state -> state.copy(closing = false, closeFailed = true) }
                }
        }
    }

    private companion object {
        const val TAG = "Lectio"
    }
}
