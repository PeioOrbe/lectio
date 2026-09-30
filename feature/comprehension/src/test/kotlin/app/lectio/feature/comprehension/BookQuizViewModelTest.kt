package app.lectio.feature.comprehension

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.domain.BookQuizUnavailable
import app.lectio.domain.RemoteModelAccess
import app.lectio.feature.comprehension.BookQuizFixtures.STORED
import app.lectio.feature.comprehension.BookQuizFixtures.TEXT
import io.kotest.assertions.withClue
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * El cuestionario del libro (fase 9) con los casos de uso de verdad sobre el libro de [BookQuizFixtures]:
 * retomar el empezado, esperar lo pendiente sin empezar sola, que lo que espera a Ajustes no se espere
 * (arreglo 14), entregar una sola vez con los grupos en el orden del libro, la evidencia sobre el cuerpo del
 * trozo sin recortar y los fallos, que se dicen y no se llevan el proceso.
 *
 * Con Robolectric porque los fallos van al registro (`android.util.Log`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class BookQuizViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        ShadowLog.clear()
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun conUnoEmpezadoDelMismoAlcanceEntraDirectoConLasMismasPreguntas() = runTest(dispatcher) {
        val rig = BookQuizRig()
        rig.quizzes.putQuestions(STORED)
        rig.read("k0", "k1")
        val (open, items) = BookQuizFixtures.openQuiz(chunksRead = 2, questionIds = listOf("q-k1", "q-k0"))
        rig.quizzes.create(open, items)

        val vm = rig.viewModel()
        advanceUntilIdle()

        val answering = vm.state.value.shouldBeInstanceOf<BookQuizUiState.Answering>()
        answering.resumed shouldBe true
        withClue("las mismas preguntas, en el mismo orden y con las opciones como se enseñaron") {
            answering.questions.map { it.id } shouldContainExactly listOf("q-k1", "q-k0")
            answering.questions.map { it.options } shouldBe items.map { it.options }
            answering.questions.map { it.correctIndex } shouldBe items.map { it.correctIndex }
        }
        answering.scope shouldBe BookQuizScope(bookFinished = false, chunksRead = 2, chunkCount = 4)
        withClue("retomar no crea otro") { rig.quizzes.openOf(TEXT).shouldNotBeNull().id shouldBe open.id }
    }

    @Test
    fun conLoPendienteEsperaSePoneAlDiaYSoloEmpiezaAlPedirlo() = runTest(dispatcher) {
        val rig = BookQuizRig()
        rig.quizzes.putQuestions(STORED)
        rig.read("k0")
        rig.pending(chunks = 2, chapters = 1)
        val vm = rig.viewModel()
        advanceUntilIdle()

        vm.state.value.shouldBeInstanceOf<BookQuizUiState.Waiting>().let {
            it.ready shouldBe 1
            it.quizSize shouldBe 1
            it.waitingForPc shouldBe true
            it.generation.chunksPending shouldBe 2
            it.generation.chaptersPending shouldBe 1
            it.scope shouldBe BookQuizScope(bookFinished = false, chunksRead = 1, chunkCount = 4)
        }
        withClue("esperar no crea nada") { rig.quizzes.openOf(TEXT).shouldBeNull() }

        rig.pending(chunks = 1, chapters = 1, reached = false)
        advanceUntilIdle()
        vm.state.value.shouldBeInstanceOf<BookQuizUiState.Waiting>().generation.let {
            it.chunksPending shouldBe 1
            it.lastAttemptReachedServer shouldBe false
        }

        // el PC termina: llega k1 leído y ya no queda nada pendiente
        rig.read("k1")
        rig.pending()
        advanceUntilIdle()
        withClue("sin nada pendiente sigue en la espera hasta que se pida: la pantalla no empieza sola (D15)") {
            vm.state.value.shouldBeInstanceOf<BookQuizUiState.Waiting>().let {
                it.waitingForPc shouldBe false
                it.ready shouldBe 3
                it.quizSize shouldBe 3
            }
            rig.quizzes.openOf(TEXT).shouldBeNull()
        }

        vm.onIntent(BookQuizIntent.Start)
        advanceUntilIdle()

        val answering = vm.state.value.shouldBeInstanceOf<BookQuizUiState.Answering>()
        answering.resumed shouldBe false
        answering.questions.map { it.id }.toSet() shouldBe setOf("q-k0", "q-k1", "q-c0")
        rig.quizzes.openOf(TEXT).shouldNotBeNull().chunksPending shouldBe 0
    }

    @Test
    fun loQueEsperaAAjustesNoSeEsperaNiSeLlamaEsperarATuPc() = runTest(dispatcher) {
        // sin preguntas y con cola que no se envía: «no disponible» por Ajustes, nunca «esperan a tu PC»
        val rig = BookQuizRig()
        rig.read("k0")
        rig.pending(chunks = 1, access = RemoteModelAccess.NOT_CONFIRMED)
        val vm = rig.viewModel()
        advanceUntilIdle()

        vm.state.value.shouldBeInstanceOf<BookQuizUiState.Unavailable>().let {
            it.reason shouldBe BookQuizUnavailable.NEEDS_SETTINGS
            it.generation.shouldNotBeNull().access shouldBe RemoteModelAccess.NOT_CONFIRMED
        }

        // llegan preguntas: la cola sigue sin enviarse, y lo que falta espera a Ajustes
        rig.quizzes.putQuestions(STORED)
        advanceUntilIdle()
        vm.state.value.shouldBeInstanceOf<BookQuizUiState.Waiting>().let {
            it.waitingForPc shouldBe false
            it.blockedBySettings shouldBe true
        }

        withClue("al entrar con preguntas listas y la cola esperando a Ajustes, se empieza con las listas") {
            val again = rig.viewModel()
            advanceUntilIdle()
            again.state.value.shouldBeInstanceOf<BookQuizUiState.Answering>()
        }
    }

    @Test
    fun cadaMotivoSinPreguntasSeDiceYEmpezarNoHaceNada() = runTest(dispatcher) {
        val rig = BookQuizRig(access = RemoteModelAccess.OFF)
        val vm = rig.viewModel()
        advanceUntilIdle()
        vm.state.value shouldBe BookQuizUiState.Unavailable(
            BookQuizUnavailable.NOTHING_READ,
            rig.generation.value,
        )

        rig.read("k0")
        advanceUntilIdle()
        vm.state.value.shouldBeInstanceOf<BookQuizUiState.Unavailable>().reason shouldBe BookQuizUnavailable.DISABLED

        vm.onIntent(BookQuizIntent.Start)
        advanceUntilIdle()
        withClue("sin nada que empezar, «Empezar» no crea nada") {
            vm.state.value.shouldBeInstanceOf<BookQuizUiState.Unavailable>()
            rig.quizzes.openOf(TEXT).shouldBeNull()
        }

        val missing = rig.viewModel(textId = "otro")
        advanceUntilIdle()
        missing.state.value shouldBe BookQuizUiState.Unavailable(BookQuizUnavailable.TEXT_MISSING, null)
    }

    @Test
    fun alEntregarAgrupaPorCapituloConElLibroAlFinalYUnDobleToqueNoCorrigeDosVeces() = runTest(dispatcher) {
        val rig = BookQuizRig()
        rig.quizzes.putQuestions(STORED)
        rig.read("k0", "k1", "k2", "k3")
        val vm = rig.viewModel()
        advanceUntilIdle()

        val answering = vm.state.value.shouldBeInstanceOf<BookQuizUiState.Answering>()
        withClue("sin nada pendiente y con preguntas, empieza sin pedir otro toque (D15)") {
            answering.total shouldBe 7
            answering.resumed shouldBe false
        }
        val dos = BookQuizGroupLabel.Chapter("Dos")
        // las de «Uno» y las del libro, bien; las de «Dos», mal, y la primera de «Dos», en blanco
        var blankLeft = false
        answering.questions.forEachIndexed { i, question ->
            val choice = when {
                answering.groups[i] == dos && !blankLeft -> null.also { blankLeft = true }
                answering.groups[i] == dos -> (question.correctIndex + 1) % question.options.size
                else -> question.correctIndex
            }
            choice?.let { vm.onIntent(BookQuizIntent.Select(it)) }
            if (i < answering.total - 1) vm.onIntent(BookQuizIntent.Next)
        }
        // la última, dos toques seguidos antes de que termine la primera entrega
        vm.onIntent(BookQuizIntent.Next)
        vm.onIntent(BookQuizIntent.Next)
        advanceUntilIdle()

        rig.quizzes.completeCalls shouldBe 1
        val reviewed = vm.state.value.shouldBeInstanceOf<BookQuizUiState.Reviewed>()
        reviewed.groups.map { it.label } shouldContainExactly listOf(
            BookQuizGroupLabel.Chapter("Uno"),
            dos,
            BookQuizGroupLabel.WholeBook,
        )
        reviewed.groups.map { it.correct to it.asked } shouldContainExactly listOf(3 to 3, 0 to 3, 1 to 1)
        reviewed.correct shouldBe 4
        reviewed.asked shouldBe 7
        reviewed.scope shouldBe BookQuizScope(bookFinished = true, chunksRead = 4, chunkCount = 4)
        withClue("la que se dejó en blanco no es acertada y se guarda sin opción") {
            reviewed.groups[1].items.single { it.selectedIndex == null }.isCorrect shouldBe false
        }
        rig.quizzes.openOf(TEXT).shouldBeNull()

        vm.onIntent(BookQuizIntent.Next)
        advanceUntilIdle()
        withClue("corregido, otro toque no hace nada") { rig.quizzes.completeCalls shouldBe 1 }
    }

    @Test
    fun laEvidenciaSaleDeSuTrozoSinRecortarYLasDeCapituloYLibroLlevanSuNota() = runTest(dispatcher) {
        val rig = BookQuizRig()
        rig.quizzes.putQuestions(STORED)
        rig.read("k0", "k1", "k2", "k3")
        val vm = rig.viewModel()
        advanceUntilIdle()

        val items = deliverBlank(vm).groups.flatMap { it.items }.associateBy { it.question.id }

        withClue("k1 empieza con tres espacios: los offsets valen sobre su cuerpo tal cual, no recortado") {
            items.getValue("q-k1").evidence shouldBe "El pozo se hunde"
        }
        items.getValue("q-k0").evidence shouldBe "Primer trozo"
        items.getValue("q-k2").evidence shouldBe "Tercer trozo"
        withClue("una idea principal no lleva evidencia aunque sea de un trozo (docs/06 §2.2)") {
            items.getValue("q-k3").evidence.shouldBeNull()
            items.getValue("q-k3").scopeNote.shouldBeNull()
        }
        listOf("q-k0", "q-k1", "q-k2").forAll { items.getValue(it).scopeNote.shouldBeNull() }
        listOf("q-c0", "q-c1").forAll {
            items.getValue(it).evidence.shouldBeNull()
            items.getValue(it).scopeNote shouldBe R.string.book_quiz_scope_item_chapter
        }
        items.getValue("q-b").evidence.shouldBeNull()
        items.getValue("q-b").scopeNote shouldBe R.string.book_quiz_scope_item_book
    }

    @Test
    fun siElTextoNoSeLeeLaCorreccionSaleIgualSinEvidencia() = runTest(dispatcher) {
        val rig = BookQuizRig()
        rig.quizzes.putQuestions(STORED)
        rig.read("k0", "k1")
        val vm = rig.viewModel()
        advanceUntilIdle()
        rig.texts.brokenContent = true

        val reviewed = deliverBlank(vm)

        reviewed.groups.flatMap { it.items }.forAll { it.evidence.shouldBeNull() }
        withClue("el cuestionario sí se entregó: lo que falló fue leer el trozo, no guardar") {
            rig.quizzes.openOf(TEXT).shouldBeNull()
        }
        warnings() shouldBe true
    }

    @Test
    fun unFalloAlEmpezarEsFailedPrepareYAlEntregarFailedSave() = runTest(dispatcher) {
        val rig = BookQuizRig()
        rig.quizzes.putQuestions(STORED)
        rig.read("k0")
        rig.quizzes.failCreate = true
        val first = rig.viewModel()
        advanceUntilIdle()

        first.state.value shouldBe BookQuizUiState.Failed(StepFailure.PREPARE)
        warnings() shouldBe true
        rig.quizzes.openOf(TEXT).shouldBeNull()

        ShadowLog.clear()
        rig.quizzes.failCreate = false
        rig.quizzes.failComplete = true
        val second = rig.viewModel()
        advanceUntilIdle()
        val answering = second.state.value.shouldBeInstanceOf<BookQuizUiState.Answering>()
        repeat(answering.total) { second.onIntent(BookQuizIntent.Next) }
        advanceUntilIdle()

        second.state.value shouldBe BookQuizUiState.Failed(StepFailure.SAVE)
        warnings() shouldBe true
        withClue("no se guardó nada: sigue sin entregar, y al volver con el mismo alcance se retoma") {
            rig.quizzes.openOf(TEXT).shouldNotBeNull()
        }
    }

    /** Pasa todas las preguntas sin responder, entrega y devuelve la corrección. */
    private fun TestScope.deliverBlank(vm: BookQuizViewModel): BookQuizUiState.Reviewed {
        val answering = vm.state.value.shouldBeInstanceOf<BookQuizUiState.Answering>()
        repeat(answering.total) { vm.onIntent(BookQuizIntent.Next) }
        advanceUntilIdle()
        return vm.state.value.shouldBeInstanceOf<BookQuizUiState.Reviewed>()
    }

    /** Algún aviso en el registro de la app. */
    private fun warnings(): Boolean = ShadowLog.getLogsForTag("Lectio").any { it.type == Log.WARN }
}
