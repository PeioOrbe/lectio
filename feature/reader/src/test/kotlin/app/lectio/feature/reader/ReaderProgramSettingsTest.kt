package app.lectio.feature.reader

import app.lectio.core.model.SessionOrigin
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe

/**
 * Volver de Ajustes en una sesión del programa (G12, docs/07 §6), con el arnés de [ReaderRig]. Cruza
 * dos cosas que se hicieron por separado: la comparación que no reabre por lo que impone el nivel
 * (`FreeSession.reopensAfter` sobre `ReaderPresentation.reopensAfterSettings`, b964b68) y la vuelta
 * que llega con un fragmento guardándose, que compara cuando el guardado termina
 * (`ReadingPass.whenSaved`, G17).
 */
class ReaderProgramSettingsTest : StringSpec({
    "volver de Ajustes durante un guardado: lo que impone el nivel no reabre, lo demás sí (G12, G17)" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id, levelId = LEVEL)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            val first = rig.sessions.all.single()

            // las dos palancas del nivel, cambiadas en Ajustes; la vuelta llega con el fragmento ya
            // guardándose, así que la comparación corre cuando termina
            rig.settings.update { it.copy(guideLevel = 0, wordsPerFixation = LEVEL_WORDS + 1) }
            vm.onIntent(ReaderIntent.CameToForeground)
            vm.onIntent(ReaderIntent.WentToBackground)
            rig.settle()

            rig.sessions.all.single().isOpen shouldBe true
            rig.sessions.blocks.single().sessionId shouldBe first.id
            vm.reading().snapshot.guideLevel shouldBe LEVEL_GUIDE
            vm.reading().snapshot.wordsPerFixation shouldBe LEVEL_WORDS
            val word = vm.reading().runner.currentWord

            // las fijaciones por renglón no son del nivel: reabren en la misma palabra, y la sesión que
            // sigue es del programa y se presenta con su nivel, no con la guía que dicen los ajustes
            rig.settings.update { it.copy(fixationsPerLine = 2) }
            rig.send(vm, ReaderIntent.CameToForeground)
            rig.sessions.get(first.id).shouldNotBeNull().isOpen shouldBe false
            rig.compile(vm)
            rig.sessions.all shouldHaveSize 2
            val second = rig.sessions.all.last()
            second.plannedBy shouldBe SessionOrigin.LEVEL_PROGRAM
            second.levelId shouldBe LEVEL
            val snapshot = vm.reading().snapshot
            snapshot.fixationsPerLine shouldBe 2
            snapshot.guideLevel shouldBe LEVEL_GUIDE
            snapshot.wordsPerFixation shouldBe LEVEL_WORDS
            vm.reading().runner.currentWord shouldBe word
        }
    }
})

private const val FRAMES = 30

/** El nivel 3 (docs/07 §6): dos palabras por fijación y guía 2; los ajustes por defecto, guía 3. */
private const val LEVEL = 3
private const val LEVEL_GUIDE = 2
private const val LEVEL_WORDS = 2
