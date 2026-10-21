package app.lectio.domain

import app.lectio.core.model.BookQuizItemRecord
import app.lectio.core.model.BookQuizRecord
import app.lectio.core.model.BookQuizScope
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SummaryLevel
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/*
 * El puerto del cuestionario del libro (fase 9): unas quince preguntas que el modelo del PC escribió
 * sobre lo ya leído de un texto propio. Lo implementa `:data:sessions` sobre `book_quiz` y
 * `book_quiz_item` (v11) y sobre los conjuntos `REMOTE_LLM` con la marca del libro que deja la cola.
 *
 * **El cuestionario no es una medida**, y la garantía es estructural: este puerto no escribe en
 * `session`, `session_step` ni `answer`, y quien lo usa no recibe ningún puerto que lo haga. Lo que el
 * modelo del PC tiene todavía por hacer de un libro no está aquí: es `BookGenerationStatus`, de la cola.
 */

/**
 * Las dos tablas del cuestionario del libro y las preguntas entre las que se elige.
 *
 * Lo que se enseñó **nace congelado** en [create] y de aquí solo cambia al entregar ([complete]), una
 * vez: no hay ninguna escritura que reescriba un enunciado, unas opciones o una semilla.
 */
interface BookQuizRepository {
    /**
     * Las preguntas `REMOTE_LLM` **del libro** guardadas de un texto, al día: las de sus trozos y sus
     * capítulos, por `question_set.segmentId`, y las del libro entero, que no son ningún segmento
     * (`segmentId` nulo y `segmentHash` igual a [textHash], el `contentHash` del texto). Sin trampas y
     * sin las `REMOTE_LLM` que no llevan la marca del libro. Qué entra en un cuestionario lo decide
     * `BookQuizSelection`, no esto.
     */
    fun observeRemoteQuestionsOf(
        textId: String,
        textHash: String,
    ): Flow<List<StoredBookQuestion>>

    /**
     * Cuántas veces salió cada pregunta, por su id, en los cuestionarios **de este texto**, entregados o
     * no y **de los dos alcances** (G595): una pregunta vista en el del capítulo ya está vista cuando llega
     * el del libro, y al revés, así que preferir las no vistas vale para los dos. Las que no salieron nunca
     * no están.
     */
    suspend fun timesAskedIn(textId: String): Map<String, Int>

    /**
     * Escribe un cuestionario con **todas** sus preguntas, o nada. Un id repetido o una pregunta repetida
     * en el mismo cuestionario hacen fallar la escritura entera.
     */
    suspend fun create(
        quiz: BookQuizRecord,
        items: List<BookQuizItemRecord>,
    )

    suspend fun quiz(id: String): BookQuizRecord?

    /** Sus preguntas en el orden en que se enseñaron. */
    suspend fun itemsOf(quizId: String): List<BookQuizItemRecord>

    /**
     * El más reciente **sin entregar** de un texto **con ese alcance** (v12, G595), o null: el del libro con
     * [BookQuizScope.BOOK] y [chapterSegmentId] nulo, el de un capítulo con [BookQuizScope.CHAPTER] y su
     * capítulo. Sin el alcance, el abierto de un capítulo saldría al pedir el del libro, y se retomarían
     * preguntas que no son de lo que se pide.
     */
    suspend fun openOf(
        textId: String,
        scope: BookQuizScope,
        chapterSegmentId: String?,
    ): BookQuizRecord?

    /**
     * Los cuestionarios de un texto con su recuento, el más reciente primero, al día: **de los dos
     * alcances**, el del libro y los de capítulo (G595). Quien los enseña elige los suyos por
     * [BookQuizRecord.scope].
     */
    fun observeSummariesOf(textId: String): Flow<List<BookQuizSummary>>

    /**
     * Entrega un cuestionario, en una transacción y **solo si no estaba entregado**: pone `completedAt` en
     * [at] y escribe las respuestas de [answered], que llegan ya corregidas —`selectedIndex`, `isCorrect`,
     * `responseMillis` y `answeredAt` puestos; una en blanco con `selectedIndex` nulo e `isCorrect` en
     * `false`—. `false` sin escribir nada si ya estaba entregado: un doble toque no corrige dos veces.
     */
    suspend fun complete(
        quizId: String,
        answered: List<BookQuizItemRecord>,
        at: Instant,
    ): Boolean
}

/**
 * Una pregunta del modelo del PC guardada, con el segmento de su conjunto ([segmentId]) y su tipo
 * ([segmentKind]): de ahí sale su nivel, y no de la marca de `generatorVersion`, porque es el segmento lo
 * que dice sobre qué se pregunta.
 */
data class StoredBookQuestion(
    val question: QuestionRecord,
    /** `question_set.segmentId`: el trozo o el capítulo; null en las del libro entero. */
    val segmentId: String?,
    /** El tipo de [segmentId]; null si es null o si el segmento ya no existe. */
    val segmentKind: SegmentKind?,
) {
    /**
     * [SummaryLevel.BOOK] sin segmento; [SummaryLevel.CHUNK] o [SummaryLevel.CHAPTER] por el tipo del
     * segmento; null si tiene segmento y no se sabe de qué tipo, que es una pregunta que no se puede
     * situar en el libro y no se pregunta.
     */
    val level: SummaryLevel?
        get() = when {
            segmentId == null -> SummaryLevel.BOOK
            segmentKind == SegmentKind.CHUNK -> SummaryLevel.CHUNK
            segmentKind == SegmentKind.CHAPTER -> SummaryLevel.CHAPTER
            else -> null
        }
}

/**
 * Un cuestionario con su recuento: cuántas preguntas tiene y cuántas se acertaron. **Nunca un
 * porcentaje**: con una a tres preguntas por capítulo fingiría una resolución que no hay y se leería
 * como la comprensión medida (docs/00 P1). Sin entregar, [correct] es 0.
 */
data class BookQuizSummary(
    val quiz: BookQuizRecord,
    val asked: Int,
    val correct: Int,
)
