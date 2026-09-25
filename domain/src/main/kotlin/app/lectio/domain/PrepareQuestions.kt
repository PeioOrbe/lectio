package app.lectio.domain

import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionType
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.engine.metrics.Comprehension
import app.lectio.engine.metrics.ScoredItem
import app.lectio.qgen.api.GeneratorIds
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
     * Las variantes de una **medida comparable** (docs/06 §2.4 y §7): todas las curadas de calidad A sin
     * usar del trozo, ya guardadas, para preguntarlas juntas y sin reparto. La línea base son las dos del
     * mismo texto a la vez (docs/10 §84b: diez ítems por texto).
     *
     * Vacío es «sin medir», como el null de [invoke]: con el corpus sin firmar (A5) no hay ninguna de
     * calidad A, y la pantalla lo dice con su motivo en vez de inventarse un número.
     */
    suspend fun forMeasure(
        segment: TextSegmentRecord,
        purpose: Purpose,
    ): List<StoredQuestionSet> = resolver.allForMeasure(segment, purpose).map { questions.persist(it, segment.id) }

    /**
     * El trozo **tiene** preguntas del corpus curado y **ninguna es de calidad A**: lo que falta es la
     * revisión de A5 (docs/06 §2.4), no las variantes.
     *
     * Existe para que la pantalla no mienta sobre el porqué. [forMeasure] devuelve vacío en dos
     * situaciones que no se arreglan igual —las variantes de calidad A se agotaron, o el corpus todavía
     * viaja como calidad B— y decir «no quedan variantes sin usar» en la segunda hace creer que la app
     * gastó lo que sigue intacto.
     */
    suspend fun curatedUnsigned(segment: TextSegmentRecord): Boolean {
        val curated = questions.setsFor(segment.contentHash).filter { it.set.generatorId == GeneratorIds.CURATED }
        return curated.isNotEmpty() && curated.none { it.set.qualityTier == QualityTier.A }
    }

    /**
     * Una sesión de entrenamiento —o una sonda de retención— **no gasta** los conjuntos de un texto
     * reservado (docs/06 §2.2).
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
 *
 * Los tipos pesan lo que congeló la sesión, no lo de hoy (docs/06 §6, docs/10 §81d): [weights] es
 * `SessionConfigSnapshot.questionTypeWeights` de la sesión —o del paso— que se mide, y no tiene valor
 * por defecto a propósito. El adaptativo junta las respuestas del par con los mismos pesos
 * (`SessionObservations`); si aquí se usaran otros, un paso solo y un par del mismo bucket quedarían en
 * escalas distintas dentro de la misma curva.
 */
class ScoreAnswers(private val questions: QuestionRepository) {
    @Suppress("LongParameterList") // lo respondido, de qué sesión y bloque, con qué pesos y con qué retraso
    suspend operator fun invoke(
        stored: StoredQuestionSet,
        selections: List<Selection>,
        sessionId: String,
        blockId: String?,
        weights: Map<QuestionType, Double>,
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
                isCorrect = AnswerScoring.isCorrect(question, selection),
                responseMillis = selection.responseMillis,
                confidence = selection.confidence,
                delayBucket = delayBucket,
            )
        }
        questions.saveAnswers(answers)
        val optionCount = AnswerScoring.optionCountOf(stored.questions)
        return ScoredBlock(AnswerScoring.comprehensionOf(answered, optionCount, weights), answers)
    }
}

/**
 * La corrección, sin guardar nada: la comparten [ScoreAnswers], que guarda por su cuenta, y
 * `ScoreStepQuestions`, que guarda las respuestas con su paso (docs/06 §7).
 */
internal object AnswerScoring {
    private const val DEFAULT_OPTIONS = 4

    fun isCorrect(
        question: QuestionRecord,
        selection: Selection,
    ): Boolean = selection.selectedIndex == question.correctIndex

    /**
     * La comprensión de lo respondido (docs/04 §7.1): la trampa fuera del porcentaje; null si nada puntúa.
     * [weights] son los pesos por tipo que congeló la sesión o el paso que se mide (docs/10 §81d).
     */
    fun comprehensionOf(
        answered: List<Pair<QuestionRecord, Selection>>,
        optionCount: Int,
        weights: Map<QuestionType, Double>,
    ): Comprehension? = Comprehension.of(
        answered.map { (question, selection) ->
            ScoredItem(type = question.type, isCorrect = isCorrect(question, selection), isTrap = question.isTrap)
        },
        optionCount,
        weights,
    )

    /**
     * La *k* sale de la pregunta y no de los ajustes de hoy: si un ítem tuviera tres opciones, su
     * corrección por azar tiene que seguir siendo la suya (docs/03 §2.5).
     */
    fun optionCountOf(questions: List<QuestionRecord>): Int =
        questions.firstOrNull { !it.isTrap }?.optionCount ?: DEFAULT_OPTIONS
}
