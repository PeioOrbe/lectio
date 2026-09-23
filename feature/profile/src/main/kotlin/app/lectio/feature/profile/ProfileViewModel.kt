package app.lectio.feature.profile

import android.util.Log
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
 * leer, la pantalla lo dice en lugar de quedarse cargando. En los dos casos, con la cadena
 * traducida: la excepción va al registro, porque los mensajes del dominio están escritos para quien
 * depura, en español y con referencias a la documentación.
 */
@HiltViewModel
class ProfileViewModel @Inject constructor(
    observeLevelStatus: ObserveLevelStatus,
    private val changeLevel: ChangeCurrentLevel,
) : ViewModel() {
    /** El nivel al que no se pudo pasar, mientras el aviso siga abierto. */
    private val notice = MutableStateFlow<Int?>(null)

    val uiState: StateFlow<ProfileUiState> = combine(
        observeLevelStatus()
            .map { overview -> overview?.let(ProfileMapping::state) ?: ProfileUiState() }
            .catch {
                Log.w(TAG, "no se pudo leer el perfil", it)
                emit(ProfileUiState(loading = false, failed = true))
            },
        notice,
    ) { state, notice -> state.copy(levelChangeFailed = notice) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ProfileUiState())

    fun onIntent(intent: ProfileIntent) {
        when (intent) {
            is ProfileIntent.ChangeLevel -> viewModelScope.launch {
                // el dominio se niega a saltar (docs/10 §90b): el aviso dice a qué nivel, y el registro por qué
                runCatching { changeLevel(intent.levelId) }
                    .onFailure {
                        if (it is CancellationException) throw it
                        Log.w(TAG, "no se pudo pasar al nivel ${intent.levelId}", it)
                        notice.value = intent.levelId
                    }
            }
            ProfileIntent.DismissNotice -> notice.value = null
        }
    }

    private companion object {
        const val TAG = "Lectio"
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
