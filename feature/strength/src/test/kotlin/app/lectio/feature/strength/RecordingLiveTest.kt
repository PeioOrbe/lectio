package app.lectio.feature.strength

import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.StrengthExercise
import app.lectio.domain.strength.PcEvent
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/**
 * «Grabando» con una sesión en vivo de verdad (contrato de la capa D, §6; G760): un PC de pega que analiza manda sus
 * reps, sus lecturas y su `progress` por el directo, y la pantalla pinta lo que dice la sesión en vivo —sin análisis,
 * esperando, en serie, en el descanso con el descanso corriendo— y contesta por ella las dudas y las correcciones.
 * Y el anfitrión del proceso pita, sin ráfagas.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RecordingLiveTest : StringSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    "sin análisis, esperando, en serie con la carga leída, y el descanso corriendo desde el fin de la serie" {
        val live = LiveWorld()
        val vm = live.screen()

        vm.uiState.value.panel shouldBe LivePanel.NoCount(pcConnected = true)
        live.channel.emit(ANALYZER)
        vm.uiState.value.panel shouldBe LivePanel.Waiting
        live.channel.emit(load(3 * SECOND))
        live.channel.emit(rep(4 * SECOND))
        live.channel.emit(rep(7 * SECOND))
        vm.uiState.value.panel shouldBe LivePanel.InSet(
            number = 1,
            exercise = ExerciseView(StrengthExercise.SQUAT, unconfirmed = false),
            reps = 2,
            load = LoadView.Read(80.0),
        )

        live.channel.emit(PcEvent.Progress(LAST_END + PAUSE))
        live.video(30 * SECOND)

        val rest = vm.uiState.value.panel.shouldBeInstanceOf<LivePanel.Rest>()
        withClue("el descanso, con el reloj de la grabación desde el fin de la última rep") {
            rest.restMicros shouldBe 30 * SECOND - LAST_END
        }
        rest.set.reps shouldBe 2
        rest.set.load shouldBe LoadView.Read(80.0)
        rest.pauseMillis shouldBe CONFIG.setClosingPauseMillis
        rest.question.shouldBeNull()
    }

    "una duda del descanso se apunta como enseñada una vez, y «Otra» contesta lo elegido por la sesión en vivo" {
        val live = LiveWorld()
        val vm = live.screen()
        live.closedSet(lowConfidence = true)

        val question = vm.question().shouldBeInstanceOf<Question.Doubt>()
        question.kind shouldBe DoubtKind.REPS
        question.options.map { it.answer } shouldContainExactly listOf("1", "2", "3", null)
        vm.onIntent(RecordingIntent.Ask(QuestionIntent.Shown(question.doubtId)))
        val asked = live.world.liveStore.allDoubts().single().askedAt.shouldNotBeNull()
        vm.onIntent(RecordingIntent.Ask(QuestionIntent.Shown(question.doubtId)))
        live.world.liveStore.allDoubts().single().askedAt shouldBe asked

        vm.onIntent(RecordingIntent.Ask(QuestionIntent.Other))
        repeat(2) { vm.onIntent(RecordingIntent.Ask(QuestionIntent.Step(1))) }
        vm.question().shouldBeInstanceOf<Question.Doubt>().picker shouldBe Picker.Reps(4)
        vm.onIntent(RecordingIntent.Ask(QuestionIntent.Answer("4", question.target)))

        val doubt = live.world.liveStore.allDoubts().single()
        doubt.outcome shouldBe DoubtOutcome.CORRECTED
        doubt.answer shouldBe "4"
        val rest = vm.uiState.value.panel.shouldBeInstanceOf<LivePanel.Rest>()
        rest.question.shouldBeNull()
        rest.set.reps shouldBe 4
        rest.set.repsUnconfirmed shouldBe false
    }

    "«Corregir esta serie»: qué y el valor, por el dominio, y queda como una intervención del usuario" {
        val live = LiveWorld()
        val vm = live.screen()
        live.closedSet()

        vm.onIntent(RecordingIntent.CorrectSet)
        val choose = vm.question().shouldBeInstanceOf<Question.Correction>()
        choose.kind.shouldBeNull()
        choose.kinds shouldContainExactly listOf(DoubtKind.EXERCISE, DoubtKind.REPS, DoubtKind.LOAD)
        vm.onIntent(RecordingIntent.Ask(QuestionIntent.Choose(DoubtKind.LOAD)))
        val load = vm.question().shouldBeInstanceOf<Question.Correction>()
        load.picker.shouldBeInstanceOf<Picker.Loads>()
        vm.onIntent(RecordingIntent.Ask(QuestionIntent.Answer("90", load.target.shouldNotBeNull())))

        val doubt = live.world.liveStore.allDoubts().single()
        doubt.raisedBy shouldBe DoubtRaisedBy.USER
        doubt.outcome shouldBe DoubtOutcome.CORRECTED
        doubt.answer shouldBe "90"
        val rest = vm.uiState.value.panel.shouldBeInstanceOf<LivePanel.Rest>()
        rest.set.load shouldBe LoadView.Corrected(90.0)
        rest.question.shouldBeNull()
    }

    "una respuesta que iba a otra pregunta no contesta la que se enseña (L6-1)" {
        val live = LiveWorld()
        val vm = live.screen()
        live.closedSet(lowConfidence = true)
        val question = vm.question().shouldBeInstanceOf<Question.Doubt>()

        // el toque salió de la pregunta anterior y llega cuando ya se enseña esta
        vm.onIntent(RecordingIntent.Ask(QuestionIntent.Answer("2", AnswerTarget.Doubt("la-de-antes"))))

        withClue("no se contesta una pregunta que nadie ha leído") {
            live.world.liveStore.allDoubts().single().outcome shouldBe DoubtOutcome.PENDING
            vm.question() shouldBe question
        }
        vm.onIntent(RecordingIntent.Ask(QuestionIntent.Answer("2", question.target)))
        live.world.liveStore.allDoubts().single().outcome shouldBe DoubtOutcome.CONFIRMED
    }

    "la serie siguiente cierra lo que estaba abierto en el descanso" {
        val live = LiveWorld()
        val vm = live.screen()
        live.closedSet()
        vm.onIntent(RecordingIntent.CorrectSet)

        // con su lectura de los discos, para que la serie nueva no traiga ninguna duda de la carga
        live.channel.emit(load(30 * SECOND))
        live.channel.emit(rep(40 * SECOND))
        vm.uiState.value.panel.shouldBeInstanceOf<LivePanel.InSet>().number shouldBe 2
        live.channel.emit(PcEvent.Progress(40 * SECOND + REP_LENGTH + PAUSE))

        withClue("el descanso de la serie nueva no hereda la corrección de la anterior") {
            vm.question().shouldBeNull()
        }
    }

    "el anfitrión pita por cada rep y al cerrar la serie, y no pita lo que llega tarde" {
        val live = LiveWorld()
        live.channel.emit(ANALYZER)

        live.video(6_500_000)
        live.channel.emit(rep(4 * SECOND))
        live.video(9_500_000)
        live.channel.emit(rep(7 * SECOND))
        // una rep que acabó a los 12,4 s, con el vídeo en 16 s: ya es tarde, y no suena
        live.video(16 * SECOND)
        live.channel.emit(rep(10 * SECOND))
        live.video(12_400_000 + PAUSE + 100_000)
        live.channel.emit(PcEvent.Progress(12_400_000 + PAUSE))

        live.world.beeps.played shouldContainExactly listOf(Beep.REP, Beep.REP, Beep.SET_CLOSED)
    }
})

/** El fin de la segunda rep de [LiveWorld.closedSet], en micros del vídeo. */
private const val LAST_END = 7 * SECOND + REP_LENGTH

/**
 * Una grabación con un PC que analiza, ya con su primer fotograma: [video] pone el reloj de la grabación en un instante
 * del vídeo y deja correr el refresco de la pantalla.
 */
private class LiveWorld {
    val world = StrengthWorld()
    val channel = world.liveChannel()
    val recording = runBlocking { world.host.start(DEVICE) }
    private val anchor: Long

    init {
        world.camera.firstFrame()
        anchor = world.monotonic.now
    }

    fun screen(): RecordingViewModel = world.recordingViewModel().also { it.bind(recording.sessionId) }

    fun video(micros: Long) {
        world.monotonic.now = anchor + micros * NANOS_PER_MICRO
        world.timer.elapse(RecordingViewModel.TICK_MILLIS)
    }

    /** Dos sentadillas con 80 kg leídos, cerradas por su pausa; la segunda rep, dudosa si [lowConfidence]. */
    fun closedSet(lowConfidence: Boolean = false) {
        channel.emit(ANALYZER)
        channel.emit(load(3 * SECOND))
        channel.emit(rep(4 * SECOND))
        channel.emit(rep(7 * SECOND, confidence = if (lowConfidence) 0.55 else 0.95))
        channel.emit(PcEvent.Progress(LAST_END + PAUSE))
    }

    private companion object {
        const val NANOS_PER_MICRO = 1_000L
    }
}

private fun RecordingViewModel.question(): Question? = (uiState.value.panel as? LivePanel.Rest)?.question
