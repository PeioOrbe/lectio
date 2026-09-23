package app.lectio.feature.reader

import app.lectio.core.model.BlockKind
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.domain.BlockOutcome
import app.lectio.domain.BlockSpec
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Lo que [ReadingPass] promete de sus fragmentos por sí sola, sin el ViewModel que hoy la protege con
 * `closing`: el paso de una sesión con plan (fase 6) los cerrará por otro camino.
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
