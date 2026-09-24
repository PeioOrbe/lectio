package app.lectio.domain

import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.engine.metrics.Comprehension
import app.lectio.engine.metrics.ScoredItem
import app.lectio.qgen.api.Purpose
import app.lectio.qgen.api.QuestionSpec

/**
 * Las preguntas de un bloque, listas para enseñarse: resueltas por política y ya guardadas.
 *
 * Devuelve `null` cuando no hay medida posible, que **no es un error**: es «comprensión no
 * medida», lo que la app dice en vez de inventarse un número (docs/00 P1, docs/06 §3.3). Quien
 * llama tiene que poder distinguirlo de un cero, y por eso el tipo es nulable y no una lista
 * vacía.
 */
class PrepareQuestions(
    private val resolver: QuestionResolver,
    private val questions: QuestionRepository,
    private val texts: TextRepository,
) {
    /**
     * @param bucket la ventana, obligatoria cuando [purpose] es [Purpose.RETENTION]. Ver
     *   [QuestionResolver.forSegment]: sin ella no hay variante paralela que pedir y la sonda sale
     *   «sin medir».
     */
    suspend operator fun invoke(
        text: String,
        segment: TextSegmentRecord,
        spec: QuestionSpec,
        purpose: Purpose,
        bucket: DelayBucket? = null,
    ): StoredQuestionSet? = if (spendsAReservedText(segment, purpose)) {
        null
    } else {
        resolver.forSegment(text, segment, spec, purpose, bucket)
            ?.let { questions.persist(it, segment.id) }
    }

    /**
     * Una sesión de entrenamiento —o una sonda de retención— **no gasta** los conjuntos de un
     * texto reservado (docs/06 §2.2).
     *
     * Es la única cosa de toda la fase que no se puede deshacer: la línea base necesita cuatro
     * textos que el lector no haya visto, con sus dos variantes sin responder, y la segunda ronda
     * —la que mide el efecto de práctica de docs/08 §4.4— llega siete días después. Si un martes
     * cualquiera se entrena con `div-004`, el martes siguiente ya no hay con qué medir.
     *
     * Se prohíbe **gastar las preguntas**, no leer el texto: leerlo también lo contamina, pero eso
     * lo avisa la biblioteca, y aquí lo que se protege es lo que se consume de verdad.
     */
    private suspend fun spendsAReservedText(
        segment: TextSegmentRecord,
        purpose: Purpose,
    ): Boolean {
        if (allowedOnReservedText(purpose)) return false
        val reservation = texts.get(segment.textId)?.reservedFor
        return reservation == CorpusReservation.BASELINE.name || reservation == CorpusReservation.TRANSFER.name
    }

    /**
     * Quién puede tocar un texto reservado: **solo aquello para lo que se reservó**.
     *
     * El `when` es exhaustivo a propósito, y no un `!=`: lo que se decide aquí no se puede
     * deshacer, así que un propósito nuevo tiene que romper la compilación y obligar a alguien a
     * decidir de qué lado cae. [Purpose.RETENTION] cae del lado de [Purpose.TRAINING] porque una
     * sonda gastaría las preguntas igual que una sesión de entrenamiento, y sin que el resolutor
     * pueda impedirlo siempre: para un texto reservado que **no** esté en el corpus —una huella
     * que no casa, una reserva puesta sobre un texto propio— el camino de la sonda es el de las
     * preguntas generadas, y esas sí saldrían.
     */
    private fun allowedOnReservedText(purpose: Purpose): Boolean = when (purpose) {
        // Las tres medidas comparables son justo aquello para lo que el texto está reservado.
        Purpose.BASELINE, Purpose.TRANSFER_TEST, Purpose.EXPERIMENT -> true
        Purpose.TRAINING, Purpose.RETENTION -> false
    }
}

/**
 * Lo que el lector eligió en un ítem, antes de saber si acertó. Es lo que produce la pantalla y lo
 * que entra en [ScoreAnswers]: la corrección se hace aquí y no allí, para que la pantalla no
 * tenga que saber dónde está la respuesta buena.
 */
data class Selection(
    val questionId: String,
    /** null = lo dejó sin responder. No es un fallo, y se guarda distinto. */
    val selectedIndex: Int?,
    val responseMillis: Long,
    /** 1..4 si el ajuste de confianza está puesto (docs/10 §79b); null si no. */
    val confidence: Int? = null,
)

/** La comprensión de un bloque y las filas que hay que guardar. */
data class ScoredBlock(
    /** `null` = sin medir. Ver [PrepareQuestions]. */
    val comprehension: Comprehension?,
    val answers: List<AnswerRecord>,
)

/**
 * Corrige lo que se respondió y mide la comprensión (docs/04 §7.1, docs/06 §6).
 *
 * Guarda **todas** las respuestas, también las que se dejaron en blanco: un ítem sin responder
 * cuenta como fallo en el porcentaje —no saber es no saber— pero se distingue en la fila, porque
 * una tanda de blancos al final significa que se acabó el tiempo o la paciencia, y eso no es lo
 * mismo que haber elegido mal.
 */
class ScoreAnswers(private val questions: QuestionRepository) {
    suspend operator fun invoke(
        stored: StoredQuestionSet,
        selections: List<Selection>,
        sessionId: String,
        blockId: String?,
        delayBucket: DelayBucket = DelayBucket.IMMEDIATE,
    ): ScoredBlock {
        val byId = stored.questions.associateBy { it.id }
        val answered = selections.mapNotNull { selection ->
            byId[selection.questionId]?.let { it to selection }
        }

        val answers = answered.map { (question, selection) ->
            AnswerRecord(
                sessionId = sessionId,
                blockId = blockId,
                questionId = question.id,
                selectedIndex = selection.selectedIndex,
                isCorrect = isCorrect(question, selection),
                responseMillis = selection.responseMillis,
                confidence = selection.confidence,
                delayBucket = delayBucket,
            )
        }
        questions.saveAnswers(answers)

        val scored = answered.map { (question, selection) ->
            ScoredItem(
                type = question.type,
                isCorrect = isCorrect(question, selection),
                isTrap = question.isTrap,
            )
        }
        // La *k* sale de la pregunta y no de los ajustes de hoy: si un ítem tuviera tres opciones,
        // su corrección por azar tiene que seguir siendo la suya (docs/03 §2.5).
        val optionCount = stored.scoring.firstOrNull()?.optionCount ?: DEFAULT_OPTIONS
        return ScoredBlock(Comprehension.of(scored, optionCount), answers)
    }

    private fun isCorrect(
        question: QuestionRecord,
        selection: Selection,
    ): Boolean = selection.selectedIndex == question.correctIndex

    private companion object {
        const val DEFAULT_OPTIONS = 4
    }
}
