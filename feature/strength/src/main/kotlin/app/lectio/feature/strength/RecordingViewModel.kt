package app.lectio.feature.strength

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.domain.strength.LiveRecording
import app.lectio.domain.strength.StrengthTimer
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * La pantalla de grabación de la sesión [bind] (fase 12, G750; contrato de la capa B §6.1). **No es dueña de la
 * grabación**: la grabación es del proceso (`StrengthRecorder.active`) y sus vigilantes también
 * ([StrengthRecordingHost]); esta pantalla la mira, pide pararla y, cuando acaba —la pare quien la pare: el usuario,
 * la batería o la cámara—, dice que hay que ir a «Sesión terminada» ([ended]).
 *
 * Si al abrirse la sesión ya no es la que se graba —el proceso murió y la navegación restauró esta pantalla, o la
 * batería la paró con la app en segundo plano—, va directamente a «Sesión terminada», que la cierra como interrumpida
 * si hace falta.
 *
 * **El tiempo corre con el reloj monótono** (`LiveRecording.elapsedMicros`); [StrengthTimer] solo dice cada cuánto se
 * vuelve a mirar ([TICK_MILLIS]), así que esperar de más retrasa el refresco y no cambia la cifra. Es el `delay` de la
 * app, por el puerto de `:domain`, y en los tests un reloj que avanza cuando el test lo dice.
 */
@HiltViewModel
class RecordingViewModel @Inject constructor(
    private val host: StrengthRecordingHost,
    private val timer: StrengthTimer,
) : ViewModel() {
    private val mutableState = MutableStateFlow(RecordingUiState())
    val uiState: StateFlow<RecordingUiState> = mutableState.asStateFlow()

    private val mutableEnded = MutableStateFlow<String?>(null)

    /** La sesión que acabó, hasta que la navegación la recoge ([onEndedHandled]) y va a «Sesión terminada». */
    val ended: StateFlow<String?> = mutableEnded.asStateFlow()

    private var sessionId: String? = null
    private var recording: LiveRecording? = null
    private var stopRequested = false

    /** La sesión de la ruta. Una vez: la pantalla se puede recomponer, y la grabación no cambia. */
    fun bind(sessionId: String) {
        if (this.sessionId != null) return
        this.sessionId = sessionId
        val live = host.active.value?.takeIf { it.sessionId == sessionId }
        if (live == null) {
            mutableEnded.value = sessionId
            return
        }
        recording = live
        viewModelScope.launch {
            live.status.collect { status ->
                mutableState.update { RecordingMapping.withStatus(it, status, stopRequested) }
            }
        }
        viewModelScope.launch { tick(live) }
        viewModelScope.launch {
            host.ending(sessionId).first { it != null }
            mutableEnded.value = sessionId
        }
    }

    fun onIntent(intent: RecordingIntent) {
        when (intent) {
            RecordingIntent.Stop -> stop()
            RecordingIntent.Back -> mutableState.update { it.copy(backHint = true) }
        }
    }

    /** La navegación ya fue a «Sesión terminada». */
    fun onEndedHandled() {
        mutableEnded.value = null
    }

    /** Una vez: el segundo toque llega con la parada en marcha, y parar es una sola vez de todos modos. */
    private fun stop() {
        val live = recording ?: return
        if (stopRequested) return
        stopRequested = true
        mutableState.update { it.copy(stopping = true) }
        host.stop(live)
    }

    /** El tiempo grabado, cada [TICK_MILLIS] mientras se graba; al parar se queda en el último. */
    private suspend fun tick(live: LiveRecording) {
        while (live.isRecording) {
            mutableState.update { it.copy(elapsedMicros = live.elapsedMicros()) }
            timer.await(TICK_MILLIS)
        }
    }

    companion object {
        /**
         * Cada cuánto se vuelve a mirar el tiempo grabado 🟦: un cuarto de segundo hace que el segundo que se enseña no
         * vaya nunca más de eso por detrás, sin recomponer en cada fotograma. Es refresco, no medida.
         */
        const val TICK_MILLIS = 250L
    }
}
