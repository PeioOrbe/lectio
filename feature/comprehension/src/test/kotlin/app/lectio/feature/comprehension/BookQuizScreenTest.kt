package app.lectio.feature.comprehension

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.domain.BookQuizUnavailable
import app.lectio.domain.QueueProblem
import app.lectio.domain.RemoteModelAccess
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Lo que el cuestionario del libro dice y no dice (docs/00 P1, CLAUDE.md regla 2): que no son una medida, en
 * la espera, respondiendo y en la corrección; ningún porcentaje ni ningún WPM en ningún estado; el recuento por
 * capítulo en «4 de 5»; y que lo que se arregla en Ajustes ofrece abrirlos y lo que no, no.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
class BookQuizScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private var state by mutableStateOf<BookQuizUiState>(BookQuizUiState.Loading)
    private var subject by mutableStateOf<BookQuizSubject>(BookQuizSubject.Book)
    private val intents = mutableListOf<BookQuizIntent>()
    private var settingsOpened = 0

    private fun show(
        first: BookQuizUiState,
        of: BookQuizSubject = BookQuizSubject.Book,
    ) {
        state = first
        subject = of
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                BookQuizScreen(
                    state = state,
                    onIntent = { intents += it },
                    onDone = {},
                    onOpenSettings = { settingsOpened++ },
                    subject = subject,
                )
            }
        }
        compose.waitForIdle()
    }

    private fun switchTo(next: BookQuizUiState) {
        compose.runOnIdle { state = next }
        compose.waitForIdle()
    }

    private val everyState: List<BookQuizUiState> = listOf(
        BookQuizStates.waiting(),
        BookQuizStates.waiting(
            generation = BookQuizStates.generationOf(chunks = 2, problem = QueueProblem.MODEL_MISSING),
        ),
        BookQuizStates.unavailable(BookQuizUnavailable.DISABLED, RemoteModelAccess.OFF),
        BookQuizStates.unavailable(BookQuizUnavailable.SERVER_INCOMPATIBLE, RemoteModelAccess.READY),
        BookQuizStates.unavailable(BookQuizUnavailable.MODEL_MISSING, RemoteModelAccess.READY),
        BookQuizStates.unavailable(BookQuizUnavailable.CONTENT_MISSING, RemoteModelAccess.READY),
        BookQuizStates.unavailable(BookQuizUnavailable.NOT_SENDABLE, RemoteModelAccess.READY),
        BookQuizStates.answering(),
        BookQuizStates.reviewed(),
        BookQuizUiState.Failed(StepFailure.SAVE),
    )

    @Test
    fun queNoSonUnaMedidaSeDiceEnLaEsperaRespondiendoYEnLaCorreccion() {
        val label = context.getString(R.string.book_quiz_not_a_measure)
        show(BookQuizStates.waiting())
        compose.onNodeWithText(label).assertExists()
        switchTo(BookQuizStates.answering())
        compose.onNodeWithText(label).assertExists()
        switchTo(BookQuizStates.reviewed())
        compose.onNodeWithText(label).assertExists()
    }

    @Test
    fun ningunEstadoEnseñaUnPorcentajeNiUnWpm() {
        show(everyState.first())
        everyState.forEach { each ->
            switchTo(each)
            withClue("${each::class.simpleName}: un porcentaje se leería como la comprensión medida (P1)") {
                compose.onAllNodesWithText("%", substring = true).fetchSemanticsNodes().shouldBeEmpty()
            }
            withClue("${each::class.simpleName}: ningún WPM sin su comprensión (regla 2)") {
                compose.onAllNodesWithText("WPM", substring = true, ignoreCase = true).fetchSemanticsNodes()
                    .shouldBeEmpty()
            }
        }
    }

    @Test
    fun elRecuentoPorCapituloSeLeeCuatroDeCinco() {
        show(BookQuizStates.reviewed())
        compose.onNodeWithText("4 de 5").assertExists()
        compose.onNodeWithText("La crecida del río").assertExists()
        compose.onNodeWithText(context.getString(R.string.book_quiz_group_untitled_start)).assertExists()
        compose.onNodeWithText(context.getString(R.string.book_quiz_group_book)).assertExists()
        withClue("las de capítulo y de libro dicen sobre qué preguntan, y se explica que no señalan un pasaje") {
            compose.onNodeWithText(context.getString(R.string.book_quiz_no_passage_note)).assertExists()
            val blank = listOf(
                context.getString(R.string.comprehension_type_causal),
                context.getString(R.string.comprehension_review_blank),
                context.getString(R.string.book_quiz_scope_item_book),
            ).joinToString(" · ")
            compose.onNodeWithText(blank).assertExists()
        }
    }

    @Test
    fun respondiendoDiceSobreQueCapituloPregunta() {
        show(BookQuizStates.answering())
        compose.onNodeWithText(context.getString(R.string.book_quiz_about, "La crecida del río")).assertExists()
        compose.onNodeWithText(context.getString(R.string.book_quiz_resumed)).assertExists()
    }

    @Test
    fun loQueSeArreglaEnAjustesOfreceAbrirlosYLoDemasNo() {
        val open = context.getString(R.string.book_quiz_open_settings)
        show(BookQuizStates.unavailable(BookQuizUnavailable.DISABLED, RemoteModelAccess.OFF))
        compose.onNodeWithText(open).performClick()
        compose.waitForIdle()
        settingsOpened shouldBe 1

        switchTo(BookQuizStates.unavailable(BookQuizUnavailable.NEEDS_SETTINGS, RemoteModelAccess.NOT_CONFIRMED))
        compose.onNodeWithText(context.getString(R.string.book_quiz_unavailable_not_confirmed)).assertExists()
        compose.onNodeWithText(open).assertExists()

        // R1: una dirección que no responde como Ollama y un modelo que tu PC no tiene se arreglan en Ajustes,
        // o con lo que se escribe allí
        listOf(BookQuizUnavailable.SERVER_INCOMPATIBLE, BookQuizUnavailable.MODEL_MISSING).forEach { reason ->
            switchTo(BookQuizStates.unavailable(reason, RemoteModelAccess.READY))
            withClue("$reason se arregla en Ajustes o en el PC") { compose.onNodeWithText(open).assertExists() }
        }

        listOf(
            BookQuizUnavailable.NOT_ELIGIBLE,
            BookQuizUnavailable.NOT_SENT,
            BookQuizUnavailable.NO_QUESTIONS,
            BookQuizUnavailable.NOTHING_READ,
            BookQuizUnavailable.CONTENT_MISSING,
            BookQuizUnavailable.NOT_SENDABLE,
        ).forEach { reason ->
            switchTo(BookQuizStates.unavailable(reason, RemoteModelAccess.READY))
            withClue("$reason no se arregla en Ajustes") {
                compose.onAllNodesWithText(open).fetchSemanticsNodes().shouldBeEmpty()
            }
        }
    }

    @Test
    fun laEsperaSoloEmpiezaConPreguntasYSoloDiceTuPcSiSeEnvia() {
        show(BookQuizStates.waiting(ready = 0, quizSize = 0))
        withClue("sin ninguna lista no se ofrece empezar: la única salida es esperar o volver") {
            compose.onAllNodesWithText(START, substring = true).fetchSemanticsNodes().shouldBeEmpty()
        }
        compose.onNodeWithText(context.getString(R.string.book_quiz_none_ready)).assertExists()
        compose.onNodeWithText(context.getString(R.string.book_quiz_waiting_note_empty)).assertExists()

        switchTo(BookQuizStates.waiting())
        compose.onNodeWithText(context.resources.getQuantityString(R.plurals.book_quiz_start_with, 6, 6))
            .assertIsEnabled()
            .performClick()
        compose.waitForIdle()
        intents shouldContainExactly listOf(BookQuizIntent.Start)
        compose.onNodeWithText(
            context.resources.getQuantityString(R.plurals.book_quiz_waiting_chunks, 3, 3),
        ).assertExists()
        compose.onNodeWithText(context.getString(R.string.book_quiz_unreachable)).assertExists()

        // la misma cola con el aviso sin confirmar espera a Ajustes, no a tu PC (arreglo 14)
        switchTo(
            BookQuizStates.waiting(
                generation = BookQuizStates.generationOf(chunks = 3, access = RemoteModelAccess.NOT_CONFIRMED),
            ),
        )
        compose.onAllNodesWithText(context.resources.getQuantityString(R.plurals.book_quiz_waiting_chunks, 3, 3))
            .fetchSemanticsNodes().shouldBeEmpty()
        compose.onNodeWithText(context.getString(R.string.book_quiz_waiting_settings)).assertExists()
        compose.onNodeWithText(context.getString(R.string.book_quiz_open_settings)).assertExists()
    }

    @Test
    fun unErrorDelPcNoSeDiceComoQueNoSePudoConectar() {
        // R1: un 5xx o un plazo de lectura agotado después de conectar: el PC contestó, y se reintenta solo
        val generation = BookQuizStates.generationOf(chunks = 3, problem = QueueProblem.SERVER_ERROR)
        show(BookQuizStates.waiting(generation = generation))

        compose.onNodeWithText(context.getString(R.string.book_quiz_server_error)).assertExists()
        compose.onAllNodesWithText(context.getString(R.string.book_quiz_unreachable)).fetchSemanticsNodes()
            .shouldBeEmpty()
        compose.onNodeWithText(context.resources.getQuantityString(R.plurals.book_quiz_waiting_chunks, 3, 3))
            .assertExists()
    }

    @Test
    fun conElModeloSinDescargarNoDiceQueEspereATuPcNiQueSePongaAlDiaSola() {
        // R1: la cola no lo va a traer sin un ollama pull, y la pantalla lo decía como una espera
        val stalled = BookQuizStates.waiting(
            ready = 0,
            quizSize = 0,
            generation = BookQuizStates.generationOf(chunks = 1, problem = QueueProblem.MODEL_MISSING),
        )
        show(stalled)

        compose.onNodeWithText(context.getString(R.string.book_quiz_unavailable_model_missing, BookQuizStates.MODEL))
            .assertExists()
        compose.onNodeWithText(context.getString(R.string.book_quiz_open_settings)).assertExists()
        withClue("ni «espera a que tu PC lo procese» ni «se pone al día sola»") {
            compose.onAllNodesWithText(context.resources.getQuantityString(R.plurals.book_quiz_waiting_chunks, 1, 1))
                .fetchSemanticsNodes().shouldBeEmpty()
            compose.onAllNodesWithText(context.getString(R.string.book_quiz_waiting_note_empty))
                .fetchSemanticsNodes().shouldBeEmpty()
        }

        switchTo(BookQuizStates.unavailable(BookQuizUnavailable.MODEL_MISSING, RemoteModelAccess.READY, "llama3.1:8b"))
        withClue("«no disponible» nombra el modelo de Ajustes, las dos veces que sale") {
            compose.onNodeWithText(
                "Tu PC no tiene el modelo llama3.1:8b. En el PC: ollama pull llama3.1:8b, " +
                    "o cambia el modelo en Ajustes.",
            ).assertExists()
        }
    }

    @Test
    fun loQueFaltaEnElMovilNoSeDiceComoEsperaATuPc() {
        // R1 y el hallazgo 14: sin el texto en el móvil, esos trozos esperan a que se reimporte, para siempre
        show(BookQuizStates.waiting(generation = BookQuizStates.generationOf(chunks = 1, withoutBody = 2)))

        compose.onNodeWithText(context.getString(R.string.book_quiz_unavailable_content_missing)).assertExists()
        withClue("lo que sí espera a tu PC se sigue contando, y solo eso") {
            compose.onNodeWithText(context.resources.getQuantityString(R.plurals.book_quiz_waiting_chunks, 1, 1))
                .assertExists()
        }
    }

    @Test
    fun cadaMotivoTieneSuFraseYLosDeAjustesDicenQueFalta() {
        BookQuizUnavailable.entries.forEach { reason ->
            RemoteModelAccess.entries.forEach { access -> unavailableRes(reason, access) shouldNotBe 0 }
        }
        val settings = listOf(
            RemoteModelAccess.NO_SERVER,
            RemoteModelAccess.CLEARTEXT_REFUSED,
            RemoteModelAccess.NOT_CONFIRMED,
        ).map { unavailableRes(BookQuizUnavailable.NEEDS_SETTINGS, it) }
        withClue("sin dirección, sin cifrar fuera de la red local y sin confirmar se arreglan distinto") {
            settings.toSet().size shouldBe 3
        }
        withClue("«tu PC procesó lo leído» no es lo mismo que «no se envió nada» (arreglo 14)") {
            unavailableRes(BookQuizUnavailable.NO_QUESTIONS, RemoteModelAccess.READY) shouldBe
                R.string.book_quiz_unavailable_none
            unavailableRes(BookQuizUnavailable.NOT_SENT, RemoteModelAccess.READY) shouldBe
                R.string.book_quiz_unavailable_not_sent
        }
        context.getString(R.string.book_quiz_unavailable_none) shouldBe
            "Tu PC procesó lo leído y no quedó ninguna pregunta utilizable."
        withClue("«tu PC procesó lo leído» es solo NO_QUESTIONS: en los demás el PC no procesó nada (R1)") {
            BookQuizUnavailable.entries.filter { it != BookQuizUnavailable.NO_QUESTIONS }.forEach { reason ->
                RemoteModelAccess.entries.forEach { access ->
                    unavailableRes(reason, access) shouldNotBe R.string.book_quiz_unavailable_none
                }
            }
        }
        withClue("los cuatro motivos nuevos de la cola tienen cada uno su frase") {
            listOf(
                BookQuizUnavailable.SERVER_INCOMPATIBLE,
                BookQuizUnavailable.MODEL_MISSING,
                BookQuizUnavailable.CONTENT_MISSING,
                BookQuizUnavailable.NOT_SENDABLE,
            ).map { unavailableRes(it, RemoteModelAccess.READY) } shouldContainExactly listOf(
                R.string.book_quiz_unavailable_server_incompatible,
                R.string.book_quiz_unavailable_model_missing,
                R.string.book_quiz_unavailable_content_missing,
                R.string.book_quiz_unavailable_not_sendable,
            )
        }
    }

    @Test
    fun elDeUnCapituloSeTitulaConSuCapituloYDiceLoLeidoDelCapitulo() {
        show(BookQuizStates.answeringChapter(), of = BookQuizStates.CHAPTER_SUBJECT)
        compose.onNodeWithText("Preguntas del capítulo «La crecida del río»").assertExists()
        compose.onAllNodesWithText(context.getString(R.string.book_quiz_title)).fetchSemanticsNodes().shouldBeEmpty()
        compose.onNodeWithText(context.getString(R.string.book_quiz_not_a_measure)).assertExists()
        withClue("G631: el capítulo entero, no «lo leído hasta ahora» del libro") {
            compose.onNodeWithText(context.getString(R.string.book_quiz_scope_chapter)).assertExists()
        }

        compose.runOnIdle {
            state = BookQuizStates.waiting(ready = 10, quizSize = 8)
            subject = BookQuizSubject.Chapter(label = null)
        }
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.book_quiz_title_chapter_unnamed)).assertExists()
        withClue("lo leído del capítulo, y los topes del de capítulo y no los del libro") {
            compose.onNodeWithText(
                context.resources.getQuantityString(R.plurals.book_quiz_scope_chapter_read, 12, 5, 12),
            ).assertExists()
            compose.onNodeWithText(context.getString(R.string.book_quiz_pick_note_chapter, 8, 3)).assertExists()
        }

        compose.runOnIdle {
            state = BookQuizStates.unavailable(BookQuizUnavailable.NOTHING_READ, RemoteModelAccess.READY)
            subject = BookQuizSubject.Chapter(BookQuizGroupLabel.UntitledStart)
        }
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.book_quiz_title_chapter_untitled)).assertExists()
        withClue("«ningún trozo de este libro» sería falso con otros capítulos leídos") {
            compose.onNodeWithText(context.getString(R.string.book_quiz_unavailable_nothing_read_chapter))
                .assertExists()
            compose.onAllNodesWithText(context.getString(R.string.book_quiz_unavailable_nothing_read))
                .fetchSemanticsNodes().shouldBeEmpty()
        }
    }

    @Test
    fun enElDeUnCapituloSoloCambianLosMotivosQueHablanDeLoLeido() {
        BookQuizUnavailable.entries.forEach { reason ->
            RemoteModelAccess.entries.forEach { access ->
                val chapter = unavailableRes(reason, access, chapter = true)
                val book = unavailableRes(reason, access)
                when (reason) {
                    BookQuizUnavailable.NOTHING_READ ->
                        chapter shouldBe R.string.book_quiz_unavailable_nothing_read_chapter
                    BookQuizUnavailable.NO_QUESTIONS -> chapter shouldBe R.string.book_quiz_unavailable_none_chapter
                    else -> withClue("$reason habla del texto, de su cola o de Ajustes") { chapter shouldBe book }
                }
            }
        }
    }

    private companion object {
        /** El comienzo del botón de empezar, en español: las capturas y esta prueba corren en `es-rES`. */
        const val START = "Empezar con"
    }
}
