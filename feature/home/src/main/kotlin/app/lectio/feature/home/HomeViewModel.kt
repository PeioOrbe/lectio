package app.lectio.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.SessionRecord
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.TextRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class HomeViewModel @Inject constructor(
    texts: TextRepository,
    private val lifecycle: SessionLifecycle,
) : ViewModel() {
    private val resumable = MutableStateFlow<SessionRecord?>(null)

    val uiState: StateFlow<HomeUiState> = combine(texts.observeAll(), resumable) { list, session ->
        HomeUiState(
            loading = false,
            texts = list,
            resumable = session,
            resumableTitle = session?.textId?.let { id -> list.firstOrNull { it.id == id }?.title },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), HomeUiState())

    init {
        refreshResumable()
    }

    /** Vuelve a mirar si hay sesión que retomar: al volver del lector, la que había puede haberse cerrado. */
    fun refreshResumable() {
        viewModelScope.launch { resumable.value = lifecycle.resumable() }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
