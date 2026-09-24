package app.lectio.feature.comprehension

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.domain.PrepareQuestions
import app.lectio.domain.ScoreAnswers
import app.lectio.domain.Selection
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.StoredQuestionSet
import app.lectio.domain.TextRepository
import app.lectio.engine.metrics.Comprehension
import app.lectio.engine.metrics.ScoreFormula
import app.lectio.qgen.api.Purpose
import app.lectio.qgen.api.QuestionSpec
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Lo que la pantalla puede hacer. */
sealed interface ComprehensionIntent {
    data class Select(val optionIndex: Int) : ComprehensionIntent

    data class Rate(val confidence: Int) : ComprehensionIntent

    /** Pasa a la siguiente; en la última, corrige. Se puede pasar sin haber respondido. */
    data object Next : ComprehensionIntent

    data object Previous : ComprehensionIntent
}

/**
 * El cuestionario de un bloque (docs/06, docs/07 §5).
 *
 * Mide el tiempo de cada respuesta con `System.nanoTime` y no con el reloj de pared
 * (`CLAUDE.md`, regla 4): el tiempo de respuesta es una medida, y un ajuste de hora en mitad de
 * un cuestionario le metería minutos.
 */
@HiltViewModel
class ComprehensionViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val sessions: SessionRepository,
    private val texts: TextRepository,
    private val prepare: PrepareQuestions,
    private val score: ScoreAnswers,
    private val settings: SettingsRepository,
) : ViewModel() {

    /** La sesión que se mide; la ruta lo pasa a la fatiga y al resumen al terminar. */
    val sessionId: String = checkNotNull(savedState["sessionId"])
    private val blockId: String? = savedState["blockId"]

    /**
     * Para qué se pregunta (docs/06 §1). Entrenar por defecto; la línea base y la transferencia
     * lo dicen al navegar, y entonces el resolutor **solo** admite corpus curado sin usar.
     */
    private val purpose: Purpose = savedState.get<String>("purpose")
        ?.let { name -> Purpose.entries.firstOrNull { it.name == name } }
        ?: Purpose.TRAINING

    /**
     * Qué ventana se pregunta (docs/06 §7). **Hoy siempre la inmediata**, que es la que abre el
     * lector al terminar un bloque, y es lo único que esta pantalla sabe hacer.
     *
     * Una sonda diferida **no se abre por aquí todavía**, y no es un olvido de un argumento: al
     * corregir, [correct] escribe la comprensión y la velocidad efectiva **en la fila de la
     * sesión**, y una sonda que hiciera eso taparía la comprensión del día de la lectura con la de
     * una semana después. El resultado de una sonda va a su propia fila (`retention_probe`), así
     * que quien traiga las sondas tiene que decidir antes dónde escribe, no solo qué pregunta.
     */
    private val delayBucket: DelayBucket = DelayBucket.IMMEDIATE

    private val _state = MutableStateFlow<ComprehensionUiState>(ComprehensionUiState.Loading)
    val state: StateFlow<ComprehensionUiState> = _state.asStateFlow()

    private var stored: StoredQuestionSet? = null
    private var questionStartedAt: Long = System.nanoTime()
    private val elapsed = mutableMapOf<String, Long>()

    init {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        val session = sessions.get(sessionId) ?: return
        val result = resultOf(session, comprehension = null)
        // Preguntar por lo que no se leyó no mide comprensión: sin bloque terminado no hay trozo
        // del que preguntar, y el motivo se dice aparte.
        val segment = session.segmentId?.takeIf { session.completed }?.let { texts.segment(it) }
        val preferences = settings.preferences.first()
        val set = segment?.let {
            prepare(
                text = texts.content(it.textId),
                segment = it,
                spec = QuestionSpec(
                    count = preferences.questionsPerBlock,
                    optionCount = preferences.optionCount,
                    // La semilla sale del **hash del segmento** y no de la sesión ni de un sorteo:
                    // el mismo trozo da siempre las mismas preguntas, que es lo que permite
                    // comparar dos lecturas del mismo texto, y no hay nada que guardar ni migrar.
                    seed = it.contentHash.hashCode().toLong(),
                ),
                purpose = purpose,
                bucket = delayBucket,
            )
        }

        val record = segment?.let { texts.get(it.textId) }
        // La reserva de docs/06 §2.2 para a todo lo que **gastaría** las preguntas, que es entrenar
        // y también sondar la retención, no solo entrenar: preguntar por `Purpose.TRAINING` dejaba
        // a la sonda sobre un texto reservado con un «no se pudo» genérico donde hay una razón
        // concreta. Es el mismo reparto que hace `PrepareQuestions.allowedOnReservedText`.
        val blockedByReservation = record?.reservedFor in RESERVED && !purpose.requiresCurated
        stored = set
        questionStartedAt = System.nanoTime()
        _state.value = if (set == null) {
            ComprehensionUiState.Unmeasured(
                reasonFor(session.completed, segment == null, blockedByReservation, record?.isCurated == true),
                result,
            )
        } else {
            ComprehensionUiState.Answering(
                questions = set.questions.sortedBy { it.orderIndex },
                index = 0,
                askConfidence = preferences.confidenceRatingEnabled,
            )
        }
    }

    /**
     * Cada motivo se dice distinto porque cada uno se arregla distinto.
     *
     * El orden importa: la reserva va antes que todo lo demás porque es lo primero que para a la
     * petición —lo comprueba `PrepareQuestions` antes de llamar al resolutor— y la variante que
     * falta va antes que «no quedan curadas sin usar» porque no es lo mismo haberlas gastado que
     * no haberlas escrito todavía.
     */
    private fun reasonFor(
        completed: Boolean,
        withoutSegment: Boolean,
        reserved: Boolean,
        curatedText: Boolean,
    ): UnmeasuredReason = when {
        !completed -> UnmeasuredReason.BLOCK_INCOMPLETE
        withoutSegment -> UnmeasuredReason.NO_QUESTIONS
        reserved -> UnmeasuredReason.RESERVED_TEXT
        // Una sonda diferida sobre un texto del corpus: le tocaría la variante C y la C no existe
        // todavía (docs/06 §7). No es que no se pudiera generar nada, es que no se debe.
        purpose == Purpose.RETENTION && curatedText -> UnmeasuredReason.NO_PARALLEL_VARIANT
        purpose.requiresCurated -> UnmeasuredReason.NO_UNUSED_CURATED
        else -> UnmeasuredReason.NO_QUESTIONS
    }

    fun onIntent(intent: ComprehensionIntent) {
        val answering = _state.value as? ComprehensionUiState.Answering ?: return
        when (intent) {
            is ComprehensionIntent.Select ->
                _state.value = answering.copy(
                    selected = answering.selected + (answering.current.id to intent.optionIndex),
                )

            is ComprehensionIntent.Rate ->
                _state.value = answering.copy(
                    confidence = answering.confidence + (answering.current.id to intent.confidence),
                )

            ComprehensionIntent.Next -> advance(answering)

            ComprehensionIntent.Previous ->
                if (answering.index > 0) {
                    stopClock(answering)
                    _state.value = answering.copy(index = answering.index - 1)
                }
        }
    }

    private fun advance(answering: ComprehensionUiState.Answering) {
        stopClock(answering)
        if (answering.isLast) {
            viewModelScope.launch { correct(answering) }
        } else {
            _state.value = answering.copy(index = answering.index + 1)
        }
    }

    /**
     * Acumula el tiempo de la pregunta que se deja. Se **acumula** y no se sustituye: volver atrás
     * y repensar una respuesta es tiempo de esa pregunta, y esconderlo daría tiempos de respuesta
     * que no se corresponden con lo que pasó.
     */
    private fun stopClock(answering: ComprehensionUiState.Answering) {
        val id = answering.current.id
        val now = System.nanoTime()
        elapsed[id] = (elapsed[id] ?: 0L) + (now - questionStartedAt) / NANOS_PER_MILLI
        questionStartedAt = now
    }

    private suspend fun correct(answering: ComprehensionUiState.Answering) {
        val set = stored ?: return
        val session = sessions.get(sessionId) ?: return

        val selections = answering.questions.map { question ->
            Selection(
                questionId = question.id,
                selectedIndex = answering.selected[question.id],
                responseMillis = elapsed[question.id] ?: 0L,
                confidence = answering.confidence[question.id],
            )
        }
        val scored = score(set, selections, sessionId, blockId, delayBucket)
        // La fórmula en vigor cuando se mide, y se congela en la sesión: cambiarla mañana en
        // Ajustes recalcula el histórico en vez de invalidarlo (docs/04 §7.2, docs/10 §122d).
        val chosen = settings.preferences.first().scoreFormulaId
        val formula = ScoreFormula.byId(chosen) ?: ScoreFormula.ChanceCorrected
        val effective = scored.comprehension?.let {
            formula.effectiveWpm(session.achievedWpm, it.raw, set.scoring.first().optionCount)
        }

        sessions.update(
            session.copy(
                comprehension = scored.comprehension?.raw,
                comprehensionCorrected = scored.comprehension?.corrected,
                effectiveWpm = effective,
                scoreFormulaId = if (scored.comprehension == null) ScoreFormula.NONE else formula.id,
            ),
        )

        val content = session.segmentId?.let { texts.segment(it) }?.let { texts.content(it.textId) }
        _state.value = ComprehensionUiState.Reviewed(
            items = answering.questions.map { question ->
                ReviewedItem(
                    question = question,
                    selectedIndex = answering.selected[question.id],
                    isCorrect = answering.selected[question.id] == question.correctIndex,
                    evidence = evidenceOf(question.sourceCharStart, question.sourceCharEnd, content),
                )
            },
            result = resultOf(session, scored.comprehension).copy(
                effectiveWpm = effective,
                scoreFormulaId = formula.id,
            ),
            trapFailed = scored.comprehension?.trapFailed == true,
        )
    }

    /** El trozo del texto donde estaba la respuesta, para enseñarlo al corregir (docs/06 §2.2). */
    private fun evidenceOf(
        start: Int?,
        end: Int?,
        content: String?,
    ): String? = if (start == null || end == null || content == null) {
        null
    } else {
        content.substring(start.coerceIn(0, content.length), end.coerceIn(0, content.length))
            .trim()
            .ifBlank { null }
    }

    private fun resultOf(
        session: SessionRecord,
        comprehension: Comprehension?,
    ) = BlockResult(
        achievedWpm = session.achievedWpm,
        comprehension = comprehension,
        effectiveWpm = null,
        scoreFormulaId = session.scoreFormulaId,
        wordsPresented = session.wordsPresented,
        activeMillis = session.activeMillis,
    )

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L

        /** Las reservas de docs/06 §2.2, por su nombre guardado en `text.reservedFor`. */
        val RESERVED = setOf(CorpusReservation.BASELINE.name, CorpusReservation.TRANSFER.name)
    }
}
