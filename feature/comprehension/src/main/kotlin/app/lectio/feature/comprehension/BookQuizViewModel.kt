package app.lectio.feature.comprehension

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.BookQuizItemRecord
import app.lectio.core.model.BookQuizRecord
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.coherent
import app.lectio.domain.BookQuizAnswer
import app.lectio.domain.BookQuizOutcome
import app.lectio.domain.BookQuizStart
import app.lectio.domain.BookQuizUnavailable
import app.lectio.domain.CompleteBookQuiz
import app.lectio.domain.ObserveBookQuizOffer
import app.lectio.domain.SettingsRepository
import app.lectio.domain.StartBookQuiz
import app.lectio.domain.TextRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * El cuestionario del libro (fase 9): espera lo que el PC tiene pendiente, empieza o retoma, y entrega.
 *
 * **Solo lee y escribe el cuestionario.** Los tres casos de uso que recibe no tienen ningún puerto que
 * escriba sesiones, respuestas del cuestionario de siempre ni el adaptativo, así que nada de lo que pasa aquí
 * puede contar en una medida. Y **nunca despierta la cola del modelo**: la oferta solo lee la base, y la cola
 * tiene una sola dueña, la puerta que la arranca al abrir la app y al liberarse la presentación (regla 4).
 *
 * Mientras no se empieza, mira la oferta al día ([ObserveBookQuizOffer]) con un trabajo que se cancela al
 * empezar: lo que se decide con cada emisión está en [offerReadingOf]. Al empezar, [StartBookQuiz] retoma el
 * empezado con el mismo alcance o crea uno que congela lo que se enseña; si en la carrera lo que había se
 * queda esperando a tu PC, se vuelve a mirar la oferta.
 *
 * Mide el tiempo de cada respuesta con `System.nanoTime`, acumulado por pregunta como el cuestionario de
 * siempre (CLAUDE.md, regla 4): no es una medida, pero se guarda lo que pasó. La evidencia de la corrección se
 * recorta del **cuerpo del trozo** de cada pregunta —su `evidenceSegmentId`, nunca el de una sesión, que aquí
 * no hay— con `passageOf`, que no hace `trim`: es la cadena sobre la que valen sus offsets (defecto D1 del
 * emulador).
 *
 * Un fallo al preparar o al guardar se dice ([StepFailure]) y va al registro; nunca sale de
 * `viewModelScope`, donde se llevaría el proceso.
 *
 * De los ajustes solo lee **el nombre del modelo** (R1): la oferta dice que a tu PC le falta, no cuál, y el
 * que se nombra es el de Ajustes, que es el que envía la cola (confirmar el aviso guarda también el modelo
 * escrito). Si se cambia, la frase se pone al día con él.
 *
 * Con `chapterSegmentId` en la ruta (fase 11, G595), es el cuestionario **de ese capítulo**: la oferta y el
 * arranque se piden con él, y la pantalla se titula con su capítulo ([subject]), cuyo título se lee una vez
 * del segmento (`TextRepository.segment`). Sigue sin ser una medida: los casos de uso son los mismos.
 */
@HiltViewModel
@Suppress("TooManyFunctions") // la espera, el cuestionario y la corrección son una sola pantalla con un solo estado
class BookQuizViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val offers: ObserveBookQuizOffer,
    private val start: StartBookQuiz,
    private val complete: CompleteBookQuiz,
    private val texts: TextRepository,
    private val settings: SettingsRepository,
) : ViewModel() {

    /** El texto del libro: la clave es la propiedad de la ruta `BookQuiz`. */
    private val textId: String = checkNotNull(savedState["textId"])

    /** El capítulo del cuestionario, o null en el del libro: la otra propiedad de la ruta `BookQuiz` (G595). */
    private val chapterSegmentId: String? = savedState["chapterSegmentId"]

    private val _state = MutableStateFlow<BookQuizUiState>(BookQuizUiState.Loading)
    val state: StateFlow<BookQuizUiState> = _state.asStateFlow()

    private val _subject = MutableStateFlow<BookQuizSubject>(
        if (chapterSegmentId == null) BookQuizSubject.Book else BookQuizSubject.Chapter(label = null),
    )

    /** De qué es el cuestionario, para el título: del libro, o del capítulo con su título cuando se ha leído. */
    val subject: StateFlow<BookQuizSubject> = _subject.asStateFlow()

    /** Lo que mira la oferta mientras no se ha empezado; null respondiendo o corregido. */
    private var watching: Job? = null

    /** El cuestionario que se responde y sus preguntas en el orden en que se enseñan. */
    private var quiz: BookQuizRecord? = null
    private var items: List<BookQuizItemRecord> = emptyList()

    private var questionStartedAt: Long = System.nanoTime()
    private val elapsed = mutableMapOf<String, Long>()

    /** Se está empezando: un segundo toque en «Empezar» no crea otro cuestionario. */
    private var starting = false

    /**
     * Se está entregando, o ya se entregó: un segundo toque en «Corregir» no corrige dos veces. El repositorio
     * tampoco lo dejaría (`completedAt IS NULL`), pero la pantalla pasaría de la corrección recién hecha a la
     * guardada, que es peor que no hacer nada.
     */
    private var correcting = false

    init {
        chapterSegmentId?.let(::nameChapter)
        watch(first = true)
    }

    fun onIntent(intent: BookQuizIntent) {
        val answering = _state.value as? BookQuizUiState.Answering
        when (intent) {
            BookQuizIntent.Start -> if ((_state.value as? BookQuizUiState.Waiting)?.canStart == true) begin()

            is BookQuizIntent.Select ->
                if (answering != null && intent.optionIndex in answering.current.options.indices) {
                    _state.value = answering.copy(
                        selected = answering.selected + (answering.current.id to intent.optionIndex),
                    )
                }

            BookQuizIntent.Next -> answering?.let(::advance)

            BookQuizIntent.Previous ->
                if (answering != null && answering.index > 0) {
                    stopClock(answering)
                    _state.value = answering.copy(index = answering.index - 1)
                }
        }
    }

    /**
     * Mira la oferta al día hasta que se empiece. Con [first], la primera emisión puede empezar sin pedir otro
     * toque ([offerReadingOf]); después, nunca: solo pone al día la espera o «no disponible».
     */
    private fun watch(first: Boolean) {
        watching?.cancel()
        watching = viewModelScope.launch {
            var deciding = first
            val ended = attempt(StepFailure.PREPARE, "no se pudo seguir la oferta del libro $textId") {
                combine(offers(textId, chapterSegmentId), models(), ::Pair).collect { (offer, model) ->
                    // empezar cancela este trabajo: una emisión que llegue detrás no pisa lo que ya se enseña
                    if (!isActive) return@collect
                    when (val reading = offerReadingOf(offer, deciding, model)) {
                        OfferReading.Begin -> begin()
                        is OfferReading.Show -> _state.value = reading.state
                    }
                    deciding = false
                }
                _state.value
            }
            _state.value = ended
        }
    }

    /**
     * Empieza o retoma, una sola vez. Deja de mirar la oferta antes: lo que se enseña a partir de aquí es el
     * cuestionario, no lo pendiente.
     */
    private fun begin() {
        if (starting) return
        starting = true
        watching?.cancel()
        watching = null
        _state.value = BookQuizUiState.Loading
        viewModelScope.launch {
            val next = attempt(StepFailure.PREPARE, "no se pudo empezar el cuestionario del libro $textId") {
                stateOf(start(textId, chapterSegmentId), models().first())
            }
            starting = false
            _state.value = next
            // sin cuestionario no hay nada que responder: se vuelve a mirar la oferta, que dice qué pasa
            if (next is BookQuizUiState.Loading || next is BookQuizUiState.Unavailable) watch(first = false)
        }
    }

    /**
     * Lo que dijo [StartBookQuiz], como estado. Si en la carrera entre la oferta y el arranque lo que había se
     * quedó esperando a tu PC, se enseña «cargando» hasta que la oferta, que se vuelve a mirar, lo diga con lo
     * pendiente al día.
     */
    private fun stateOf(
        started: BookQuizStart,
        model: String,
    ): BookQuizUiState = when (started) {
        is BookQuizStart.Ready -> answeringOf(started)
        is BookQuizStart.Unavailable -> if (started.reason == BookQuizUnavailable.WAITING_FOR_PC) {
            BookQuizUiState.Loading
        } else {
            BookQuizUiState.Unavailable(started.reason, started.generation, model)
        }
    }

    /**
     * Lee el título del capítulo [segmentId] para la cabecera. Solo si es un capítulo **de este texto**: un
     * trozo, un segmento de otro texto o uno que ya no existe dejan el título sin nombre, que es lo único que se
     * sabe. Un fallo al leerlo tampoco tumba la pantalla: va al registro y el título se queda sin nombre.
     */
    private fun nameChapter(segmentId: String) {
        viewModelScope.launch {
            val segment = runCatching { texts.segment(segmentId) }
                .onFailure { if (it is CancellationException) throw it }
                .onFailure { Log.w(TAG, "no se pudo leer el capítulo $segmentId del libro $textId", it) }
                .getOrNull()
                ?.takeIf { it.kind == SegmentKind.CHAPTER && it.textId == textId }
            _subject.value = BookQuizSubject.Chapter(segment?.let { chapterLabelOf(it.id, it.label) })
        }
    }

    /** El modelo de Ajustes tal como lo usa la cola: uno en blanco es el de fábrica (`coherent`). */
    private fun models(): Flow<String> =
        settings.preferences.map { it.coherent().remoteLlmModel }.distinctUntilChanged()

    private fun answeringOf(ready: BookQuizStart.Ready): BookQuizUiState.Answering {
        val shown = ready.items.sortedBy { it.orderIndex }
        check(shown.isNotEmpty()) { "el cuestionario ${ready.quiz.id} no tiene preguntas" }
        quiz = ready.quiz
        items = shown
        elapsed.clear()
        questionStartedAt = System.nanoTime()
        return BookQuizUiState.Answering(
            questions = shown.map { it.asQuestion() },
            groups = shown.map { it.groupLabel() },
            index = 0,
            scope = ready.quiz.toScope(),
            resumed = ready.resumed,
        )
    }

    private fun advance(answering: BookQuizUiState.Answering) {
        if (correcting) return
        stopClock(answering)
        if (answering.isLast) {
            correcting = true
            viewModelScope.launch { _state.value = deliver(answering) }
        } else {
            _state.value = answering.copy(index = answering.index + 1)
        }
    }

    /**
     * Acumula el tiempo de la pregunta que se deja: volver atrás y repensar una respuesta es tiempo de esa
     * pregunta, como en el cuestionario de siempre.
     */
    private fun stopClock(answering: BookQuizUiState.Answering) {
        val id = answering.current.id
        val now = System.nanoTime()
        elapsed[id] = (elapsed[id] ?: 0L) + (now - questionStartedAt) / NANOS_PER_MILLI
        questionStartedAt = now
    }

    /**
     * Entrega todas las preguntas, las no respondidas en blanco, y enseña la corrección. Solo el guardar puede
     * dar [StepFailure.SAVE]: la evidencia que no se pueda leer se queda sin enseñar, no tumba la corrección.
     */
    private suspend fun deliver(answering: BookQuizUiState.Answering): BookQuizUiState {
        val quizId = quiz?.id
        val answers = answersOf(items, answering, elapsed)
        val outcome = runCatching { complete(checkNotNull(quizId) { "sin cuestionario" }, answers) }
            .onFailure { if (it is CancellationException) throw it }
            .onFailure { Log.w(TAG, "no se pudieron guardar las respuestas del libro $textId", it) }
            .getOrNull()
        return if (outcome == null) BookQuizUiState.Failed(StepFailure.SAVE) else reviewedOf(outcome)
    }

    /**
     * La corrección por grupos, con lo guardado: tras un segundo envío que no prendió es lo que había, no lo
     * que se acaba de mandar. Cada trozo se lee una vez aunque tenga varias preguntas, y solo si alguna de
     * ellas señala un pasaje.
     */
    private suspend fun reviewedOf(outcome: BookQuizOutcome): BookQuizUiState.Reviewed {
        val passages = mutableMapOf<String, String?>()
        val groups = outcome.groups.map { group ->
            ReviewedGroup(
                label = group.label(),
                correct = group.correct,
                asked = group.asked,
                items = group.items.map { item ->
                    val cited = item.evidenceSegmentId
                        ?.takeIf { item.sourceCharStart != null && item.sourceCharEnd != null }
                    val passage = cited?.let { passages.getOrPut(it) { texts.passageOrNull(it) } }
                    item.reviewed(evidenceOf(item.sourceCharStart, item.sourceCharEnd, passage))
                },
            )
        }
        return BookQuizUiState.Reviewed(groups, outcome.correct, outcome.asked, outcome.quiz.toScope())
    }

    /**
     * [block], o [BookQuizUiState.Failed] con [failure] y el fallo en el registro; la cancelación sigue su
     * camino. Sin esto, una excepción de Room en un hijo de `viewModelScope` se llevaría el proceso.
     */
    private suspend fun attempt(
        failure: StepFailure,
        what: String,
        block: suspend () -> BookQuizUiState,
    ): BookQuizUiState = runCatching { block() }
        .onFailure { if (it is CancellationException) throw it }
        .getOrElse {
            Log.w(TAG, what, it)
            BookQuizUiState.Failed(failure)
        }

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L
        const val TAG = "Lectio"
    }
}

/**
 * Cada pregunta de [items] con lo elegido y su tiempo acumulado en [elapsed]; las que no se tocaron, en
 * blanco. Se entregan todas: una sin respuesta es una respuesta posible, y el tiempo que estuvo delante
 * también se guarda.
 */
private fun answersOf(
    items: List<BookQuizItemRecord>,
    answering: BookQuizUiState.Answering,
    elapsed: Map<String, Long>,
): List<BookQuizAnswer> = items.map { item ->
    BookQuizAnswer(
        orderIndex = item.orderIndex,
        selectedIndex = answering.selected[item.questionId],
        responseMillis = elapsed[item.questionId] ?: 0L,
    )
}

/**
 * El cuerpo del trozo [segmentId] ([passageOf]), o null si no se puede leer: sin él la corrección sale igual,
 * sin la evidencia de esa pregunta, y el fallo va al registro.
 */
private suspend fun TextRepository.passageOrNull(segmentId: String): String? = runCatching { passageOf(segmentId) }
    .onFailure { if (it is CancellationException) throw it }
    .onFailure { Log.w("Lectio", "no se pudo leer el trozo $segmentId para la evidencia", it) }
    .getOrNull()
