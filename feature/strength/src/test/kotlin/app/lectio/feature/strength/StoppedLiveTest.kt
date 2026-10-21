package app.lectio.feature.strength

import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.StrengthExercise
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/**
 * «Sesión terminada» tras una sesión en vivo de verdad (contrato de la capa D, §4.3 y §6; G760): dice lo que se contó
 * —cuántas series y de qué—, que el registro es provisional, las preguntas del final, que se contestan una a una por la
 * sesión en vivo que sigue preguntando, y que al salir lo que no se contestó queda «sin confirmar». Sin análisis en
 * vivo, «sin analizar» y ninguna pregunta.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StoppedLiveTest : StringSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    "lo contado en vivo y las preguntas del final, una a una, por la sesión en vivo" {
        val (world, vm) = stoppedWithDoubt()

        val ready = vm.uiState.awaitValue { it.content is StoppedContent.Ready }.content as StoppedContent.Ready
        ready.live.analyzed shouldBe true
        ready.live.sets shouldBe 1
        ready.live.exercises shouldContainExactly listOf(StrengthExercise.SQUAT)
        ready.live.definitive shouldBe false
        ready.live.pending shouldBe 1

        vm.onIntent(StoppedIntent.AnswerNow)
        val question = vm.uiState.value.question.shouldNotBeNull()
        question.kind shouldBe DoubtKind.REPS
        withClue("una del final no dice «pregunta k de N»") { question.ordinal.shouldBeNull() }
        vm.uiState.value.remaining shouldBe 1
        vm.onIntent(StoppedIntent.Ask(QuestionIntent.Shown(question.doubtId)))
        vm.onIntent(StoppedIntent.Ask(QuestionIntent.Answer("2", question.target)))

        vm.uiState.value.question.shouldBeNull()
        (vm.uiState.value.content as StoppedContent.Ready).live.pending shouldBe 0
        val doubt = world.liveStore.allDoubts().single()
        doubt.moment shouldBe DoubtMoment.END
        doubt.outcome shouldBe DoubtOutcome.CONFIRMED
        doubt.askedAt.shouldNotBeNull()
    }

    "«Otra» al terminar: el selector de reps y lo elegido" {
        val (world, vm) = stoppedWithDoubt()
        vm.uiState.awaitValue { it.content is StoppedContent.Ready }

        vm.onIntent(StoppedIntent.AnswerNow)
        vm.onIntent(StoppedIntent.Ask(QuestionIntent.Other))
        vm.onIntent(StoppedIntent.Ask(QuestionIntent.Step(-1)))
        val question = vm.uiState.value.question.shouldNotBeNull()
        question.picker shouldBe Picker.Reps(1)
        vm.onIntent(StoppedIntent.Ask(QuestionIntent.Answer("1", question.target)))

        world.liveStore.allDoubts().single().outcome shouldBe DoubtOutcome.CORRECTED
    }

    "al salir, lo que no se contestó pasa a «sin confirmar», y la sesión en vivo deja de preguntar" {
        val (world, vm) = stoppedWithDoubt()
        vm.uiState.awaitValue { it.content is StoppedContent.Ready }

        vm.onIntent(StoppedIntent.BackToStrength)

        world.liveStore.allDoubts().single().outcome shouldBe DoubtOutcome.UNANSWERED
        world.host.lastStopped.value.shouldBeNull()
    }

    "sin análisis en vivo: «sin analizar» y ninguna pregunta" {
        val world = StrengthWorld(pairing = null)
        val recording = world.host.start(DEVICE)
        world.camera.firstFrame()
        world.host.stop(recording)
        world.host.ending(recording.sessionId).awaitValue { it != null }
        val vm = world.stoppedViewModel()

        vm.bind(recording.sessionId)

        val ready = vm.uiState.awaitValue { it.content is StoppedContent.Ready }.content
            .shouldBeInstanceOf<StoppedContent.Ready>()
        ready.live.analyzed shouldBe false
        ready.live.pending shouldBe 0
    }
})

/**
 * Una sesión con una serie de dos sentadillas y 80 kg leídos, la segunda rep dudosa, que se para con la serie abierta:
 * su duda de las reps va al final. Con el PC sin responder, para que «Sesión terminada» no suba nada.
 */
private suspend fun stoppedWithDoubt(): Pair<StrengthWorld, StoppedViewModel> {
    val (world, sessionId) = stoppedWithDoubtSession()
    val vm = world.stoppedViewModel()
    vm.bind(sessionId)
    return world to vm
}

/** La sesión de [stoppedWithDoubt], parada y sin pantalla que la enseñe todavía: la tableta y su id. */
internal suspend fun stoppedWithDoubtSession(): Pair<StrengthWorld, String> {
    val world = StrengthWorld()
    val channel = world.liveChannel()
    val recording = world.host.start(DEVICE)
    world.camera.firstFrame()
    world.link.reachable = false
    channel.emit(ANALYZER)
    channel.emit(load(3 * SECOND))
    channel.emit(rep(4 * SECOND))
    channel.emit(rep(7 * SECOND, confidence = 0.55))
    world.host.stop(recording)
    world.host.ending(recording.sessionId).awaitValue { it != null }
    return world to recording.sessionId
}
