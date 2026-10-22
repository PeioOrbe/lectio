package app.lectio.data.export

import app.lectio.core.model.BookQuizItemRecord
import app.lectio.core.model.BookQuizRecord

/**
 * `book_quizzes.csv`: una fila por cuestionario del libro (docs/03 §5; `book_quiz`, la v11, fase 9).
 *
 * **No estaba en la lista de docs/03 §5**, como no lo estaban `probes.csv` ni `discontinuities.csv`, y
 * entra por lo mismo: **el hecho no está en ningún otro fichero del paquete**. Las respuestas del
 * cuestionario del libro no van a `answers.csv` —a propósito, para que ninguna media, serie ni el
 * adaptativo puedan contarlas—, así que sin este fichero y el de sus preguntas no hay forma de ver
 * fuera de la app qué se preguntó de un libro y cómo salió.
 *
 * **No es una medida**, y el diccionario lo dice antes que nada: las preguntas las escribió un modelo
 * en el PC del lector sobre resúmenes de lo leído, con calidad B y sin la revisión humana que exige
 * una medida (docs/06 §1). Por eso aquí no hay ninguna comprensión ni ningún WPM, y ninguna columna
 * de `sessions.csv` cambia por un cuestionario del libro.
 *
 * Las cuatro columnas que siguen a `completed_at` son **el alcance congelado** al crearlo —lo que se había
 * leído cuando se eligieron las preguntas—. `completed_at` vacío es «no se entregó», un hecho y no un dato
 * que falte: uno empezado y no entregado se queda así para siempre cuando se lee más y se crea otro.
 *
 * Las dos últimas son de la v12 (fase 11, G595), **al final** para no mover ninguna de las que ya leen los
 * scripts: `scope` dice si pregunta por el libro (`BOOK`) o por un capítulo (`CHAPTER`), y
 * `chapter_segment_id`, por cuál; vacío en uno del libro. Las filas anteriores a la v12 dan `BOOK`, que es
 * el hecho: la fase 9 solo sabía hacer el del libro. También son parte del alcance congelado.
 */
object BookQuizCsv {
    val HEADER = listOf(
        "book_quiz_id",
        "text_id",
        "seed",
        "selection_id",
        "created_at",
        "completed_at",
        "book_finished",
        "chunks_read",
        "chunk_count",
        "chunks_pending",
        "scope",
        "chapter_segment_id",
    )

    fun row(quiz: BookQuizRecord): List<String> = CsvRow()
        .text(quiz.id)
        .text(quiz.textId)
        .long(quiz.seed)
        .text(quiz.selectionId)
        .text(quiz.createdAt.toString())
        .text(quiz.completedAt?.toString())
        .flag(quiz.bookFinished)
        .int(quiz.chunksRead)
        .int(quiz.chunkCount)
        .int(quiz.chunksPending)
        // Las dos de la v12, al final. Ver el KDoc.
        .text(quiz.scope.name)
        .text(quiz.chapterSegmentId)
        .build()

    fun file(quizzes: List<BookQuizRecord>): String = Csv.file(HEADER, quizzes.map { row(it) })
}

/**
 * `book_quiz_items.csv`: una fila por pregunta de un cuestionario del libro, **tal como se enseñó**
 * (`book_quiz_item`, la v11), con su respuesta.
 *
 * **Las opciones van en el orden en que se enseñaron**, en las mismas cinco columnas fijas que
 * `questions.csv` y por el mismo motivo (ver [QuestionCsv]). Y con ellas `correct_index` y
 * `selected_index`, que son índices **en ese orden** y no en el de la pregunta original: comparar
 * `selected_index` con el `correct_index` de `questions.csv` daría aciertos que no lo son. La
 * permutación que lleva de uno a otro es `option_order`: su posición `i` es el índice, en las opciones
 * de la pregunta original (`question_id`), de la que se enseñó en la posición `i`. Va en una sola celda
 * separada por [OPTION_ORDER_SEPARATOR] —«2|0|3|1»— y no por comas, para que no haga falta
 * entrecomillarla, como `from_device_models` en `discontinuities.csv`.
 *
 * **Tres estados en las cuatro columnas de la respuesta, y ninguno es un cero** (docs/00 P1):
 *
 *  - **sin corregir** —el cuestionario no se entregó—: `selected_index`, `is_correct`,
 *    `response_millis` y `answered_at` vacíos;
 *  - **en blanco**: `selected_index` vacío e `is_correct` a `0`;
 *  - **respondida**: `selected_index` puesto e `is_correct` a `1` o `0`.
 *
 * Un `is_correct` vacío no es un fallo: es que nadie corrigió esa pregunta. Contarlo como `0` sumaría
 * como falladas las preguntas de un cuestionario abandonado.
 *
 * `chapter_segment_id` vacío es una pregunta del libro entero o de un texto sin capítulos, y la columna
 * `level` dice cuál. Con él puesto, `chapter_label` vacío es un capítulo **sin título** —el prólogo
 * antes del primero—, no un dato que falte: la columna no admite nulo. Los offsets de
 * la evidencia son sobre el cuerpo del trozo `evidence_segment_id`, sin `trim` (docs/06 §2.2), y van
 * vacíos en las de capítulo y de libro, que se escribieron con resúmenes, y siempre en `MAIN_IDEA`.
 */
object BookQuizItemCsv {
    /** El separador de `option_order` dentro de su celda. Va aquí para que el diccionario lo cite. */
    const val OPTION_ORDER_SEPARATOR = "|"

    val HEADER = listOf(
        "book_quiz_id",
        "order_index",
        "question_id",
        "question_set_id",
        "level",
        "chapter_segment_id",
        "chapter_order",
        "chapter_label",
        "evidence_segment_id",
        "type",
        "stem",
        "option_0",
        "option_1",
        "option_2",
        "option_3",
        "option_4",
        "option_order",
        "correct_index",
        "source_char_start",
        "source_char_end",
        "selected_index",
        "is_correct",
        "response_millis",
        "answered_at",
    )

    /**
     * Una pregunta con más opciones de las que caben **falla la exportación** en vez de perder la sexta
     * sin avisar, igual que en `questions.csv`: una opción que se cae desplaza el sentido de
     * `correct_index` y de `selected_index`, y nadie lo vería al abrir el fichero.
     */
    fun row(item: BookQuizItemRecord): List<String> {
        require(item.options.size <= QuestionCsv.MAX_OPTIONS) {
            "la pregunta ${item.orderIndex} del cuestionario ${item.quizId} tiene ${item.options.size} " +
                "opciones y solo caben ${QuestionCsv.MAX_OPTIONS}: se perderían sin avisar"
        }
        val row = CsvRow()
            .text(item.quizId)
            .int(item.orderIndex)
            .text(item.questionId)
            .text(item.questionSetId)
            .text(item.level.name)
            .text(item.chapterSegmentId)
            .int(item.chapterOrder)
            .text(item.chapterLabel)
            .text(item.evidenceSegmentId)
            .text(item.type.name)
            .text(item.stem)
        repeat(QuestionCsv.MAX_OPTIONS) { i -> row.text(item.options.getOrNull(i)) }
        return row
            .text(item.optionOrder.joinToString(OPTION_ORDER_SEPARATOR))
            .int(item.correctIndex)
            .int(item.sourceCharStart)
            .int(item.sourceCharEnd)
            // Los cuatro de la respuesta, sin un solo `?: 0`: ver el KDoc de la clase.
            .int(item.selectedIndex)
            .flag(item.isCorrect)
            .long(item.responseMillis)
            .text(item.answeredAt?.toString())
            .build()
    }

    fun file(items: List<BookQuizItemRecord>): String = Csv.file(HEADER, items.map { row(it) })
}
