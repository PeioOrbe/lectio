package app.lectio.data.sessions

import app.lectio.core.database.dao.BookQuizDao
import app.lectio.core.database.entity.BookQuizEntity
import app.lectio.core.database.entity.BookQuizItemEntity
import app.lectio.core.model.BookQuizItemRecord
import app.lectio.core.model.BookQuizRecord
import app.lectio.core.model.BookQuizScope
import app.lectio.domain.BookQuizRepository
import app.lectio.domain.BookQuizSummary
import app.lectio.domain.StoredBookQuestion
import app.lectio.qgen.api.GeneratorIds
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * [BookQuizRepository] sobre Room (`book_quiz` y `book_quiz_item`, v11, fase 9): una traducción, sin
 * criterio propio salvo tres cosas.
 *
 * **La primera**: [observeRemoteQuestionsOf] es el único sitio que nombra el generador,
 * [GeneratorIds.REMOTE_LLM]. `:core:database` no depende de `:qgen:api`, así que el DAO lo recibe como
 * parámetro y lleva **copiada** la marca del libro (`BOOK_QUESTION_MARK`); que la copia sea igual a
 * `BookQuestionMarks.MARK` lo comprueba `RoomBookQuizRepositoryTest`, que es el primer sitio que ve los
 * dos módulos. Si se separaran, la caché del resolutor y el cuestionario dejarían de decir lo mismo de qué
 * conjunto es del libro.
 *
 * **La segunda**: [create] **no se traga** la `SQLiteConstraintException` del índice único
 * (`quizId`, `questionId`), al contrario que [RoomRetentionRepository.save]. Allí el choque significa «ya
 * estaba»; aquí, que la selección eligió dos veces la misma pregunta, y tragarlo dejaría a la pantalla con
 * un cuestionario que no se escribió. La transacción del DAO ya garantiza que no queda nada a medias.
 *
 * **La tercera**: [complete] rellena el `answeredAt` que falte con el instante de la entrega y **nada
 * más**. Una pregunta sin veredicto o sin su tiempo no se completa aquí con un `false` o un `0`: eso sería
 * inventar una corrección que nadie hizo. El DAO la rechaza antes de escribir, igual que una pregunta de
 * otro cuestionario —el `quizId` de cada una va tal cual, sin reescribirlo con el del que se entrega—, y
 * la excepción sube: el cuestionario sigue abierto y al volver se ven las mismas preguntas.
 *
 * Los traductores de abajo son **la única copia**: los usan también el volcado y la restauración de
 * docs/03 §5 (`RoomDataExporter` y `RoomDataImporter`), como los de [RoomSummaryRepository], porque una
 * segunda copia en otro fichero es la forma más segura de que las dos se separen sin que nadie lo note.
 *
 * No lleva `@Inject`: lo provee `BookQuizDataModule`, como el resto de repositorios de este módulo.
 */
class RoomBookQuizRepository(private val quizzes: BookQuizDao) : BookQuizRepository {

    /**
     * El nivel no se traduce aquí: [StoredBookQuestion.level] lo saca del segmento y de su tipo, que es lo
     * que el DAO devuelve, y no de la marca de `generatorVersion`.
     */
    override fun observeRemoteQuestionsOf(
        textId: String,
        textHash: String,
    ): Flow<List<StoredBookQuestion>> =
        quizzes.observeRemoteQuestionsOf(textId, textHash, GeneratorIds.REMOTE_LLM).map { rows ->
            rows.map { row ->
                StoredBookQuestion(
                    question = row.question.toRecord(),
                    segmentId = row.setSegmentId,
                    segmentKind = row.segmentKind,
                )
            }
        }

    override suspend fun timesAskedIn(textId: String): Map<String, Int> =
        quizzes.timesAskedIn(textId).associate { it.questionId to it.times }

    /** Sin `try`: el motivo, en el KDoc de la clase. */
    override suspend fun create(
        quiz: BookQuizRecord,
        items: List<BookQuizItemRecord>,
    ) {
        quizzes.create(quiz.toEntity(), items.map { it.toEntity() })
    }

    override suspend fun quiz(id: String): BookQuizRecord? = quizzes.quiz(id)?.toRecord()

    override suspend fun itemsOf(quizId: String): List<BookQuizItemRecord> =
        quizzes.itemsOf(quizId).map { it.toRecord() }

    /**
     * Por alcance (v12, G595), tal cual al DAO: compara el capítulo con `IS`, así que el del libro, con el
     * suyo nulo, se encuentra igual.
     */
    override suspend fun openOf(
        textId: String,
        scope: BookQuizScope,
        chapterSegmentId: String?,
    ): BookQuizRecord? = quizzes.openOf(textId, scope, chapterSegmentId)?.toRecord()

    override fun observeSummariesOf(textId: String): Flow<List<BookQuizSummary>> =
        quizzes.observeSummariesOf(textId).map { rows ->
            rows.map { BookQuizSummary(quiz = it.quiz.toRecord(), asked = it.asked, correct = it.correct) }
        }

    /**
     * El `answeredAt` que falte es [at], que es cuándo se corrigió; lo demás va tal cual y el DAO decide
     * si se puede entregar (el motivo, en el KDoc de la clase). `false` si ya estaba entregado.
     */
    override suspend fun complete(
        quizId: String,
        answered: List<BookQuizItemRecord>,
        at: Instant,
    ): Boolean = quizzes.complete(
        quizId = quizId,
        answered = answered.map { item -> item.copy(answeredAt = item.answeredAt ?: at).toEntity() },
        completedAt = at,
    )
}

/*
 * Las columnas van tal cual, y lo único delicado son los nulos, porque cada uno es un hecho y no un hueco:
 * `completedAt` nulo es «sin entregar»; `chapterSegmentId` y `chapterOrder`, una pregunta del libro entero
 * o de un texto sin capítulos; `evidenceSegmentId` y los offsets, que no hay pasaje; y los cuatro de la
 * respuesta distinguen «sin corregir» (los cuatro nulos) de «en blanco» (`selectedIndex` nulo e
 * `isCorrect` en `false`). Un `?: false` o un `?: 0` por el camino convertiría una pregunta sin corregir en
 * una fallada, y tras pasar por el volcado ya no se podrían distinguir.
 *
 * `optionOrder` es el único campo que cambia de forma: una lista en el registro y `"2,0,3,1"` en la
 * entidad, que es texto para no añadir un convertidor de `List<Int>` a `Converters`.
 *
 * El alcance de la v12 (`scope` y `chapterSegmentId`, G595) va **en los dos sentidos**. A la entidad no
 * compila sin él, porque allí no tiene valor por defecto; al registro sí compilaría, porque allí lo tiene
 * —`BOOK` y null, lo de las filas anteriores—, y olvidarlo devolvería como del libro un cuestionario de
 * capítulo: el volcado lo exportaría así y la oferta lo retomaría donde no es.
 */

internal fun BookQuizRecord.toEntity() = BookQuizEntity(
    id = id,
    textId = textId,
    seed = seed,
    selectionId = selectionId,
    createdAt = createdAt,
    completedAt = completedAt,
    bookFinished = bookFinished,
    chunksRead = chunksRead,
    chunkCount = chunkCount,
    chunksPending = chunksPending,
    scope = scope,
    chapterSegmentId = chapterSegmentId,
)

internal fun BookQuizEntity.toRecord() = BookQuizRecord(
    id = id,
    textId = textId,
    seed = seed,
    selectionId = selectionId,
    createdAt = createdAt,
    completedAt = completedAt,
    bookFinished = bookFinished,
    chunksRead = chunksRead,
    chunkCount = chunkCount,
    chunksPending = chunksPending,
    scope = scope,
    chapterSegmentId = chapterSegmentId,
)

internal fun BookQuizItemRecord.toEntity() = BookQuizItemEntity(
    quizId = quizId,
    orderIndex = orderIndex,
    questionId = questionId,
    questionSetId = questionSetId,
    level = level,
    chapterSegmentId = chapterSegmentId,
    chapterOrder = chapterOrder,
    chapterLabel = chapterLabel,
    evidenceSegmentId = evidenceSegmentId,
    type = type,
    stem = stem,
    options = options,
    optionOrder = optionOrder.toOptionOrderColumn(),
    correctIndex = correctIndex,
    sourceCharStart = sourceCharStart,
    sourceCharEnd = sourceCharEnd,
    selectedIndex = selectedIndex,
    isCorrect = isCorrect,
    responseMillis = responseMillis,
    answeredAt = answeredAt,
)

internal fun BookQuizItemEntity.toRecord() = BookQuizItemRecord(
    quizId = quizId,
    orderIndex = orderIndex,
    questionId = questionId,
    questionSetId = questionSetId,
    level = level,
    chapterSegmentId = chapterSegmentId,
    chapterOrder = chapterOrder,
    chapterLabel = chapterLabel,
    evidenceSegmentId = evidenceSegmentId,
    type = type,
    stem = stem,
    options = options,
    optionOrder = optionOrder.toOptionOrder(),
    correctIndex = correctIndex,
    sourceCharStart = sourceCharStart,
    sourceCharEnd = sourceCharEnd,
    selectedIndex = selectedIndex,
    isCorrect = isCorrect,
    responseMillis = responseMillis,
    answeredAt = answeredAt,
)

/** Lo que separa los índices de la permutación en la columna: `"2,0,3,1"`, sin espacios. */
private const val OPTION_ORDER_SEPARATOR = ","

/** La permutación como la guarda `book_quiz_item.optionOrder`. Una lista vacía es `""`. */
private fun List<Int>.toOptionOrderColumn(): String = joinToString(OPTION_ORDER_SEPARATOR)

/**
 * La permutación de la columna, el inverso exacto de [toOptionOrderColumn]. Un valor que no se lea así
 * **lanza** y no se salta: una permutación con un índice de menos corregiría contra otra opción.
 */
private fun String.toOptionOrder(): List<Int> =
    if (isEmpty()) emptyList() else split(OPTION_ORDER_SEPARATOR).map { it.toInt() }
