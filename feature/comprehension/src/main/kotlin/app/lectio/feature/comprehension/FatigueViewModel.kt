package app.lectio.feature.comprehension

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.domain.FatigueRepository
import app.lectio.domain.SessionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * La fatiga de una sesión ya cerrada (docs/07 §7.3). Qué escalas se piden lo deciden la clase de sesión
 * y, en una lectura de un texto, su modo ([scalesFor]): la corta pregunta dos, la completa cinco
 * (docs/07 §7.1–7.2). Guardar escribe la fila y pasa al resumen, que es quien la lee: el ajuste
 * entra con la fatiga de su sesión o sin ella, y no se rehace después (`ApplySessionOutcome`).
 *
 * `secondsSinceSessionEnd` se mide contra el reloj de pared: es «cuándo se rellenó», una fecha, y
 * no una duración presentada.
 */
@HiltViewModel
class FatigueViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val sessions: SessionRepository,
    private val fatigue: FatigueRepository,
    private val clock: Clock,
) : ViewModel() {

    val sessionId: String = checkNotNull(savedState["sessionId"])

    private val _state = MutableStateFlow<FatigueUiState>(FatigueUiState.Loading)
    val state: StateFlow<FatigueUiState> = _state.asStateFlow()

    private var endedAt: Instant? = null

    init {
        viewModelScope.launch { load() }
    }

    /**
     * Abre el formulario, o dice que no se pudo: una excepción de Room en un hijo de
     * `viewModelScope` se llevaría el proceso (docs/07 §8), y una sesión que no aparece dejaría la
     * pantalla cargando para siempre.
     */
    private suspend fun load() {
        _state.value = runCatching {
            val session = checkNotNull(sessions.get(sessionId)) { "no hay sesión $sessionId" }
            endedAt = session.endedAt
            FatigueUiState.Form(scales = scalesFor(session.planKind, session.mode))
        }.onFailure { if (it is CancellationException) throw it }
            .getOrElse {
                Log.w(TAG, "no se pudo abrir la fatiga de la sesión $sessionId", it)
                FatigueUiState.Failed
            }
    }

    fun onIntent(intent: FatigueIntent) {
        val form = _state.value as? FatigueUiState.Form ?: return
        when (intent) {
            is FatigueIntent.Rate -> {
                require(intent.value in FATIGUE_SCALE_RANGE) { "la fatiga va de 0 a 10: ${intent.value}" }
                _state.value = form.copy(ratings = form.ratings + (intent.scale to intent.value))
            }
            is FatigueIntent.EditNote -> _state.value = form.copy(note = intent.text)
            FatigueIntent.Save -> if (form.canSave) viewModelScope.launch { save(form) }
            FatigueIntent.RequestExit -> _state.value = form.copy(confirmingExit = true)
            FatigueIntent.CancelExit -> _state.value = form.copy(confirmingExit = false)
        }
    }

    /**
     * Guarda el informe. Si falla —la escritura en Room, o una sesión sin cierre—, el formulario
     * vuelve con lo respondido y lo dice (docs/07 §8): una excepción en un hijo de `viewModelScope`
     * se llevaría el proceso, y con él lo que se acababa de responder.
     */
    private suspend fun save(form: FatigueUiState.Form) {
        _state.value = form.copy(saving = true, saveFailed = false)
        runCatching {
            val now = clock.instant()
            // La pantalla se abre sobre una sesión cerrada (docs/02 §4); sin cierre no hay desde cuándo contar.
            val closedAt =
                checkNotNull(endedAt) { "la sesión $sessionId sigue abierta: la fatiga es de una sesión cerrada" }
            fatigue.save(form.toReport(sessionId, now, Duration.between(closedAt, now).seconds.coerceAtLeast(0)))
        }.onFailure {
            if (it is CancellationException) throw it
            Log.w(TAG, "no se pudo guardar la fatiga de la sesión $sessionId", it)
            _state.value = form.copy(saving = false, saveFailed = true)
            return
        }
        _state.value = FatigueUiState.Saved
    }

    private companion object {
        const val TAG = "Lectio"
    }
}
