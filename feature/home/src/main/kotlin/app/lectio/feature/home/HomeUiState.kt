package app.lectio.feature.home

import app.lectio.core.model.SessionRecord
import app.lectio.core.model.TextRecord

data class HomeUiState(
    val loading: Boolean = true,
    val texts: List<TextRecord> = emptyList(),
    /** Sesión abierta hace menos de 30 minutos, si la hay (docs/10 §103d). */
    val resumable: SessionRecord? = null,
    /** El título del texto de [resumable], si aún existe. */
    val resumableTitle: String? = null,
)

sealed interface HomeIntent {
    data class OpenText(val textId: String) : HomeIntent

    data object PasteText : HomeIntent

    data object Resume : HomeIntent

    data object OpenSettings : HomeIntent
}
