package app.lectio.domain

import app.lectio.core.model.BookQuizItemRecord
import app.lectio.core.model.BookQuizRecord
import app.lectio.core.model.BookQuizScope
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionType
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SummaryLevel
import app.lectio.domain.BookQuizSamples.onBook
import app.lectio.domain.BookQuizSamples.onChapter
import app.lectio.domain.BookQuizSamples.onChunk
import app.lectio.domain.BookQuizSamples.question
import app.lectio.domain.TestRecords.segment
import app.lectio.domain.TestRecords.session
import app.lectio.domain.TestRecords.text
import java.time.Duration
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

/**
 * Un libro propio de tres capítulos para el cuestionario de un capítulo (fase 11, G595, G631 y G633), sin nada
 * leído y con los casos de uso de verdad sobre los dobles de este fichero:
 *
 * - «Uno» (`c0`): `k0` y `k1`, con una pregunta por trozo y una de capítulo;
 * - «Dos» (`c1`): `k2`, `k3` y `k4`, con dos preguntas por trozo y **cuatro** de capítulo, diez en total: más
 *   que el tope de 8 y más de capítulo que el tope de 3;
 * - «Tres» (`c2`): `k5`, con una de trozo y una de capítulo;
 * - y dos del libro entero.
 *
 * Lo pendiente del modelo del PC, en [generation]; por defecto, nada y los ajustes dejando enviar.
 */
class ChapterQuizRig {
    val sessions = FakeSessionRepository()
    val texts = FakeTextRepository(sessions)
    val quizzes = FakeBookQuizRepository()
    val generation = FakeBookGenerationStatus()
    val clock = MutableClock(Instant.parse("2026-10-17T10:00:00Z"))
    val seeds = CountingSeeds()
    val overview = ObserveTextOverview(texts, sessions)
    val start = StartBookQuiz(overview, quizzes, generation, CountingIds("quiz"), seeds, clock)
    val complete = CompleteBookQuiz(quizzes, clock)
    val offers = ObserveBookQuizOffer(overview, quizzes, generation)
    private var readings = 0

    init {
        val chapters = listOf(
            segment("c0", TEXT, SegmentKind.CHAPTER, 0, 0, 2 * CHUNK, "Uno"),
            segment("c1", TEXT, SegmentKind.CHAPTER, 1, 2 * CHUNK, 5 * CHUNK, "Dos"),
            segment("c2", TEXT, SegmentKind.CHAPTER, 2, 5 * CHUNK, 6 * CHUNK, "Tres"),
        )
        val chunks = (0 until CHUNKS).map { segment("k$it", TEXT, SegmentKind.CHUNK, it, it * CHUNK, (it + 1) * CHUNK) }
        texts.put(text(TEXT), "x".repeat(CHUNKS * CHUNK), chunks + chapters)
        quizzes.putQuestions(TEXT, STORED)
    }

    /** Lee enteros los trozos [chunkIds], cada uno en su sesión, y pasa un minuto. */
    suspend fun read(vararg chunkIds: String) {
        chunkIds.forEach {
            readings++
            sessions.create(session("s$readings", TEXT, it, 1_000L * readings, completed = true))
        }
        clock.advance(Duration.ofMinutes(1))
    }

    /** Lee enteros todos los trozos menos [except]. */
    suspend fun readAllBut(vararg except: String) {
        read(*(0 until CHUNKS).map { "k$it" }.filter { it !in except }.toTypedArray())
    }

    /**
     * Un cuestionario [quizId] ya creado del alcance [scope] —el capítulo [chapter] si es de capítulo—, sin
     * entregar, con los recuentos [chunksRead] de [chunkCount] y con las preguntas [questionIds]: así salen ya
     * preguntadas una vez en `timesAskedIn`.
     */
    @Suppress("LongParameterList") // cada parámetro con su nombre: el test pone solo los suyos
    suspend fun asked(
        quizId: String,
        scope: BookQuizScope,
        chapter: String?,
        questionIds: List<String>,
        chunksRead: Int = 0,
        chunkCount: Int = 0,
    ): BookQuizRecord {
        val quiz = BookQuizRecord(
            id = quizId, textId = TEXT, seed = 1L, selectionId = "test", createdAt = clock.instant(),
            completedAt = null, bookFinished = false, chunksRead = chunksRead, chunkCount = chunkCount,
            chunksPending = 0, scope = scope, chapterSegmentId = chapter,
        )
        val items = questionIds.mapIndexed { i, id ->
            BookQuizItemRecord(
                quizId = quizId, orderIndex = i, questionId = id, questionSetId = "set-$id", level = SummaryLevel.CHUNK,
                chapterSegmentId = chapter, chapterOrder = null, chapterLabel = "", evidenceSegmentId = null,
                type = QuestionType.INFERENCE, stem = "¿$id?", options = listOf("w", "x", "y", "z"),
                optionOrder = listOf(0, 1, 2, 3), correctIndex = 0, sourceCharStart = null, sourceCharEnd = null,
            )
        }
        quizzes.create(quiz, items)
        return quiz
    }

    companion object {
        const val TEXT = "libro"
        const val CHUNK = 100
        const val CHUNKS = 6

        /** Las preguntas de los trozos de «Dos» (`c1`). */
        val DOS_CHUNKS = listOf("q-k2a", "q-k2b", "q-k3a", "q-k3b", "q-k4a", "q-k4b")

        /** Las de nivel de capítulo de «Dos»: cuatro, una más que el tope del capítulo. */
        val DOS_CHAPTER = listOf("q-c1a", "q-c1b", "q-c1c", "q-c1d")

        val STORED: List<StoredBookQuestion> = listOf(
            onChunk(question("q-k0"), "k0"),
            onChunk(question("q-k1"), "k1"),
            onChapter(question("q-c0", type = QuestionType.MAIN_IDEA), "c0"),
        ) + DOS_CHUNKS.map { onChunk(question(it), "k" + it[CHUNK_DIGIT]) } +
            DOS_CHAPTER.map { onChapter(question(it, type = QuestionType.MAIN_IDEA), "c1") } +
            listOf(
                onChunk(question("q-k5"), "k5"),
                onChapter(question("q-c2"), "c2"),
                onBook(question("q-b1")),
                onBook(question("q-b2")),
            )

        /** La posición de la cifra del trozo en `q-kNx`. */
        private const val CHUNK_DIGIT = 3
    }
}
