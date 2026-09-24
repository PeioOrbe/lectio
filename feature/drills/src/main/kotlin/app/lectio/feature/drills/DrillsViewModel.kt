package app.lectio.feature.drills

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.domain.DrillRepository
import app.lectio.domain.ObserveLibrary
import app.lectio.domain.ObserveTextOverview
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * La lista de ejercicios, al día con cada pasada guardada: el historial de los ocho, y de él su nivel y su
 * último umbral ([DrillsMapping]); y el trozo de «Seguir leyendo», para leerlo en dos columnas (docs/10
 * §119c), al día con cada lectura. La ficha del texto se vuelve a pedir solo cuando cambia de texto, como
 * en el inicio.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DrillsViewModel @Inject constructor(
    drills: DrillRepository,
    observeLibrary: ObserveLibrary,
    observeTextOverview: ObserveTextOverview,
) : ViewModel() {
    private val columnsText: Flow<ColumnsText?> = observeLibrary()
        .map { DrillsMapping.continueCandidate(it)?.text?.id }
        .distinctUntilChanged()
        .flatMapLatest { textId ->
            if (textId == null) flowOf(null) else observeTextOverview(textId).map(DrillsMapping::columnsText)
        }

    private val histories = combine(DrillFamily.ORDER.map { type -> drills.observeHistory(type) }) { histories ->
        DrillFamily.ORDER.zip(histories.toList()).toMap()
    }

    val uiState: StateFlow<DrillsUiState> =
        combine(histories, columnsText) { byType, columns -> DrillsMapping.state(byType, columns) as DrillsUiState }
            .catch { emit(DrillsUiState.Failed) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), DrillsUiState.Loading)

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
