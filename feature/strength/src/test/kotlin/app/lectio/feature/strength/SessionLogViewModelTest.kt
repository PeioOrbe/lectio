package app.lectio.feature.strength

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.StrengthDefinitions
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.domain.strength.ClipDownload
import app.lectio.engine.strength.DoubtValue
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/**
 * El registro de una sesión (capa E, G825) con los casos de uso de verdad ([StrengthWorld]), en lo que no se ve en una
 * captura: «Ver clip» de uno en uno y **el clip borrado de la tableta** al cerrarlo y al salir con él abierto —los
 * clips viven en el PC—, cada resultado por lo que es, y «Corregir esta serie», que escribe la corrección y el registro
 * la enseña al volver a emitir. Y, desde la capa C, las preguntas que quedan, que se contestan aquí.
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

    "una sesión del modo de prueba no enseña la cuenta del criterio 1 ni pide revisar sus cargas para comprobar nada" {
        withClue("con el detector de verdad, su carga leída es segura: la cuenta sale, y la tarjeta es la de siempre") {
            val real = worldWithLog().sessionLogViewModel()
            real.bind(SESSION)
            val shown = real.uiState.awaitValue { it.content is LogContent.Ready }
            shown.audit?.safe shouldBe 1
            shown.review?.replay shouldBe false
        }

        val vm = worldWithLog(analyzerId = "${StrengthDefinitions.REPLAY_ANALYZER_PREFIX}guion").sessionLogViewModel()
        vm.bind(SESSION)

        val state = vm.uiState.awaitValue { it.content is LogContent.Ready }
        withClue("sus cargas «seguras» salen de un guion, no del detector, y el criterio 1 no la cuenta") {
            state.audit shouldBe null
        }
        withClue("la tarjeta sigue, para corregirlas, y dice que es del modo de prueba") {
            state.review?.replay shouldBe true
        }
    }

    "las preguntas que quedan se contestan aquí, una a una, con lo que se enseña apuntado" {
        val world = worldWithLog()
        world.liveStore.insertDoubt(pendingReps())
        val vm = world.sessionLogViewModel()
        vm.bind(SESSION)
        vm.uiState.awaitValue { it.content is LogContent.Ready }.pending shouldBe 1
        vm.uiState.value.doubt shouldBe null

        vm.onIntent(LogIntent.AnswerPending)
        vm.uiState.value.doubt?.doubtId shouldBe PENDING
        vm.onIntent(LogIntent.Ask(QuestionIntent.Shown(PENDING)))
        withClue("enseñarla apunta cuándo se preguntó") {
            world.liveStore.allDoubts().single().askedAt shouldNotBe null
        }
        vm.onIntent(LogIntent.Ask(QuestionIntent.Answer("4", AnswerTarget.Doubt(PENDING))))

        vm.uiState.awaitValue { it.pending == 0 && it.doubt == null }
        val answered = world.liveStore.allDoubts().single()
        answered.outcome shouldBe DoubtOutcome.CORRECTED
        answered.answer shouldBe "4"
        withClue("la misma regla que en el descanso: la serie queda con las reps contestadas") {
            world.liveStore.setsNow(SESSION).first().repCount shouldBe 4
            world.liveStore.setsNow(SESSION).first().repCountOrigin shouldBe FieldOrigin.CORRECTED
        }
    }

    "«Reps» despliega las de una serie y vuelve a plegarlas: es estado de la pantalla, y no escribe nada" {
        val vm = worldWithLog().sessionLogViewModel()
        vm.bind(SESSION)
        vm.uiState.value.expanded.shouldBeEmpty()
        vm.onIntent(LogIntent.ToggleReps(SET))
        vm.uiState.value.expanded shouldBe setOf(SET)
        vm.onIntent(LogIntent.ToggleReps(SET))
        vm.uiState.value.expanded.shouldBeEmpty()
    }
})

private const val PENDING = "pendiente"

/** La pregunta de las reps de [SET] que dejó la pasada del fichero: al final, del detector, sin enseñar todavía. */
private fun pendingReps(): StrengthDoubtRecord = StrengthDoubtRecord(
    id = PENDING,
    sessionId = SESSION,
    setId = SET,
    setStartMicros = 0,
    kind = DoubtKind.REPS,
    raisedBy = DoubtRaisedBy.DETECTOR,
    moment = DoubtMoment.END,
    confidence = 0.5,
    detected = "5",
    answer = null,
    outcome = DoubtOutcome.PENDING,
    askedAt = null,
    answeredAt = null,
    reaskOf = null,
)

private const val SESSION = "registro"
private const val SET = "registro-0"

/**
 * Una tableta con la sesión definitiva [SESSION]: una serie de sentadilla con 100 kg × 5 leídos y su clip en el PC.
 * [analyzerId] es quién la contó.
 */
private fun worldWithLog(analyzerId: String = ANALYZER.id): StrengthWorld {
    val world = StrengthWorld()
    world.sessions.put(logSession(analyzerId = analyzerId))
    world.liveStore.seed(
        setRecord(id = SET, orderIndex = 0, loadKg = 100.0).copy(
            sessionId = SESSION,
            clipName = "20261014_180200-serie-01.mp4",
            clipSha256 = "sha-$SET",
        ),
    )
    return world
}
