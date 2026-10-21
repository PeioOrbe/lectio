package app.lectio.feature.strength

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.domain.strength.AnswerStrengthDoubt
import app.lectio.domain.strength.LiveRecording
import app.lectio.domain.strength.LiveView
import app.lectio.domain.strength.StrengthTimer
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * La pantalla de grabación de la sesión [bind] (fase 12, G807 y G817; contratos de la capa B §6.1 y de la capa D §6).
 * **No es dueña de la grabación**: la grabación es del proceso (`StrengthRecorder.active`) y sus vigilantes y sus
 * pitidos también ([StrengthRecordingHost]); esta pantalla la mira, pide pararla y, cuando acaba —la pare quien la
 * pare: el usuario, la batería o la cámara—, dice que hay que ir a «Sesión terminada» ([ended]).
 *
 * Si al abrirse la sesión ya no es la que se graba —el proceso murió y la navegación restauró esta pantalla, o la
 * batería la paró con la app en segundo plano—, va directamente a «Sesión terminada», que la cierra como interrumpida
 * si hace falta.
 *
 * **Lo que cuenta el PC en vivo** lo pinta tal como lo dice la sesión en vivo (`LiveSession.view`), con
 * [LivePanels]: esta pantalla no decide qué es una serie ni qué es dudoso. Lo que sí hace es **contestar**: las dudas
 * del descanso y «Corregir esta serie» van por [AnswerStrengthDoubt], que las pasa a la sesión en vivo, la única que
 * escribe la sesión mientras se graba; y dice cuándo enseña una duda (`LiveSession.shown`), una vez por duda.
 *
 * **El tiempo y el descanso corren con el reloj monótono** (`LiveRecording.elapsedMicros`); [StrengthTimer] solo dice
 * cada cuánto se vuelve a mirar ([TICK_MILLIS]), así que esperar de más retrasa el refresco y no cambia la cifra. Es el
 * `delay` de la app, por el puerto de `:domain`, y en los tests un reloj que avanza cuando el test lo dice.
 */
@HiltViewModel
class RecordingViewModel @Inject constructor(
    private val host: StrengthRecordingHost,
    private val timer: StrengthTimer,
    private val answers: AnswerStrengthDoubt,
) : ViewModel() {
    private val mutableState = MutableStateFlow(RecordingUiState())
    val uiState: StateFlow<RecordingUiState> = mutableState.asStateFlow()

    private val mutableEnded = MutableStateFlow<String?>(null)

    /** La sesión que acabó, hasta que la navegación la recoge ([onEndedHandled]) y va a «Sesión terminada». */
    val ended: StateFlow<String?> = mutableEnded.asStateFlow()

    private var sessionId: String? = null
    private var recording: LiveRecording? = null
    private var stopRequested = false

    // Lo que dice la sesión en vivo y lo que abrió el usuario encima: de ahí sale `panel`, en el hilo principal.
    private var view: LiveView? = null
    private var overlay: Overlay? = null
    private val shown = HashSet<String>()
    private var answering: Job? = null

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
        viewModelScope.launch {
            live.live.view.collect { now ->
                view = now
                refresh()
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
            RecordingIntent.CorrectSet -> view?.let(Overlays::correcting)?.let(::open)
            is RecordingIntent.Ask -> ask(intent.intent)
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

    private fun ask(intent: QuestionIntent) {
        when (intent) {
            is QuestionIntent.Shown -> if (shown.add(intent.doubtId)) recording?.live?.shown(intent.doubtId)
            is QuestionIntent.Answer -> answer(intent)
            QuestionIntent.Other -> (question() as? Question.Doubt)?.let { open(LivePanels.other(it)) }
            is QuestionIntent.Step -> open(Overlays.step(overlay, intent.delta))
            QuestionIntent.Back -> open(Overlays.back(overlay))
            is QuestionIntent.Choose -> open(Overlays.choose(overlay, intent.kind))
        }
    }

    /**
     * La respuesta de [intent] a la pregunta en pantalla: la duda, o lo elegido en «Corregir esta serie». **Solo si
     * iba a ella** ([QuestionIntent.Answer.target], L6-1): un toque que salió de la pregunta anterior y llega cuando ya
     * se enseña la siguiente no contesta nada; y una corrección no tiene a qué ir hasta que se elige qué se corrige.
     * Una a la vez: un segundo toque mientras se escribe la primera no hace nada —mientras, la pantalla tiene los
     * botones desactivados ([RecordingUiState.saving])—, y la sesión en vivo tampoco contestaría dos veces la misma
     * duda. Si no se pudo guardar, la pregunta sigue y la pantalla lo dice.
     */
    private fun answer(intent: QuestionIntent.Answer) {
        val sessionId = sessionId
        val question = question()?.takeIf { it.target == intent.target }
        if (sessionId == null || question == null || answering?.isActive == true) return
        mutableState.update { it.copy(saving = true, answerFailed = false) }
        answering = viewModelScope.launch {
            val done = quietly {
                when (question) {
                    is Question.Doubt -> answers(sessionId, question.doubtId, intent.answer)
                    is Question.Correction ->
                        answers.correct(sessionId, question.setId, checkNotNull(question.kind), intent.answer)
                }
            }
            overlay = null
            mutableState.update { it.copy(saving = false, answerFailed = done == null) }
            refresh()
        }
    }

    /** La pregunta que se enseña ahora; null sin ninguna. */
    private fun question(): Question? = (mutableState.value.panel as? LivePanel.Rest)?.question

    private fun open(next: Overlay?) {
        overlay = next
        mutableState.update { it.copy(answerFailed = false) }
        refresh()
    }

    /** Lo que se pinta, de lo último que dijo la sesión en vivo, lo que lleva el vídeo y lo que está abierto. */
    private fun refresh() {
        val now = view ?: return
        overlay = LivePanels.keep(overlay, now)
        mutableState.update {
            it.copy(
                panel = LivePanels.panel(now, it.elapsedMicros, overlay),
                detectorChanged = now.detectorChanged,
            )
        }
    }

    /** El tiempo grabado y el descanso, cada [TICK_MILLIS] mientras se graba; al parar se quedan en el último. */
    private suspend fun tick(live: LiveRecording) {
        while (live.isRecording) {
            mutableState.update { it.copy(elapsedMicros = live.elapsedMicros()) }
            refresh()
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
