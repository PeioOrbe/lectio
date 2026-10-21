package app.lectio.feature.library

import app.lectio.core.model.BookQuizItemRecord
import app.lectio.core.model.BookQuizRecord
import app.lectio.core.model.BookQuizScope
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionType
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.UserPreferences
import app.lectio.domain.BookGeneration
import app.lectio.domain.BookGenerationStatus
import app.lectio.domain.BookQuizOffer
import app.lectio.domain.BookQuizRepository
import app.lectio.domain.BookQuizSelection
import app.lectio.domain.BookQuizSummary
import app.lectio.domain.ChangeGenre
import app.lectio.domain.CoverLookup
import app.lectio.domain.EnsureSegments
import app.lectio.domain.FindFreshChunk
import app.lectio.domain.IdSource
import app.lectio.domain.MarkActions
import app.lectio.domain.ObserveBookProgress
import app.lectio.domain.ObserveBookQuizOffer
import app.lectio.domain.ObserveTextMarks
import app.lectio.domain.ObserveTextOverview
import app.lectio.domain.ObserveTextReadings
import app.lectio.domain.ObserveTimeReadInPages
import app.lectio.domain.OpenComfortBook
import app.lectio.domain.QueueProblem
import app.lectio.domain.RemoteModelAccess
import app.lectio.domain.RemoveText
import app.lectio.domain.SettingsRepository
import app.lectio.domain.StoredBookQuestion
import app.lectio.engine.tokenizer.SpanishProfile
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/*
 * Lo que la ficha necesita del cuestionario del libro, de mentira: las preguntas que dejó el modelo del
 * PC, los cuestionarios de antes y lo que el PC tiene pendiente. Encima van los casos de uso de verdad
 * (`ObserveBookQuizOffer`, `ObserveBookProgress`): lo que se prueba es la ficha con el dominio que va a
 * tener, no con uno imitado.
 */

/**
 * `book_quiz` y las preguntas del libro, en lo único que la ficha lee: las preguntas guardadas y los
 * cuestionarios con su recuento. Crear, entregar o retomar no es de la ficha, y falla si alguien lo llama.
 * Con [fail], leer las preguntas falla: la oferta no se puede calcular y la ficha no debe caer con ella.
 */
internal class FakeBookQuizRepository(
    private val stored: List<StoredBookQuestion> = emptyList(),
    private val summaries: List<BookQuizSummary> = emptyList(),
    private val fail: Boolean = false,
) : BookQuizRepository {
    override fun observeRemoteQuestionsOf(
        textId: String,
        textHash: String,
    ): Flow<List<StoredBookQuestion>> = if (fail) {
        flow<List<StoredBookQuestion>> { error("no se pudieron leer las preguntas del libro de $textId") }
    } else {
        flowOf(stored)
    }

    override fun observeSummariesOf(textId: String): Flow<List<BookQuizSummary>> =
        flowOf(summaries.filter { it.quiz.textId == textId })

    override suspend fun timesAskedIn(textId: String): Map<String, Int> = notInTheCard()

    override suspend fun create(
        quiz: BookQuizRecord,
        items: List<BookQuizItemRecord>,
    ) = notInTheCard()

    override suspend fun quiz(id: String): BookQuizRecord? = notInTheCard()

    override suspend fun itemsOf(quizId: String): List<BookQuizItemRecord> = notInTheCard()

    override suspend fun openOf(
        textId: String,
        scope: BookQuizScope,
        chapterSegmentId: String?,
    ): BookQuizRecord? = notInTheCard()

    override suspend fun complete(
        quizId: String,
        answered: List<BookQuizItemRecord>,
        at: Instant,
    ): Boolean = notInTheCard()
}

/** Lo que el modelo del PC tiene pendiente de cualquier libro, fijo, y si los ajustes le dejan enviar. */
internal fun generationOf(generation: BookGeneration): BookGenerationStatus =
    BookGenerationStatus { flowOf(generation) }

/** Nada pendiente, con el acceso dado: nunca un «nada pendiente» sin acceso (`BookGeneration.idle`). */
internal fun generationOf(access: RemoteModelAccess): BookGenerationStatus = generationOf(BookGeneration.idle(access))

/**
 * Lo pendiente que la tarjeta cuenta, con el acceso dado: [problem] es cómo acabó el último intento (null si
 * no hubo ninguno o llegó al PC y se procesó), [attempted] si hubo alguno —con un problema, lo hubo— y
 * [withoutBody], los trozos pendientes cuyo texto falta en el móvil.
 */
@Suppress("LongParameterList") // lo pendiente con lo que cada prueba cambia, cada cosa con su nombre
internal fun pending(
    access: RemoteModelAccess,
    chunks: Int = 0,
    chapters: Int = 0,
    book: Boolean = false,
    problem: QueueProblem? = null,
    attempted: Boolean = problem != null,
    withoutBody: Int = 0,
) = BookGeneration(
    chunksPending = chunks,
    chaptersPending = chapters,
    bookPending = book,
    chunksWithoutBody = withoutBody,
    lastProblem = problem,
    attempted = attempted,
    access = access,
)

/** El modelo de fábrica, el que dice la tarjeta si el test no pone otro. */
internal const val MODEL = "qwen3.5:9b"

/**
 * Los ajustes, en lo único que la ficha lee de ellos: el modelo que la tarjeta dice que falta en tu PC.
 * Cambiarlos no es de la ficha.
 */
internal class ModelSettings(model: String = MODEL) : SettingsRepository {
    val state = MutableStateFlow(UserPreferences(remoteLlmModel = model))

    override val preferences: Flow<UserPreferences> = state

    override suspend fun update(transform: (UserPreferences) -> UserPreferences) =
        error("la ficha no cambia los ajustes")
}

/**
 * Una pregunta del modelo del PC sobre el trozo [segmentId], de las que se preguntan: una inferencia con
 * cuatro opciones distintas y la correcta entre ellas.
 */
internal fun chunkQuestion(
    id: String,
    segmentId: String,
) = StoredBookQuestion(
    question = QuestionRecord(
        id = id,
        questionSetId = "set-$id",
        orderIndex = 0,
        type = QuestionType.INFERENCE,
        stem = "¿Por qué se desbordó el río en $id?",
        options = listOf("Llovió tres días", "Se rompió la presa", "Hubo deshielo", "Nadie lo sabe"),
        correctIndex = 0,
        optionCount = 4,
        sourceCharStart = null,
        sourceCharEnd = null,
        isTrap = false,
    ),
    segmentId = segmentId,
    segmentKind = SegmentKind.CHUNK,
)

/** Un cuestionario del texto `t1`; sin [completedAt], empezado y sin entregar. */
internal fun quiz(
    id: String,
    completedAt: Instant? = null,
    chunksRead: Int = 3,
) = BookQuizRecord(
    id = id,
    textId = "t1",
    seed = 7L,
    selectionId = BookQuizSelection.ID,
    createdAt = Instant.parse("2026-09-28T10:00:00Z"),
    completedAt = completedAt,
    bookFinished = false,
    chunksRead = chunksRead,
    chunkCount = 10,
    chunksPending = 0,
)

/**
 * La oferta de un libro propio de diez trozos con tres leídos, sin preguntas ni cuestionarios, con
 * [generation]. Las pruebas cambian con `copy` lo que miran; lo que la tarjeta dice sale de las reglas de
 * verdad de [BookQuizOffer] (`visible`, `waitingForPc`, `unavailable`), no de unas imitadas.
 */
internal fun offer(generation: BookGeneration = BookGeneration.idle(RemoteModelAccess.READY)) = BookQuizOffer(
    textId = "t1",
    textEligible = true,
    eligible = 0,
    quizSize = 0,
    chunksRead = 3,
    chunkCount = 10,
    bookFinished = false,
    generation = generation,
    openQuiz = null,
    lastCompleted = null,
)

/**
 * La ficha con los puertos de mentira; los casos de uso son los de verdad. La usan la prueba del
 * ViewModel y la de la ruta, que la pinta entera. Las marcas salen de [bookmarks] y [highlights]; la portada
 * es siempre la generada, que es la que enseñan las capturas.
 */
@Suppress("LongParameterList") // un puerto por parámetro; cada prueba cambia solo los suyos
internal fun textDetailViewModel(
    texts: FakeTextRepository = FakeTextRepository(),
    sessions: FakeSessionRepository = FakeSessionRepository(),
    questions: FakeQuestionRepository = FakeQuestionRepository(),
    quizzes: FakeBookQuizRepository = FakeBookQuizRepository(),
    generation: BookGenerationStatus = generationOf(RemoteModelAccess.OFF),
    settings: ModelSettings = ModelSettings(),
    bookmarks: FakeBookmarkRepository = FakeBookmarkRepository(),
    highlights: FakeHighlightRepository = FakeHighlightRepository(),
): TextDetailViewModel {
    val clock = Clock.fixed(Instant.parse("2026-09-20T09:00:00Z"), ZoneOffset.UTC)
    val overview = ObserveTextOverview(texts, sessions)
    val ensureSegments = EnsureSegments(texts, FakeSettingsRepository(), SpanishProfile(), IdSource { "s1" })
    return TextDetailViewModel(
        observeProgress = ObserveBookProgress(overview, sessions),
        observeReadings = ObserveTextReadings(sessions, questions),
        observeBookQuizOffer = ObserveBookQuizOffer(overview, quizzes, generation),
        ensureSegments = ensureSegments,
        changeGenre = ChangeGenre(texts),
        removeText = RemoveText(texts, sessions, clock),
        texts = texts,
        settings = settings,
        observeMarks = ObserveTextMarks(bookmarks, highlights),
        markActions = MarkActions(bookmarks, highlights, IdSource { "m1" }, clock),
        openComfortBook = OpenComfortBook(texts, unusedAssets(), ensureSegments, SpanishProfile()),
        observeTimeReadInPages = ObserveTimeReadInPages(sessions),
        findFreshChunk = FindFreshChunk(sessions),
        covers = CoverLookup { null },
    )
}

/** Lo que la tarjeta de la ficha no hace nunca: si se llama, la prueba lo dice. */
private fun notInTheCard(): Nothing = error("la ficha no crea, retoma ni entrega cuestionarios del libro")
