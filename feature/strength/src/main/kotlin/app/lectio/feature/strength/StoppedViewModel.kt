package app.lectio.feature.strength

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.strength.AnswerStrengthDoubt
import app.lectio.domain.strength.LivePhase
import app.lectio.domain.strength.LiveSession
import app.lectio.domain.strength.LiveView
import app.lectio.domain.strength.PcState
import app.lectio.domain.strength.PcStatus
import app.lectio.domain.strength.StoppedStrengthSession
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * «Sesión terminada» de la sesión [bind] (fase 12, G750 y G760; contratos de la capa B §4.3, §4.4 y §6.1 y de la capa D
 * §4.3 y §6).
 *
 * - **Lee la sesión de la base**, no de lo que devolvió la parada: es la misma pantalla para una sesión parada a mano,
 *   por la batería o por la cámara, y para una que el proceso dejó abierta y la navegación restauró.
 * - **Si sigue abierta y no es la que se graba**, la cierra como interrumpida antes de enseñarla
 *   ([StrengthRecordingHost.closeInterrupted]): una sesión no se cierra nunca sola (§4.1).
 * - **Lo que se contó en vivo** lo dice quien lo sabe: la sesión en vivo de la última parada mientras pregunta
 *   ([StrengthRecordingHost.lastStopped]), que sigue al día con cada respuesta; si no, lo que devolvió la parada; y si
 *   tampoco —el proceso murió, o la parada falló—, las series escritas y la fila.
 * - **Las preguntas del final** se contestan una a una con «Contestarlas ahora», por [AnswerStrengthDoubt], que las
 *   pasa a esa sesión en vivo con las lecturas de los discos en memoria; solo mientras ella pregunte. **Al salir**
 *   —«Volver a Fuerza» o atrás—, lo que siga sin contestar pasa a «sin confirmar»
 *   ([StrengthRecordingHost.endQuestions]).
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
    private val answers: AnswerStrengthDoubt,
) : ViewModel() {
    private val loaded = MutableStateFlow<Loaded?>(null)
    private val liveView = MutableStateFlow<LiveView?>(null)
    private val phase = MutableStateFlow<UploadPhase>(UploadPhase.Idle)
    private val asking = MutableStateFlow(Asking())
    private var sessionId: String? = null
    private var live: LiveSession? = null
    private var uploading: Job? = null
    private var answering: Job? = null
    private val shown = HashSet<String>()

    val uiState: StateFlow<StoppedUiState> =
        combine(loaded, liveView, phase, recordings.progress, asking) { now, view, upload, progress, ask ->
            val ended = view?.phase as? LivePhase.Ended
            val question = if (ask.answering && view != null && ended != null) {
                StoppedMapping.question(ended, view, ask.other)
            } else {
                null
            }
            StoppedUiState(
                content = now?.let { content(it, view) } ?: StoppedContent.Loading,
                upload = sessionId?.let { StoppedMapping.uploadLine(it, upload, progress) } ?: UploadLine.Idle,
                question = question,
                remaining = if (question == null) 0 else ended?.pending?.size ?: 0,
                saving = ask.saving,
                answerFailed = ask.failed,
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, StoppedUiState())

    /** La sesión de la ruta, una vez. */
    fun bind(sessionId: String) {
        if (this.sessionId != null) return
        this.sessionId = sessionId
        val stopped = host.lastStopped.value?.takeIf { it.sessionId == sessionId }
        live = stopped
        stopped?.let { session -> viewModelScope.launch { session.view.collect { liveView.value = it } } }
        viewModelScope.launch {
            load(sessionId)
            upload(sessionId)
        }
    }

    fun onIntent(intent: StoppedIntent) {
        when (intent) {
            StoppedIntent.RetryUpload -> sessionId?.let(::upload)
            // la navegación la resuelve la ruta; aquí, que lo que quede pasa a «sin confirmar»
            StoppedIntent.BackToStrength -> leave()
            StoppedIntent.AnswerNow -> asking.value = Asking(answering = true)
            StoppedIntent.StopAnswering -> asking.value = Asking()
            is StoppedIntent.Ask -> ask(intent.intent)
        }
    }

    /** La pantalla se va para siempre: atrás del sistema también llega aquí. */
    override fun onCleared() {
        leave()
    }

    /** Lo que siga sin contestar pasa a «sin confirmar», en el ámbito del proceso. Dos veces no hace nada más. */
    private fun leave() {
        sessionId?.let(host::endQuestions)
    }

    private fun ask(intent: QuestionIntent) {
        val question = uiState.value.question
        when (intent) {
            is QuestionIntent.Shown -> if (shown.add(intent.doubtId)) live?.shown(intent.doubtId)
            // solo a la que se enseña: un toque que iba a la anterior no contesta la siguiente (L6-1)
            is QuestionIntent.Answer ->
                question?.takeIf { it.target == intent.target }?.let { answer(it, intent.answer) }
            QuestionIntent.Other -> question?.let { q -> asking.update { it.copy(other = LivePanels.other(q)) } }
            is QuestionIntent.Step -> asking.update { now ->
                now.copy(other = now.other?.let { Overlays.step(it, intent.delta) })
            }
            QuestionIntent.Back -> asking.update { it.copy(other = null) }
            // al terminar no se corrige ninguna serie: eso es del descanso
            is QuestionIntent.Choose -> Unit
        }
    }

    /**
     * [answer] a [question], por la sesión en vivo que pregunta. Una a la vez: un segundo toque mientras se escribe la
     * primera no hace nada, y mientras, la pantalla tiene los botones desactivados ([StoppedUiState.saving]). La
     * siguiente sale sola de la vista de la sesión en vivo, al día con la respuesta.
     */
    private fun answer(
        question: Question.Doubt,
        answer: String,
    ) {
        val sessionId = sessionId ?: return
        if (answering?.isActive == true) return
        asking.update { it.copy(saving = true, failed = false) }
        answering = viewModelScope.launch {
            val done = quietly { answers(sessionId, question.doubtId, answer) }
            asking.update { it.copy(other = null, saving = false, failed = done == null) }
        }
    }

    /**
     * La sesión tal como se enseña: lo de la base, con lo que se contó en vivo de la mejor fuente que quede (ver el
     * KDoc de la clase). Solo se cuentan como preguntas las que se pueden contestar: las de la sesión en vivo.
     */
    private fun content(
        now: Loaded,
        view: LiveView?,
    ): StoppedContent = StoppedMapping.content(now.session) { record ->
        val ended = view?.phase as? LivePhase.Ended
        val stopped = now.stopped
        when {
            view != null && ended != null -> StoppedMapping.summary(
                record = record,
                sets = ended.sets.map { it.set },
                analyzed = ended.analyzed,
                unreliable = view.unreliable,
                detectorChanged = view.detectorChanged,
                pending = ended.pending.size,
            )
            stopped != null -> StoppedMapping.summary(
                record = record,
                sets = stopped.sets.map { it.set },
                analyzed = stopped.analyzed,
                unreliable = stopped.unreliable,
                detectorChanged = false,
                pending = 0,
            )
            else -> stored(record, now.stored)
        }
    }

    /** Sin sesión en vivo ni parada en este proceso: lo escrito. Hubo análisis si la sesión tiene su analizador. */
    private fun stored(
        record: StrengthSessionRecord,
        sets: List<StrengthSetRecord>,
    ): LiveSummary = StoppedMapping.summary(
        record = record,
        sets = sets,
        analyzed = record.analyzerId != null,
        unreliable = record.unreliable,
        detectorChanged = false,
        pending = 0,
    )

    /**
     * Lee la sesión y, si se quedó abierta sin ser la que se graba, la cierra antes como interrumpida. Con ella, lo que
     * devolvió su parada en este proceso y, si tampoco está, sus series escritas.
     */
    private suspend fun load(sessionId: String) {
        var found = quietly { recordings.session(sessionId) }
        val open = found != null && found.record.endedAt == null
        if (open && host.active.value?.sessionId != sessionId) {
            quietly { host.closeInterrupted() }
            found = quietly { recordings.session(sessionId) }
        }
        val stopped = (host.ending(sessionId).first() as? RecordingEnd.Stopped)?.session
        val stored = if (live == null && stopped == null && found != null) {
            quietly { recordings.sets(sessionId) }.orEmpty()
        } else {
            emptyList()
        }
        loaded.value = Loaded(found, stopped, stored)
    }

    /**
     * Si está cerrada y pendiente, pregunta al PC y, si responde, la sube; luego la vuelve a leer. Una a la vez desde
     * esta pantalla: un segundo «Volver a probar» con la subida en marcha no hace nada. **Solo al PC de verdad**
     * ([takesUploads]): al modo de prueba no se le sube nada (L4-2), y la pantalla dice por qué no se sube con lo que
     * respondió ([UploadLine.NoPc]).
     */
    private fun upload(sessionId: String) {
        val ready = loaded.value?.let { content(it, liveView.value) } as? StoppedContent.Ready
        val pending = ready != null && ready.uploadState == StrengthUploadState.PENDING && ready.endReason != null
        if (!pending || uploading?.isActive == true) return
        uploading = viewModelScope.launch {
            phase.value = UploadPhase.Checking
            val pc = quietly { pcStatus() } ?: PcState.Unreachable
            if (pc.takesUploads()) {
                phase.value = UploadPhase.Requested
                quietly { recordings.upload(sessionId) }
                load(sessionId)
                phase.value = UploadPhase.Idle
            } else {
                phase.value = UploadPhase.NoPc(pc)
            }
        }
    }

    /** La sesión leída, lo que devolvió su parada en este proceso y sus series escritas, si hicieron falta. */
    private data class Loaded(
        val session: RecordedSession?,
        val stopped: StoppedStrengthSession?,
        val stored: List<StrengthSetRecord>,
    )

    /**
     * Si se están contestando las del final, «Otra» abierto, si se está guardando una respuesta y si la última no se
     * guardó.
     */
    private data class Asking(
        val answering: Boolean = false,
        val other: Overlay.Other? = null,
        val saving: Boolean = false,
        val failed: Boolean = false,
    )
}
