package app.lectio.feature.comprehension

import android.content.Context
import android.util.Log
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.StepStatus
import app.lectio.feature.comprehension.StepFixtures.IMMEDIATE
import app.lectio.feature.comprehension.StepFixtures.READING
import app.lectio.feature.comprehension.StepFixtures.READ_AT
import app.lectio.feature.comprehension.StepFixtures.RETENTION
import app.lectio.feature.comprehension.StepFixtures.SESSION
import io.kotest.assertions.withClue
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Duration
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * El cuestionario libre —el de una sesión de un texto, sin `stepIndex`— cuando se abre **otra vez** sobre la
 * misma sesión: tras la muerte del proceso, o con dos ViewModel a la vez. Antes volvía a preparar las mismas
 * preguntas, guardaba una segunda tanda de respuestas y sobrescribía la comprensión de la sesión con la de
 * unas preguntas que el lector ya conocía (docs/06 §6: se guarda todo una vez; docs/07 §5: la corrección se
 * enseña). Ahora enseña la corrección guardada, con **la cifra que guarda la sesión** (regla 2): si la sesión
 * no llegó a escribir su comprensión, «sin medir».
 *
 * Además, el libre dice sus fallos con frases propias (docs/07 §8), y el de un paso no deja responder un paso
 * de una sesión caducada (docs/10 §103): pasa a [ComprehensionUiState.Gone] y la ruta vuelve al anfitrión.
 *
 * Con Robolectric porque los fallos van al registro (`android.util.Log`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ComprehensionViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        ShadowLog.clear()
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun unCuestionarioNuevoSobreUnaSesiónYaCorregidaEnseñaSuCorrecciónSinEscribirNada() = runTest(dispatcher) {
        val sessions = freeSession()
        val texts = ownText()
        val first = stepViewModel(sessions, MovableClock(READ_AT), stepIndex = null, texts = texts)
        advanceUntilIdle()
        val chosen = answerAll(first) { if (it == 1) 1 else 0 }
        first.state.value.shouldBeInstanceOf<ComprehensionUiState.Reviewed>()
        val measured = sessions.session.shouldNotBeNull()
        val comprehension = measured.comprehension.shouldNotBeNull()
        val saved = sessions.answers.toList()

        // el proceso murió en la corrección: el cuestionario se restaura sobre la misma sesión
        val probes = StepProbes()
        val again = stepViewModel(sessions, MovableClock(READ_AT), stepIndex = null, texts = texts, probes = probes)
        advanceUntilIdle()

        val reviewed = again.state.value.shouldBeInstanceOf<ComprehensionUiState.Reviewed>()
        withClue("enseña lo que se respondió, no un cuestionario en blanco") {
            reviewed.items.map { it.selectedIndex } shouldBe chosen
        }
        withClue("la cifra es la que guarda la sesión, con su velocidad efectiva (docs/10 §123)") {
            val result = reviewed.result.shouldNotBeNull()
            result.comprehension.shouldNotBeNull().raw shouldBe (comprehension plusOrMinus 1e-12)
            result.effectiveWpm shouldBe measured.effectiveWpm
            result.achievedWpm shouldBe (250.0 plusOrMinus 0.001)
        }
        withClue("no escribe: ni la sesión ni otra tanda de respuestas") {
            sessions.session shouldBe measured
            sessions.answers shouldBe saved
        }
        withClue("y no vuelve a programar las sondas de una lectura que ya las pidió") {
            probes.saved.shouldBeEmpty()
            probes.queued.shouldBeEmpty()
        }
    }

    @Test
    fun dosCuestionariosAbiertosSobreLaMismaSesiónDejanLaPrimeraComprensiónYUnaSolaTanda() = runTest(dispatcher) {
        val sessions = freeSession()
        val first = stepViewModel(sessions, MovableClock(READ_AT), stepIndex = null)
        val second = stepViewModel(sessions, MovableClock(READ_AT), stepIndex = null)
        advanceUntilIdle()
        val total = first.state.value.shouldBeInstanceOf<ComprehensionUiState.Answering>().total
        second.state.value.shouldBeInstanceOf<ComprehensionUiState.Answering>()

        // el primero acierta todo; el segundo, que llega después, falla todo
        val chosen = answerAll(first) { 0 }
        val firstComprehension = sessions.session.shouldNotBeNull().comprehension.shouldNotBeNull()
        answerAll(second) { 1 }

        val reviewed = second.state.value.shouldBeInstanceOf<ComprehensionUiState.Reviewed>()
        withClue("el segundo enseña lo que quedó guardado, que es lo del primero") {
            reviewed.items.map { it.selectedIndex } shouldBe chosen
            reviewed.result.shouldNotBeNull().comprehension.shouldNotBeNull().raw shouldBe
                (firstComprehension plusOrMinus 1e-12)
        }
        withClue("la comprensión de la sesión es la primera, y hay una fila por pregunta (docs/06 §6)") {
            sessions.session.shouldNotBeNull().comprehension shouldBe firstComprehension
            sessions.answers shouldHaveSize total
        }
    }

    @Test
    fun siLaSesiónNoLlegóAEscribirSuComprensiónSeDiceQueNoSeGuardóYLuegoSinMedir() = runTest(dispatcher) {
        val sessions = freeSession().apply { failUpdates = true }
        val first = stepViewModel(sessions, MovableClock(READ_AT), stepIndex = null)
        advanceUntilIdle()
        val chosen = answerAll(first) { 0 }

        withClue("el fallo al escribir la sesión se dice con la frase del libre, sin llevarse el proceso") {
            first.state.value shouldBe ComprehensionUiState.Failed(StepFailure.SAVE, ofStep = false)
        }
        warnings().forAll { it.throwable.shouldNotBeNull() }
        sessions.session.shouldNotBeNull().comprehension.shouldBeNull()

        // las respuestas sí se guardaron: al volver se enseñan, con la cifra que tiene la sesión, que es ninguna
        sessions.failUpdates = false
        val again = stepViewModel(sessions, MovableClock(READ_AT), stepIndex = null)
        advanceUntilIdle()

        val reviewed = again.state.value.shouldBeInstanceOf<ComprehensionUiState.Reviewed>()
        reviewed.items.map { it.selectedIndex } shouldBe chosen
        withClue("regla 2: no se enseña una cifra que la sesión no tiene, ni su velocidad efectiva") {
            val result = reviewed.result.shouldNotBeNull()
            result.comprehension.shouldBeNull()
            result.effectiveWpm.shouldBeNull()
            result.achievedWpm shouldBe (250.0 plusOrMinus 0.001)
        }
        withClue("y no vuelve a preguntar ni a escribir") {
            sessions.answers shouldHaveSize chosen.size
            sessions.session.shouldNotBeNull().comprehension.shouldBeNull()
        }
    }

    @Test
    fun siElConjuntoDeLasRespuestasYaNoEstáNoVuelveAPreguntarYDiceSinMedir() = runTest(dispatcher) {
        val sessions = freeSession()
        sessions.answers += AnswerRecord(
            sessionId = SESSION,
            blockId = null,
            questionId = "otro-conjunto#0",
            selectedIndex = 0,
            isCorrect = true,
            responseMillis = 900,
            confidence = null,
            delayBucket = DelayBucket.IMMEDIATE,
        )
        val vm = stepViewModel(sessions, MovableClock(READ_AT), stepIndex = null)
        advanceUntilIdle()

        val reviewed = vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Reviewed>()
        reviewed.items.shouldBeEmpty()
        reviewed.result.shouldNotBeNull().comprehension.shouldBeNull()
        sessions.answers shouldHaveSize 1
    }

    @Test
    fun unFalloAlLeerLaCorrecciónGuardadaNoTocaLaMedidaYSeDiceSinNegarla() = runTest(dispatcher) {
        val sessions = freeSession()
        val first = stepViewModel(sessions, MovableClock(READ_AT), stepIndex = null)
        advanceUntilIdle()
        answerAll(first) { 0 }
        val measured = sessions.session.shouldNotBeNull()
        measured.comprehension.shouldNotBeNull()
        val saved = sessions.answers.toList()

        // al restaurarse, la consulta de las respuestas guardadas no llega
        sessions.failAnswerReads = true
        val again = stepViewModel(sessions, MovableClock(READ_AT), stepIndex = null)
        advanceUntilIdle()

        withClue("se dice con la frase de cargar del libre, que no afirma «sin medir» sin condición") {
            again.state.value shouldBe ComprehensionUiState.Failed(StepFailure.PREPARE, ofStep = false)
        }
        warnings().forAll { it.throwable.shouldNotBeNull() }
        withClue("la medida que ya estaba guardada no se toca, ni se vuelve a preguntar") {
            sessions.session shouldBe measured
            sessions.answers shouldBe saved
        }
    }

    @Test
    fun unFalloAlPrepararElCuestionarioLibreSeDiceConSuFraseYVaAlRegistro() = runTest(dispatcher) {
        val texts = StepTexts(brokenContent = true)
        val vm = stepViewModel(freeSession(), MovableClock(READ_AT), stepIndex = null, texts = texts)
        advanceUntilIdle()

        vm.state.value shouldBe ComprehensionUiState.Failed(StepFailure.PREPARE, ofStep = false)
        warnings().single().throwable.shouldNotBeNull()
    }

    @Test
    fun unaSesiónQueNoApareceNoDejaElCuestionarioLibreCargando() = runTest(dispatcher) {
        val sessions = StepSessions(session = null, steps = emptyList())
        val vm = stepViewModel(sessions, MovableClock(READ_AT), stepIndex = null)
        advanceUntilIdle()

        vm.state.value shouldBe ComprehensionUiState.Failed(StepFailure.PREPARE, ofStep = false)
    }

    @Test
    fun unPasoDeUnaSesiónCaducadaPasaAGoneSinPrepararNiEscribir() = runTest(dispatcher) {
        val sessions = StepSessions(
            steps = listOf(
                StepFixtures.reading(),
                StepFixtures.immediate(prepared = false),
                StepFixtures.retention(prepared = false),
            ),
        )
        // 31 minutos sin actividad desde el final de la lectura: la ventana de docs/10 §103 ya pasó
        val vm = stepViewModel(sessions, MovableClock(READ_AT.plus(Duration.ofMinutes(31))), stepIndex = IMMEDIATE)
        advanceUntilIdle()

        vm.state.value shouldBe ComprehensionUiState.Gone
        withClue("la sesión se cierra incompleta, como la habría cerrado el inicio") {
            val closed = sessions.session.shouldNotBeNull()
            closed.endedAt.shouldNotBeNull()
            closed.completed shouldBe false
        }
        withClue("no se preparan preguntas ni se escribe la comprensión del paso") {
            sessions.steps.getValue(IMMEDIATE) shouldBe StepFixtures.immediate(prepared = false)
            sessions.steps.getValue(RETENTION) shouldBe StepFixtures.retention(prepared = false)
            sessions.steps.getValue(READING).comprehension.shouldBeNull()
            sessions.answers.shouldBeEmpty()
        }
    }

    @Test
    fun conVeintinueveMinutosElPasoSeSigueRespondiendo() = runTest(dispatcher) {
        val sessions =
            StepSessions(steps = listOf(StepFixtures.reading(), StepFixtures.immediate(), StepFixtures.retention()))
        val vm = stepViewModel(sessions, MovableClock(READ_AT.plus(Duration.ofMinutes(29))), stepIndex = IMMEDIATE)
        advanceUntilIdle()

        vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Answering>()
        sessions.session.shouldNotBeNull().isOpen shouldBe true
    }

    @Test
    fun unPasoDeUnaSesiónYaCerradaPasaAGone() = runTest(dispatcher) {
        val sessions = StepSessions(
            session = StepFixtures.session().copy(endedAt = READ_AT.plusSeconds(10)),
            steps = listOf(StepFixtures.reading(), StepFixtures.immediate(prepared = false)),
        )
        val vm = stepViewModel(sessions, MovableClock(READ_AT.plusSeconds(30)), stepIndex = IMMEDIATE)
        advanceUntilIdle()

        vm.state.value shouldBe ComprehensionUiState.Gone
        sessions.steps.getValue(IMMEDIATE).status shouldBe StepStatus.PENDING
        sessions.steps.getValue(IMMEDIATE).questionSetId.shouldBeNull()
    }

    /** Un texto propio: el que gana sondas diferidas al corregirse (docs/06 §7). */
    private fun ownText() = StepTexts(record = PlanFixtures.text(StepFixtures.TEXT, "El aforo del Duero"))

    private fun warnings() = ShadowLog.getLogsForTag("Lectio").filter { it.type == Log.WARN }.also {
        it.shouldNotBeEmpty()
    }

    /**
     * Responde todas las preguntas en orden —en la de posición `i`, la opción `option(i)`— y pulsa «Corregir»
     * en la última. Devuelve lo elegido, en el orden de las preguntas.
     */
    private fun TestScope.answerAll(
        vm: ComprehensionViewModel,
        option: (Int) -> Int,
    ): List<Int> {
        val total = vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Answering>().total
        val chosen = List(total, option)
        chosen.forEach {
            vm.onIntent(ComprehensionIntent.Select(it))
            vm.onIntent(ComprehensionIntent.Next)
            advanceUntilIdle()
        }
        return chosen
    }
}

/**
 * La ruta del cuestionario con un paso que ya no está ([ComprehensionUiState.Gone]): vuelve sola al anfitrión
 * (`onStepDone`), que ve la sesión cerrada y va al inicio, y no a la fatiga.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ComprehensionGoneRouteTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun unPasoQueYaNoEstáVuelveAlAnfitriónSinQueNadieToqueNada() {
        val sessions = StepSessions(steps = listOf(StepFixtures.reading(), StepFixtures.immediate(prepared = false)))
        val vm = stepViewModel(sessions, MovableClock(READ_AT.plus(Duration.ofMinutes(31))), stepIndex = IMMEDIATE)
        val done = mutableListOf<String>()
        val stepDone = mutableListOf<String>()
        compose.setContent {
            ComprehensionRoute(
                onDone = { done += it },
                stepIndex = IMMEDIATE,
                onStepDone = { stepDone += it },
                viewModel = vm,
            )
        }
        compose.waitForIdle()
        // el estado llega y después la ruta reacciona: una segunda espera por si quedó un fotograma pendiente
        compose.waitForIdle()

        vm.state.value shouldBe ComprehensionUiState.Gone
        stepDone shouldBe listOf(SESSION)
        done shouldBe emptyList()
    }
}

/**
 * Los fallos del cuestionario libre tal como se pintan, recorridos desde el ViewModel: cada uno con su frase
 * del libre y el botón «Terminar», que va a la fatiga (`onDone`). Las frases del paso hablan de un paso pendiente
 * y de volver a una sesión que sigue, y en el libre no hay ninguna de las dos cosas (docs/07 §8).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ComprehensionFreeFailureRouteTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun siNoSePuedeGuardarLaCorrecciónSeDiceConLaFraseDelLibreYTerminarVaALaFatiga() {
        val sessions = freeSession().apply { failUpdates = true }
        val vm = stepViewModel(sessions, MovableClock(READ_AT), stepIndex = null)
        val exits = route(vm)

        compose.runOnIdle {
            val answering = vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Answering>()
            repeat(answering.total) {
                vm.onIntent(ComprehensionIntent.Select(0))
                vm.onIntent(ComprehensionIntent.Next)
            }
        }
        compose.waitForIdle()
        vm.state.value shouldBe ComprehensionUiState.Failed(StepFailure.SAVE, ofStep = false)

        compose.onNodeWithText(context.getString(R.string.comprehension_free_save_failed)).assertExists()
        compose.onNodeWithText(context.getString(R.string.comprehension_step_save_failed)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.comprehension_step_back)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.comprehension_done)).performClick()
        compose.waitForIdle()

        exits.done shouldBe listOf(SESSION)
        exits.stepDone shouldBe emptyList()
    }

    @Test
    fun siNoSePuedeCargarElCuestionarioSeDiceConLaFraseDelLibreYTerminarVaALaFatiga() {
        val vm = stepViewModel(
            freeSession(),
            MovableClock(READ_AT),
            stepIndex = null,
            texts = StepTexts(brokenContent = true),
        )
        val exits = route(vm)
        compose.waitForIdle()
        vm.state.value shouldBe ComprehensionUiState.Failed(StepFailure.PREPARE, ofStep = false)

        compose.onNodeWithText(context.getString(R.string.comprehension_free_failed)).assertExists()
        compose.onNodeWithText(context.getString(R.string.comprehension_step_failed)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.comprehension_step_back)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.comprehension_done)).performClick()
        compose.waitForIdle()

        exits.done shouldBe listOf(SESSION)
        exits.stepDone shouldBe emptyList()
    }

    /** Lo que la ruta pidió a la navegación al terminar. */
    private class Exits {
        val done = mutableListOf<String>()
        val stepDone = mutableListOf<String>()
    }

    private fun route(vm: ComprehensionViewModel): Exits {
        val exits = Exits()
        compose.setContent {
            ComprehensionRoute(
                onDone = { exits.done += it },
                onStepDone = { exits.stepDone += it },
                viewModel = vm,
            )
        }
        return exits
    }
}

/** Una sesión de un texto terminada sobre el trozo `k1`, a 250 WPM y leída hasta [READ_AT]. */
private fun freeSession() = StepSessions(
    session = StepFixtures.session().copy(
        textId = StepFixtures.TEXT,
        segmentId = "k1",
        completed = true,
        achievedWpm = 250.0,
        endedAt = READ_AT,
    ),
    steps = emptyList(),
)
