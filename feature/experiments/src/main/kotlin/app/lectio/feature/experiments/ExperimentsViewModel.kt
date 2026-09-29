package app.lectio.feature.experiments

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.domain.ExperimentRepository
import app.lectio.domain.PlanTransferSession
import app.lectio.domain.SessionRepository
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
 */
@HiltViewModel
class ExperimentsViewModel @Inject constructor(
    private val experiments: ExperimentRepository,
    private val transfers: TransferRepository,
    private val sessions: SessionRepository,
    private val planTransfer: PlanTransferSession,
) : ViewModel() {
    private val _uiState = MutableStateFlow(ExperimentsUiState())
    val uiState: StateFlow<ExperimentsUiState> = _uiState.asStateFlow()

    private var loading: Job? = null

    fun onIntent(intent: ExperimentsIntent) {
        when (intent) {
            ExperimentsIntent.Retry -> refresh()
            // los demás son navegación, y los resuelve la ruta
            is ExperimentsIntent.Preregister, is ExperimentsIntent.OpenRun, ExperimentsIntent.Back -> Unit
        }
    }

    /** Vuelve a leerlo todo. Un fallo se dice; la cancelación no es un fallo y sigue su camino. */
    fun refresh() {
        _uiState.update { it.copy(content = ExperimentsContent.Loading) }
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
        if (plan != null) return ExperimentsMapping.transfer(plan)
        val rows = sessions.observeAll().first()
        val tests = transfers.all()
        val done = TransferSchedule.doneIn(tests, rows)
        return TransferCard.NotDue(ExperimentsMapping.sessionsUntilNextRound(trainingSessionsIn(rows), done))
    }

    private companion object {
        const val TAG = "Lectio"
    }
}
