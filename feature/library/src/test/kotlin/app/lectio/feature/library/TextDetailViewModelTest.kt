package app.lectio.feature.library

import app.cash.turbine.Event
import app.cash.turbine.test
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.core.ui.text.BookPlaceLabel
import app.lectio.domain.BookGenerationStatus
import app.lectio.domain.QueueProblem
import app.lectio.domain.RemoteModelAccess
import app.lectio.domain.ScoringAnswer
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * Lo que la ficha hace cuando algo sale mal (docs/05 §6), y de dónde saca lo que enseña.
 *
 * Una excepción en un hijo de `viewModelScope` no la absorbe el `SupervisorJob`: sube al manejador
 * por defecto y se lleva el proceso. Y leer el texto, trocearlo o quitarlo son justo las llamadas
 * que pueden fallar. Lo que se prueba aquí es que ninguna se lleve la app por delante y que la
 * pantalla se quede utilizable y diciendo lo que pasó. Los puertos de mentira fallan al llamar lo que
 * no tienen, que para estas pruebas es un fallo como cualquier otro.
 *
 * Desde la fase 9 la ficha sale del marcador (`ObserveBookProgress`) —el lugar del libro por el que
 * sigue la lectura de corrido— y lleva la tarjeta de las preguntas del libro (`ObserveBookQuizOffer`),
 * que si no se puede leer no tumba la ficha.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TextDetailViewModelTest : StringSpec({

    beforeSpec { Dispatchers.setMain(StandardTestDispatcher()) }
    afterSpec { Dispatchers.resetMain() }

    "si la ficha no se puede leer se dice, en lugar de quedarse cargando para siempre" {
        runTest {
            val viewModel = viewModel()

            viewModel.uiState.test {
                awaitItem().loading shouldBe true

                viewModel.open(TEXT_ID)

                val state = awaitUntil { !it.loading }
                state.failed shouldBe true
                state.missing shouldBe false
                state.content.shouldBeNull()

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    "un fallo al trocear devuelve el botón y dice que no se pudo" {
        runTest {
            val viewModel = viewModel()

            viewModel.uiState.test {
                awaitItem()
                viewModel.open(TEXT_ID)
                awaitUntil { !it.loading }

                viewModel.onIntent(TextDetailIntent.ReadWholeText)

                val failed = awaitUntil { it.error != null }
                failed.error shouldBe TextDetailError.PREPARE
                // Sin esto, el único botón de un texto de la fase 1 se queda desactivado para siempre.
                failed.preparing shouldBe false
                failed.openSegmentId.shouldBeNull()

                viewModel.onIntent(TextDetailIntent.DismissError)
                awaitUntil { it.error == null }

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    "un fallo al quitar el texto cierra el diálogo y lo cuenta" {
        runTest {
            val viewModel = viewModel()

            viewModel.uiState.test {
                awaitItem()
                viewModel.open(TEXT_ID)
                awaitUntil { !it.loading }

                viewModel.onIntent(TextDetailIntent.AskRemove)
                awaitUntil { it.removeAsked }
                viewModel.onIntent(TextDetailIntent.ConfirmRemove)

                val failed = awaitUntil { it.error != null }
                failed.error shouldBe TextDetailError.REMOVE
                failed.removeAsked shouldBe false
                failed.removedMessage.shouldBeNull()

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    "las notas al pie se abren en la hoja; si no se pueden leer, se dice" {
        runTest {
            val leidas = FakeTextRepository(notes = listOf("1. Rayner, K. et al. (2016).", "2. Ibídem."))
            val rotas = FakeTextRepository(notesFail = true)

            viewModel(texts = leidas).let { viewModel ->
                viewModel.uiState.test {
                    awaitItem()
                    viewModel.open(TEXT_ID)
                    awaitUntil { !it.loading }

                    viewModel.onIntent(TextDetailIntent.OpenNotes)
                    awaitUntil { it.notes != null }.notes?.size shouldBe 2

                    cancelAndIgnoreRemainingEvents()
                }
            }

            viewModel(texts = rotas).let { viewModel ->
                viewModel.uiState.test {
                    awaitItem()
                    viewModel.open(TEXT_ID)
                    awaitUntil { !it.loading }

                    viewModel.onIntent(TextDetailIntent.OpenNotes)
                    val failed = awaitUntil { it.error != null }
                    failed.error shouldBe TextDetailError.NOTES
                    // La hoja no se abre vacía y sin explicación: no se abre.
                    failed.notes.shouldBeNull()

                    cancelAndIgnoreRemainingEvents()
                }
            }
        }
    }

    "la bibliografía se abre en su hoja; si no se puede leer, se dice" {
        runTest {
            val leida = FakeTextRepository(
                bibliography = listOf("Kahneman, D. (2011). Thinking, Fast and Slow.", "Rayner, K. (1998)."),
            )
            val rota = FakeTextRepository(bibliographyFail = true)

            viewModel(texts = leida).let { viewModel ->
                viewModel.uiState.test {
                    awaitItem()
                    viewModel.open(TEXT_ID)
                    awaitUntil { !it.loading }

                    viewModel.onIntent(TextDetailIntent.OpenBibliography)
                    awaitUntil { it.bibliography != null }.bibliography?.size shouldBe 2

                    viewModel.onIntent(TextDetailIntent.CloseBibliography)
                    awaitUntil { it.bibliography == null }

                    cancelAndIgnoreRemainingEvents()
                }
            }

            viewModel(texts = rota).let { viewModel ->
                viewModel.uiState.test {
                    awaitItem()
                    viewModel.open(TEXT_ID)
                    awaitUntil { !it.loading }

                    viewModel.onIntent(TextDetailIntent.OpenBibliography)
                    val failed = awaitUntil { it.error != null }
                    failed.error shouldBe TextDetailError.BIBLIOGRAPHY
                    // Como con las notas: la hoja no se abre vacía y sin explicación.
                    failed.bibliography.shouldBeNull()

                    cancelAndIgnoreRemainingEvents()
                }
            }
        }
    }

    "el género elegido a mano se guarda; si no se puede, se dice y el selector ya está cerrado" {
        runTest {
            val guardado = FakeTextRepository()
            val roto = FakeTextRepository(genreFail = true)

            viewModel(texts = guardado).let { viewModel ->
                viewModel.uiState.test {
                    awaitItem()
                    viewModel.open(TEXT_ID)
                    awaitUntil { !it.loading }

                    viewModel.onIntent(TextDetailIntent.OpenGenrePicker)
                    awaitUntil { it.genrePickerOpen }
                    viewModel.onIntent(TextDetailIntent.ChangeGenre(TextGenre.ENSAYO))

                    awaitUntil { !it.genrePickerOpen }.error.shouldBeNull()
                    guardado.savedGenre shouldBe TextGenre.ENSAYO

                    cancelAndIgnoreRemainingEvents()
                }
            }

            viewModel(texts = roto).let { viewModel ->
                viewModel.uiState.test {
                    awaitItem()
                    viewModel.open(TEXT_ID)
                    awaitUntil { !it.loading }

                    viewModel.onIntent(TextDetailIntent.ChangeGenre(TextGenre.ENSAYO))

                    val failed = awaitUntil { it.error != null }
                    failed.error shouldBe TextDetailError.GENRE
                    failed.genrePickerOpen shouldBe false

                    cancelAndIgnoreRemainingEvents()
                }
            }
        }
    }

    "las lecturas del texto llegan a la ficha, con su comprensión contada si son pocos ítems" {
        runTest {
            val questions = FakeQuestionRepository(
                scoring = mapOf(
                    ("s1" to 0) to listOf(
                        ScoringAnswer(QuestionType.LITERAL, isCorrect = true, optionCount = 4),
                        ScoringAnswer(QuestionType.INFERENCE, isCorrect = true, optionCount = 4),
                        ScoringAnswer(QuestionType.MAIN_IDEA, isCorrect = false, optionCount = 4),
                    ),
                ),
            )
            val viewModel = viewModel(
                texts = readableText(),
                sessions = FakeSessionRepository(listOf(readingStep()), listOf(Fixtures.session("s1"))),
                questions = questions,
            )

            viewModel.uiState.test {
                awaitItem()
                viewModel.open(TEXT_ID)

                val row = awaitUntil { it.content?.readings?.isNotEmpty() == true }
                    .content.shouldNotBeNull().readings.single()
                row.key shouldBe "s1#0"
                row.plan shouldBe SessionPlanKind.READING
                row.stepNumber.shouldBeNull()
                row.comprehension shouldBe ReadingScore.Count(correct = 2, of = 3)

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    "si las lecturas no se pueden leer, la ficha carga igual, sin ellas" {
        runTest {
            val viewModel = viewModel(
                texts = readableText(),
                sessions = FakeSessionRepository(listOf(readingStep()), listOf(Fixtures.session("s1"))),
                questions = FakeQuestionRepository(fail = true),
            )

            viewModel.uiState.test {
                awaitItem()
                viewModel.open(TEXT_ID)

                val state = awaitUntil { !it.loading }
                state.failed shouldBe false
                state.content.shouldNotBeNull().readings.shouldBeEmpty()

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    "la ficha sale del marcador: el lugar con su capítulo, su página y su porcentaje, y «Medir» no propone su trozo" {
        runTest {
            val viewModel = viewModel(
                texts = pdfBook(),
                sessions = FakeSessionRepository(
                    readings = listOf(
                        step("s1", "k1", "2026-09-20T08:00:00Z", completed = true),
                        step("s2", "k2", "2026-09-21T08:00:00Z", completed = false),
                    ),
                    sessions = listOf(Fixtures.session("s1"), Fixtures.session("s2")),
                    // la última palabra vista del trozo 2: se sigue por la 200, la 700 del libro
                    lastWords = mapOf("k2" to 199),
                ),
            )

            viewModel.uiState.test {
                awaitItem()
                viewModel.open(TEXT_ID)

                val content = awaitUntil { it.content?.progress != null }.content.shouldNotBeNull()
                content.continuous shouldBe true
                content.anyReading shouldBe true
                content.progress shouldBe DetailProgress.At(
                    BookPlaceLabel("2. Lo que se sabe", page = 3, pageCount = 4, percent = 70, finished = false),
                )
                withClue("G669: el trozo 2 ya tiene 200 palabras leídas y detrás no queda otro sin empezar") {
                    content.measure.shouldBeNull()
                    content.startedMarker shouldBe 2
                    content.measureUnknown shouldBe false
                }

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    "«Seguir leyendo», «Entrenar» y abrir el cuestionario los resuelve la navegación: el estado no cambia" {
        runTest {
            val viewModel = viewModel(
                texts = readableText(),
                sessions = FakeSessionRepository(emptyList()),
                generation = generationOf(RemoteModelAccess.READY),
            )

            viewModel.uiState.test {
                awaitItem()
                viewModel.open(TEXT_ID)
                awaitUntil { it.content != null && it.quiz is QuizTab.Card }
                testScheduler.advanceUntilIdle()
                val before = viewModel.uiState.value

                viewModel.onIntent(TextDetailIntent.ReadInPages)
                viewModel.onIntent(TextDetailIntent.ReadContinuously)
                viewModel.onIntent(TextDetailIntent.OpenBookQuiz)
                testScheduler.advanceUntilIdle()

                viewModel.uiState.value shouldBe before
                before.openSegmentId.shouldBeNull()
                before.error.shouldBeNull()

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    "la oferta del cuestionario del libro llega a la ficha como su tarjeta" {
        runTest {
            val viewModel = viewModel(
                texts = readableText(),
                sessions = FakeSessionRepository(listOf(readingStep()), listOf(Fixtures.session("s1"))),
                quizzes = FakeBookQuizRepository(stored = listOf(chunkQuestion("q1", "k1"))),
                generation = generationOf(RemoteModelAccess.READY),
            )

            viewModel.uiState.test {
                awaitItem()
                viewModel.open(TEXT_ID)

                val card = awaitUntil { it.quiz is QuizTab.Card }.quiz.cardOrNull().shouldNotBeNull()
                card.ready shouldBe 1
                card.canOpen shouldBe true
                withClue("el único trozo está leído: el libro está terminado y se responde sobre él entero") {
                    card.bookFinished shouldBe true
                    card.action shouldBe R.string.library_book_quiz_answer_book
                }

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    "con el modelo sin descargar en tu PC, la tarjeta dice cuál: el de Ajustes, y al día si se cambia" {
        // R1: el aviso nombra el modelo que la cola envía, que es el de Ajustes; la oferta dice que falta, no cuál
        runTest {
            val settings = ModelSettings("llama3.1:8b")
            val viewModel = viewModel(
                texts = readableText(),
                sessions = FakeSessionRepository(listOf(readingStep()), listOf(Fixtures.session("s1"))),
                generation = generationOf(
                    pending(RemoteModelAccess.READY, chunks = 1, problem = QueueProblem.MODEL_MISSING),
                ),
                settings = settings,
            )

            viewModel.uiState.test {
                awaitItem()
                viewModel.open(TEXT_ID)

                val card = awaitUntil { it.quiz is QuizTab.Card }.quiz.cardOrNull().shouldNotBeNull()
                card.missingModel shouldBe "llama3.1:8b"
                withClue("lo pendiente no se cuenta como espera a tu PC") { card.chunksPending shouldBe 0 }

                settings.state.value = settings.state.value.copy(remoteLlmModel = "gemma4:latest")
                awaitUntil { it.quiz.cardOrNull()?.missingModel == "gemma4:latest" }

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    "si la oferta no se puede leer, la ficha carga igual y «Preguntas» dice que no se pudo leer (G670)" {
        runTest {
            val viewModel = viewModel(
                texts = readableText(),
                sessions = FakeSessionRepository(listOf(readingStep()), listOf(Fixtures.session("s1"))),
                quizzes = FakeBookQuizRepository(fail = true),
                // encendida: sin el fallo, la tarjeta saldría
                generation = generationOf(RemoteModelAccess.READY),
            )

            viewModel.uiState.test {
                awaitItem()
                viewModel.open(TEXT_ID)

                awaitUntil { it.content?.readings?.isNotEmpty() == true }
                testScheduler.advanceUntilIdle()
                val state = viewModel.uiState.value
                state.failed shouldBe false
                state.content.shouldNotBeNull()
                withClue("no es lo mismo que no haber preguntas: no se dice «Sin preguntas del libro»") {
                    state.quiz shouldBe QuizTab.Unreadable
                }

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    "un texto que no se pudo leer no tiene tarjeta, aunque la función esté encendida" {
        runTest {
            val viewModel = viewModel(generation = generationOf(RemoteModelAccess.READY))

            viewModel.uiState.test {
                awaitItem()
                viewModel.open(TEXT_ID)

                val state = awaitUntil { !it.loading }
                state.failed shouldBe true
                state.quiz shouldBe QuizTab.Loading

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    "cambiar de libro vuelve a la primera pestaña y cierra lo que estaba abierto (G653)" {
        // en la tableta, la ficha al lado de la biblioteca es el mismo ViewModel con otro libro cada vez
        runTest {
            val viewModel = viewModel(texts = readableText(), sessions = FakeSessionRepository(emptyList()))

            viewModel.uiState.test {
                awaitItem()
                viewModel.open(TEXT_ID)
                awaitUntil { it.content != null }

                viewModel.onIntent(TextDetailIntent.SelectTab(DetailTab.MARKS))
                viewModel.onIntent(TextDetailIntent.OpenGenrePicker)
                awaitUntil { it.tab == DetailTab.MARKS && it.genrePickerOpen }

                viewModel.open("t2")

                val other = awaitUntil { it.tab == DetailTab.CHAPTERS && !it.genrePickerOpen }
                other.removeAsked shouldBe false
                other.notes.shouldBeNull()

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    // A, de la revisión de cierre de la fase 11: con un libro propio elegido en la tableta, pasar a «Corpus» elige
    // solo un curado reservado, y el «Entrenar» que seguía pintado —el del libro propio— salía con el id del reservado.
    "al cambiar de libro, ningún estado del nuevo lleva lo del anterior, y lo del anterior no se pinta en el nuevo" {
        runTest {
            val viewModel = viewModel(texts = readableText(), sessions = FakeSessionRepository(emptyList()))

            viewModel.uiState.test {
                awaitItem()
                viewModel.open(TEXT_ID)
                val propio = awaitUntil { it.content != null }
                propio.textId shouldBe TEXT_ID

                viewModel.open(OTHER_ID)

                // los de paso, hasta que el nuevo dice qué es: del anterior, o ya del nuevo y sin su contenido
                var state = awaitItem()
                while (state.textId != OTHER_ID || state.loading) {
                    withClue("un estado del libro anterior, pintado en la ficha del nuevo, es «cargando»") {
                        state.shownFor(OTHER_ID).content.shouldBeNull()
                    }
                    withClue("un estado que dice ser del nuevo no trae la ficha del anterior") {
                        if (state.textId == OTHER_ID) state.content.shouldBeNull()
                    }
                    state = awaitItem()
                }
                withClue("el nuevo no está: su ficha lo dice, sin nada del anterior") {
                    state.missing shouldBe true
                    state.content.shouldBeNull()
                }

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    "un botón de la ficha de otro libro no sale con el id del elegido, y el de la suya sí" {
        val sent = mutableListOf<String>()
        val toViewModel = mutableListOf<TextDetailIntent>()
        val actions = recordingActions(sent)
        val propio = TextDetailUiState(textId = TEXT_ID, loading = false)

        actions.dispatchShown(propio.shownFor(OTHER_ID), OTHER_ID, TextDetailIntent.ReadContinuously, toViewModel::add)
        actions.dispatchShown(propio, OTHER_ID, TextDetailIntent.OpenChunk("k1"), toViewModel::add)
        withClue("ni a la navegación ni al ViewModel") {
            sent.shouldBeEmpty()
            toViewModel.shouldBeEmpty()
        }

        actions.dispatchShown(propio, TEXT_ID, TextDetailIntent.ReadContinuously, toViewModel::add)
        withClue("control: la ficha del libro elegido reparte con su id") {
            sent shouldBe listOf("continuously:$TEXT_ID")
            toViewModel shouldBe listOf(TextDetailIntent.ReadContinuously)
        }
        withClue("«Atrás» no lleva id y sale también mientras la ficha carga") {
            actions.dispatchShown(TextDetailUiState(), OTHER_ID, TextDetailIntent.Back, toViewModel::add)
            sent.last() shouldBe "back"
        }
    }

    "lo que termina después de cambiar de libro no escribe en la ficha del nuevo" {
        runTest {
            // trocear falla con estos puertos; el aviso del fallo es del libro anterior y no puede salir en el nuevo
            val viewModel = viewModel()

            viewModel.uiState.test {
                awaitItem()
                viewModel.open(TEXT_ID)
                awaitUntil { it.textId == TEXT_ID && !it.loading }

                viewModel.onIntent(TextDetailIntent.ReadWholeText)
                viewModel.open(OTHER_ID)

                val other = awaitUntil { it.textId == OTHER_ID && !it.loading }
                testScheduler.advanceUntilIdle()
                val later = cancelAndConsumeRemainingEvents()
                    .mapNotNull { (it as? Event.Item<*>)?.value as? TextDetailUiState }
                (listOf(other) + later).filter { it.textId == OTHER_ID }.forEach { state ->
                    state.error.shouldBeNull()
                    state.preparing shouldBe false
                    state.openSegmentId.shouldBeNull()
                }
            }
        }
    }
})

/** La tarjeta de la pestaña «Preguntas», o null si no la enseña. */
private fun QuizTab.cardOrNull(): BookQuizCardUi? = (this as? QuizTab.Card)?.card

private const val TEXT_ID = "t1"

/** Otro texto, que estos puertos no tienen: su ficha dice que falta. */
private const val OTHER_ID = "t2"

/** Una ficha cuyos botones apuntan en [sent] a dónde llevarían y con qué id, en lugar de navegar. */
private fun recordingActions(sent: MutableList<String>) = TextDetailActions(
    onRead = { textId, segmentId -> sent += "read:$textId:$segmentId" },
    onReadConventional = { textId, segmentId -> sent += "conventional:$textId:$segmentId" },
    onReadGuided = { textId, segmentId -> sent += "guided:$textId:$segmentId" },
    onReadPaced = { textId, segmentId -> sent += "paced:$textId:$segmentId" },
    onReadContinuously = { textId -> sent += "continuously:$textId" },
    onReadInPages = { textId, offset -> sent += "pages:$textId:$offset" },
    onOpenBookQuiz = { textId -> sent += "quiz:$textId" },
    onShowAuthor = { author -> sent += "author:$author" },
    onShowSeries = { series -> sent += "series:$series" },
    onRemoving = { textId -> sent += "removing:$textId" },
    onBack = { sent += "back" },
)

/** Un texto que se puede leer, de un trozo. */
private fun readableText() = FakeTextRepository(record = Fixtures.text(), segments = listOf(Fixtures.segment("k1")))

/** Una lectura libre del trozo, con su comprensión: sus respuestas se cuentan. */
private fun readingStep() = SessionStepRecord(
    sessionId = "s1",
    stepIndex = 0,
    kind = SessionStepRecord.kindFor(ReadingMode.RSVP),
    mode = ReadingMode.RSVP,
    textId = TEXT_ID,
    segmentId = "k1",
    config = SessionConfigSnapshot.of(UserPreferences(), "NONE", null),
    startedAt = Instant.parse("2026-09-20T08:00:00Z"),
    completed = true,
    comprehension = 2.0 / 3,
)

/**
 * Un paso libre de [segmentId] en su sesión [sessionId], empezado en [startedAt]: terminado si [completed],
 * y si no, a medias, que es la lectura por la que sigue el marcador.
 */
private fun step(
    sessionId: String,
    segmentId: String,
    startedAt: String,
    completed: Boolean,
) = readingStep().copy(
    sessionId = sessionId,
    segmentId = segmentId,
    startedAt = Instant.parse(startedAt),
    completed = completed,
    comprehension = null,
)

/**
 * Un libro propio de un PDF de cuatro páginas: un capítulo, «2. Lo que se sabe», con dos trozos de 500
 * palabras. Cada página empieza 300 palabras después de la anterior.
 */
private fun pdfBook() = FakeTextRepository(
    record = Fixtures.text(source = TextSource.PDF).copy(pageMap = "pm1:0,0;1,300;2,600;3,900", sourcePageCount = 4),
    segments = listOf(
        Fixtures.segment("c1", SegmentKind.CHAPTER, label = "2. Lo que se sabe").copy(charEnd = 5_000),
        Fixtures.segment("k1", orderIndex = 0),
        Fixtures.segment("k2", orderIndex = 1),
    ),
)

/** La ficha con los puertos de mentira; los casos de uso son los de verdad ([textDetailViewModel]). */
@Suppress("LongParameterList") // un puerto por parámetro; cada prueba cambia solo los suyos
private fun viewModel(
    texts: FakeTextRepository = FakeTextRepository(),
    sessions: FakeSessionRepository = FakeSessionRepository(),
    questions: FakeQuestionRepository = FakeQuestionRepository(),
    quizzes: FakeBookQuizRepository = FakeBookQuizRepository(),
    generation: BookGenerationStatus = generationOf(RemoteModelAccess.OFF),
    settings: ModelSettings = ModelSettings(),
): TextDetailViewModel = textDetailViewModel(texts, sessions, questions, quizzes, generation, settings)

/** El primer estado que cumple [predicate]; los de paso no importan, importa dónde se queda. */
private suspend fun app.cash.turbine.TurbineTestContext<TextDetailUiState>.awaitUntil(
    predicate: (TextDetailUiState) -> Boolean,
): TextDetailUiState {
    var state = awaitItem()
    while (!predicate(state)) state = awaitItem()
    return state
}
