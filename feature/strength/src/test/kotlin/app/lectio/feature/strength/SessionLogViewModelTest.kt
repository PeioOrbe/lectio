package app.lectio.feature.strength

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.FieldOrigin
import app.lectio.domain.strength.ClipDownload
import app.lectio.engine.strength.DoubtValue
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/**
 * El registro de una sesión (capa E, G768) con los casos de uso de verdad ([StrengthWorld]), en lo que no se ve en una
 * captura: «Ver clip» de uno en uno y **el clip borrado de la tableta** al cerrarlo y al salir con él abierto —los
 * clips viven en el PC—, cada resultado por lo que es, y «Corregir esta serie», que escribe la corrección y el registro
 * la enseña al volver a emitir.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionLogViewModelTest : StringSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    "«Ver clip» se pide de uno en uno, y el clip se borra de la tableta al cerrarlo" {
        val world = worldWithLog()
        val clip = File.createTempFile("clip", ".mp4").apply { writeText("mp4") }
        val gate = CompletableDeferred<Unit>()
        world.link.downloadAnswer = ClipDownload.Saved(clip)
        world.link.downloadGate = gate
        val vm = world.sessionLogViewModel()
        vm.bind(SESSION)
        vm.uiState.awaitValue { it.content is LogContent.Ready }

        vm.onIntent(LogIntent.ShowClip(SET))
        vm.onIntent(LogIntent.ShowClip(SET))
        withClue("mientras se descarga, un segundo toque no pide otro") {
            world.link.clipDownloads.size shouldBe 1
            vm.uiState.value.clip shouldBe ClipState.Fetching(SET)
        }
        gate.complete(Unit)
        vm.uiState.awaitValue {
            it.clip is ClipState.Showing
        }.clip.shouldBeInstanceOf<ClipState.Showing>().file shouldBe
            clip

        vm.onIntent(LogIntent.CloseClip)
        vm.uiState.value.clip shouldBe ClipState.Idle
        withClue("el clip no vive en la tableta: se borra al cerrarlo") { clip.exists() shouldBe false }
    }

    "salir con el clip abierto también lo borra" {
        val world = worldWithLog()
        val clip = File.createTempFile("clip", ".mp4").apply { writeText("mp4") }
        world.link.downloadAnswer = ClipDownload.Saved(clip)
        val store = ViewModelStore()
        val vm = ViewModelProvider(store, viewModelFactory { initializer { world.sessionLogViewModel() } })[
            SessionLogViewModel::class.java,
        ]
        vm.bind(SESSION)
        vm.uiState.awaitValue { it.content is LogContent.Ready }
        vm.onIntent(LogIntent.ShowClip(SET))
        vm.uiState.awaitValue { it.clip is ClipState.Showing }

        store.clear()

        clip.exists() shouldBe false
    }

    "cada resultado de «Ver clip» se dice por lo que es: sin PC, que no responde, y no que no hay clip" {
        val world = worldWithLog()
        world.link.reachable = false
        val vm = world.sessionLogViewModel()
        vm.bind(SESSION)
        vm.uiState.awaitValue { it.content is LogContent.Ready }

        vm.onIntent(LogIntent.ShowClip(SET))

        vm.uiState.awaitValue { it.clip is ClipState.Problem }.clip shouldBe
            ClipState.Problem(SET, ClipProblem.PC_UNREACHABLE)
    }

    "«Corregir esta serie» escribe la corrección, se cierra, y el registro la enseña al volver a emitir" {
        val world = worldWithLog()
        val vm = world.sessionLogViewModel()
        vm.bind(SESSION)
        vm.uiState.awaitValue { it.content is LogContent.Ready }

        vm.onIntent(LogIntent.Correct(SET))
        vm.onIntent(LogIntent.Ask(QuestionIntent.Choose(DoubtKind.REPS)))
        vm.uiState.value.question?.kind shouldBe DoubtKind.REPS
        withClue("una respuesta a otra cosa de la serie —la carga, de antes de «Volver»— no corrige las reps (L6-1)") {
            vm.onIntent(LogIntent.Ask(QuestionIntent.Answer("90", AnswerTarget.Correction(SET, DoubtKind.LOAD))))
            vm.uiState.value.question?.kind shouldBe DoubtKind.REPS
            world.liveStore.allDoubts().shouldBeEmpty()
        }
        vm.onIntent(LogIntent.Ask(QuestionIntent.Answer("4", AnswerTarget.Correction(SET, DoubtKind.REPS))))

        val state = vm.uiState.awaitValue { now ->
            val ready = now.content as? LogContent.Ready
            now.question == null && ready?.view?.groups?.first()?.sets?.first()?.result == SetResult.Load(100.0, 4)
        }
        val origins = (state.content as LogContent.Ready).view.groups.first().sets.first().origins
        withClue("corregida después de grabar, en el registro, con lo que había y lo que quedó: $origins") {
            origins.first() shouldBe OriginLine.Answered(
                kind = DoubtKind.REPS,
                corrected = true,
                moment = AnswerMoment.LOG,
                detected = DoubtValue.Reps(5),
                answer = DoubtValue.Reps(4),
            )
        }
        world.liveStore.setsNow(SESSION).first().repCountOrigin shouldBe FieldOrigin.CORRECTED
    }
})

private const val SESSION = "registro"
private const val SET = "registro-0"

/** Una tableta con la sesión definitiva [SESSION]: una serie de sentadilla con 100 kg × 5 y su clip en el PC. */
private fun worldWithLog(): StrengthWorld {
    val world = StrengthWorld()
    world.sessions.put(logSession())
    world.liveStore.seed(
        setRecord(id = SET, orderIndex = 0, loadKg = 100.0).copy(
            sessionId = SESSION,
            clipName = "20261014_180200-serie-01.mp4",
            clipSha256 = "sha-$SET",
        ),
    )
    return world
}
