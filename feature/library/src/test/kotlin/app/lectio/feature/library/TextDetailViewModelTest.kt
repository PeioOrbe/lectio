package app.lectio.feature.library

import app.cash.turbine.test
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.domain.ChangeGenre
import app.lectio.domain.EnsureSegments
import app.lectio.domain.IdSource
import app.lectio.domain.ObserveTextOverview
import app.lectio.domain.ObserveTextReadings
import app.lectio.domain.RemoveText
import app.lectio.domain.ScoringAnswer
import app.lectio.engine.tokenizer.SpanishProfile
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * Lo que la ficha hace cuando algo sale mal (docs/05 §6).
 *
 * Una excepción en un hijo de `viewModelScope` no la absorbe el `SupervisorJob`: sube al manejador
 * por defecto y se lleva el proceso. Y leer el texto, trocearlo o quitarlo son justo las llamadas
 * que pueden fallar. Lo que se prueba aquí es que ninguna se lleve la app por delante y que la
 * pantalla se quede utilizable y diciendo lo que pasó.
 *
 * Los casos de uso que en esta rama son `TODO("oleada 2")` fallan al invocarlos, que para estas
 * pruebas es un fallo como cualquier otro; los puertos de mentira fallan igual, así que lo que se
 * comprueba seguirá comprobándose cuando esos cuerpos estén escritos.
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
})

private const val TEXT_ID = "t1"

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

/** La ficha con los puertos de mentira; los casos de uso son los de verdad. */
private fun viewModel(
    texts: FakeTextRepository = FakeTextRepository(),
    sessions: FakeSessionRepository = FakeSessionRepository(),
    questions: FakeQuestionRepository = FakeQuestionRepository(),
): TextDetailViewModel {
    val clock = Clock.fixed(Instant.parse("2026-09-20T09:00:00Z"), ZoneOffset.UTC)
    return TextDetailViewModel(
        observeOverview = ObserveTextOverview(texts, sessions),
        observeReadings = ObserveTextReadings(sessions, questions),
        ensureSegments = EnsureSegments(texts, FakeSettingsRepository(), SpanishProfile(), IdSource { "s1" }),
        changeGenre = ChangeGenre(texts),
        removeText = RemoveText(texts, sessions, clock),
        texts = texts,
    )
}

/** El primer estado que cumple [predicate]; los de paso no importan, importa dónde se queda. */
private suspend fun app.cash.turbine.TurbineTestContext<TextDetailUiState>.awaitUntil(
    predicate: (TextDetailUiState) -> Boolean,
): TextDetailUiState {
    var state = awaitItem()
    while (!predicate(state)) state = awaitItem()
    return state
}
