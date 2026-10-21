package app.lectio.feature.strength

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * «Todas las sesiones» (fase 12, capa E, G825): todas, al día, con la subida en curso y la grabación activa, como las
 * últimas de Fuerza ([StrengthMapping.recent]). **Solo lee**: no sube nada —eso lo hace Fuerza, que sigue debajo en la
 * pila— ni cierra ninguna interrumpida.
 */
@HiltViewModel
class SessionsViewModel @Inject constructor(
    host: StrengthRecordingHost,
    recordings: StrengthRecordings,
) : ViewModel() {
    // La zona se lee aquí, como en Fuerza: las capturas pasan horas ya convertidas.
    val uiState: StateFlow<SessionsUiState> =
        combine(recordings.all(), recordings.progress, host.active) { rows, progress, active ->
            SessionsUiState(StrengthMapping.recent(rows, progress, active?.sessionId, ZoneId.systemDefault()))
        }.catch { emit(SessionsUiState(RecentSessions.Failed)) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, SessionsUiState())
}
