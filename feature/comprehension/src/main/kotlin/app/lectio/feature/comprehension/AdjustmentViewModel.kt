package app.lectio.feature.comprehension

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.domain.AdaptiveRepository
import app.lectio.domain.ApplyPendingOutcomes
import app.lectio.domain.ChangeCurrentLevel
import app.lectio.domain.SessionRepository
import app.lectio.domain.TextRepository
import app.lectio.domain.adaptiveBucket
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * El resumen de la sesión con «Qué cambia» (docs/07 §7.4, docs/02 §2.2).
 *
 * Cierra la sesión en el adaptativo a través de `ApplyPendingOutcomes.upTo`: primero las
 * sesiones anteriores que quedaron sin ajuste, y después esta, para que el orden del historial
 * del bucket sea el de las sesiones. Es idempotente: si el sistema mata el proceso y la pantalla
 * vuelve, recibe el ajuste guardado y no uno nuevo. Exige que la fatiga de la sesión esté guardada
 * antes, que es lo que garantiza el orden de las pantallas (docs/02 §4).
 *
 * El «llevas n» de antes de que la curva se active sale de la fila del ajuste
 * (`AdaptiveUpdateRecord.observationCount`), no del estado del bucket: es el recuento en el
 * momento de decidir, y no cambia si otra sesión cierra después.
 */
@HiltViewModel
class AdjustmentViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val sessions: SessionRepository,
    private val texts: TextRepository,
    private val adaptive: AdaptiveRepository,
    private val pending: ApplyPendingOutcomes,
    private val changeLevel: ChangeCurrentLevel,
) : ViewModel() {

    private val sessionId: String = checkNotNull(savedState["sessionId"])

    private val _state = MutableStateFlow<AdjustmentUiState>(AdjustmentUiState.Loading)
    val state: StateFlow<AdjustmentUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        val session = sessions.get(sessionId) ?: return
        val title = session.textId?.let { texts.get(it)?.title }.orEmpty()
        val outcome = runCatching { pending.upTo(sessionId) }
            .onFailure { if (it is CancellationException) throw it }
            .getOrElse {
                // Se dice y se deja para el barrido del arranque; enseñar un resumen sin ajuste
                // callaría que no lo hubo.
                Log.w(TAG, "no se pudo cerrar la sesión $sessionId en el adaptativo", it)
                _state.value = AdjustmentUiState.Failed
                return
            }
        val observationCount = session.adaptiveBucket()
            ?.let { adaptive.updateOf(sessionId, it)?.observationCount }
            ?: 0
        _state.value = readyStateOf(session, title, outcome, observationCount)
    }

    fun onIntent(intent: AdjustmentIntent) {
        val ready = _state.value as? AdjustmentUiState.Ready ?: return
        val level = ready.level ?: return
        val proposal = level.demotion?.takeIf { it.choice == DemotionChoice.PENDING } ?: return
        fun answered(choice: DemotionChoice) {
            _state.value = ready.copy(level = level.copy(demotion = proposal.copy(choice = choice)))
        }
        when (intent) {
            // Bajar lo decide el lector (docs/10 §91b): solo aquí se cambia el nivel vigente.
            AdjustmentIntent.AcceptDemotion -> viewModelScope.launch {
                changeLevel(proposal.toLevelId)
                answered(DemotionChoice.DEMOTED)
            }
            AdjustmentIntent.DeclineDemotion -> answered(DemotionChoice.STAYED)
        }
    }

    private companion object {
        const val TAG = "Lectio"
    }
}
