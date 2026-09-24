package app.lectio.feature.stats

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillType
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.domain.DrillRepository
import app.lectio.domain.SessionRepository
import app.lectio.domain.TextRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Las sesiones y sus lecturas tal como se enseñan, y los ejercicios. Los títulos salen de la
 * biblioteca y no de la sesión porque la sesión guarda el identificador del texto y no su título: si
 * el texto se renombra, la lista dice el nombre de hoy.
 *
 * **Las medias salen de los pasos** (docs/fase-6-diseno.md §2 y §5). Los de una sesión de un texto no se
 * leen de la base: su paso 0 es el espejo de la sesión ([SessionStepRecord.mirrorOf]), el mismo que el
 * repositorio escribe en la misma transacción, y leer un paso por cada sesión de meses de historial sería
 * leer la base cientos de veces para obtener lo mismo. Los de una sesión con plan sí, una vez por sesión
 * cerrada: una cerrada ya no cambia sus pasos, y se recuerdan mientras viva el ViewModel.
 */
@HiltViewModel
class StatsViewModel @Inject constructor(
    private val sessions: SessionRepository,
    texts: TextRepository,
    drills: DrillRepository,
) : ViewModel() {

    /** Los pasos de las sesiones con plan ya cerradas, por sesión. */
    private val closedSteps = HashMap<String, List<SessionStepRecord>>()

    val uiState: StateFlow<StatsUiState> = combine(
        sessions.observeAll(),
        texts.observeAll().map { list -> list.associate { it.id to it.title } },
        histories(drills),
    ) { records, titles, histories ->
        // Solo las cerradas: una sesión abierta no tiene ni WPM real ni comprensión, y enseñarla
        // con ceros sería enseñar una medida que nadie hizo.
        val closed = records.filter { !it.isOpen }
        val withSteps = closed.map { it to stepsOf(it) }
        StatsUiState(
            loading = false,
            sessions = withSteps.map { (session, steps) -> sessionRowOf(session, steps, titles) },
            summary = summaryOf(
                readings = withSteps.flatMap { (session, steps) -> readingsOf(session, steps) },
                sessions = closed.size,
                hasPlans = closed.any { it.planKind != SessionPlanKind.READING },
            ),
            drills = drillStatsOf(histories),
        )
    }.catch {
        // Una lectura de Room que falla se dice (docs/07 §8), y no se lleva el proceso.
        if (it is CancellationException) throw it
        Log.w(TAG, "no se pudieron leer las estadísticas", it)
        emit(StatsUiState(loading = false, failed = true))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), StatsUiState())

    private suspend fun stepsOf(session: SessionRecord): List<SessionStepRecord> =
        if (session.planKind == SessionPlanKind.READING) {
            emptyList()
        } else {
            closedSteps.getOrPut(session.id) { sessions.stepsOf(session.id) }
        }

    private companion object {
        const val TAG = "Lectio"
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

/** El historial de cada ejercicio, al día: vuelve a emitir con cada pasada guardada. */
private fun histories(drills: DrillRepository): Flow<Map<DrillType, List<DrillResultRecord>>> =
    combine(DRILL_ORDER.map { type -> drills.observeHistory(type).map { type to it } }) { it.toMap() }
