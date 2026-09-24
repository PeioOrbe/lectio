package app.lectio.feature.profile

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.coherent
import app.lectio.domain.PlanProgramSession
import app.lectio.domain.ProgramPlan
import app.lectio.domain.SettingsRepository
import app.lectio.domain.SuggestedStart
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * El plan de la próxima sesión del programa (docs/02 §4, docs/07 §6): lo pide al dominio
 * (`PlanProgramSession`) y le añade el WPM de partida con su procedencia (`SuggestedStart`, docs/07
 * §2.4) y las fijaciones por renglón de las preferencias, que ningún nivel fija. Se vuelve a pedir
 * cada vez que la pantalla vuelve a estar delante ([refresh]): al terminar una sesión y su
 * cuestionario, el plan es otro trozo.
 *
 * Un fallo se dice con la cadena traducida y va al registro con su excepción: los mensajes del
 * dominio están escritos para quien depura, en español y con referencias a la documentación.
 */
@HiltViewModel
class TrainViewModel @Inject constructor(
    private val plan: PlanProgramSession,
    private val suggestedStart: SuggestedStart,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val _uiState = MutableStateFlow<TrainUiState>(TrainUiState.Loading)
    val uiState: StateFlow<TrainUiState> = _uiState.asStateFlow()

    /**
     * Vuelve a planificar. Pasa antes por [TrainUiState.Loading]: mientras se replanifica, el
     * «Empezar» del plan viejo no debe poder abrir un trozo que la sesión que acaba de cerrarse ya leyó.
     */
    fun refresh() {
        _uiState.value = TrainUiState.Loading
        viewModelScope.launch {
            // un fallo se dice; la cancelación no es un fallo y sigue su camino
            _uiState.value = runCatching { load() }
                .onFailure { if (it is CancellationException) throw it }
                .getOrElse {
                    Log.w(TAG, "no se pudo planificar la sesión del programa", it)
                    TrainUiState.Failed
                }
        }
    }

    private suspend fun load(): TrainUiState = when (val planned = plan()) {
        is ProgramPlan.NoText -> TrainMapping.noText(planned)
        is ProgramPlan.Ready -> TrainMapping.ready(
            plan = planned,
            suggestion = suggestedStart(planned.genre, planned.mode),
            fixationsPerLine = settings.preferences.first().coherent().fixationsPerLine,
        )
    }

    private companion object {
        const val TAG = "Lectio"
    }
}
