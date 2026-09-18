package app.lectio.feature.importer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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

@HiltViewModel
class PasteTextViewModel @Inject constructor(private val importPastedText: ImportPastedText) : ViewModel() {
    private val _uiState = MutableStateFlow(PasteTextUiState())
    val uiState: StateFlow<PasteTextUiState> = _uiState.asStateFlow()

    private val _saved = MutableSharedFlow<PasteTextSaved>()
    val saved: SharedFlow<PasteTextSaved> = _saved.asSharedFlow()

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
            val outcome = runCatching { importPastedText(state.title, state.text, state.genre) }
            outcome.onSuccess { result ->
                _uiState.update { it.copy(saving = false) }
                _saved.emit(PasteTextSaved(result.text.id, result.alreadyExisted))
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
