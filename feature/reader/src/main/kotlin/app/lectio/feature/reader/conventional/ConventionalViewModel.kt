package app.lectio.feature.reader.conventional

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionOrigin
import app.lectio.domain.DeviceContext
import app.lectio.domain.PrepareReading
import app.lectio.domain.RecordBlock
import app.lectio.domain.SessionLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Lo que la pantalla del modo 1 puede hacer. */
sealed interface ConventionalIntent {
    /** «He terminado»: cierra la sesión con el tiempo que llevaba el cronómetro. */
    data object Finish : ConventionalIntent

    data object Leave : ConventionalIntent
}

sealed interface ConventionalEvent {
    data object Exit : ConventionalEvent

    data class Measure(val sessionId: String) : ConventionalEvent
}

/** El texto en pantalla, mientras se lee. */
sealed interface ConventionalUiState {
    data object Loading : ConventionalUiState

    data class Reading(
        val title: String,
        val content: String,
        val wordCount: Int,
    ) : ConventionalUiState

    data class Failed(val reason: String) : ConventionalUiState
}

/**
 * **Modo 1 — lectura convencional** (docs/07 §2.4): texto maquetado, **sin ritmo impuesto**, y
 * cronometrado. Es la condición de control de todos los experimentos de docs/08 §3 y lo que la
 * línea base lee (docs/10 §84d).
 *
 * Mínimo a propósito, que es lo que la fase 3 necesita: no lleva el marcapasos opcional de §2.4,
 * que cambia la naturaleza de la condición de control y por eso tiene su propio ajuste; ese queda
 * para la fase 4, con el resto de modos.
 *
 * El cronómetro es `System.nanoTime` y no el reloj de pared (`CLAUDE.md`, regla 4): el tiempo de
 * lectura es **la medida** de este modo —no hay presentación que temporizar—, y un ajuste de hora
 * a mitad de la lectura le metería minutos.
 */
@HiltViewModel
class ConventionalViewModel @Inject constructor(
    private val prepare: PrepareReading,
    private val lifecycle: SessionLifecycle,
) : ViewModel() {

    private val _uiState = MutableStateFlow<ConventionalUiState>(ConventionalUiState.Loading)
    val uiState: StateFlow<ConventionalUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<ConventionalEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<ConventionalEvent> = _events.asSharedFlow()

    private var startedAtNanos: Long = 0
    private var session: app.lectio.core.model.SessionRecord? = null
    private var words: Int = 0

    fun start(
        textId: String,
        segmentId: String?,
        device: DeviceContext,
        origin: SessionOrigin,
    ) {
        if (session != null || _uiState.value is ConventionalUiState.Reading) return
        viewModelScope.launch {
            val material = runCatching { prepare(textId, segmentId) }.getOrElse {
                _uiState.value = ConventionalUiState.Failed(it.message.orEmpty())
                return@launch
            }
            words = material.segment?.wordCount ?: material.text.wordCount
            session = lifecycle.start(
                material = material,
                mode = ReadingMode.CONVENTIONAL,
                device = device,
                // En el modo 1 no hay velocidad pedida: la impone el lector, no la app. Se guarda
                // la de los ajustes solo como contexto de la sesión, y el WPM que cuenta es el real.
                initialWpm = material.snapshot.maxWpm,
                origin = origin,
            )
            startedAtNanos = System.nanoTime()
            _uiState.value = ConventionalUiState.Reading(
                title = material.text.title,
                content = material.content,
                wordCount = words,
            )
        }
    }

    fun onIntent(intent: ConventionalIntent) {
        when (intent) {
            ConventionalIntent.Leave -> _events.tryEmit(ConventionalEvent.Exit)
            ConventionalIntent.Finish -> finish()
        }
    }

    /**
     * Cierra la sesión con lo único que este modo mide: cuántas palabras y cuánto tardó. El resto
     * de agregados se quedan a cero **porque no los hubo**, no porque no se sepan: en el modo 1 no
     * hay retrocesos ni cambios de velocidad que contar, y el timing de presentación no existe.
     */
    private fun finish() {
        val open = session ?: return
        session = null
        val elapsed = System.nanoTime() - startedAtNanos
        viewModelScope.launch {
            val closed = lifecycle.finish(
                open.copy(
                    wordsPresented = words,
                    activeMillis = elapsed / RecordBlock.NANOS_PER_MILLI,
                    achievedWpm = RecordBlock.wpm(words, elapsed),
                ),
                completed = true,
            )
            _events.tryEmit(ConventionalEvent.Measure(closed.id))
        }
    }
}
