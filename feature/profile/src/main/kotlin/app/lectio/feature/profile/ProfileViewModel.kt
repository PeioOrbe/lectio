package app.lectio.feature.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.domain.ChangeCurrentLevel
import app.lectio.domain.ObserveLevelStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * El perfil y los niveles (docs/07 §6): los nueve al día, con el veredicto de cada uno calculado por
 * el dominio con el mismo filtro que el cierre de una sesión. La lógica está en [ProfileMapping],
 * que es lo que se prueba; aquí solo se juntan los flujos.
 *
 * Cambiar de nivel puede fallar —un nivel cerrado, una base sin sembrar— y se dice en un aviso
 * cerrable, sin dejar ningún control desactivado (docs/07 §8). Si el perfil entero no se puede
 * leer, la pantalla lo dice en lugar de quedarse cargando.
 */
@HiltViewModel
class ProfileViewModel @Inject constructor(
    observeLevelStatus: ObserveLevelStatus,
    private val changeLevel: ChangeCurrentLevel,
) : ViewModel() {
    private val notice = MutableStateFlow<String?>(null)

    val uiState: StateFlow<ProfileUiState> = combine(
        observeLevelStatus()
            .map { overview -> overview?.let(ProfileMapping::state) ?: ProfileUiState() }
            .catch { emit(ProfileUiState(loading = false, failure = it.message.orEmpty())) },
        notice,
    ) { state, notice -> state.copy(notice = notice) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ProfileUiState())

    fun onIntent(intent: ProfileIntent) {
        when (intent) {
            is ProfileIntent.ChangeLevel -> viewModelScope.launch {
                // el dominio se niega a saltar (docs/10 §90b); lo que diga, en el aviso
                runCatching { changeLevel(intent.levelId) }
                    .onFailure { if (it is CancellationException) throw it else notice.value = it.message.orEmpty() }
            }
            ProfileIntent.DismissNotice -> notice.value = null
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
