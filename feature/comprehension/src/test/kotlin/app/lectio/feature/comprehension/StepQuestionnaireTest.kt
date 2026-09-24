package app.lectio.feature.comprehension

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.StepSkipReason
import app.lectio.core.model.StepStatus
import app.lectio.domain.StoredQuestionSet
import app.lectio.feature.comprehension.StepFixtures.IMMEDIATE
import app.lectio.feature.comprehension.StepFixtures.READING
import app.lectio.feature.comprehension.StepFixtures.READ_AT
import app.lectio.feature.comprehension.StepFixtures.RETENTION
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * El cuestionario sobre un paso `TEST` (docs/fase-6-diseno.md §3.4, docs/06 §7), con los casos de uso de
 * verdad —`PrepareStepQuestions` y `ScoreStepQuestions`— sobre los pasos en memoria: las inmediatas de un
 * paso del par, que se enseñan en recuento; la retención, que dice su retraso real y no toca la lectura;
 * «sin medir» con su motivo; un paso ya puntuado al volver; y el fallo, que se dice. Sin `stepIndex`, el
 * cuestionario libre de siempre, que no toca nada de los pasos.
 *
 * Con Robolectric porque el fallo va al registro (`android.util.Log`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class StepQuestionnaireTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        ShadowLog.clear()
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun lasInmediatasDeUnPasoDelParSeGuardanConElPasoYSeEnseñanEnRecuento() = runTest(dispatcher) {
        val sessions =
            StepSessions(steps = listOf(StepFixtures.reading(), StepFixtures.immediate(), StepFixtures.retention()))
        val clock = MovableClock(READ_AT.plusSeconds(30))
        val vm = viewModel(sessions, clock, stepIndex = IMMEDIATE)
        advanceUntilIdle()

        val answering = vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Answering>()
        answering.questions.map { it.id } shouldBe listOf("set-1#0", "set-1#2", "set-1#4", "set-1#6")
        answering.step.shouldNotBeNull().let {
            it.retention shouldBe false
            it.paired shouldBe true
        }

        // acierta la 0 y la 4, falla la 2; la trampa, bien
        answer(vm, 0, 1, 0, 0)
        advanceUntilIdle()

        val reviewed = vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Reviewed>()
        reviewed.tally shouldBe Tally(correct = 2, scoring = 3)
        withClue("tres ítems no son una medida por sí solos: se enseñan en recuento (G51)") {
            reviewed.tally.shouldNotBeNull().measuresAlone shouldBe false
        }
        reviewed.result.shouldNotBeNull().achievedWpm shouldBe (300.0 plusOrMinus 0.001)
        reviewed.items.first().evidence shouldBe StepFixtures.CONTENT.substring(0, 40).trim()
        reviewed.trapFailed shouldBe false

        sessions.steps.getValue(IMMEDIATE).status shouldBe StepStatus.DONE
        withClue("la comprensión se escribe en la lectura, con las respuestas colgando de ella") {
            sessions.steps.getValue(READING).comprehension.shouldNotBeNull()
            sessions.answers shouldHaveSize 4
            sessions.answers.map { it.stepIndex }.toSet() shouldBe setOf(READING)
            sessions.answers.map { it.delayBucket }.toSet() shouldBe setOf(DelayBucket.IMMEDIATE)
        }
    }

    @Test
    fun laEvidenciaSaleDelTrozoQueSeLeyóYNoDelTextoEntero() = runTest(dispatcher) {
        // El defecto D1 del emulador: con un trozo que no es el primero, la evidencia se recortaba
        // sobre el documento y citaba el preámbulo, que en ese paso no se había leído. Los offsets de
        // una pregunta son del cuerpo del trozo (GeneratedQuestion.sourceCharStart).
        val sessions = StepSessions(
            steps = listOf(StepFixtures.reading(segmentId = "k2"), StepFixtures.immediate()),
        )
        val texts = StepTexts(document = StepFixtures.DOCUMENT, segments = listOf(StepFixtures.SECOND_CHUNK))
        val vm = viewModel(sessions, MovableClock(READ_AT.plusSeconds(30)), stepIndex = IMMEDIATE, texts = texts)
        advanceUntilIdle()

        answer(vm, 0, 1, 0, 0)
        advanceUntilIdle()

        val reviewed = vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Reviewed>()
        val evidence = reviewed.items.first().evidence.shouldNotBeNull()
        withClue("el tramo 0..40 es del cuerpo del trozo, así que cita lo que se leyó") {
            evidence shouldBe StepFixtures.CONTENT.substring(0, 40).trim()
        }
        withClue("y no puede caer en el preámbulo, que es de otro trozo") {
            StepFixtures.PREAMBLE shouldNotContain evidence
        }
    }

    @Test
    fun laRetenciónDiceSuRetrasoRealYNoTocaLaComprensiónDeLaLectura() = runTest(dispatcher) {
        val sessions = StepSessions(steps = listOf(StepFixtures.reading(), StepFixtures.retention()))
        // trece minutos y cuarenta segundos después de la lectura: «hace 13 minutos», no «10»
        val clock = MovableClock(READ_AT.plus(Duration.ofMinutes(13).plusSeconds(40)))
        val vm = viewModel(sessions, clock, stepIndex = RETENTION)
        advanceUntilIdle()

        val answering = vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Answering>()
        answering.questions.map { it.id } shouldBe listOf("set-1#1", "set-1#3", "set-1#5")
        answering.step shouldBe StepContext(retention = true, delayMinutes = 13, paired = true)
        withClue("llegar a la retención la da por empezada") {
            sessions.steps.getValue(RETENTION).startedAt shouldBe clock.now
        }

        clock.now = clock.now.plusSeconds(30)
        answer(vm, 0, 0, 2)
        advanceUntilIdle()

        val reviewed = vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Reviewed>()
        withClue("una retención no enseña ningún WPM: el de la lectura ya salió con su comprensión inmediata") {
            reviewed.result.shouldBeNull()
        }
        reviewed.tally shouldBe Tally(correct = 2, scoring = 3)
        reviewed.step shouldBe StepContext(retention = true, delayMinutes = 14, paired = true)
        sessions.steps.getValue(RETENTION).status shouldBe StepStatus.DONE
        sessions.steps.getValue(READING).comprehension.shouldBeNull()
        sessions.answers.map { it.delayBucket }.toSet() shouldBe setOf(DelayBucket.MIN_10)
        sessions.answers.map { it.stepIndex }.toSet() shouldBe setOf(READING)
    }

    @Test
    fun unaLecturaQueNoLlegóAlFinalDejaElPasoSinMedirConSuMotivoYSigue() = runTest(dispatcher) {
        val sessions = StepSessions(
            steps = listOf(
                StepFixtures.reading(completed = false),
                StepFixtures.immediate(prepared = false),
                StepFixtures.retention(prepared = false),
            ),
        )
        val vm = viewModel(sessions, MovableClock(READ_AT.plusSeconds(5)), stepIndex = IMMEDIATE)
        advanceUntilIdle()

        val unmeasured = vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Unmeasured>()
        unmeasured.reason shouldBe UnmeasuredReason.BLOCK_INCOMPLETE
        unmeasured.step.shouldNotBeNull()
        withClue("el WPM de la lectura sale con «sin medir» al lado (regla 2)") {
            unmeasured.result.shouldNotBeNull().comprehension.shouldBeNull()
            unmeasured.result.shouldNotBeNull().achievedWpm shouldBe (300.0 plusOrMinus 0.001)
        }
        sessions.steps.getValue(IMMEDIATE).skipReason shouldBe StepSkipReason.SOURCE_NOT_DONE
        withClue("su retención se salta con él: no hay de qué preguntar") {
            sessions.steps.getValue(RETENTION).status shouldBe StepStatus.SKIPPED
        }
        withClue("y se dice aquí: el anfitrión no llega nunca a un paso saltado") {
            unmeasured.step.shouldNotBeNull().retentionUnmeasured shouldBe UnmeasuredReason.BLOCK_INCOMPLETE
        }
    }

    @Test
    fun siAlRepartirNoQuedaronDosParaLaRetenciónLasInmediatasLoDicen() = runTest(dispatcher) {
        // un trozo que dio cuatro ítems: 3 + 1, y la retención queda saltada en la misma escritura. Se abre
        // el paso 4, que es el que ofrece el anfitrión; al 10 no llega nunca
        val four = StepFixtures.SET.copy(
            questions = StepFixtures.SET.questions.filter { it.orderIndex in 0..3 || it.isTrap },
        )
        val sessions = StepSessions(
            steps = listOf(
                StepFixtures.reading(),
                StepFixtures.immediate(prepared = false),
                StepFixtures.retention(prepared = false),
            ),
        )
        val vm = viewModel(sessions, MovableClock(READ_AT.plusSeconds(30)), stepIndex = IMMEDIATE, set = four)
        advanceUntilIdle()

        sessions.steps.getValue(RETENTION).skipReason shouldBe StepSkipReason.NOT_ENOUGH_ITEMS
        val answering = vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Answering>()
        answering.step.shouldNotBeNull().retentionUnmeasured shouldBe UnmeasuredReason.NOT_ENOUGH_ITEMS

        answer(vm, *IntArray(answering.total))
        advanceUntilIdle()
        val reviewed = vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Reviewed>()
        withClue("la corrección, que es lo último que se ve de esta lectura, lo sigue diciendo") {
            reviewed.step.shouldNotBeNull().retentionUnmeasured shouldBe UnmeasuredReason.NOT_ENOUGH_ITEMS
        }
    }

    @Test
    fun conSuRetenciónPreparadaLasInmediatasNoDicenNada() = runTest(dispatcher) {
        val sessions =
            StepSessions(steps = listOf(StepFixtures.reading(), StepFixtures.immediate(), StepFixtures.retention()))
        val vm = viewModel(sessions, MovableClock(READ_AT.plusSeconds(30)), stepIndex = IMMEDIATE)
        advanceUntilIdle()

        vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Answering>().step.shouldNotBeNull()
            .retentionUnmeasured.shouldBeNull()
    }

    @Test
    fun unaRetenciónSinPreguntasSuficientesDiceQueNoMideYNoEnseñaWpm() = runTest(dispatcher) {
        val skipped = StepFixtures.retention(prepared = false).copy(
            status = StepStatus.SKIPPED,
            skipReason = StepSkipReason.NOT_ENOUGH_ITEMS,
        )
        val sessions = StepSessions(steps = listOf(StepFixtures.reading(), skipped))
        val vm = viewModel(sessions, MovableClock(READ_AT.plus(Duration.ofMinutes(11))), stepIndex = RETENTION)
        advanceUntilIdle()

        val unmeasured = vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Unmeasured>()
        unmeasured.reason shouldBe UnmeasuredReason.NOT_ENOUGH_ITEMS
        unmeasured.result.shouldBeNull()
        unmeasured.step.shouldNotBeNull().retention shouldBe true
    }

    @Test
    fun unPasoYaPuntuadoEnseñaSuCorrecciónSinVolverAEscribir() = runTest(dispatcher) {
        val sessions = StepSessions(steps = listOf(StepFixtures.reading(), StepFixtures.immediate()))
        val first = viewModel(sessions, MovableClock(READ_AT.plusSeconds(30)), stepIndex = IMMEDIATE)
        advanceUntilIdle()
        answer(first, 0, 0, 0, 0)
        advanceUntilIdle()
        val saved = sessions.answers.toList()

        // el proceso murió en la corrección: el cuestionario se restaura sobre el paso ya hecho
        val again = viewModel(sessions, MovableClock(READ_AT.plusSeconds(90)), stepIndex = IMMEDIATE)
        advanceUntilIdle()

        val reviewed = again.state.value.shouldBeInstanceOf<ComprehensionUiState.Reviewed>()
        reviewed.tally shouldBe Tally(correct = 3, scoring = 3)
        reviewed.items.map { it.selectedIndex } shouldBe listOf(0, 0, 0, 0)
        sessions.answers shouldBe saved
    }

    @Test
    fun unFalloAlPrepararSeDiceYVaAlRegistro() = runTest(dispatcher) {
        val sessions = StepSessions(session = null, steps = listOf(StepFixtures.reading(), StepFixtures.immediate()))
        val vm = viewModel(sessions, MovableClock(READ_AT), stepIndex = IMMEDIATE)
        advanceUntilIdle()

        vm.state.value shouldBe ComprehensionUiState.Failed(StepFailure.PREPARE)
        ShadowLog.getLogsForTag("Lectio").single { it.type == Log.WARN }.throwable.shouldNotBeNull()
    }

    @Test
    fun siNoSePuedenGuardarLasRespuestasSeDiceQueNoSeGuardaronYElPasoSiguePendiente() = runTest(dispatcher) {
        val sessions =
            StepSessions(steps = listOf(StepFixtures.reading(), StepFixtures.immediate()), failWrites = true)
        val vm = viewModel(sessions, MovableClock(READ_AT.plusSeconds(30)), stepIndex = IMMEDIATE)
        advanceUntilIdle()

        answer(vm, 0, 0, 0, 0)
        advanceUntilIdle()

        withClue("lo que falló es guardar, no preparar: las preguntas se enseñaron") {
            vm.state.value shouldBe ComprehensionUiState.Failed(StepFailure.SAVE)
        }
        sessions.steps.getValue(IMMEDIATE).status shouldBe StepStatus.PENDING
        sessions.answers shouldBe emptyList()
    }

    @Test
    fun unFalloTrasGuardarNoEscondeLaCorrecciónYaGuardada() = runTest(dispatcher) {
        // guardado, el paso está hecho y el anfitrión seguirá con el siguiente: no habría otra ocasión de verla
        val sessions = StepSessions(steps = listOf(StepFixtures.reading(), StepFixtures.immediate()))
        val texts = StepTexts(brokenContent = true)
        val vm = viewModel(sessions, MovableClock(READ_AT.plusSeconds(30)), stepIndex = IMMEDIATE, texts = texts)
        advanceUntilIdle()

        answer(vm, 0, 1, 0, 0)
        advanceUntilIdle()

        val reviewed = vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Reviewed>()
        reviewed.tally shouldBe Tally(correct = 2, scoring = 3)
        withClue("sin el texto, sin evidencia") { reviewed.items.map { it.evidence }.toSet() shouldBe setOf(null) }
        sessions.steps.getValue(IMMEDIATE).status shouldBe StepStatus.DONE
        ShadowLog.getLogsForTag("Lectio").single { it.type == Log.WARN }.throwable.shouldNotBeNull()
    }

    @Test
    fun sinPasoEsElCuestionarioLibreYNoTocaLosPasos() = runTest(dispatcher) {
        // una sesión de un texto sin terminar: «bloque incompleto», como siempre
        val sessions = StepSessions(
            session = StepFixtures.session().copy(textId = "t1", segmentId = "k1", achievedWpm = 250.0),
            steps = emptyList(),
        )
        val vm = viewModel(sessions, MovableClock(READ_AT), stepIndex = null)
        advanceUntilIdle()

        vm.stepIndex.shouldBeNull()
        val unmeasured = vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Unmeasured>()
        unmeasured.reason shouldBe UnmeasuredReason.BLOCK_INCOMPLETE
        unmeasured.step.shouldBeNull()
        unmeasured.result.shouldNotBeNull().achievedWpm shouldBe (250.0 plusOrMinus 0.001)
    }

    @Test
    fun enElCuestionarioLibreLaEvidenciaTambiénSaleDelTrozoQueSeLeyó() = runTest(dispatcher) {
        // La misma vía sin paso: una sesión de un texto terminada sobre el segundo trozo (D1 afecta a las dos)
        val sessions = StepSessions(
            session = StepFixtures.session()
                .copy(textId = "t1", segmentId = "k2", completed = true, achievedWpm = 250.0),
            steps = emptyList(),
        )
        val texts = StepTexts(document = StepFixtures.DOCUMENT, segments = listOf(StepFixtures.SECOND_CHUNK))
        val vm = viewModel(sessions, MovableClock(READ_AT), stepIndex = null, texts = texts)
        advanceUntilIdle()

        val answering = vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Answering>()
        answer(vm, *IntArray(answering.total))
        advanceUntilIdle()

        val reviewed = vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Reviewed>()
        val evidence = reviewed.items.first().evidence.shouldNotBeNull()
        evidence shouldBe StepFixtures.CONTENT.substring(0, 40).trim()
        withClue("y no puede caer en el preámbulo, que es de otro trozo") {
            StepFixtures.PREAMBLE shouldNotContain evidence
        }
    }

    @Test
    fun dosToquesEnCorregirNoGuardanDosVecesLasRespuestasDelCuestionarioLibre() = runTest(dispatcher) {
        // una sesión de un texto terminada: el cuestionario libre, que guarda las respuestas por su cuenta
        val sessions = StepSessions(
            session = StepFixtures.session()
                .copy(textId = "t1", segmentId = "k1", completed = true, achievedWpm = 250.0),
            steps = emptyList(),
        )
        val vm = viewModel(sessions, MovableClock(READ_AT), stepIndex = null)
        advanceUntilIdle()
        val answering = vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Answering>()
        repeat(answering.total - 1) { vm.onIntent(ComprehensionIntent.Next) }
        vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Answering>().isLast shouldBe true

        // el segundo toque llega antes de que acabe la primera corrección
        vm.onIntent(ComprehensionIntent.Next)
        vm.onIntent(ComprehensionIntent.Next)
        advanceUntilIdle()

        vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Reviewed>()
        withClue("una fila por pregunta: sin clave natural, guardarlas dos veces las contaría dos veces") {
            sessions.answers shouldHaveSize answering.total
        }
    }

    /** Responde las preguntas en orden con [options] y pulsa «Corregir» en la última. */
    private fun TestScope.answer(
        vm: ComprehensionViewModel,
        vararg options: Int,
    ) {
        options.forEach { option ->
            vm.onIntent(ComprehensionIntent.Select(option))
            vm.onIntent(ComprehensionIntent.Next)
            advanceUntilIdle()
        }
    }

    private fun viewModel(
        sessions: StepSessions,
        clock: MovableClock,
        stepIndex: Int?,
        texts: StepTexts = StepTexts(),
        set: StoredQuestionSet = StepFixtures.SET,
    ): ComprehensionViewModel = stepViewModel(sessions, clock, stepIndex, texts, set)
}
