package app.lectio.feature.importer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.TextGenre
import app.lectio.domain.ImportOutcome
import app.lectio.domain.ImportPastedText
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Pegar texto (hueco G6), o recibirlo de otra app (docs/05 §2.4, docs/10 §67b). Guardar abre el
 * lector en el primer trozo del texto.
 */
@HiltViewModel
class PasteTextViewModel internal constructor(
    private val importText: suspend (title: String, text: String, genre: TextGenre) -> ImportOutcome,
) : ViewModel() {
    @Inject constructor(importPastedText: ImportPastedText) : this(
        { title, text, genre -> importPastedText(title, text, genre) },
    )

    private val _uiState = MutableStateFlow(PasteTextUiState())
    val uiState: StateFlow<PasteTextUiState> = _uiState.asStateFlow()

    private val _saved = MutableSharedFlow<PasteTextSaved>()
    val saved: SharedFlow<PasteTextSaved> = _saved.asSharedFlow()

    private var prefilled = false

    /**
     * El texto compartido desde otra app, una sola vez por ViewModel: al girar la pantalla no pisa
     * lo que el usuario ya haya cambiado.
     */
    fun prefill(text: String?) {
        if (prefilled || text.isNullOrBlank()) return
        prefilled = true
        _uiState.update { it.copy(text = text, approxWords = approxWords(text), shared = true, error = null) }
    }

    fun onIntent(intent: PasteTextIntent) {
        when (intent) {
            is PasteTextIntent.TitleChanged -> _uiState.update { it.copy(title = intent.title) }
            is PasteTextIntent.TextChanged -> _uiState.update {
                it.copy(text = intent.text, approxWords = approxWords(intent.text), error = null)
            }
            is PasteTextIntent.GenreChanged -> _uiState.update { it.copy(genre = intent.genre) }
            PasteTextIntent.Save -> save()
            PasteTextIntent.Back -> Unit // lo resuelve la navegación
        }
    }

    private fun save() {
        val state = _uiState.value
        if (state.text.isBlank()) {
            _uiState.update { it.copy(error = PasteTextError.EMPTY) }
            return
        }
        _uiState.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            val outcome = runCatching { importText(state.title, state.text, state.genre) }
            outcome.onSuccess { result ->
                _uiState.update { it.copy(saving = false) }
                _saved.emit(
                    PasteTextSaved(
                        textId = result.text.id,
                        alreadyExisted = result.alreadyExisted,
                        segmentId = result.firstChunk?.id,
                        restored = result.restored,
                    ),
                )
            }.onFailure {
                _uiState.update { it.copy(saving = false, error = PasteTextError.FAILED) }
            }
        }
    }

    private fun approxWords(text: String): Int = text.split(WHITESPACE).count { it.isNotBlank() }

    private companion object {
        val WHITESPACE = Regex("\\s+")
    }
}
