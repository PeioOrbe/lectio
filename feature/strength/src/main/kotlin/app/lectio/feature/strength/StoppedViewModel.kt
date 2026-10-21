package app.lectio.feature.strength

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.strength.AnswerStrengthDoubt
import app.lectio.domain.strength.LivePhase
import app.lectio.domain.strength.LiveSession
import app.lectio.domain.strength.LiveView
import app.lectio.domain.strength.ObserveSessionLog
import app.lectio.domain.strength.PcState
import app.lectio.domain.strength.PcStatus
import app.lectio.domain.strength.SessionLogState
import app.lectio.domain.strength.StoppedStrengthSession
import app.lectio.engine.strength.SessionLog
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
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
 *
 * **«Las cargas de hoy»** (capa C2a) sale del registro escrito de la sesión (`ObserveSessionLog`), que vuelve a emitir
 * con cada respuesta, y no de la sesión en vivo: es lo mismo que enseña el registro y lo que cuenta la auditoría del
 * criterio 1, y la sesión en vivo no tiene las dudas ya contestadas, que son las que dicen si una carga arrastrada la
 * confirmó el usuario. «Están bien» va por `AnswerStrengthDoubt.confirmLoads`, y «Corregir», por
 * `AnswerStrengthDoubt.correct`: con la sesión en vivo si todavía pregunta, y contra lo escrito si no.
 */
@HiltViewModel
@Suppress("TooManyFunctions") // la subida, las preguntas del final y «Las cargas de hoy»: una función por gesto
class StoppedViewModel @Inject constructor(
    private val host: StrengthRecordingHost,
    private val recordings: StrengthRecordings,
    private val pcStatus: PcStatus,
    private val answers: AnswerStrengthDoubt,
    private val observeLog: ObserveSessionLog,
) : ViewModel() {
    private val loaded = MutableStateFlow<Loaded?>(null)
    private val liveView = MutableStateFlow<LiveView?>(null)
    private val phase = MutableStateFlow<UploadPhase>(UploadPhase.Idle)
    private val asking = MutableStateFlow(Asking())
    private val written = MutableStateFlow<SessionLog?>(null)
    private var sessionId: String? = null
    private var live: LiveSession? = null
    private var uploading: Job? = null
    private var answering: Job? = null
    private var confirming: Job? = null
    private val shown = HashSet<String>()

    val uiState: StateFlow<StoppedUiState> = combine(
        loaded,
        liveView,
        phase,
        recordings.progress,
        combine(asking, written, ::Pair),
    ) { now, view, upload, progress, (ask, log) ->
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
            review = log?.let(LoadReviews::of)?.takeIf { it.rows.isNotEmpty() },
            correction = log?.let { fixing(it, ask.fixing) },
            reviewSaving = ask.confirming,
            reviewFailed = ask.confirmFailed,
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
        // lo escrito, al día: sin registro que armar —no está, o no cuadra—, «Las cargas de hoy» no sale
        viewModelScope.launch {
            observeLog(sessionId)
                .catch { emit(SessionLogState.Unreadable(reason = it.javaClass.name)) }
                .collect { state -> written.value = (state as? SessionLogState.Ready)?.log }
        }
    }

    fun onIntent(intent: StoppedIntent) {
        when (intent) {
            StoppedIntent.RetryUpload -> sessionId?.let(::upload)
            // la navegación la resuelve la ruta; aquí, que lo que quede pasa a «sin confirmar»
            StoppedIntent.BackToStrength -> leave()
            StoppedIntent.AnswerNow -> asking.value = Asking(answering = true)
            StoppedIntent.StopAnswering -> asking.value = Asking()
            is StoppedIntent.Ask -> if (asking.value.fixing != null) fix(intent.intent) else ask(intent.intent)
            StoppedIntent.ConfirmLoads -> confirmLoads()
            is StoppedIntent.FixLoad -> openFix(intent.setId)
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
            // Una pregunta del final no elige qué se corrige. La capa D decidió que al terminar no se corregía ninguna
            // serie, que eso era del descanso; la C2a lo revisa a propósito: «Las cargas de hoy» corrige la carga al
            // terminar, porque es lo que hace medible el criterio 1. Lo hace por su selector, ya en la carga ([fix]).
            is QuestionIntent.Choose -> Unit
        }
    }

    /**
     * Lo que se hace con el selector de cargas de «Las cargas de hoy»: una carga, solo si iba a él (L6-1), y «Volver»,
     * que lo cierra. Sin «Otra», reps ni qué corregir: se abre ya en la carga.
     */
    private fun fix(intent: QuestionIntent) {
        when (intent) {
            is QuestionIntent.Answer ->
                uiState.value.correction?.takeIf { it.target == intent.target }?.let { correctLoad(it, intent.answer) }
            QuestionIntent.Back -> asking.update { it.copy(fixing = null, failed = false) }
            is QuestionIntent.Choose, is QuestionIntent.Step, QuestionIntent.Other, is QuestionIntent.Shown -> Unit
        }
    }

    /** «Corregir» o «Poner la carga» de [setId]: su selector de cargas, si la serie sigue escrita. */
    private fun openFix(setId: String) {
        val set = written.value?.let { SessionLogMapping.setOf(it, setId) } ?: return
        asking.value = Asking(fixing = Overlay.Correction(set.id, DoubtKind.LOAD, reps = set.repCount))
    }

    /**
     * La carga [answer] para la serie de [question], por `AnswerStrengthDoubt.correct`: la respuesta pasa a las series
     * arrastradas que cuelgan de ella, también después de «Están bien». Una a la vez; guardada, el selector se cierra y
     * la tarjeta sale de lo escrito, ya con ella; si no se pudo, sigue ahí y lo dice.
     */
    private fun correctLoad(
        question: Question.Correction,
        answer: String,
    ) {
        val sessionId = sessionId
        val kind = question.kind
        if (sessionId == null || kind == null || answering?.isActive == true) return
        asking.update { it.copy(saving = true, failed = false) }
        answering = viewModelScope.launch {
            val done = quietly { answers.correct(sessionId, question.setId, kind, answer) }
            asking.update {
                if (done == null) it.copy(saving = false, failed = true) else it.copy(fixing = null, saving = false)
            }
        }
    }

    /**
     * «Están bien»: las de [LoadReview.confirmable], confirmadas por el usuario de una vez. Una a la vez, y el caso de
     * uso no deja dos confirmaciones de la misma carga: dos toques no dejan dos filas.
     */
    private fun confirmLoads() {
        val sessionId = sessionId
        val ids = uiState.value.review?.confirmable.orEmpty()
        if (sessionId == null || ids.isEmpty() || confirming?.isActive == true) return
        asking.update { it.copy(confirming = true, confirmFailed = false) }
        confirming = viewModelScope.launch {
            val done = quietly { answers.confirmLoads(sessionId, ids) }
            asking.update { it.copy(confirming = false, confirmFailed = done == null) }
        }
    }

    /** El selector de cargas abierto ([open]) como se pregunta, con las series que cambian con ella. */
    private fun fixing(
        log: SessionLog,
        open: Overlay.Correction?,
    ): Question.Correction? = open?.let {
        SessionLogMapping.setOf(log, it.setId)?.let { set ->
            LivePanels.correction(set, it, log.session.config, SessionLogMapping.setsOf(log))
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
     * guardó; el selector de cargas de «Las cargas de hoy» ([fixing]), y si «Están bien» se está guardando o falló.
     */
    private data class Asking(
        val answering: Boolean = false,
        val other: Overlay.Other? = null,
        val saving: Boolean = false,
        val failed: Boolean = false,
        val fixing: Overlay.Correction? = null,
        val confirming: Boolean = false,
        val confirmFailed: Boolean = false,
    )
}
