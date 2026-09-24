package app.lectio.feature.reader

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * El periodo de fotograma **medido** de un fragmento (`session_block.framePeriodNanos`,
 * `FramePeriodCheck`): el lector lo mide mientras presenta, porque el jitter del registro no puede
 * verlo —compara los instantes reales con una línea temporal cuantizada con el periodo **declarado**—.
 * Hasta la fase 6 solo lo comprobaban los ejercicios.
 */
class ReaderFramePeriodTest : StringSpec({

    "el fragmento guarda el periodo de fotograma medido, que el jitter del registro no ve" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            val declared = vm.reading().runner.frameNanos
            // el display va al doble de rápido de lo que declara: 120 Hz declarados 60
            rig.frames(vm, FRAMES, everyNanos = declared / 2)
            rig.send(vm, ReaderIntent.WentToBackground)

            val block = rig.sessions.blocks.single()
            block.framePeriodNanos shouldBe declared / 2
            withClue("el jitter no lo ve: cuantiza los instantes con el periodo **declarado**") {
                block.timingValid shouldBe true
            }
        }
    }

    "un fragmento presentado al refresco declarado mide ese periodo, y una pausa no cuenta como intervalo" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            val declared = vm.reading().runner.frameNanos
            rig.frames(vm, FRAMES)
            rig.send(vm, ReaderIntent.TogglePause)
            rig.send(vm, ReaderIntent.TogglePause, ReaderIntent.CountdownFinished)
            rig.frames(vm, FRAMES)
            rig.send(vm, ReaderIntent.WentToBackground)

            withClue("el hueco de la pausa no es un periodo de fotograma: la mediana sigue siendo el declarado") {
                rig.sessions.blocks.single().framePeriodNanos shouldBe declared
            }
        }
    }
})

private const val FRAMES = 30
