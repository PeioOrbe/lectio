package app.lectio.trainer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.AppThemeMode
import app.lectio.domain.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Lo que la Activity necesita de los ajustes: el tema fuera del lector (docs/07 §9, docs/10 §108c). */
@HiltViewModel
class MainViewModel @Inject constructor(settings: SettingsRepository) : ViewModel() {
    val appThemeMode: StateFlow<AppThemeMode> = settings.preferences
        .map { it.appThemeMode }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), AppThemeMode.SYSTEM)

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
