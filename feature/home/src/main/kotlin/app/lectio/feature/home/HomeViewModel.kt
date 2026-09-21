package app.lectio.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.SessionRecord
import app.lectio.domain.LibraryEntry
import app.lectio.domain.ObserveLibrary
import app.lectio.domain.ObserveTextOverview
import app.lectio.domain.ProfileRepository
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.TextOverview
import app.lectio.engine.adaptive.LevelDefinition
import app.lectio.engine.adaptive.LevelTable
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
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * El inicio (docs/07 §8): la sesión que se puede retomar, el trozo con el que seguir, los textos
 * más recientes y, desde la fase 5, el nivel vigente del perfil para la entrada «Entrenar». La
 * lógica está en [HomeMapping], que es lo que se prueba; aquí solo se juntan los flujos. La ficha de
 * cada texto y la biblioteca entera son de `:feature:library`; el plan del programa, de `:feature:profile`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HomeViewModel @Inject constructor(
    observeLibrary: ObserveLibrary,
    observeTextOverview: ObserveTextOverview,
    profiles: ProfileRepository,
    levelTable: LevelTable,
    private val lifecycle: SessionLifecycle,
) : ViewModel() {
    private val resumable = MutableStateFlow<SessionRecord?>(null)

    /**
     * La biblioteca se colecta una sola vez y se reparte: es un flujo frío sobre tres consultas de
     * Room (los textos, los trozos y los resúmenes de lectura) y aquí lo miran dos ramas, la lista y
     * la ficha del texto con el que se sigue. Se comparte y no se convierte en estado con valor
     * inicial: una lista vacía de salida haría parpadear el mensaje de biblioteca vacía.
     */
    private val library: Flow<List<LibraryEntry>> = observeLibrary()
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), replay = 1)

    /**
     * La ficha del texto con el que se sigue leyendo. Se vuelve a pedir solo cuando cambia de texto:
     * la biblioteca emite con cada sesión guardada, y volver a observar la misma ficha en cada
     * emisión costaría una consulta por bloque.
     */
    private val continueOverview: Flow<TextOverview?> = library
        .map { HomeMapping.continueCandidate(it)?.text?.id }
        .distinctUntilChanged()
        .flatMapLatest { textId -> if (textId == null) flowOf(null) else observeTextOverview(textId) }

    /** El nivel vigente del perfil (docs/07 §6), para el subtítulo de «Entrenar»; null sin fila. */
    private val currentLevel: Flow<LevelDefinition?> = profiles.observe(SessionLifecycle.LOCAL_PROFILE)
        .map { profile -> profile?.let { p -> levelTable.levels.firstOrNull { it.id == p.currentLevel } } }
        .distinctUntilChanged()

    val uiState: StateFlow<HomeUiState> =
        combine(library, continueOverview, resumable, currentLevel) { entries, overview, session, level ->
            HomeMapping.state(entries, overview, session, level)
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
