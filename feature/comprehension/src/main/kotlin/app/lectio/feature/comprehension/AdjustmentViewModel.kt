package app.lectio.feature.comprehension

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.domain.AdaptiveRepository
import app.lectio.domain.ApplyPendingOutcomes
import app.lectio.domain.ChangeCurrentLevel
import app.lectio.domain.DrillRepository
import app.lectio.domain.FatigueRepository
import app.lectio.domain.PendingOutcomeException
import app.lectio.domain.QuestionRepository
import app.lectio.domain.RetentionRepository
import app.lectio.domain.SessionRepository
import app.lectio.domain.TextRepository
import app.lectio.domain.questionSetIdOf
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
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
 *
 * Una sesión con plan (`planKind` distinto de `READING`) tiene su propio resumen ([planReadyStateOf]):
 * lee además sus pasos, sus ejercicios (`DrillRepository.ofSession`) y sus respuestas, y enseña un
 * ajuste por bucket. El de una lectura de un texto no cambia.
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
    private val drills: DrillRepository,
    private val questions: QuestionRepository,
    private val probes: RetentionRepository,
    private val clock: Clock,
) : ViewModel() {

    private val sessionId: String = checkNotNull(savedState["sessionId"])

    private val _state = MutableStateFlow<AdjustmentUiState>(AdjustmentUiState.Loading)
    val state: StateFlow<AdjustmentUiState> = _state.asStateFlow()

    /**
     * Las sondas de retención diferidas **cuya cita ya venció y siguen sin responder**, la más antigua
     * primera, por sus identificadores (docs/06 §7). Vacía mientras no se sepa, que es lo mismo que
     * ninguna para el pie del resumen: no se enseña un recuento hasta que la consulta responde.
     *
     * Está aquí y no en [AdjustmentUiState] a propósito: no es parte del resumen de **esta** sesión —son
     * sondas de lecturas anteriores— y ponerla dentro obligaría a repetirla en los tres estados. Es una
     * foto y no un `Flow` en vivo: la pantalla no vive abierta mientras pasa el tiempo, y quien necesita
     * el `observePending` del repositorio es la tarjeta del dashboard (docs/07 §8.2).
     *
     * **No es su sitio definitivo.** Mientras el aviso del sistema no exista o su permiso esté denegado, y
     * mientras el inicio no tenga su entrada (docs/07 §8), esta es la única pantalla por la que se pasa
     * siempre al terminar de entrenar, así que es por donde se puede llegar a una sonda sin la
     * notificación.
     */
    private val _dueProbes = MutableStateFlow<List<String>>(emptyList())
    val dueProbes: StateFlow<List<String>> = _dueProbes.asStateFlow()

    init {
        viewModelScope.launch { load() }
        viewModelScope.launch { loadDueProbes() }
    }

    /**
     * Las sondas que ya se pueden responder. Va en su propia corrutina para que una consulta lenta no
     * retrase el resumen, y **absorbe su fallo**: sin ella el resumen se enseña igual, y una excepción en
     * un hijo de `viewModelScope` se llevaría el proceso (docs/07 §8).
     */
    private suspend fun loadDueProbes() {
        _dueProbes.value = runCatching { probes.due(clock.instant()).map { it.id } }
            .onFailure { if (it is CancellationException) throw it }
            .onFailure { Log.w(TAG, "no se pudieron leer las sondas pendientes", it) }
            .getOrDefault(emptyList())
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

    private suspend fun ready(): AdjustmentUiState {
        val session = checkNotNull(sessions.get(sessionId)) { "no hay sesión $sessionId" }
        return if (session.planKind == SessionPlanKind.READING) reading(session) else plan(session)
    }

    /** El resumen de una lectura de un texto, como en la fase 5. */
    private suspend fun reading(session: SessionRecord): AdjustmentUiState.Ready {
        val title = session.textId?.let { texts.get(it)?.title }.orEmpty()
        val outcome = withContext(NonCancellable) { pending.upTo(sessionId) }
        // el bucket que se enseña (readyStateOf): el único de una sesión de un texto
        val observationCount = outcome.adjustments.firstOrNull()
            ?.let { adaptive.updateOf(sessionId, it.bucket)?.observationCount }
            ?: 0
        return readyStateOf(session, title, outcome, observationCount, fatigue.get(sessionId))
    }

    /**
     * El resumen de una sesión con plan: el cierre en el adaptativo, como en [reading], y después lo que
     * enseñan sus pasos —las respuestas inmediatas de cada lectura, la retención, los ejercicios y los
     * textos— y el «llevas n» de cada bucket que tocó.
     */
    private suspend fun plan(session: SessionRecord): AdjustmentUiState.PlanReady {
        val outcome = withContext(NonCancellable) { pending.upTo(sessionId) }
        val steps = sessions.stepsOf(sessionId)
        val readings = steps.filter { it.textId != null }
        return planReadyStateOf(
            PlanSources(
                session = session,
                steps = steps,
                drills = drills.ofSession(sessionId),
                immediate = readings.associate { it.stepIndex to questions.scoringAnswersOf(sessionId, it.stepIndex) },
                retentionAnswers = steps.firstOrNull { it.isRetention }?.let { retentionAnswersOf(it) }.orEmpty(),
                texts = readings.mapNotNull { it.textId }.distinct().mapNotNull { texts.get(it) }.associateBy { it.id },
                outcome = outcome,
                observationCounts = outcome.adjustments.associate { (bucket, _) ->
                    bucket to (adaptive.updateOf(sessionId, bucket)?.observationCount ?: 0)
                },
                fatigue = fatigue.get(sessionId),
            ),
        )
    }

    /**
     * Las respuestas de la retención (docs/06 §7): cuelgan de la lectura por la que
     * pregunta, con su retraso, y son de sus preguntas; sin la trampa, que va con las inmediatas y aquí no
     * puntuaría.
     */
    private suspend fun retentionAnswersOf(step: SessionStepRecord): List<AnswerRecord> {
        val traps = step.questionIds.map(::questionSetIdOf).distinct()
            .mapNotNull { questions.load(it) }
            .flatMap { set -> set.questions.filter { it.isTrap }.map { it.id } }
            .toSet()
        return questions.answersOf(sessionId).filter {
            it.stepIndex == step.aboutStepIndex &&
                it.delayBucket == step.delayBucket &&
                it.questionId in step.questionIds &&
                it.questionId !in traps
        }
    }

    fun onIntent(intent: AdjustmentIntent) {
        val ready = _state.value
        val level = ready.levelStatus
        val proposal = level?.demotion?.takeIf { it.choice == DemotionChoice.PENDING } ?: return
        fun answered(
            choice: DemotionChoice,
            failed: Boolean = false,
        ) {
            _state.value = ready.withLevel(level.copy(demotion = proposal.copy(choice = choice, failed = failed)))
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

/** El paso de la retención: unas preguntas con retraso sobre una lectura (docs/06 §7). */
private val SessionStepRecord.isRetention: Boolean
    get() = kind == BlockKind.TEST && delayBucket != null && delayBucket != DelayBucket.IMMEDIATE
