package app.lectio.feature.strength

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.DoubtKind
import app.lectio.domain.strength.AnswerStrengthDoubt
import app.lectio.domain.strength.ClipFetch
import app.lectio.domain.strength.DoubtAnswer
import app.lectio.domain.strength.FetchClip
import app.lectio.domain.strength.LiveDoubt
import app.lectio.domain.strength.ObserveSessionLog
import app.lectio.domain.strength.SessionLogState
import app.lectio.engine.strength.SessionLog
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * El registro de la sesión [bind] (fase 12, capa E, G825; contrato de la capa E §5).
 *
 * - **Lo lee al día** (`ObserveSessionLog`): el flujo vuelve a emitir en cuanto cambia lo escrito, así que una serie
 *   corregida aquí se ve corregida sin volver a pedir nada. Si el motor no puede armarlo, se dice «no se puede enseñar»
 *   y la razón va a logcat, nunca a la pantalla (`SessionLogState.Unreadable`).
 * - **«Ver clip»** (`FetchClip`) pide el clip de una serie al PC, **uno a la vez**: mientras se descarga, ningún «Ver
 *   clip» hace nada. El fichero es de la caché y de esta pantalla, que **lo borra al cerrarlo** y, si se sale con él
 *   abierto, al destruirse: los clips viven en el PC, no en la tableta (encargo §3). Cada resultado se dice por lo que
 *   es: sin PC, «el PC no responde», nunca «no hay clip».
 * - **«Corregir esta serie»** (`AnswerStrengthDoubt.correct`), con la misma pregunta y los mismos gestos que en el
 *   descanso ([LivePanels.correction], [Overlays]) y las cargas del inventario congelado de la sesión: una serie no se
 *   contesta distinto según dónde. Una a la vez, como en el descanso.
 * - **Las preguntas que quedan** (capa C): las de la pasada del fichero, que llegan al terminar y no en un descanso, y
 *   las que abre una corrección. «Contestarlas ahora» las pregunta una a una, con la misma pregunta y los mismos
 *   botones que «Sesión terminada» ([LivePanels.doubt]), por `AnswerStrengthDoubt`; al enseñar cada una se apunta
 *   cuándo se preguntó. Las que no se contestan siguen pendientes: no hay ninguna salida que las cierre.
 * - **«Las cargas de esta sesión»** (capa C2a): la misma tarjeta que «Las cargas de hoy» de «Sesión terminada»
 *   ([LoadReviews]), con la cuenta de lo revisado encima (`SessionLog.loadAudit`). «Están bien» las confirma con
 *   `AnswerStrengthDoubt.confirmLoads`, que funciona sin la sesión en vivo; «Corregir» y «Poner la carga» abren el
 *   selector de cargas de «Corregir esta serie» ya en la carga, y «Volver» lo cierra. Elegir la misma carga también la
 *   confirma (`AnswerRules`).
 * - **«Reps»** (la C2, segunda entrega) despliega las de una serie: una línea por rep con su tempo, su velocidad y su
 *   recorrido y sus dos marcas, y «sin medir» en lo que falte. Es estado de la pantalla y nada más: no escribe nada.
 *
 * Lo que no hace: no decide nada de lo que dice cada serie —es del motor y de la duda de cada una— ni guarda nada más
 * que las respuestas, que escribe el caso de uso.
 */
@HiltViewModel
@Suppress("TooManyFunctions") // los clips, «Corregir esta serie» y las preguntas que quedan: una función por gesto
class SessionLogViewModel internal constructor(
    private val observe: ObserveSessionLog,
    private val fetchClip: FetchClip,
    private val answers: AnswerStrengthDoubt,
    private val io: CoroutineDispatcher,
) : ViewModel() {
    @Inject
    constructor(
        observe: ObserveSessionLog,
        fetchClip: FetchClip,
        answers: AnswerStrengthDoubt,
    ) : this(observe, fetchClip, answers, Dispatchers.IO)

    private val log = MutableStateFlow<SessionLogState?>(null)
    private val clip = MutableStateFlow<ClipState>(ClipState.Idle)
    private val asking = MutableStateFlow(Asking())
    private val expanded = MutableStateFlow<Set<String>>(emptySet())
    private var sessionId: String? = null
    private var fetching: Job? = null
    private var answering: Job? = null
    private var confirming: Job? = null
    private val shown = HashSet<String>()

    // La zona se lee aquí, como en Fuerza: las capturas pasan horas ya convertidas.
    private val zone = ZoneId.systemDefault()

    val uiState: StateFlow<SessionLogUiState> = combine(log, clip, asking, expanded) { state, clipNow, ask, open ->
        val ready = (state as? SessionLogState.Ready)?.log
        val pending = ready?.let(SessionLogMapping::pending).orEmpty()
        SessionLogUiState(
            content = when (state) {
                null -> LogContent.Loading
                SessionLogState.NotFound -> LogContent.NotFound
                is SessionLogState.Unreadable -> LogContent.Unreadable
                is SessionLogState.Ready -> LogContent.Ready(SessionLogMapping.view(state.log, zone))
            },
            clip = clipNow,
            question = ready?.let { correction(it, ask.overlay) },
            answering = ask.answering,
            answerFailed = ask.failed,
            pending = pending.size,
            doubt = ready?.takeIf { ask.pending }?.let { pendingQuestion(it, pending.firstOrNull(), ask.other) },
            review = ready?.let(LoadReviews::of)?.takeIf { it.rows.isNotEmpty() },
            audit = ready?.let(LoadReviews::audit),
            reviewSaving = ask.confirming,
            reviewFailed = ask.confirmFailed,
            expanded = open,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, SessionLogUiState())

    /** La sesión de la ruta, una vez. */
    fun bind(sessionId: String) {
        if (this.sessionId != null) return
        this.sessionId = sessionId
        viewModelScope.launch {
            observe(sessionId)
                .catch { failure -> emit(SessionLogState.Unreadable(reason = failure.javaClass.name)) }
                .collect { state ->
                    if (state is SessionLogState.Unreadable) {
                        warn("el registro de $sessionId no se puede armar: ${state.reason}")
                    }
                    log.value = state
                }
        }
    }

    fun onIntent(intent: LogIntent) {
        when (intent) {
            is LogIntent.ShowClip -> showClip(intent.setId)
            LogIntent.CloseClip -> closeClip()
            is LogIntent.Correct -> correct(intent.setId)
            is LogIntent.Ask -> if (uiState.value.doubt != null) askPending(intent.intent) else ask(intent.intent)
            LogIntent.AnswerPending -> asking.value = Asking(pending = true)
            LogIntent.StopAnswering -> asking.value = Asking()
            LogIntent.ConfirmLoads -> confirmLoads()
            is LogIntent.FixLoad -> fixLoad(intent.setId)
            is LogIntent.ToggleReps -> expanded.update { open ->
                if (intent.setId in open) open - intent.setId else open + intent.setId
            }
            // la navegación la resuelve la ruta
            LogIntent.Back -> Unit
        }
    }

    /**
     * «Están bien»: las de [LoadReview.confirmable], confirmadas por el usuario de una vez. Una a la vez: un segundo
     * toque mientras se guarda no hace nada, y el caso de uso no deja dos confirmaciones de la misma carga. El registro
     * vuelve a emitir con ellas; si no se pudo, se dice.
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

    /**
     * «Corregir» o «Poner la carga» de una fila de «Las cargas de esta sesión»: el selector de cargas de «Corregir esta
     * serie», ya en la carga ([Asking.direct]: «Volver» lo cierra en vez de preguntar qué se corrige).
     */
    private fun fixLoad(setId: String) {
        val set = (log.value as? SessionLogState.Ready)?.log?.let { SessionLogMapping.setOf(it, setId) } ?: return
        asking.value = Asking(overlay = Overlay.Correction(set.id, DoubtKind.LOAD, reps = set.repCount), direct = true)
    }

    /** Si se sale con un clip abierto, se borra aquí: el ámbito ya no acaba nada, y es un fichero de la caché. */
    override fun onCleared() {
        (clip.value as? ClipState.Showing)?.file?.let { file -> runCatching { file.delete() } }
    }

    /** «Ver clip» de [setId]: uno a la vez, y nunca con otro abierto. */
    private fun showClip(setId: String) {
        val sessionId = sessionId
        val set = (log.value as? SessionLogState.Ready)?.log?.let { SessionLogMapping.setOf(it, setId) }
        val busy = fetching?.isActive == true || clip.value is ClipState.Showing
        if (sessionId == null || set == null || busy) return
        clip.value = ClipState.Fetching(setId)
        val label = SetLabel(set.orderIndex + 1, LivePanels.exerciseOf(set))
        fetching = viewModelScope.launch {
            val fetched = quietly { fetchClip(sessionId, setId) }
            clip.value = when (fetched) {
                is ClipFetch.Saved -> ClipState.Showing(setId, label, fetched.file)
                else -> ClipState.Problem(setId, problemOf(fetched))
            }
        }
    }

    /** Cerrar el clip lo borra de la tableta, fuera del hilo principal. */
    private fun closeClip() {
        val shown = clip.value as? ClipState.Showing ?: return
        clip.value = ClipState.Idle
        viewModelScope.launch { withContext(io) { runCatching { shown.file.delete() } } }
    }

    /** «Corregir esta serie» de [setId]: primero qué, con el selector de reps en las que tiene ahora. */
    private fun correct(setId: String) {
        val set = (log.value as? SessionLogState.Ready)?.log?.let { SessionLogMapping.setOf(it, setId) } ?: return
        asking.value = Asking(overlay = Overlay.Correction(set.id, kind = null, reps = set.repCount))
    }

    private fun ask(intent: QuestionIntent) {
        when (intent) {
            is QuestionIntent.Answer -> answer(intent)
            is QuestionIntent.Choose -> open(Overlays.choose(asking.value.overlay, intent.kind))
            is QuestionIntent.Step -> open(Overlays.step(asking.value.overlay, intent.delta))
            QuestionIntent.Back -> back()
            // en «Corregir esta serie» no hay «Otra» ni dudas que enseñar
            QuestionIntent.Other, is QuestionIntent.Shown -> Unit
        }
    }

    private fun open(next: Overlay?) {
        asking.update { it.copy(overlay = next as? Overlay.Correction, failed = false) }
    }

    /** «Volver»: un paso atrás; abierta desde «Las cargas de esta sesión», ya en la carga, la cierra. */
    private fun back() {
        val now = asking.value
        if (now.direct) asking.value = Asking() else open(Overlays.back(now.overlay))
    }

    /**
     * La respuesta de [intent] a lo elegido en «Corregir esta serie», cuando ya se eligió qué, y **solo si iba a ello**
     * ([QuestionIntent.Answer.target], L6-1): un toque que salió de otra cosa —otra serie, o lo que se corregía antes
     * de «Volver»— no corrige lo que se enseña ahora. Una a la vez: un segundo toque mientras se escribe la primera no
     * hace nada. Guardada, se cierra, y el registro la enseña al volver a emitir; si la serie ya no está, también se
     * cierra, que no queda nada que corregir; si no se pudo guardar, la pregunta sigue y lo dice.
     */
    private fun answer(intent: QuestionIntent.Answer) {
        val sessionId = sessionId
        val question = uiState.value.question?.takeIf { it.target == intent.target }
        if (sessionId == null || question == null || answering?.isActive == true) return
        asking.update { it.copy(answering = true, failed = false) }
        answering = viewModelScope.launch {
            val done = quietly {
                answers.correct(sessionId, question.setId, checkNotNull(question.kind), intent.answer)
            }
            asking.update { now ->
                when (done) {
                    null -> now.copy(answering = false, failed = true)
                    is DoubtAnswer.Applied, DoubtAnswer.NoSuchSet, DoubtAnswer.NotPending -> Asking()
                }
            }
        }
    }

    /**
     * Lo que se hace con la pregunta pendiente que se enseña, como en «Sesión terminada»: enseñarla lo apunta una vez;
     * una respuesta, solo si iba a ella (L6-1); «Otra» abre su selector, que se mueve y se cierra. Aquí no se corrige
     * ninguna serie: eso es «Corregir esta serie».
     */
    private fun askPending(intent: QuestionIntent) {
        val question = uiState.value.doubt
        when (intent) {
            is QuestionIntent.Shown -> if (shown.add(intent.doubtId)) markShown(intent.doubtId)
            is QuestionIntent.Answer ->
                question?.takeIf { it.target == intent.target }?.let { answerPending(it, intent.answer) }
            QuestionIntent.Other -> question?.let { q -> asking.update { it.copy(other = LivePanels.other(q)) } }
            is QuestionIntent.Step -> asking.update { now ->
                now.copy(other = now.other?.let { Overlays.step(it, intent.delta) })
            }
            QuestionIntent.Back -> asking.update { it.copy(other = null) }
            is QuestionIntent.Choose -> Unit
        }
    }

    /** `askedAt` de la pendiente [doubtId]; si no se puede apuntar ahora, se apuntará al contestarla. */
    private fun markShown(doubtId: String) {
        val sessionId = sessionId ?: return
        viewModelScope.launch { quietly { answers.shown(sessionId, doubtId) } }
    }

    /**
     * [answer] a la pendiente [question], una a la vez: un segundo toque mientras se escribe la primera no hace nada.
     * La siguiente sale sola del registro, que vuelve a emitir con la respuesta.
     */
    private fun answerPending(
        question: Question.Doubt,
        answer: String,
    ) {
        val sessionId = sessionId
        if (sessionId == null || answering?.isActive == true) return
        asking.update { it.copy(answering = true, failed = false) }
        answering = viewModelScope.launch {
            val done = quietly { answers(sessionId, question.doubtId, answer) }
            asking.update { it.copy(other = null, answering = false, failed = done == null) }
        }
    }

    /** La primera pendiente, [first], como se pregunta al terminar, con «Otra» abierto si [other] es suyo. */
    private fun pendingQuestion(
        log: SessionLog,
        first: PendingDoubt?,
        other: Overlay.Other?,
    ): Question.Doubt? = first?.let {
        LivePanels.doubt(
            live = LiveDoubt(doubt = it.doubt, loadReasons = emptySet(), restOrdinal = null),
            set = it.set,
            config = log.session.config,
            unreliable = log.session.unreliable,
            other = other,
        )
    }

    /**
     * La corrección abierta como se pregunta, si su serie sigue en el registro, con las series arrastradas que cambian
     * con ella.
     */
    private fun correction(
        log: SessionLog,
        overlay: Overlay.Correction?,
    ) = overlay?.let { open ->
        SessionLogMapping.setOf(log, open.setId)?.let {
            LivePanels.correction(it, open, log.session.config, SessionLogMapping.setsOf(log))
        }
    }

    /**
     * Lo que está abierto de «Corregir esta serie» —[direct] si se abrió ya en la carga desde «Las cargas de esta
     * sesión»—, o si se contestan las pendientes ([pending]) con «Otra» abierto ([other]); si se está guardando y si la
     * última no se guardó; y lo mismo de «Están bien» ([confirming], [confirmFailed]).
     */
    private data class Asking(
        val overlay: Overlay.Correction? = null,
        val answering: Boolean = false,
        val failed: Boolean = false,
        val pending: Boolean = false,
        val other: Overlay.Other? = null,
        val direct: Boolean = false,
        val confirming: Boolean = false,
        val confirmFailed: Boolean = false,
    )

    private companion object {
        const val TAG = "LectioStrength"

        /** A logcat; en los tests de JVM `Log` no existe, y no se cae por eso. */
        fun warn(message: String) {
            runCatching { Log.w(TAG, message) }
        }

        /** Por qué no se ve, de lo que dio `FetchClip`; null es que algo falló sin que nadie lo esperara. */
        fun problemOf(fetched: ClipFetch?): ClipProblem = when (fetched) {
            ClipFetch.NoClip -> ClipProblem.NO_CLIP
            ClipFetch.NotOnPc -> ClipProblem.NOT_ON_PC
            ClipFetch.Unauthorized -> ClipProblem.UNAUTHORIZED
            ClipFetch.PcUnreachable -> ClipProblem.PC_UNREACHABLE
            ClipFetch.Corrupt -> ClipProblem.CORRUPT
            ClipFetch.NotPaired -> ClipProblem.NOT_PAIRED
            is ClipFetch.Saved, null -> ClipProblem.FAILED
        }
    }
}
