package app.lectio.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.SessionRecord
import app.lectio.domain.LibraryEntry
import app.lectio.domain.ObserveLibrary
import app.lectio.domain.ObserveTextOverview
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.TextOverview
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * El inicio (docs/07 §8): la sesión que se puede retomar, el trozo con el que seguir y los textos
 * más recientes. La lógica está en [HomeMapping], que es lo que se prueba; aquí solo se juntan los
 * flujos. La ficha de cada texto y la biblioteca entera son de `:feature:library`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HomeViewModel @Inject constructor(
    observeLibrary: ObserveLibrary,
    observeTextOverview: ObserveTextOverview,
    private val lifecycle: SessionLifecycle,
) : ViewModel() {
    private val resumable = MutableStateFlow<SessionRecord?>(null)

    private val library: Flow<List<LibraryEntry>> = observeLibrary()

    /**
     * La ficha del texto con el que se sigue leyendo. Se vuelve a pedir solo cuando cambia de texto:
     * la biblioteca emite con cada sesión guardada, y volver a observar la misma ficha en cada
     * emisión costaría una consulta por bloque.
     */
    private val continueOverview: Flow<TextOverview?> = library
        .map { HomeMapping.continueCandidate(it)?.text?.id }
        .distinctUntilChanged()
        .flatMapLatest { textId -> if (textId == null) flowOf(null) else observeTextOverview(textId) }

    val uiState: StateFlow<HomeUiState> =
        combine(library, continueOverview, resumable) { entries, overview, session ->
            HomeMapping.state(entries, overview, session)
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
