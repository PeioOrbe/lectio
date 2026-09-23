package app.lectio.feature.comprehension

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.domain.AdaptiveRepository
import app.lectio.domain.ApplyPendingOutcomes
import app.lectio.domain.ChangeCurrentLevel
import app.lectio.domain.FatigueRepository
import app.lectio.domain.PendingOutcomeException
import app.lectio.domain.SessionRepository
import app.lectio.domain.TextRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * El resumen de la sesión con «Qué cambia» (docs/07 §7.4, docs/02 §2.2).
 *
 * Cierra la sesión en el adaptativo a través de `ApplyPendingOutcomes.upTo`: primero las
 * sesiones anteriores que quedaron sin ajuste, y después esta, para que el orden del historial
 * del bucket sea el de las sesiones. Es idempotente: si el sistema mata el proceso y la pantalla
 * vuelve, recibe el ajuste guardado y no uno nuevo. Exige que la fatiga de la sesión esté guardada
 * antes, que es lo que garantiza el orden de las pantallas (docs/02 §4).
 *
 * El cierre corre **sin cancelación**: atrás no pregunta en esta pantalla, y salir mientras carga
 * limpiaba el ViewModel entre el ajuste y el perfil, dos escrituras separadas; la racha de fatiga
 * que cae entre las dos no se recupera, porque la repetición devuelve la fila guardada sin
 * recalcularla. Así el cierre acaba aunque ya no haya pantalla que lo enseñe.
 *
 * El «llevas n» de antes de que la curva se active sale de la fila del ajuste
 * (`AdaptiveUpdateRecord.observationCount`), no del estado del bucket: es el recuento en el
 * momento de decidir, y no cambia si otra sesión cierra después.
 */
@HiltViewModel
@Suppress("LongParameterList") // los puertos que el resumen lee y los dos casos de uso, cada uno con su nombre
class AdjustmentViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val sessions: SessionRepository,
    private val texts: TextRepository,
    private val adaptive: AdaptiveRepository,
    private val fatigue: FatigueRepository,
    private val pending: ApplyPendingOutcomes,
    private val changeLevel: ChangeCurrentLevel,
) : ViewModel() {

    private val sessionId: String = checkNotNull(savedState["sessionId"])

    private val _state = MutableStateFlow<AdjustmentUiState>(AdjustmentUiState.Loading)
    val state: StateFlow<AdjustmentUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch { load() }
    }

    /**
     * Carga el resumen, o dice que no se pudo. **Todo** lo que lee va dentro: una excepción de Room
     * en un hijo de `viewModelScope` se llevaría el proceso (docs/07 §8), y una sesión que no aparece
     * dejaría la pantalla cargando para siempre.
     */
    private suspend fun load() {
        _state.value = runCatching { ready() }
            .onFailure { if (it is CancellationException) throw it }
            .getOrElse {
                // Se dice, y lo reintenta más tarde el barrido de pendientes; enseñar un resumen sin
                // ajuste callaría que no lo hubo. El registro nombra la sesión que falló, que puede
                // ser una anterior: sin ella no hay por dónde empezar a arreglarlo.
                val blocking = (it as? PendingOutcomeException)?.sessionId ?: sessionId
                Log.w(TAG, "no se pudo preparar el resumen de la sesión $sessionId (falló la sesión $blocking)", it)
                failedStateOf(sessionId, it)
            }
    }

    private suspend fun ready(): AdjustmentUiState.Ready {
        val session = checkNotNull(sessions.get(sessionId)) { "no hay sesión $sessionId" }
        val title = session.textId?.let { texts.get(it)?.title }.orEmpty()
        val outcome = withContext(NonCancellable) { pending.upTo(sessionId) }
        // el bucket que se enseña (readyStateOf): el único de una sesión de un texto
        val observationCount = outcome.adjustments.firstOrNull()
            ?.let { adaptive.updateOf(sessionId, it.bucket)?.observationCount }
            ?: 0
        return readyStateOf(session, title, outcome, observationCount, fatigue.get(sessionId))
    }

    fun onIntent(intent: AdjustmentIntent) {
        val ready = _state.value as? AdjustmentUiState.Ready ?: return
        val level = ready.level
        val proposal = level?.demotion?.takeIf { it.choice == DemotionChoice.PENDING } ?: return
        fun answered(
            choice: DemotionChoice,
            failed: Boolean = false,
        ) {
            _state.value = ready.copy(level = level.copy(demotion = proposal.copy(choice = choice, failed = failed)))
        }
        when (intent) {
            // Bajar lo decide el lector (docs/10 §91b): solo aquí se cambia el nivel vigente. Si
            // falla, la propuesta sigue pendiente y se dice (docs/07 §8): una excepción en un hijo
            // de `viewModelScope` se llevaría el proceso.
            AdjustmentIntent.AcceptDemotion -> viewModelScope.launch {
                runCatching { changeLevel(proposal.toLevelId) }
                    .onSuccess { answered(DemotionChoice.DEMOTED) }
                    .onFailure {
                        if (it is CancellationException) throw it
                        Log.w(TAG, "no se pudo bajar al nivel ${proposal.toLevelId}", it)
                        answered(DemotionChoice.PENDING, failed = true)
                    }
            }
            AdjustmentIntent.DeclineDemotion -> answered(DemotionChoice.STAYED)
        }
    }

    private companion object {
        const val TAG = "Lectio"
    }
}
