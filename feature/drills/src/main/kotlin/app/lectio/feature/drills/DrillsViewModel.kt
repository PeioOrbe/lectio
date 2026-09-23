package app.lectio.feature.drills

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.domain.DrillRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * La lista de ejercicios, al día con cada pasada guardada: el historial de los ocho, y de él su nivel y su
 * último umbral ([DrillsMapping]).
 */
@HiltViewModel
class DrillsViewModel @Inject constructor(drills: DrillRepository) : ViewModel() {
    val uiState: StateFlow<DrillsUiState> =
        combine(DrillFamily.ORDER.map { type -> drills.observeHistory(type) }) { histories ->
            DrillsMapping.state(DrillFamily.ORDER.zip(histories.toList()).toMap()) as DrillsUiState
        }
            .catch { emit(DrillsUiState.Failed) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), DrillsUiState.Loading)

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
