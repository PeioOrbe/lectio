package app.lectio.feature.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.SessionRecord
import app.lectio.domain.SessionRepository
import app.lectio.domain.TextRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Las sesiones tal como se enseñan. Los títulos salen de la biblioteca y no de la sesión porque
 * la sesión guarda el identificador del texto y no su título: si el texto se renombra, la lista
 * dice el nombre de hoy.
 */
@HiltViewModel
class StatsViewModel @Inject constructor(
    sessions: SessionRepository,
    texts: TextRepository,
) : ViewModel() {

    val uiState: StateFlow<StatsUiState> = combine(
        sessions.observeAll(),
        texts.observeAll().map { list -> list.associate { it.id to it.title } },
    ) { records, titles ->
        // Solo las cerradas: una sesión abierta no tiene ni WPM real ni comprensión, y enseñarla
        // con ceros sería enseñar una medida que nadie hizo.
        val rows = records.filter { it.endedAt != null }.map { it.toRow(titles) }
        StatsUiState(loading = false, sessions = rows, summary = summaryOf(rows))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), StatsUiState())

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

private fun SessionRecord.toRow(titles: Map<String, String>) = SessionRow(
    id = id,
    title = textId?.let { titles[it] }.orEmpty(),
    startedAt = startedAt,
    mode = mode,
    achievedWpm = achievedWpm,
    comprehension = comprehension,
    effectiveWpm = effectiveWpm,
    excluded = excludedFromAnalysis,
)
