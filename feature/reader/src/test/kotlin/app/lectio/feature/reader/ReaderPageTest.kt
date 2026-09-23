package app.lectio.feature.reader

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.BlockKind
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.UserPreferences
import app.lectio.feature.reader.block.PagedBlock
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * El modo 5 fuera del programa (docs/07 §2.3) sobre una página de verdad, con el arnés de [ReaderRig]:
 * lo único que el lector mira de una página es que lo sea, y lo que decide con eso se fija aquí. Con
 * Robolectric porque la página necesita la maquetación de verdad.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderPageTest {
    @Test
    fun sobreUnaPaginaNiLaLetraNiLaGuiaCentralReabrenLaSesionYSusFragmentosSonTextoReal() = readerTest { rig ->
        val text = rig.import(SHORT)
        val vm = rig.viewModel()
        vm.start(text.id, segmentId = null, sessionId = null, guided = true)
        rig.settle()
        rig.compile(vm, ::measuredPages)

        vm.reading().compiled.shouldBeInstanceOf<PagedBlock>()
        val session = rig.sessions.all.single()
        session.mode shouldBe ReadingMode.GUIDED_FIXATIONS
        session.plannedBy shouldBe SessionOrigin.FREE
        rig.go(vm)
        rig.frames(vm, FRAMES)

        // sobre una página no hay letra del RSVP ni guía central: cerrar la sesión por ellas no cambiaría nada
        rig.send(vm, ReaderIntent.OpenPanel, ReaderIntent.SetFontSize(LARGER_SP), ReaderIntent.ToggleCenterGuide)
        rig.sessions.all.single().isOpen shouldBe true
        rig.settings.current shouldBe UserPreferences()

        // ni cambiarlas en Ajustes (revisión de E)
        rig.send(vm, ReaderIntent.ClosePanel, ReaderIntent.WentToBackground)
        rig.settings.update { it.copy(fontSizeSp = LARGER_SP, centerGuideVisible = !it.centerGuideVisible) }
        rig.send(vm, ReaderIntent.CameToForeground)
        rig.sessions.all.single().isOpen shouldBe true
        vm.reading().phase shouldBe Phase.COUNTDOWN

        rig.go(vm)
        rig.toEnd(vm)
        rig.sessions.all.single().completed shouldBe true
        rig.sessions.blocks shouldHaveSize 2
        rig.sessions.blocks.map { it.kind to it.mode }.toSet() shouldBe
            setOf(BlockKind.REAL_TEXT to ReadingMode.GUIDED_FIXATIONS)
    }

    private companion object {
        const val FRAMES = 30
        const val LARGER_SP = 40f
    }
}
