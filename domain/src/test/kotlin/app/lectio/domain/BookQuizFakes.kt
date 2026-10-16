package app.lectio.domain

import app.lectio.core.model.BookQuizItemRecord
import app.lectio.core.model.BookQuizRecord
import app.lectio.core.model.BookQuizScope
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionType
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SummaryLevel
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * `book_quiz` y `book_quiz_item` en memoria, con la semántica que el KDoc de [BookQuizRepository] y el
 * `BookQuizDao` piden a los de verdad y no una más cómoda:
 *
 * - [create] es todo o nada, y se niega con un id repetido, una pregunta repetida en el cuestionario o
 *   una pregunta de otro cuestionario, como el `ABORT` y el índice único de Room.
 * - [complete] solo prende sobre uno sin entregar, exige cada pregunta corregida y **solo copia las
 *   cuatro columnas de la respuesta**: lo enseñado no tiene camino de reescritura tampoco aquí.
 * - Las preguntas del modelo se ponen con [putQuestions], por texto; [hashesAsked] guarda con qué hash
 *   se pidieron, para comprobar que es el del texto.
 */
class FakeBookQuizRepository : BookQuizRepository {
    private val state = MutableStateFlow<Map<String, StoredQuiz>>(emptyMap())
    private val remote = MutableStateFlow<Map<String, List<StoredBookQuestion>>>(emptyMap())

    /** El hash de cada [observeRemoteQuestionsOf], en orden. */
    val hashesAsked = mutableListOf<String>()

    /** Cada [complete] que llegó, haya prendido o no. */
    var completeCalls = 0
        private set

    /** Las preguntas guardadas del texto [textId], como si la cola acabara de dejarlas. */
    fun putQuestions(
        textId: String,
        questions: List<StoredBookQuestion>,
    ) {
        remote.value += textId to questions
    }

    override fun observeRemoteQuestionsOf(
        textId: String,
        textHash: String,
    ): Flow<List<StoredBookQuestion>> {
        hashesAsked += textHash
        return remote.map { it[textId].orEmpty() }.distinctUntilChanged()
    }

    override suspend fun timesAskedIn(textId: String): Map<String, Int> = state.value.values
        .filter { it.quiz.textId == textId }
        .flatMap { it.items }
        .groupingBy { it.questionId }
        .eachCount()

    override suspend fun create(
        quiz: BookQuizRecord,
        items: List<BookQuizItemRecord>,
    ) {
        check(quiz.id !in state.value) { "cuestionario repetido: ${quiz.id}" }
        // como `BookQuizDao.create`: uno de capítulo dice cuál, y uno del libro no nombra ninguno
        require((quiz.scope == BookQuizScope.CHAPTER) == (quiz.chapterSegmentId != null)) { "alcance incoherente" }
        check(items.all { it.quizId == quiz.id }) { "preguntas de otro cuestionario" }
        check(items.map { it.orderIndex }.toSet().size == items.size) { "posición repetida" }
        check(items.map { it.questionId }.toSet().size == items.size) { "pregunta repetida en ${quiz.id}" }
        state.value += quiz.id to StoredQuiz(quiz, items.sortedBy { it.orderIndex })
    }

    override suspend fun quiz(id: String): BookQuizRecord? = state.value[id]?.quiz

    override suspend fun itemsOf(quizId: String): List<BookQuizItemRecord> = state.value[quizId]?.items.orEmpty()

    /** Por alcance, como `BookQuizDao.openOf` (v12): el del libro no es el de un capítulo, ni al revés. */
    override suspend fun openOf(
        textId: String,
        scope: BookQuizScope,
        chapterSegmentId: String?,
    ): BookQuizRecord? = state.value.values
        .map { it.quiz }
        .filter { it.textId == textId && it.completedAt == null }
        .filter { it.scope == scope && it.chapterSegmentId == chapterSegmentId }
        .maxWithOrNull(compareBy<BookQuizRecord>({ it.createdAt }, { it.id }))

    override fun observeSummariesOf(textId: String): Flow<List<BookQuizSummary>> = state.map { all ->
        all.values.filter { it.quiz.textId == textId }
            .map { stored ->
                val correct = stored.items.count { it.isCorrect == true }
                BookQuizSummary(stored.quiz, asked = stored.items.size, correct = correct)
            }
            .sortedWith(compareByDescending<BookQuizSummary> { it.quiz.createdAt }.thenByDescending { it.quiz.id })
    }.distinctUntilChanged()

    override suspend fun complete(
        quizId: String,
        answered: List<BookQuizItemRecord>,
        at: Instant,
    ): Boolean {
        completeCalls++
        val stored = state.value[quizId]?.takeIf { it.quiz.completedAt == null } ?: return false
        answered.forEach {
            check(it.quizId == quizId) { "la pregunta ${it.orderIndex} es de ${it.quizId}" }
            checkNotNull(it.isCorrect) { "la pregunta ${it.orderIndex} llega sin corregir" }
            checkNotNull(it.responseMillis) { "la pregunta ${it.orderIndex} llega sin su tiempo" }
            check(it.selectedIndex != null || it.isCorrect == false) { "en blanco y acertada" }
        }
        val byIndex = answered.associateBy { it.orderIndex }
        check(byIndex.keys.all { k -> stored.items.any { it.orderIndex == k } }) { "posición que no existe" }
        val items = stored.items.map { item ->
            byIndex[item.orderIndex]?.let { answer ->
                item.copy(
                    selectedIndex = answer.selectedIndex,
                    isCorrect = answer.isCorrect,
                    responseMillis = answer.responseMillis,
                    answeredAt = answer.answeredAt ?: at,
                )
            } ?: item
        }
        state.value += quizId to StoredQuiz(stored.quiz.copy(completedAt = at), items)
        return true
    }

    private data class StoredQuiz(
        val quiz: BookQuizRecord,
        val items: List<BookQuizItemRecord>,
    )
}

/**
 * Lo que el modelo del PC tiene pendiente, fijado por el test en [state]: el mismo para cualquier texto.
 * Por defecto, nada pendiente y los ajustes dejando enviar.
 */
class FakeBookGenerationStatus(
    initial: BookGeneration = BookGeneration.idle(RemoteModelAccess.READY),
) : BookGenerationStatus {
    val state = MutableStateFlow(initial)

    override fun observe(textId: String): Flow<BookGeneration> = state
}

/** Preguntas y candidatos de prueba, con lo mínimo que cada test cambia. */
object BookQuizSamples {
    /** Una pregunta con cuatro opciones «A id»… «D id», la correcta en [correct], de un tipo que se pregunta. */
    @Suppress("LongParameterList") // cada parámetro con un valor neutro: el test pone solo los suyos
    fun question(
        id: String,
        setId: String = "set-$id",
        orderIndex: Int = 0,
        type: QuestionType = QuestionType.INFERENCE,
        options: List<String> = listOf("A $id", "B $id", "C $id", "D $id"),
        correct: Int = 1,
        start: Int? = null,
        end: Int? = null,
        trap: Boolean = false,
    ): QuestionRecord = QuestionRecord(
        id = id,
        questionSetId = setId,
        orderIndex = orderIndex,
        type = type,
        stem = "¿Pregunta $id?",
        options = options,
        correctIndex = correct,
        optionCount = options.size,
        sourceCharStart = start,
        sourceCharEnd = end,
        isTrap = trap,
    )

    /** Guardada sobre el trozo [chunkId]. */
    fun onChunk(
        question: QuestionRecord,
        chunkId: String,
    ) = StoredBookQuestion(question, chunkId, SegmentKind.CHUNK)

    /** Guardada sobre el capítulo [chapterId]. */
    fun onChapter(
        question: QuestionRecord,
        chapterId: String,
    ) = StoredBookQuestion(question, chapterId, SegmentKind.CHAPTER)

    /** Guardada sobre el libro entero: sin segmento. */
    fun onBook(question: QuestionRecord) = StoredBookQuestion(question, null, null)

    /** El capítulo en la posición [index] del libro, con un segmento `c<index>`. */
    fun quizChapter(index: Int) =
        QuizChapter(index = index, segmentId = "c$index", order = index, label = "Capítulo $index")

    /** Un candidato ya situado: de trozo, en [chapter] y la posición [position]. */
    fun chunkCandidate(
        id: String,
        chapter: Int,
        position: Int,
        timesAsked: Int = 0,
        orderIndex: Int = 0,
    ) = QuizCandidate(
        question = question(id, setId = "set-k$position", orderIndex = orderIndex),
        level = SummaryLevel.CHUNK,
        chapter = quizChapter(chapter),
        chunkSegmentId = "k$position",
        chunkPosition = position,
        timesAsked = timesAsked,
    )

    /** Un candidato de capítulo, del capítulo [chapter]. */
    fun chapterCandidate(
        id: String,
        chapter: Int,
        timesAsked: Int = 0,
        orderIndex: Int = 0,
    ) = QuizCandidate(
        question = question(id, setId = "set-c$chapter", orderIndex = orderIndex),
        level = SummaryLevel.CHAPTER,
        chapter = quizChapter(chapter),
        chunkSegmentId = null,
        chunkPosition = null,
        timesAsked = timesAsked,
    )

    /** Un candidato del libro entero. */
    fun bookCandidate(
        id: String,
        timesAsked: Int = 0,
        orderIndex: Int = 0,
    ) = QuizCandidate(
        question = question(id, setId = "set-b", orderIndex = orderIndex),
        level = SummaryLevel.BOOK,
        chapter = null,
        chunkSegmentId = null,
        chunkPosition = null,
        timesAsked = timesAsked,
    )
}
