package app.lectio.feature.drills.warmup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepSkipReason
import app.lectio.core.model.StepStatus
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SessionRepository
import app.lectio.engine.drills.warmup.WarmupConfig
import app.lectio.engine.drills.warmup.WarmupScript
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * El calentamiento visual (docs/10 §120 b+d y §121d): el guion del motor, que no mide nada. En la práctica
 * libre no deja rastro. Como paso de una sesión con plan, terminarlo lo deja `DONE` y saltarlo, `SKIPPED`
 * con su motivo —el salto queda registrado (§120d)—, y después avisa de que el paso está hecho.
 *
 * El paso se escribe aquí con `SessionRepository.updateStep`, solo si sigue pendiente: `CompleteWarmup`, el
 * caso de uso de la oleada 2 (tarea D1a) que lo hará en `:domain`, no estaba en la rama al escribir esto.
 *
 * **Y solo si su sesión se puede retomar** (docs/10 §103): antes de leer el paso cierra las sesiones sin
 * actividad desde hace más de 30 minutos o abiertas con otra versión de la app
 * ([SessionLifecycle.closeExpired]), y si la suya ya no está abierta no escribe nada y avisa igual, como los
 * ejercicios: el anfitrión la ve cerrada y decide adónde. Era el único paso que no lo miraba, y una pantalla
 * de calentamiento restaurada tras matar el proceso —o tras actualizar la app— escribía en una sesión que
 * ningún otro camino retomaría; con la caducada, además, su final contaba como actividad y la revivía.
 */
@HiltViewModel
class WarmupViewModel @Inject constructor(
    private val sessions: SessionRepository,
    private val lifecycle: SessionLifecycle,
    private val clock: Clock,
) : ViewModel() {
    private val state = MutableStateFlow<WarmupUiState>(WarmupUiState.Ready(DEFAULT_MINUTES, inSession = false))
    val uiState: StateFlow<WarmupUiState> = state.asStateFlow()

    private val eventChannel = Channel<WarmupEvent>(Channel.BUFFERED)
    val events: Flow<WarmupEvent> = eventChannel.receiveAsFlow()

    private var sessionId: String? = null
    private var stepIndex: Int? = null
    private var started = false
    private var startedAt: Instant? = null

    /** Terminando: el paso se está anotando o ya se avisó, y un segundo toque no navega otra vez. */
    private var finishing = false

    /** Abre el calentamiento de [minutes] minutos; con [sessionId] y [stepIndex], el de ese paso. Una vez. */
    fun start(
        sessionId: String?,
        stepIndex: Int?,
        minutes: Int,
    ) {
        if (started) return
        require((sessionId == null) == (stepIndex == null)) { "la sesión y el paso van juntos" }
        require(minutes > 0) { "un calentamiento sin minutos" }
        started = true
        this.sessionId = sessionId
        this.stepIndex = stepIndex
        state.value = WarmupUiState.Ready(minutes, inSession = sessionId != null)
    }

    fun onIntent(intent: WarmupIntent) {
        when (intent) {
            WarmupIntent.Start -> begin()
            WarmupIntent.Skip -> if (state.value !is WarmupUiState.SaveFailed) finish(skipped = true)
            is WarmupIntent.Completed ->
                if (state.value is WarmupUiState.Running) finish(skipped = false, elapsedNanos = intent.elapsedNanos)
            WarmupIntent.WentToBackground -> pause(true)
            WarmupIntent.CameToForeground -> pause(false)
            WarmupIntent.Retry ->
                (state.value as? WarmupUiState.SaveFailed)?.let { finish(it.skipped, it.elapsedNanos) }
            WarmupIntent.Done -> leave(WarmupEvent.Exit)
        }
    }

    private fun leave(event: WarmupEvent) {
        if (finishing) return
        finishing = true
        viewModelScope.launch { eventChannel.send(event) }
    }

    private fun begin() {
        val s = state.value as? WarmupUiState.Ready ?: return
        startedAt = clock.instant()
        state.value = WarmupUiState.Running(s.minutes, s.inSession, scriptFor(s.minutes))
    }

    /** En segundo plano el guion se detiene y al volver sigue: no mide nada que la pausa estropee. */
    private fun pause(paused: Boolean) {
        val s = state.value as? WarmupUiState.Running ?: return
        state.value = s.copy(paused = paused)
    }

    /**
     * @param elapsedNanos lo que midió el bucle de fotogramas del guion; null si no llegó a correr (se
     *   saltó). Es lo que el paso guarda como tiempo activo: el paso de un plan guarda lo medido, no una
     *   constante, como el de un ejercicio o el de una lectura.
     */
    private fun finish(
        skipped: Boolean,
        elapsedNanos: Long? = null,
    ) {
        val s = state.value
        val sid = sessionId
        if (sid == null) {
            // sin sesión no hay nada que anotar: saltar es salir, terminar es decirlo
            if (skipped) leave(WarmupEvent.Exit) else state.value = WarmupUiState.Finished(s.minutes, s.inSession)
            return
        }
        if (finishing) return
        finishing = true
        viewModelScope.launch {
            runCatching {
                // antes de leer la sesión: una caducada o de otra versión se cierra aquí, y su paso ya no se escribe
                lifecycle.closeExpired()
                val open = sessions.get(sid)?.isOpen == true
                val step = sessions.step(sid, checkNotNull(stepIndex))
                if (open && step != null && step.status == StepStatus.PENDING) {
                    sessions.updateStep(marked(step, skipped, elapsedNanos))
                }
            }.onFailure { if (it is CancellationException) throw it }
                .onSuccess { eventChannel.send(WarmupEvent.StepDone(sid)) }
                .onFailure {
                    finishing = false
                    state.value = WarmupUiState.SaveFailed(s.minutes, s.inSession, skipped, elapsedNanos)
                }
        }
    }

    /**
     * El paso hecho —con lo que **midió** el guion como tiempo activo, no con sus minutos nominales— o
     * saltado con su motivo. Un calentamiento que pierde fotogramas, o que se pausa por segundo plano,
     * no duró sus dos minutos exactos, y ese tiempo se suma al de la sesión y de ahí al perfil.
     */
    private fun marked(
        step: SessionStepRecord,
        skipped: Boolean,
        elapsedNanos: Long?,
    ): SessionStepRecord {
        val now = clock.instant()
        return if (skipped) {
            step.copy(
                status = StepStatus.SKIPPED,
                skipReason = StepSkipReason.SKIPPED_BY_READER,
                startedAt = startedAt,
                completedAt = now,
                completed = false,
            )
        } else {
            step.copy(
                status = StepStatus.DONE,
                startedAt = startedAt,
                completedAt = now,
                completed = true,
                activeMillis = (elapsedNanos ?: 0L) / NANOS_PER_MILLI,
            )
        }
    }

    companion object {
        /** El de la sesión completa (docs/10 §120b), y el de la práctica libre. */
        const val DEFAULT_MINUTES = 2

        private const val MILLIS_PER_MINUTE = 60_000L
        private const val NANOS_PER_MILLI = 1_000_000L

        /** El guion de [minutes] minutos: 2 en la completa, 1 en la corta (docs/07 §7.1–7.2). */
        fun scriptFor(minutes: Int): WarmupScript = when (minutes) {
            1 -> WarmupScript.short()
            DEFAULT_MINUTES -> WarmupScript.full()
            else -> WarmupScript(WarmupConfig(minutes * MILLIS_PER_MINUTE))
        }
    }
}
