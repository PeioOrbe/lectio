package app.lectio.feature.comprehension

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.domain.PrepareQuestions
import app.lectio.domain.PrepareStepQuestions
import app.lectio.domain.ScheduleRetention
import app.lectio.domain.ScheduleRetentionOnClose
import app.lectio.domain.ScoreAnswers
import app.lectio.domain.ScoreStepQuestions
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
import java.time.Clock
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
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
 *
 * **Con `stepIndex`** (fase 6) es el cuestionario de un paso `TEST` de una sesión con plan, y lo lleva
 * [StepQuestionnaire]: las preguntas del paso, puntuadas y guardadas con él, sin cerrar la sesión. Sin
 * `stepIndex`, el cuestionario de una sesión de un texto, el de siempre. [clock] solo lo usa el de un
 * paso, para decir hace cuántos minutos se leyó lo que pregunta una retención: es un retraso entre dos
 * instantes de reloj de pared guardados (docs/06 §7), no una medida de la presentación.
 *
 * **Y es quien programa las pruebas diferidas de la lectura que acaba de medir** (docs/06 §7): la regla es
 * que las anota quien escribe la comprensión inmediata, en la misma función que la escribe, y esta pantalla
 * es la que la escribe por los dos caminos —[correct] en una sesión de un texto y [StepQuestionnaire] en un
 * paso—. El KDoc de [ScheduleRetentionOnClose] razona por qué ahí y no dentro de quien puntúa, y dice qué no
 * hay: **no hay barrido que recoja una llamada olvidada**, así que cada camino la tiene fijada con un test.
 * [ScheduleRetention] se recibe inyectado y el caso de uso se compone aquí, como [StepQuestionnaire]: es
 * Kotlin puro sin anotaciones y así no hace falta tocar ningún módulo de inyección.
 */
@HiltViewModel
@Suppress("LongParameterList") // el cuestionario libre y el de un paso, cada caso de uso con su nombre
class ComprehensionViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val sessions: SessionRepository,
    private val texts: TextRepository,
    private val prepare: PrepareQuestions,
    private val score: ScoreAnswers,
    private val settings: SettingsRepository,
    prepareStep: PrepareStepQuestions,
    scoreStep: ScoreStepQuestions,
    scheduleRetention: ScheduleRetention,
    clock: Clock,
) : ViewModel() {

    /** La sesión que se mide; la ruta lo pasa a la fatiga y al resumen al terminar. */
    val sessionId: String = checkNotNull(savedState["sessionId"])
    private val blockId: String? = savedState["blockId"]

    /**
     * El paso `TEST` de una sesión con plan (docs/02 §4), si lo es: la clave es la propiedad
     * de la ruta `Comprehension`. Entonces [purpose] no cuenta —lo decide el paso: la línea base mide y lo
     * demás entrena— y al terminar se vuelve al anfitrión de la sesión, no a la fatiga.
     */
    val stepIndex: Int? = savedState["stepIndex"]

    /**
     * Programar las pruebas diferidas de la lectura que se acaba de medir, con el interruptor de Ajustes
     * leído en un solo sitio (el KDoc de `RetentionSwitch.of` dice por qué importa que sea uno).
     */
    private val closeRetention = ScheduleRetentionOnClose(settings, scheduleRetention)

    private val step: StepQuestionnaire? = stepIndex?.let {
        StepQuestionnaire(sessionId, it, sessions, texts, prepareStep, scoreStep, closeRetention, clock)
    }

    /**
     * Para qué se pregunta (docs/06 §1). Entrenar por defecto; la línea base y la transferencia
     * lo dicen al navegar, y entonces el resolutor **solo** admite corpus curado sin usar.
     */
    private val purpose: Purpose = savedState.get<String>("purpose")
        ?.let { name -> Purpose.entries.firstOrNull { it.name == name } }
        ?: Purpose.TRAINING

    /**
     * Qué ventana se pregunta (docs/06 §7). **Siempre la inmediata**, que es la que abre el
     * lector al terminar un bloque, y es lo único que esta pantalla sabe hacer.
     *
     * Una sonda diferida **no se abre por aquí, y no va a abrirse**: al corregir, [correct] escribe la
     * comprensión y la velocidad efectiva **en la fila de la sesión**, y una sonda que hiciera eso taparía
     * la comprensión del día de la lectura con la de una semana después (G311). El resultado de una sonda va
     * a su propia fila (`retention_probe`), así que lo que las separa no es qué preguntan sino dónde acaba
     * la respuesta. Desde la fase 7 las sondas tienen su pantalla, [RetentionProbeViewModel], que es la que
     * decide dónde escribe: por eso son dos y no un argumento más de esta.
     */
    private val delayBucket: DelayBucket = DelayBucket.IMMEDIATE

    private val _state = MutableStateFlow<ComprehensionUiState>(ComprehensionUiState.Loading)
    val state: StateFlow<ComprehensionUiState> = _state.asStateFlow()

    private var stored: StoredQuestionSet? = null
    private var questionStartedAt: Long = System.nanoTime()
    private val elapsed = mutableMapOf<String, Long>()

    /**
     * Se está corrigiendo: un segundo toque en «Corregir» antes de que acabe la primera corrección no
     * corrige otra vez. En el libre guardaría las respuestas dos veces; en un paso no escribiría (el paso
     * ya no está pendiente), pero se corregiría dos veces lo mismo.
     */
    private var correcting = false

    init {
        viewModelScope.launch {
            val step = step
            if (step == null) load() else loadStep(step)
        }
    }

    /**
     * Las preguntas del paso, «sin medir» o su corrección si ya estaba puntuado. Un fallo se dice y va al
     * registro con su excepción (docs/07 §8): el paso sigue pendiente, y el anfitrión lo vuelve a ofrecer.
     */
    private suspend fun loadStep(step: StepQuestionnaire) {
        val askConfidence = settings.preferences.first().confidenceRatingEnabled
        _state.value = attempt(
            StepFailure.PREPARE,
            "no se pudieron preparar las preguntas del paso $stepIndex de $sessionId",
        ) { step.load(askConfidence) }
        questionStartedAt = System.nanoTime()
    }

    /**
     * [block], o [ComprehensionUiState.Failed] con [failure] —qué se dice— y el fallo en el registro; la
     * cancelación sigue su camino.
     */
    private suspend fun attempt(
        failure: StepFailure,
        what: String,
        block: suspend () -> ComprehensionUiState,
    ): ComprehensionUiState = runCatching { block() }
        .onFailure { if (it is CancellationException) throw it }
        .getOrElse {
            Log.w(TAG, what, it)
            ComprehensionUiState.Failed(failure)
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
                    // En una medida (regla 8) el número de ítems no lo pone ni Ajustes ni esto:
                    // `QuestionResolver.forSegment` devuelve la variante curada entera sin mirar el
                    // `spec`, así que los que se responden son los que la variante tenga. Los 10–12 de
                    // docs/10 §84b y docs/06 §2.4 salen de preguntar las **dos** variantes a la vez, y eso
                    // solo lo hace el paso de una sesión con plan (`PrepareStepQuestions.measure`): este
                    // camino libre resuelve una sola, y llevarlo al de la medida obliga a rehacer
                    // `ScoreAnswers`, que da por hecho un conjunto.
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
            // el corpus del trozo sin firmar (A5) se dice aparte de «se agotaron»: ver reasonFor
            val unsigned = segment != null && purpose.requiresCurated && prepare.curatedUnsigned(segment)
            ComprehensionUiState.Unmeasured(
                reasonFor(
                    completed = session.completed,
                    withoutSegment = segment == null,
                    reserved = blockedByReservation,
                    curatedText = record?.isCurated == true,
                    unsigned = unsigned,
                ),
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
     * Cada motivo se dice distinto porque cada uno se arregla distinto. En una medida comparable,
     * [unsigned] separa los dos casos de la regla de oro: el corpus del trozo **sin revisar** (A5) deja
     * sus variantes intactas y lo que falta es la revisión; «se agotaron» es que ya se respondieron.
     *
     * El orden importa: la reserva va antes que todo lo demás porque es lo primero que para a la
     * petición —lo comprueba `PrepareQuestions` antes de llamar al resolutor— y la variante que
     * falta va antes que el resto porque no es lo mismo haberla gastado que no haberla escrito.
     */
    private fun reasonFor(
        completed: Boolean,
        withoutSegment: Boolean,
        reserved: Boolean,
        curatedText: Boolean,
        unsigned: Boolean,
    ): UnmeasuredReason = when {
        !completed -> UnmeasuredReason.BLOCK_INCOMPLETE
        withoutSegment -> UnmeasuredReason.NO_QUESTIONS
        reserved -> UnmeasuredReason.RESERVED_TEXT
        // Una sonda diferida sobre un texto del corpus: le tocaría la variante C y la C no existe
        // todavía (docs/06 §7). Va antes que la rama de abajo porque una sonda no exige curado y
        // caería en «no se pudo generar nada», cuando lo que pasa es que no se debe.
        purpose == Purpose.RETENTION && curatedText -> UnmeasuredReason.NO_PARALLEL_VARIANT
        !purpose.requiresCurated -> UnmeasuredReason.NO_QUESTIONS
        unsigned -> UnmeasuredReason.CURATED_UNSIGNED
        else -> UnmeasuredReason.NO_UNUSED_CURATED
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
        if (correcting) return
        stopClock(answering)
        if (answering.isLast) {
            correcting = true
            viewModelScope.launch {
                val step = step
                if (step == null) {
                    correct(answering)
                } else {
                    // un paso lo puntúa y lo guarda con él StepQuestionnaire, que no cierra la sesión; si falla,
                    // es antes de guardar (lo de después no llega aquí), y el paso sigue pendiente
                    _state.value = attempt(
                        StepFailure.SAVE,
                        "no se pudieron guardar las respuestas del paso $stepIndex de $sessionId",
                    ) { step.correct(answering.questions, selectionsOf(answering)) }
                }
            }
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

    /** Lo respondido a cada pregunta, con su tiempo acumulado; las que no se tocaron, en blanco. */
    private fun selectionsOf(answering: ComprehensionUiState.Answering): List<Selection> =
        answering.questions.map { question ->
            Selection(
                questionId = question.id,
                selectedIndex = answering.selected[question.id],
                responseMillis = elapsed[question.id] ?: 0L,
                confidence = answering.confidence[question.id],
            )
        }

    private suspend fun correct(answering: ComprehensionUiState.Answering) {
        val set = stored ?: return
        val session = sessions.get(sessionId) ?: return

        val selections = selectionsOf(answering)
        // los pesos por tipo que congeló la sesión (docs/10 §81d), no los de hoy
        val weights = session.config.questionTypeWeights
        val scored = score(set, selections, sessionId, blockId, weights, delayBucket)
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

        // Las pruebas diferidas de esta lectura (docs/06 §7), **después** de escribir su comprensión y nunca
        // antes: la sonda guarda como procedencia el conjunto que gastó la inmediata, y ese dato no existe
        // hasta aquí. Si se omitiera, la lectura no ganaría sus citas nunca: nada recorre después las
        // lecturas sin sonda, y a los dos días la ventana de 24 h ya no se puede poner sobre su origen.
        // El fin de la lectura es `session.endedAt`, que el lector escribe al salir del lector y antes del
        // cuestionario; no el reloj de ahora (KDoc de `RetentionProbeEntity.scheduledFor`).
        closeRetention.scheduleDeferredProbes(
            texts = texts,
            origin = ProbeOrigin(
                sessionId = sessionId,
                blockId = blockId,
                questionSetId = set.set.id,
                segmentId = session.segmentId,
                readEndedAt = session.endedAt,
            ),
        )

        // El cuerpo del **trozo** que se leyó, que es donde apuntan los offsets de sus preguntas
        // (`GeneratedQuestion.sourceCharStart`): sobre el texto entero, cualquier trozo que no sea el
        // primero citaría un pasaje que no se leyó.
        val passage = session.segmentId?.let { texts.passageOf(it) }
        _state.value = ComprehensionUiState.Reviewed(
            items = answering.questions.map { question ->
                ReviewedItem(
                    question = question,
                    selectedIndex = answering.selected[question.id],
                    isCorrect = answering.selected[question.id] == question.correctIndex,
                    evidence = evidenceOf(question.sourceCharStart, question.sourceCharEnd, passage),
                )
            },
            result = resultOf(session, scored.comprehension).copy(
                effectiveWpm = effective,
                scoreFormulaId = formula.id,
            ),
            trapFailed = scored.comprehension?.trapFailed == true,
        )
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
        const val TAG = "Lectio"

        /** Las reservas de docs/06 §2.2, por su nombre guardado en `text.reservedFor`. */
        val RESERVED = setOf(CorpusReservation.BASELINE.name, CorpusReservation.TRANSFER.name)
    }
}
