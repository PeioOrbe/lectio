package app.lectio.feature.strength

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.StrengthExercise
import app.lectio.domain.strength.ObserveStrengthPanel
import app.lectio.engine.strength.StrengthPanel
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * El panel de la fuerza (fase 12, capa E, G825): el de las últimas [StrengthPanel.DEFAULT_WEEKS] semanas, al día
 * (`ObserveStrengthPanel` vuelve a calcularlo cuando cambia lo que lee: una serie corregida, un peso apuntado), y la
 * pestaña que se mira. **No calcula nada**: el panel entero es del motor.
 */
@HiltViewModel
class StrengthPanelViewModel @Inject constructor(observe: ObserveStrengthPanel) : ViewModel() {
    private val chosen = MutableStateFlow<StrengthExercise?>(null)

    // La zona se lee aquí, como en Fuerza: las capturas pasan días ya convertidos.
    private val zone = ZoneId.systemDefault()

    private val content = observe(StrengthPanel.DEFAULT_WEEKS)
        .map<StrengthPanel, PanelContent> { panel ->
            PanelContent.Ready(
                panel = panel,
                fromDate = panel.from.atZone(zone).toLocalDate(),
                untilDate = panel.until.atZone(zone).toLocalDate(),
            )
        }
        .catch { emit(PanelContent.Failed) }

    val uiState: StateFlow<StrengthPanelUiState> = combine(content, chosen) { now, exercise ->
        StrengthPanelUiState(content = now, chosen = exercise)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, StrengthPanelUiState())

    fun onIntent(intent: PanelIntent) {
        when (intent) {
            is PanelIntent.Select -> chosen.value = intent.exercise
            // la navegación la resuelve la ruta
            PanelIntent.Back -> Unit
        }
    }
}
