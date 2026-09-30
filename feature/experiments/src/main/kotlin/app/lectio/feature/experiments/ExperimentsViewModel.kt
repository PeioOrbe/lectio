package app.lectio.feature.experiments

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.domain.DeviceContext
import app.lectio.domain.ExperimentRepository
import app.lectio.domain.PlanTransferSession
import app.lectio.domain.SessionRepository
import app.lectio.domain.StartTransferRound
import app.lectio.domain.TransferPlan
import app.lectio.domain.TransferRepository
import app.lectio.domain.TransferSchedule
import app.lectio.domain.trainingSessionsIn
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
 * La lista de experimentos (docs/02 §4, docs/08 §2–§4): los cinco del catálogo, los que ya se
 * preregistraron con lo que llevan hecho, y la ronda de pruebas de transferencia.
 *
 * Se vuelve a leer cada vez que la pantalla pasa a primer plano ([refresh], KDoc de [ExperimentsRoute]):
 * al volver de una sesión, las plazas cumplidas son otras y la ronda puede haber vencido.
 *
 * **Aquí no se decide nada.** El catálogo es `ExperimentCatalog`, el calendario de la ronda es
 * `TransferSchedule` y el plan de la ronda es `PlanTransferSession`: esta clase los lee y los pasa a
 * [ExperimentsMapping]. Lo único que no sale de un caso de uso es cuántas sesiones faltan para la
 * siguiente ronda, y eso también se le pregunta a `TransferSchedule` en lugar de volver a escribir su
 * regla, porque un recuento propio podría contradecir a la ronda que él dispara.
 *
 * **Lo único que escribe es la sesión de la ronda** ([start], `StartTransferRound`), con sus pasos y sus
 * filas de `transfer_test`. Preregistrar es de la pantalla del formulario y cerrar, de la del informe.
 */
@HiltViewModel
class ExperimentsViewModel @Inject constructor(
    private val experiments: ExperimentRepository,
    private val transfers: TransferRepository,
    private val sessions: SessionRepository,
    private val planTransfer: PlanTransferSession,
    private val startRound: StartTransferRound,
) : ViewModel() {
    private val _uiState = MutableStateFlow(ExperimentsUiState())
    val uiState: StateFlow<ExperimentsUiState> = _uiState.asStateFlow()

    private val _startedSession = MutableStateFlow<String?>(null)

    /**
     * La sesión de la ronda que «Empezar la ronda» acaba de escribir, hasta que la navegación la recoge
     * ([onStartHandled]). Va aparte del estado de la pantalla, como en `TrainViewModel`: un [refresh] a
     * mitad no puede perderla, o la ronda quedaría escrita sin que nadie fuera a ella.
     */
    val startedSession: StateFlow<String?> = _startedSession.asStateFlow()

    private var loading: Job? = null

    /** La ronda que «Empezar la ronda» escribiría, tal como la planificó el dominio; null si no toca. */
    private var currentRound: TransferPlan.Ready? = null

    fun onIntent(intent: ExperimentsIntent) {
        when (intent) {
            ExperimentsIntent.Retry -> refresh()
            // los demás los resuelve la ruta: StartRound necesita el dispositivo, y el resto es navegación
            is ExperimentsIntent.Preregister,
            is ExperimentsIntent.OpenRun,
            ExperimentsIntent.StartRound,
            ExperimentsIntent.Back,
            -> Unit
        }
    }

    /**
     * Vuelve a leerlo todo. Un fallo se dice; la cancelación no es un fallo y sigue su camino.
     *
     * **El plan viejo deja de valer en el acto**, como en `TrainViewModel`: mientras se vuelve a leer,
     * «Empezar la ronda» no debe poder escribir una ronda con un texto que la sesión que acaba de
     * cerrarse ya leyó.
     */
    fun refresh() {
        currentRound = null
        _uiState.update { it.copy(content = ExperimentsContent.Loading, roundFailed = false) }
        loading?.cancel()
        loading = viewModelScope.launch {
            runCatching { load() }
                .onFailure { failure ->
                    if (failure is CancellationException) throw failure
                    Log.w(TAG, "no se pudo leer el estado de los experimentos", failure)
                    _uiState.update { it.copy(content = ExperimentsContent.Failed) }
                }
        }
    }

    private suspend fun load() {
        val runs = experiments.observeRuns().first()
            .map { record -> ExperimentsMapping.run(record, experiments.slotsOf(record.id)) }
        _uiState.update {
            it.copy(
                content = ExperimentsContent.Ready(
                    catalog = ExperimentsMapping.catalog(),
                    runs = runs,
                    running = runs.firstOrNull { row -> !row.closed },
                    transfer = transferCard(),
                ),
            )
        }
    }

    /**
     * La ronda que toca con lo que se puede hacer de ella, o cuántas sesiones de entrenamiento faltan
     * para la siguiente. `PlanTransferSession` devuelve null justo cuando no toca ninguna, y entonces
     * hay que contar: las filas se vuelven a leer para eso, que es lo que cuesta no tener dos recuentos.
     */
    private suspend fun transferCard(): TransferCard {
        val plan = planTransfer()
        if (plan != null) {
            // el plan se guarda **solo si se puede hacer alguna lectura**: una ronda que falta entera no
            // tiene nada que escribir, y así `currentRound` y el botón dicen lo mismo por construcción
            currentRound = plan as? TransferPlan.Ready
            return ExperimentsMapping.transfer(plan)
        }
        val rows = sessions.observeAll().first()
        val tests = transfers.all()
        val done = TransferSchedule.doneIn(tests, rows)
        return TransferCard.NotDue(ExperimentsMapping.sessionsUntilNextRound(trainingSessionsIn(rows), done))
    }

    /**
     * Escribe la sesión de la ronda que toca, en [device], con sus pasos y su fila por prueba
     * (`StartTransferRound`). No hace nada si no toca ronda o si ya está empezando: un doble toque no
     * deja dos rondas.
     */
    fun start(device: DeviceContext) {
        val planned = currentRound ?: return
        if (_uiState.value.startingRound) return
        _uiState.update { it.copy(startingRound = true, roundFailed = false) }
        viewModelScope.launch {
            runCatching { startRound(planned, device) }
                .onSuccess { sessionId ->
                    _startedSession.value = sessionId
                    _uiState.update { it.copy(startingRound = false) }
                }
                .onFailure { failure ->
                    if (failure is CancellationException) throw failure
                    Log.w(TAG, "no se pudo empezar la ronda de transferencia", failure)
                    _uiState.update { it.copy(startingRound = false, roundFailed = true) }
                }
        }
    }

    /** La navegación ya fue a la sesión empezada: no hay que volver a ir. */
    fun onStartHandled() {
        _startedSession.value = null
    }

    private companion object {
        const val TAG = "Lectio"
    }
}
