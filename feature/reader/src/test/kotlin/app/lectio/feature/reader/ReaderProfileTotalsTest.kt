package app.lectio.feature.reader

import app.lectio.domain.SessionLifecycle
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

/**
 * Lo que suma al perfil cada sesión que cierra el lector (docs/03 §2.8), con el arnés de [ReaderRig].
 * `SessionLifecycle` ya no escribe el perfil: el cierre y la suma van juntos en
 * `SessionRepository.close`, decididos por la fila guardada (72b51cd). Así que lo que suma es el
 * registro con que el lector cierra, y tiene que llevar dentro el último fragmento que guardó.
 */
class ReaderProfileTotalsTest : StringSpec({
    "cada sesión que cierra el lector suma al perfil lo que se guardó en ella: la de G12 y la del final" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            rig.send(vm, ReaderIntent.WentToBackground)
            rig.send(vm, ReaderIntent.CameToForeground)
            rig.go(vm)
            rig.frames(vm, FRAMES)

            // G12 cierra la primera, incompleta, con sus dos fragmentos; la segunda sigue hasta el final
            rig.send(vm, ReaderIntent.OpenPanel, ReaderIntent.ToggleOrp)
            rig.compile(vm)
            rig.go(vm)
            rig.toEnd(vm)
            vm.uiState.value.shouldBeInstanceOf<ReaderUiState.Finished>()

            val (first, second) = rig.sessions.all
            first.completed shouldBe false
            rig.sessions.blocks.filter { it.sessionId == first.id } shouldHaveSize 2
            rig.sessions.blocks.filter { it.sessionId == second.id } shouldHaveSize 1
            // cada una se cerró con su último fragmento dentro: sus palabras son las distintas de sus
            // fragmentos (G1), que se solapan en la palabra en que se retoma
            listOf(first, second).forEach { s ->
                s.isOpen shouldBe false
                val seen = rig.sessions.blocks.filter { it.sessionId == s.id }
                    .flatMap { it.startWordIndex..it.endWordIndex }
                    .toSet()
                s.wordsPresented shouldBe seen.size
            }
            val profile = rig.profiles.get(SessionLifecycle.LOCAL_PROFILE).shouldNotBeNull()
            profile.totalSessions shouldBe 2
            profile.totalWordsProcessed shouldBe first.wordsPresented + second.wordsPresented
            profile.totalActiveMillis shouldBe first.activeMillis + second.activeMillis
        }
    }
})

private const val FRAMES = 30
