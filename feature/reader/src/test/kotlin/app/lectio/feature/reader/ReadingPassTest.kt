package app.lectio.feature.reader

import app.lectio.core.model.BlockKind
import app.lectio.core.model.InteractionType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.domain.BlockOutcome
import app.lectio.domain.BlockSpec
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Lo que [ReadingPass] promete de sus fragmentos por sí sola, sin el ViewModel que hoy la protege con
 * `closing`: el paso de una sesión con plan (fase 6) los cerrará por otro camino. Y la pausa sin foco
 * (docs/10 §104b), que tiene sumidero y aun así no guarda nada.
 */
class ReadingPassTest : StringSpec({
    "un fragmento se marca guardado antes de escribirlo: quien llega a cerrarlo entretanto no lo guarda otra vez" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            val s = vm.reading()
            val sink = SlowSink()
            val pass = ReadingPass(this, MutableStateFlow<ReaderUiState>(s), rig.clock, sink)

            // dos cierres del mismo runner, el primero todavía escribiendo cuando llega el segundo
            launch { pass.closeFragment(s) }
            launch { pass.closeFragment(s) }
            rig.settle()
            sink.gate.complete(Unit)
            rig.settle()

            sink.saved shouldHaveSize 1
            s.runner.closed shouldBe true
        }
    }

    "sin foco, en la cuenta atrás o en la fijación, pausa sin punto de guardado; con el foco, 3·2·1 (§104b)" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            val counting = vm.reading()
            for (phase in listOf(Phase.COUNTDOWN, Phase.FIXATION)) {
                withClue("desde $phase") {
                    val start = counting.copy(phase = phase)
                    val ui = MutableStateFlow<ReaderUiState>(start)
                    val sink = SlowSink().also { it.gate.complete(Unit) }
                    val pass = ReadingPass(this, ui, rig.clock, sink)

                    pass.onIntent(start, ReaderIntent.FocusChanged(false)) shouldBe true
                    rig.settle()
                    val paused = ui.value as ReaderUiState.Reading
                    paused.phase shouldBe Phase.PAUSED
                    // la misma pausa que el segundo plano, pero la actividad sigue viva: nada que guardar
                    pass.closing shouldBe false
                    sink.saved.shouldBeEmpty()

                    pass.onIntent(paused, ReaderIntent.FocusChanged(true)) shouldBe true
                    (ui.value as ReaderUiState.Reading).phase shouldBe Phase.COUNTDOWN
                }
            }
            counting.runner.interactions.count { it.type == InteractionType.PAUSE } shouldBe 2
        }
    }
})

/** Dónde van los fragmentos, con una escritura que tarda hasta que el test abre [gate]. */
private class SlowSink : FragmentSink {
    val gate = CompletableDeferred<Unit>()
    val saved = mutableListOf<BlockOutcome>()

    override fun specOf(snapshot: SessionConfigSnapshot): BlockSpec = BlockSpec(ReadingMode.RSVP, BlockKind.RSVP)

    override suspend fun save(outcome: BlockOutcome) {
        gate.await()
        saved += outcome
    }
}

private const val FRAMES = 30
