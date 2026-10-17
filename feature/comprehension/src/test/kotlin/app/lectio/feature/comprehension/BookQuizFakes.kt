package app.lectio.feature.comprehension

import androidx.lifecycle.SavedStateHandle
import app.lectio.core.model.BookQuizItemRecord
import app.lectio.core.model.BookQuizRecord
import app.lectio.core.model.BookQuizScope
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionType
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.SummaryLevel
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.domain.BookGeneration
import app.lectio.domain.BookGenerationStatus
import app.lectio.domain.BookQuizRepository
import app.lectio.domain.BookQuizSelection
import app.lectio.domain.BookQuizSummary
import app.lectio.domain.BookQuizUnavailable
import app.lectio.domain.CompleteBookQuiz
import app.lectio.domain.IdSource
import app.lectio.domain.ObserveBookQuizOffer
import app.lectio.domain.ObserveTextOverview
import app.lectio.domain.QueueProblem
import app.lectio.domain.RemoteModelAccess
import app.lectio.domain.SeedSource
import app.lectio.domain.SessionRepository
import app.lectio.domain.StartBookQuiz
import app.lectio.domain.StoredBookQuestion
import app.lectio.domain.TextRepository
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/*
 * Un libro propio de cuatro trozos en dos capítulos, «Uno» y «Dos», y lo que el modelo del PC dejó de él:
 * una pregunta por trozo, una por capítulo y una del libro. Encima, los casos de uso de verdad
 * (`ObserveBookQuizOffer`, `StartBookQuiz`, `CompleteBookQuiz`) sobre dobles en memoria: lo que se prueba
 * es la pantalla con el dominio que va a tener, no con uno imitado.
 */
internal object BookQuizFixtures {
    const val TEXT = "libro"
    const val CHUNK = 100
    val AT: Instant = Instant.parse("2026-09-30T10:00:00Z")

    /**
     * El comienzo de cada trozo; el resto, relleno hasta [CHUNK] caracteres. **El segundo empieza con tres
     * espacios**: los offsets de su pregunta valen sobre su cuerpo tal cual, y recortar el trozo antes de
     * aplicarlos citaría otra cosa (defecto D1 del emulador).
     */
    private val OPENINGS = listOf(
        "Primer trozo del libro.",
        "   El pozo se hunde con los años.",
        "Tercer trozo, ya en el capítulo dos.",
        "Cuarto trozo y final del libro.",
    )

    val CONTENT: String = OPENINGS.joinToString("") { it.padEnd(CHUNK, 'x') }

    val CHAPTERS: List<TextSegmentRecord> = listOf(
        segment("c0", SegmentKind.CHAPTER, 0, 0, 2 * CHUNK, "Uno"),
        segment("c1", SegmentKind.CHAPTER, 1, 2 * CHUNK, 4 * CHUNK, "Dos"),
    )

    val CHUNKS: List<TextSegmentRecord> = (0 until 4).map { i ->
        segment("k$i", SegmentKind.CHUNK, i, i * CHUNK, (i + 1) * CHUNK, if (i < 2) "Uno" else "Dos")
    }

    /** Una pregunta con cuatro opciones distintas y la correcta en la segunda, de un tipo que se pregunta. */
    fun question(
        id: String,
        type: QuestionType = QuestionType.INFERENCE,
        start: Int? = null,
        end: Int? = null,
    ): QuestionRecord = QuestionRecord(
        id = id,
        questionSetId = "set-$id",
        orderIndex = 0,
        type = type,
        stem = "¿Qué se dice en $id?",
        options = listOf("Una cosa de $id", "Lo que dice $id", "Otra cosa de $id", "Nada de $id"),
        correctIndex = 1,
        optionCount = 4,
        sourceCharStart = start,
        sourceCharEnd = end,
        isTrap = false,
    )

    /**
     * Lo que dejó la cola. La de `k1` señala «El pozo se hunde» **sobre el cuerpo sin recortar**; la de `k3`
     * es una idea principal, que no lleva evidencia aunque traiga offsets (docs/06 §2.2).
     */
    val STORED: List<StoredBookQuestion> = listOf(
        StoredBookQuestion(question("q-k0", start = 0, end = 12), "k0", SegmentKind.CHUNK),
        StoredBookQuestion(question("q-k1", QuestionType.CAUSAL, start = 3, end = 19), "k1", SegmentKind.CHUNK),
        StoredBookQuestion(question("q-k2", start = 0, end = 12), "k2", SegmentKind.CHUNK),
        StoredBookQuestion(question("q-k3", QuestionType.MAIN_IDEA, start = 0, end = 12), "k3", SegmentKind.CHUNK),
        StoredBookQuestion(question("q-c0", QuestionType.MAIN_IDEA), "c0", SegmentKind.CHAPTER),
        StoredBookQuestion(question("q-c1"), "c1", SegmentKind.CHAPTER),
        StoredBookQuestion(question("q-b"), null, null),
    )

    /** Un texto propio, en la biblioteca y sin reserva: puede ir al modelo del PC. */
    fun text(): TextRecord = PlanFixtures.text(TEXT, "El pozo", TextSource.PDF)

    /**
     * Un cuestionario empezado y sin entregar con el alcance dado, con las preguntas [questionIds] de trozos
     * del capítulo «Uno», en ese orden y con la correcta enseñada en la tercera posición.
     */
    fun openQuiz(
        chunksRead: Int,
        questionIds: List<String>,
    ): Pair<BookQuizRecord, List<BookQuizItemRecord>> {
        val quiz = BookQuizRecord(
            id = "abierto",
            textId = TEXT,
            seed = 3L,
            selectionId = BookQuizSelection.ID,
            createdAt = AT.minusSeconds(3_600),
            completedAt = null,
            bookFinished = false,
            chunksRead = chunksRead,
            chunkCount = CHUNKS.size,
            chunksPending = 0,
        )
        val items = questionIds.mapIndexed { i, id ->
            val original = question(id)
            BookQuizItemRecord(
                quizId = quiz.id,
                orderIndex = i,
                questionId = id,
                questionSetId = original.questionSetId,
                level = SummaryLevel.CHUNK,
                chapterSegmentId = "c0",
                chapterOrder = 0,
                chapterLabel = "Uno",
                evidenceSegmentId = "k$i",
                type = original.type,
                stem = original.stem,
                options = listOf(1, 3, 0, 2).map { original.options[it] },
                optionOrder = listOf(1, 3, 0, 2),
                correctIndex = 0,
                sourceCharStart = null,
                sourceCharEnd = null,
            )
        }
        return quiz to items
    }

    @Suppress("LongParameterList") // un segmento con lo que cada uno cambia, cada cosa con su nombre
    private fun segment(
        id: String,
        kind: SegmentKind,
        order: Int,
        start: Int,
        end: Int,
        label: String,
    ) = TextSegmentRecord(
        id = id,
        textId = TEXT,
        kind = kind,
        label = label,
        orderIndex = order,
        charStart = start,
        charEnd = end,
        contentHash = "hash-$id",
        wordCount = 20,
        syllableCount = 40,
        difficultyScore = 0.4,
        genreOverride = null,
        hasQuestionSet = false,
    )
}

/**
 * La biblioteca con un solo texto, lo que la ficha y el cuestionario leen de ella. Con [brokenContent], leer
 * el cuerpo del texto falla: la evidencia de la corrección no se puede recortar.
 */
internal class QuizTexts(
    initial: TextRecord? = BookQuizFixtures.text(),
) : TextRepository by unexpected<TextRepository>() {
    val record = MutableStateFlow(initial)
    var brokenContent = false
    private val segments = BookQuizFixtures.CHUNKS + BookQuizFixtures.CHAPTERS

    override fun observe(id: String): Flow<TextRecord?> = record.map { it?.takeIf { text -> text.id == id } }

    override fun observeSegments(textId: String): Flow<List<TextSegmentRecord>> =
        flowOf(segments.filter { it.textId == textId })

    override suspend fun notes(id: String): List<String> = emptyList()

    override suspend fun bibliography(id: String): List<String> = emptyList()

    override suspend fun segment(id: String): TextSegmentRecord? = segments.firstOrNull { it.id == id }

    override suspend fun content(id: String): String {
        check(!brokenContent) { "el fichero del texto no se lee" }
        check(id == BookQuizFixtures.TEXT) { "no existe el texto $id" }
        return BookQuizFixtures.CONTENT
    }
}

/**
 * Las lecturas del texto reducidas a lo que la ficha usa para saber qué hay leído: los trozos leídos
 * enteros, que el test pone en [completed].
 */
internal class QuizSessions : SessionRepository by unexpected<SessionRepository>() {
    val completed = MutableStateFlow<Set<String>>(emptySet())

    override fun observeOfText(textId: String): Flow<List<SessionRecord>> = flowOf(emptyList())

    override fun observeReadingsOf(textId: String): Flow<List<SessionStepRecord>> = flowOf(emptyList())

    override fun observeCompletedSegmentIds(textId: String): Flow<Set<String>> = completed
}

/**
 * `book_quiz` y `book_quiz_item` en memoria, con la semántica que pide el KDoc de [BookQuizRepository]: crear
 * es todo o nada, entregar solo prende sobre uno sin entregar y solo copia las cuatro columnas de la respuesta.
 * Con [failCreate] o [failComplete], la escritura falla sin escribir nada, como una transacción que no se hizo.
 */
internal class QuizRepository : BookQuizRepository {
    private val quizzes = MutableStateFlow<Map<String, StoredQuiz>>(emptyMap())
    private val remote = MutableStateFlow<List<StoredBookQuestion>>(emptyList())

    var failCreate = false
    var failComplete = false

    /** Cada [complete] que llegó, haya prendido o no. */
    var completeCalls = 0
        private set

    /** Las preguntas guardadas del libro, como si la cola acabara de dejarlas. */
    fun putQuestions(questions: List<StoredBookQuestion>) {
        remote.value = questions
    }

    override fun observeRemoteQuestionsOf(
        textId: String,
        textHash: String,
    ): Flow<List<StoredBookQuestion>> = remote

    override suspend fun timesAskedIn(textId: String): Map<String, Int> = quizzes.value.values
        .filter { it.quiz.textId == textId }
        .flatMap { it.items }
        .groupingBy { it.questionId }
        .eachCount()

    override suspend fun create(
        quiz: BookQuizRecord,
        items: List<BookQuizItemRecord>,
    ) {
        check(!failCreate) { "la base no abre" }
        check(quiz.id !in quizzes.value) { "cuestionario repetido: ${quiz.id}" }
        check(items.map { it.questionId }.toSet().size == items.size) { "pregunta repetida en ${quiz.id}" }
        quizzes.value += quiz.id to StoredQuiz(quiz, items.sortedBy { it.orderIndex })
    }

    override suspend fun quiz(id: String): BookQuizRecord? = quizzes.value[id]?.quiz

    override suspend fun itemsOf(quizId: String): List<BookQuizItemRecord> = quizzes.value[quizId]?.items.orEmpty()

    /** Por alcance, como `BookQuizDao.openOf` (v12, G595). */
    override suspend fun openOf(
        textId: String,
        scope: BookQuizScope,
        chapterSegmentId: String?,
    ): BookQuizRecord? = quizzes.value.values
        .map { it.quiz }
        .filter { it.textId == textId && it.completedAt == null }
        .filter { it.scope == scope && it.chapterSegmentId == chapterSegmentId }
        .maxByOrNull { it.createdAt }

    /** El abierto del libro, que es el único que esta pantalla empieza o retoma: para los tests. */
    suspend fun openOf(textId: String): BookQuizRecord? = openOf(textId, BookQuizScope.BOOK, chapterSegmentId = null)

    override fun observeSummariesOf(textId: String): Flow<List<BookQuizSummary>> = quizzes.map { all ->
        all.values.filter { it.quiz.textId == textId }
            .map { stored ->
                val correct = stored.items.count { it.isCorrect == true }
                BookQuizSummary(stored.quiz, asked = stored.items.size, correct = correct)
            }
            .sortedByDescending { it.quiz.createdAt }
    }.distinctUntilChanged()

    override suspend fun complete(
        quizId: String,
        answered: List<BookQuizItemRecord>,
        at: Instant,
    ): Boolean {
        completeCalls++
        check(!failComplete) { "la base no abre" }
        val stored = quizzes.value[quizId]?.takeIf { it.quiz.completedAt == null } ?: return false
        answered.forEach {
            checkNotNull(it.isCorrect) { "la pregunta ${it.orderIndex} llega sin corregir" }
            checkNotNull(it.responseMillis) { "la pregunta ${it.orderIndex} llega sin su tiempo" }
        }
        val byIndex = answered.associateBy { it.orderIndex }
        val items = stored.items.map { item ->
            byIndex[item.orderIndex]?.let {
                item.copy(
                    selectedIndex = it.selectedIndex,
                    isCorrect = it.isCorrect,
                    responseMillis = it.responseMillis,
                    answeredAt = it.answeredAt ?: at,
                )
            } ?: item
        }
        quizzes.value += quizId to StoredQuiz(stored.quiz.copy(completedAt = at), items)
        return true
    }

    private data class StoredQuiz(
        val quiz: BookQuizRecord,
        val items: List<BookQuizItemRecord>,
    )
}

/**
 * Estados de la pantalla hechos a mano, para la prueba de la pantalla y las capturas: un libro de doce trozos
 * con cinco leídos, un prólogo sin título, el capítulo «La crecida del río» y dos preguntas del libro entero.
 */
internal object BookQuizStates {
    val SCOPE = BookQuizScope(bookFinished = false, chunksRead = 5, chunkCount = 12)

    /** El modelo de fábrica, el que nombran los estados si la prueba no pone otro. */
    const val MODEL = "qwen3.5:9b"

    private val CRECIDA = BookQuizGroupLabel.Chapter("La crecida del río")

    /** Tres trozos y un capítulo esperando a tu PC, que la última vez no contestó. */
    fun waiting(
        ready: Int = 6,
        quizSize: Int = 6,
        generation: BookGeneration = generationOf(
            chunks = 3,
            chapters = 1,
            problem = QueueProblem.UNREACHABLE,
        ),
    ) = BookQuizUiState.Waiting(
        ready = ready,
        quizSize = quizSize,
        resumable = false,
        generation = generation,
        model = MODEL,
        scope = SCOPE,
    )

    fun unavailable(
        reason: BookQuizUnavailable,
        access: RemoteModelAccess,
        model: String = MODEL,
    ) = BookQuizUiState.Unavailable(reason, BookGeneration.idle(access), model)

    /**
     * Lo pendiente de un libro: [problem] es cómo acabó el último intento (null si no hubo ninguno o llegó al PC
     * y se procesó), [attempted] si hubo alguno —con un problema, lo hubo— y [withoutBody], los trozos pendientes
     * cuyo texto falta en el móvil.
     */
    @Suppress("LongParameterList") // lo pendiente con lo que cada prueba cambia, cada cosa con su nombre
    fun generationOf(
        chunks: Int = 0,
        chapters: Int = 0,
        book: Boolean = false,
        problem: QueueProblem? = null,
        attempted: Boolean = problem != null,
        withoutBody: Int = 0,
        access: RemoteModelAccess = RemoteModelAccess.READY,
    ) = BookGeneration(
        chunksPending = chunks,
        chaptersPending = chapters,
        bookPending = book,
        chunksWithoutBody = withoutBody,
        lastProblem = problem,
        attempted = attempted,
        access = access,
    )

    fun answering() = BookQuizUiState.Answering(
        questions = listOf(STEPS, FLOOD, WELL),
        groups = listOf(CRECIDA, CRECIDA, CRECIDA),
        index = 1,
        selected = mapOf(STEPS.id to 1, FLOOD.id to 2),
        scope = SCOPE,
        resumed = true,
    )

    /** El cuestionario del capítulo «La crecida del río» (G595), con su título. */
    val CHAPTER_SUBJECT = BookQuizSubject.Chapter(CRECIDA)

    /**
     * Respondiendo el de «La crecida del río» leído entero —tres trozos de tres— con el libro sin terminar: dice
     * el capítulo entero, no lo leído del libro (G631). Tres de sus trozos y la del capítulo.
     */
    fun answeringChapter() = BookQuizUiState.Answering(
        questions = listOf(STEPS, FLOOD, WELL, CHAPTER_IDEA),
        groups = listOf(CRECIDA, CRECIDA, CRECIDA, CRECIDA),
        index = 0,
        selected = emptyMap(),
        scope = BookQuizScope(bookFinished = false, chunksRead = 3, chunkCount = 3),
        resumed = false,
    )

    /** Seis de ocho: el prólogo, 1 de 1; «La crecida del río», 4 de 5; el libro entero, 1 de 2 con una en blanco. */
    fun reviewed() = BookQuizUiState.Reviewed(
        groups = listOf(
            ReviewedGroup(
                label = BookQuizGroupLabel.UntitledStart,
                correct = 1,
                asked = 1,
                items = listOf(ReviewedItem(PROLOGUE, selectedIndex = 1, isCorrect = true, evidence = null)),
            ),
            ReviewedGroup(
                label = CRECIDA,
                correct = 4,
                asked = 5,
                items = listOf(
                    ReviewedItem(STEPS, selectedIndex = 1, isCorrect = true, evidence = STEPS_EVIDENCE),
                    ReviewedItem(FLOOD, selectedIndex = 0, isCorrect = false, evidence = FLOOD_EVIDENCE),
                    ReviewedItem(WELL, selectedIndex = 3, isCorrect = true, evidence = WELL_EVIDENCE),
                    ReviewedItem(NEIGHBOURS, selectedIndex = 0, isCorrect = true, evidence = null),
                    ReviewedItem(
                        CHAPTER_IDEA,
                        selectedIndex = 2,
                        isCorrect = true,
                        evidence = null,
                        scopeNote = R.string.book_quiz_scope_item_chapter,
                    ),
                ),
            ),
            ReviewedGroup(
                label = BookQuizGroupLabel.WholeBook,
                correct = 1,
                asked = 2,
                items = listOf(
                    ReviewedItem(
                        BOOK_WHY,
                        selectedIndex = 1,
                        isCorrect = true,
                        evidence = null,
                        scopeNote = R.string.book_quiz_scope_item_book,
                    ),
                    ReviewedItem(
                        BOOK_THEN,
                        selectedIndex = null,
                        isCorrect = false,
                        evidence = null,
                        scopeNote = R.string.book_quiz_scope_item_book,
                    ),
                ),
            ),
        ),
        correct = 6,
        asked = 8,
        scope = SCOPE,
    )

    private const val STEPS_EVIDENCE = "El agua ya cubría el primer peldaño de la escalera"
    private const val FLOOD_EVIDENCE = "tres días de lluvia sin pausa sobre la sierra"
    private const val WELL_EVIDENCE = "la tubería del pozo asomaba un palmo más cada invierno"

    private val PROLOGUE = shown(
        "p0",
        QuestionType.MAIN_IDEA,
        "¿De qué trata sobre todo el prólogo?",
        listOf("De cómo se fundó el pueblo", "De por qué el autor vuelve al valle", "De la sequía", "De su familia"),
        correct = 1,
    )
    private val STEPS = shown(
        "p1",
        QuestionType.INFERENCE,
        "¿Por qué los vecinos subieron los muebles al piso de arriba?",
        listOf("Iban a pintar la casa", "El agua empezaba a entrar", "Se mudaban", "Lo mandó el alcalde"),
        correct = 1,
    )
    private val FLOOD = shown(
        "p2",
        QuestionType.CAUSAL,
        "¿Qué hizo que el río se desbordara esa noche?",
        listOf("Se rompió la presa", "La nieve del deshielo", "Días de lluvia en la sierra", "Una tormenta de verano"),
        correct = 2,
    )
    private val WELL = shown(
        "p3",
        QuestionType.INFERENCE,
        "¿Qué indicaba que el terreno se hundía?",
        listOf("Las grietas del muro", "El nivel del río", "Los árboles torcidos", "La tubería del pozo"),
        correct = 3,
    )
    private val NEIGHBOURS = shown(
        "p4",
        QuestionType.MAIN_IDEA,
        "¿Qué cuenta sobre todo este trozo?",
        listOf("Cómo se organizaron los vecinos", "La historia del puente", "El oficio del narrador", "Una boda"),
        correct = 0,
    )
    private val CHAPTER_IDEA = shown(
        "p5",
        QuestionType.MAIN_IDEA,
        "¿Qué cambia en el pueblo a lo largo del capítulo?",
        listOf("Nada importante", "Llega el tren", "Aprende a convivir con el río", "Se queda sin gente"),
        correct = 2,
    )
    private val BOOK_WHY = shown(
        "p6",
        QuestionType.INFERENCE,
        "¿Por qué el narrador no vende la casa al final?",
        listOf("No encuentra comprador", "La casa guarda su historia", "Se la prohíbe su hermana", "Vale poco"),
        correct = 1,
    )
    private val BOOK_THEN = shown(
        "p7",
        QuestionType.CAUSAL,
        "¿Qué lleva a los vecinos a pedir un dique?",
        listOf("Una orden de Madrid", "La crecida del capítulo tres", "Un turista", "El precio del trigo"),
        correct = 1,
    )

    private fun shown(
        id: String,
        type: QuestionType,
        stem: String,
        options: List<String>,
        correct: Int,
    ) = QuestionRecord(
        id = id,
        questionSetId = "set-$id",
        orderIndex = 0,
        type = type,
        stem = stem,
        options = options,
        correctIndex = correct,
        optionCount = options.size,
        sourceCharStart = null,
        sourceCharEnd = null,
        isTrap = false,
    )
}

/**
 * El cuestionario del libro con los casos de uso de verdad sobre los dobles de este fichero. Lo pendiente del
 * modelo del PC lo pone el test en [generation]; por defecto, nada pendiente y los ajustes dejando enviar. El
 * modelo de Ajustes, en [settings]: el de fábrica si el test no pone otro.
 * Las semillas y los ids son fijos, para que dos pasadas elijan lo mismo.
 */
internal class BookQuizRig(
    access: RemoteModelAccess = RemoteModelAccess.READY,
) {
    val texts = QuizTexts()
    val sessions = QuizSessions()
    val quizzes = QuizRepository()
    val generation = MutableStateFlow(BookGeneration.idle(access))
    val settings = StepSettings()
    val clock = MovableClock(BookQuizFixtures.AT)

    private val status = BookGenerationStatus { _ -> generation }
    private val overview = ObserveTextOverview(texts, sessions)
    private var ids = 0

    /** El cuestionario del libro [textId] o, con [chapterSegmentId], el de ese capítulo (G595), como la ruta. */
    fun viewModel(
        textId: String = BookQuizFixtures.TEXT,
        chapterSegmentId: String? = null,
    ): BookQuizViewModel = BookQuizViewModel(
        savedState = SavedStateHandle(
            mapOf("textId" to textId) + listOfNotNull(chapterSegmentId?.let { "chapterSegmentId" to it }),
        ),
        offers = ObserveBookQuizOffer(overview, quizzes, status),
        start = StartBookQuiz(overview, quizzes, status, IdSource { "quiz${++ids}" }, SeedSource { 7L }, clock),
        complete = CompleteBookQuiz(quizzes, clock),
        texts = texts,
        settings = settings,
    )

    /** Deja leídos enteros los trozos [chunkIds]. */
    fun read(vararg chunkIds: String) {
        sessions.completed.value += chunkIds
    }

    /**
     * Lo que el modelo del PC tiene pendiente, cómo acabó el último intento y si los ajustes le dejan enviar
     * (`BookQuizStates.generationOf`, con sus mismos nombres).
     */
    @Suppress("LongParameterList") // lo pendiente con lo que cada prueba cambia, cada cosa con su nombre
    fun pending(
        chunks: Int = 0,
        chapters: Int = 0,
        book: Boolean = false,
        problem: QueueProblem? = null,
        attempted: Boolean = problem != null,
        withoutBody: Int = 0,
        access: RemoteModelAccess = RemoteModelAccess.READY,
    ) {
        generation.value = BookQuizStates.generationOf(chunks, chapters, book, problem, attempted, withoutBody, access)
    }

    /** El modelo escrito en Ajustes. */
    suspend fun model(name: String) {
        settings.update { it.copy(remoteLlmModel = name) }
    }
}
