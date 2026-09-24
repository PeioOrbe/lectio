package app.lectio.data.export

import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionSetRecord

/**
 * `questions.csv`: los ítems, con su conjunto, su tipo y su evidencia.
 *
 * **Este fichero lleva las respuestas correctas.** No es un descuido: sin `correct_index` no se
 * puede recalcular ninguna comprensión, que es la mitad del análisis. Pero tiene una consecuencia
 * que el diccionario dice con todas las letras: **leer tu propia exportación gasta el corpus**. Con
 * N = 1, quien se estudia los ítems del corpus curado antes de una línea base ya no puede medirla,
 * y la app no tiene forma de saberlo.
 *
 * Las opciones van en **cinco columnas fijas** `option_0..option_4` y no en una sola celda con un
 * separador inventado: las opciones son prosa española y cualquier separador que se elija puede
 * aparecer dentro de una. Cinco porque es el máximo que docs/10 §75 llegó a poner sobre la mesa; lo
 * decidido son cuatro, así que `option_4` estará vacío casi siempre, y una columna vacía se lee bien
 * —ese ítem no tenía quinta opción— mientras que una columna que se desborda en silencio no.
 */
object QuestionCsv {
    /** Las columnas de opciones que caben. Ver el KDoc: docs/10 §75 nunca propuso más de cinco. */
    const val MAX_OPTIONS = 5

    val HEADER = listOf(
        "question_id",
        "question_set_id",
        "segment_id",
        "segment_hash",
        "generator_id",
        "generator_version",
        "quality_tier",
        "variant",
        "language",
        "set_created_at",
        "order_index",
        "type",
        "stem",
        "option_count",
        "option_0",
        "option_1",
        "option_2",
        "option_3",
        "option_4",
        "correct_index",
        "is_trap",
        "source_char_start",
        "source_char_end",
        "discrimination_hint",
    )

    /**
     * @param set el conjunto al que pertenece [question]; sus columnas se repiten en cada fila para
     *  que el fichero se pueda leer solo, sin cruzarlo con nada.
     */
    fun row(
        question: QuestionRecord,
        set: QuestionSetRecord,
    ): List<String> {
        require(question.options.size <= MAX_OPTIONS) {
            "el ítem ${question.id} tiene ${question.options.size} opciones y solo caben $MAX_OPTIONS: " +
                "se perderían sin avisar"
        }
        val row = CsvRow()
            .text(question.id)
            .text(set.id)
            .text(set.segmentId)
            .text(set.segmentHash)
            .text(set.generatorId)
            .text(set.generatorVersion)
            .text(set.qualityTier.name)
            .text(set.variant)
            .text(set.language)
            .text(set.createdAt.toString())
            .int(question.orderIndex)
            .text(question.type.name)
            .text(question.stem)
            .int(question.optionCount)
        repeat(MAX_OPTIONS) { i -> row.text(question.options.getOrNull(i)) }
        return row
            .int(question.correctIndex)
            .flag(question.isTrap)
            .int(question.sourceCharStart)
            .int(question.sourceCharEnd)
            .number(question.discriminationHint)
            .build()
    }

    fun file(questions: List<Pair<QuestionRecord, QuestionSetRecord>>): String =
        Csv.file(HEADER, questions.map { (question, set) -> row(question, set) })
}

/**
 * `answers.csv`: cada respuesta, con el paso por el que pregunta y **cuándo** se contestó.
 *
 * Las dos columnas que hacen analizable el olvido son `delay_bucket` y `answered_at`, y no son lo
 * mismo (docs/06 §7): la primera es la etiqueta del plan —lo que se **pidió**— y la segunda es el
 * dato. El retraso real de una respuesta es `answered_at` menos el `completed_at` del paso de
 * lectura, que está en `steps.csv` por `(session_id, step_index)`. Una prueba «de 24 horas»
 * contestada a las 40 h se registra a las 40 h, y agruparla por su etiqueta es analizar la intención.
 *
 * `answered_at` vacío es una respuesta anterior a la v7, cuando no se guardaba el instante: no es
 * una respuesta instantánea. Con la celda vacía se distingue; con un cero, no.
 */
object AnswerCsv {
    val HEADER = listOf(
        "session_id",
        "step_index",
        "block_id",
        "question_id",
        "selected_index",
        "is_correct",
        "response_millis",
        "confidence",
        "delay_bucket",
        "answered_at",
    )

    fun row(answer: AnswerRecord): List<String> = CsvRow()
        .text(answer.sessionId)
        .int(answer.stepIndex)
        .text(answer.blockId)
        .text(answer.questionId)
        .int(answer.selectedIndex)
        .flag(answer.isCorrect)
        .long(answer.responseMillis)
        .int(answer.confidence)
        .text(answer.delayBucket.name)
        .text(answer.answeredAt?.toString())
        .build()

    fun file(answers: List<AnswerRecord>): String = Csv.file(HEADER, answers.map { row(it) })
}
