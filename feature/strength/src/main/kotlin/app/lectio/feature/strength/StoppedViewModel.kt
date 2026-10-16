package app.lectio.feature.strength

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.strength.PcState
import app.lectio.domain.strength.PcStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * «Sesión terminada» de la sesión [bind] (fase 12, G750; contrato de la capa B §4.3, §4.4 y §6.1).
 *
 * - **Lee la sesión de la base**, no de lo que devolvió la parada: es la misma pantalla para una sesión parada a mano,
 *   por la batería o por la cámara, y para una que el proceso dejó abierta y la navegación restauró.
 * - **Si sigue abierta y no es la que se graba**, la cierra como interrumpida antes de enseñarla
 *   ([StrengthRecordingHost.closeInterrupted]): una sesión no se cierra nunca sola (§4.1).
 * - **Si falta subirla y el PC responde, la sube** (§4.4), con el mismo progreso que ve Fuerza, y al acabar la vuelve a
 *   leer: lo que se enseña después es lo que escribió la subida, no lo que esta pantalla supone.
 *
 * La subida es de esta pantalla, en su `viewModelScope`: **solo con la sección abierta**. Al volver a Fuerza se corta,
 * y Fuerza la sigue desde lo que tenga el PC, que guarda lo que le llega.
 */
@HiltViewModel
class StoppedViewModel @Inject constructor(
    private val host: StrengthRecordingHost,
    private val recordings: StrengthRecordings,
    private val pcStatus: PcStatus,
) : ViewModel() {
    private val content = MutableStateFlow<StoppedContent>(StoppedContent.Loading)
    private val phase = MutableStateFlow<UploadPhase>(UploadPhase.Idle)
    private var sessionId: String? = null
    private var uploading: Job? = null

    val uiState: StateFlow<StoppedUiState> = combine(content, phase, recordings.progress) { now, upload, progress ->
        StoppedUiState(
            content = now,
            upload = sessionId?.let { StoppedMapping.uploadLine(it, upload, progress) } ?: UploadLine.Idle,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, StoppedUiState())

    /** La sesión de la ruta, una vez. */
    fun bind(sessionId: String) {
        if (this.sessionId != null) return
        this.sessionId = sessionId
        viewModelScope.launch {
            load(sessionId)
            upload(sessionId)
        }
    }

    fun onIntent(intent: StoppedIntent) {
        when (intent) {
            StoppedIntent.RetryUpload -> sessionId?.let(::upload)
            // la navegación la resuelve la ruta
            StoppedIntent.BackToStrength -> Unit
        }
    }

    /** Lee la sesión y, si se quedó abierta sin ser la que se graba, la cierra antes como interrumpida. */
    private suspend fun load(sessionId: String) {
        var found = quietly { recordings.session(sessionId) }
        val open = found != null && found.record.endedAt == null
        if (open && host.active.value?.sessionId != sessionId) {
            quietly { host.closeInterrupted() }
            found = quietly { recordings.session(sessionId) }
        }
        content.value = StoppedMapping.content(found)
    }

    /**
     * Si está cerrada y pendiente, pregunta al PC y, si responde, la sube; luego la vuelve a leer. Una a la vez desde
     * esta pantalla: un segundo «Volver a probar» con la subida en marcha no hace nada.
     */
    private fun upload(sessionId: String) {
        val ready = content.value as? StoppedContent.Ready
        val pending = ready != null && ready.uploadState == StrengthUploadState.PENDING && ready.endReason != null
        if (!pending || uploading?.isActive == true) return
        uploading = viewModelScope.launch {
            phase.value = UploadPhase.Checking
            val pc = quietly { pcStatus() } ?: PcState.Unreachable
            if (pc == PcState.Responds) {
                phase.value = UploadPhase.Requested
                quietly { recordings.upload(sessionId) }
                load(sessionId)
                phase.value = UploadPhase.Idle
            } else {
                phase.value = UploadPhase.NoPc(pc)
            }
        }
    }
}
